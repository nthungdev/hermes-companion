package com.hermes.watch.protocol.auth

import com.hermes.watch.protocol.AuthRequiredException
import com.hermes.watch.protocol.ConnectionState
import com.hermes.watch.protocol.FakeGateway
import com.hermes.watch.protocol.GatewayConfig
import com.hermes.watch.protocol.GatewayException
import com.hermes.watch.protocol.GatewayRoutes
import com.hermes.watch.protocol.TestClient
import com.hermes.watch.protocol.TransportMode
import com.hermes.watch.protocol.awaitFirst
import com.hermes.watch.protocol.testHttpClient
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.mockwebserver.MockResponse
import java.util.concurrent.atomic.AtomicInteger
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * Contract test of the native PKCE sign-in against a fake gateway: status, authorize, password
 * login, code exchange, refresh rotation, ws-ticket with the bearer, and `/api/ws?ticket=`.
 */
class NativeSignInContractTest {
    private val nowMs = 1_800_000_000_000L
    private val hourMs = 60 * 60 * 1000L

    private lateinit var gateway: FakeGateway
    private lateinit var fake: FakeNativeAuthGateway
    private lateinit var test: TestClient
    private lateinit var auth: NativeAuthClient

    @Before
    fun setUp() {
        gateway = FakeGateway()
        fake = FakeNativeAuthGateway(gateway) { (nowMs + 12 * hourMs) / 1000 }
        test = TestClient()
        auth = NativeAuthClient(gateway.baseUrl, testHttpClient())
    }

    @After
    fun tearDown() {
        runBlocking { test.client.disconnect() }
        test.scope.cancel()
        gateway.shutdown()
    }

    private fun grant(tokens: NativeTokens, changes: MutableList<NativeTokens?> = mutableListOf()) =
        NativeGrant(tokens, auth, gateway.baseUrl, clock = { nowMs }, retryDelaysMs = listOf(0, 0), onTokensChanged = { changes += it })

    private fun config(grant: NativeGrant) = GatewayConfig(baseUrl = gateway.baseUrl, credentials = grant)

    /** Plays the browser: authorize, then the login form, then returns the loopback redirect URL. */
    private fun browserSignIn(authorizeUrl: String): okhttp3.HttpUrl {
        val browser = testHttpClient().newBuilder().followRedirects(false).build()
        val cookie = browser.newCall(Request.Builder().url(authorizeUrl).build()).execute().use { r ->
            assertEquals(302, r.code)
            assertEquals("/login", r.header("Location"))
            r.header("Set-Cookie")!!.substringBefore(';')
        }
        val next = browser.newCall(
            Request.Builder().url(gateway.server.url("/auth/password-login"))
                .header("Cookie", cookie)
                .post("""{"username":"fake-user","password":"fake-password"}""".toRequestBody("application/json".toMediaType()))
                .build(),
        ).execute().use { r ->
            assertEquals(200, r.code)
            Json.parseToJsonElement(r.body.string()).jsonObject["next"]!!.jsonPrimitive.content
        }
        return next.toHttpUrl()
    }

    /** Asserts the rules that keep the grant contained, over every request the gateway saw. */
    private fun assertTokensContained(vararg refreshTokens: String) {
        for (call in gateway.httpLog) {
            val path = call.path.substringBefore('?')
            if (path == "/api/ws") assertNull("Authorization on the upgrade", call.headers["Authorization"])
            if (path != GatewayRoutes.NATIVE_REFRESH.path) {
                for (rt in refreshTokens) {
                    assertFalse("refresh token sent to ${call.path}", call.body.contains(rt))
                    assertFalse("refresh token in headers of ${call.path}", call.headers.toString().contains(rt))
                    assertFalse("refresh token in URL ${call.path}", call.path.contains(rt))
                }
            }
        }
    }

    @Test
    fun fullSignInThenConnectWithATicket() = runBlocking {
        val status = testHttpClient().newCall(Request.Builder().url(gateway.server.url("/api/status")).build()).execute()
            .use { Json.parseToJsonElement(it.body.string()).jsonObject }
        assertTrue(status["auth_flows"].toString().contains("native_pkce"))

        val pkce = auth.pkcePair()
        val state = auth.newState()
        val callback = browserSignIn(auth.authorizeUrl(pkce.challenge, "http://127.0.0.1:37619/cb", state).toString())
        assertEquals("127.0.0.1", callback.host)
        assertEquals("/cb", callback.encodedPath)
        assertTrue(NativeAuthClient.stateMatches(state, callback.queryParameter("state")))
        val code = callback.queryParameter("code")!!

        val tokens = auth.exchange(code, pkce.verifier)
        assertEquals("fake-access-1", tokens.accessToken)
        assertEquals(nowMs + 12 * hourMs, tokens.expiresAtEpochMs)
        // The code is single use.
        try {
            auth.exchange(code, pkce.verifier)
            throw AssertionError("Second exchange should fail")
        } catch (_: NativeAuthException.InvalidCode) {
        }

        val connected = test.client.connect(config(grant(tokens))).getOrThrow()
        assertEquals(TransportMode.WEBSOCKET_RPC, connected.mode)
        val ticketCall = gateway.httpLog.single { it.path == "/api/auth/ws-ticket" }
        assertEquals("Bearer fake-access-1", ticketCall.headers["Authorization"])
        assertEquals("/api/ws?ticket=fake-ticket-1", gateway.upgradeRequests.single().path)
        assertEquals(0, fake.refreshCalls.get())
        assertTokensContained("fake-refresh-1")
    }

    @Test
    fun wrongVerifierIsInvalidCode() = runBlocking {
        val pkce = auth.pkcePair()
        val callback = browserSignIn(auth.authorizeUrl(pkce.challenge, "http://127.0.0.1:40000/cb", "st").toString())
        try {
            auth.exchange(callback.queryParameter("code")!!, auth.pkcePair().verifier)
            throw AssertionError("Exchange with the wrong verifier should fail")
        } catch (_: NativeAuthException.InvalidCode) {
        }
    }

    @Test
    fun expiringTokenIsRefreshedAndRotatedBeforeTheTicket() = runBlocking {
        val first = fake.mint().copy(expiresAtEpochMs = nowMs + 5 * 60_000)
        val changes = mutableListOf<NativeTokens?>()
        val grant = grant(first, changes)

        test.client.connect(config(grant)).getOrThrow()

        assertEquals(1, fake.refreshCalls.get())
        assertEquals("fake-refresh-2", grant.current!!.refreshToken)
        assertEquals(listOf("fake-refresh-2"), changes.map { it!!.refreshToken })
        val ticketCall = gateway.httpLog.single { it.path == "/api/auth/ws-ticket" }
        assertEquals("Bearer fake-access-2", ticketCall.headers["Authorization"])
        val refreshCall = gateway.httpLog.single { it.path == GatewayRoutes.NATIVE_REFRESH.path }
        assertEquals("fake-refresh-1", Json.parseToJsonElement(refreshCall.body).jsonObject["refresh_token"]!!.jsonPrimitive.content)
        // Rotation: the old refresh token is dead.
        try {
            auth.refresh("fake-refresh-1")
            throw AssertionError("Old refresh token should be rejected")
        } catch (_: NativeAuthException.SessionExpired) {
        }
        assertTokensContained("fake-refresh-1", "fake-refresh-2")
    }

    @Test
    fun ticket401RefreshesOnceAndRetriesOnce() = runBlocking {
        val grant = grant(fake.mint())
        fake.ticketRejections.set(1)

        test.client.connect(config(grant)).getOrThrow()

        assertEquals(2, fake.ticketCalls.get())
        assertEquals(1, fake.refreshCalls.get())
        val auths = gateway.httpLog.filter { it.path == "/api/auth/ws-ticket" }.map { it.headers["Authorization"] }
        assertEquals(listOf("Bearer fake-access-1", "Bearer fake-access-2"), auths)
        assertEquals("/api/ws?ticket=fake-ticket-1", gateway.upgradeRequests.single().path)
        assertTokensContained("fake-refresh-1", "fake-refresh-2")
    }

    @Test
    fun reconnectRetriesTransientTicketFailureThenRotatesRejectedGrant() = runBlocking {
        val route = "POST /api/auth/ws-ticket"
        val ticket = gateway.routes.getValue(route)
        val attempts = AtomicInteger()
        gateway.routes[route] = { request ->
            if (attempts.incrementAndGet() == 2) MockResponse().setResponseCode(503) else ticket(request)
        }
        val grant = grant(fake.mint())
        test.client.connect(config(grant)).getOrThrow()
        fake.ticketRejections.set(1)
        val reconnecting = async(start = CoroutineStart.UNDISPATCHED) {
            test.client.connectionState.awaitFirst { it is ConnectionState.Reconnecting }
        }
        gateway.sockets.remove().close(1000, "Restart")

        reconnecting.await()
        test.client.wakeReconnect()
        test.client.connectionState.awaitFirst { it is ConnectionState.Connected }

        assertEquals(4, attempts.get())
        assertEquals(1, fake.refreshCalls.get())
        assertEquals("fake-access-2", grant.current?.accessToken)
        assertEquals(2, gateway.upgradeRequests.size)
        assertTokensContained("fake-refresh-1", "fake-refresh-2")
    }

    @Test
    fun ticketRefusedAfterRefreshIsAuthRequiredWithoutFallback() = runBlocking {
        val grant = grant(fake.mint())
        fake.ticketRejections.set(5)

        val error = test.client.connect(config(grant)).exceptionOrNull()

        assertTrue("got $error", error is AuthRequiredException)
        assertTrue((error as GatewayException).authFailed)
        val state = test.client.connectionState.value as ConnectionState.Failed
        assertTrue(state.authRequired)
        assertEquals(2, fake.ticketCalls.get())
        assertEquals(1, fake.refreshCalls.get())
        assertTrue(gateway.upgradeRequests.isEmpty())
        // No HTTP/SSE probe follows.
        val paths = gateway.httpLog.map { it.path.substringBefore('?') }.toSet() - FakeGateway.STATUS_PATH
        assertEquals(setOf("/api/auth/ws-ticket", GatewayRoutes.NATIVE_REFRESH.path), paths)
        // A refused ticket does not clear the grant; only a refresh session_expired does.
        assertNotNull(grant.current)
    }

    @Test
    fun expiredRefreshTokenIsAuthRequiredAndClearsTheGrant() = runBlocking {
        val stale = NativeTokens("fake-access-old", "fake-refresh-old", nowMs - 1)
        val changes = mutableListOf<NativeTokens?>()
        val grant = grant(stale, changes)

        val error = test.client.connect(config(grant)).exceptionOrNull()

        assertTrue("got $error", error is AuthRequiredException)
        assertTrue((test.client.connectionState.value as ConnectionState.Failed).authRequired)
        assertNull(grant.current)
        assertEquals(listOf<NativeTokens?>(null), changes)
        assertEquals(0, fake.ticketCalls.get())
        assertTrue(gateway.upgradeRequests.isEmpty())
    }

    @Test
    fun refreshUnavailableKeepsTokensAndIsNotAuthRequired() = runBlocking {
        val held = fake.mint().copy(expiresAtEpochMs = nowMs - 1)
        val grant = grant(held)
        fake.refreshStatus = 503

        val error = test.client.connect(config(grant)).exceptionOrNull()

        assertTrue("got $error", error is GatewayException && error !is AuthRequiredException)
        assertFalse((error as GatewayException).authFailed)
        assertFalse((test.client.connectionState.value as ConnectionState.Failed).authRequired)
        assertEquals(3, fake.refreshCalls.get())
        assertEquals(held, grant.current)
        assertEquals(0, fake.ticketCalls.get())
        val paths = gateway.httpLog.map { it.path.substringBefore('?') }.toSet() - FakeGateway.STATUS_PATH
        assertEquals(setOf(GatewayRoutes.NATIVE_REFRESH.path), paths)

        // Back online: the same refresh token still works.
        fake.refreshStatus = null
        test.client.connect(config(grant)).getOrThrow()
        assertEquals("fake-refresh-2", grant.current!!.refreshToken)
        assertTokensContained("fake-refresh-1", "fake-refresh-2")
    }

    @Test
    fun grantIsNeverSentToTheApiServerHost() = runBlocking {
        // A separate host standing in for the API server (port 8643), which accepts only API_SERVER_KEY.
        val apiServer = okhttp3.mockwebserver.MockWebServer().apply { start() }
        try {
            val grant = grant(fake.mint())
            val apiConfig = GatewayConfig(
                baseUrl = apiServer.url("/").toString(),
                ticketEndpoint = "/api/auth/ws-ticket",
                credentials = grant,
            )

            val error = test.client.connect(apiConfig).exceptionOrNull()
            val health = test.client.healthCheck(apiConfig)

            assertTrue("got $error", error is GatewayException && error !is AuthRequiredException)
            assertTrue(error!!.message!!.contains("another gateway host"))
            assertFalse((error as GatewayException).fallbackEligible)
            assertFalse(health.ok)
            // Only public probes reach the API server: the version gate's /api/status and /health.
            repeat(apiServer.requestCount) {
                val request = apiServer.takeRequest()
                assertTrue(request.path, request.path in setOf("/health", FakeGateway.STATUS_PATH))
                assertNull(request.getHeader("Authorization"))
            }
            assertEquals(0, fake.refreshCalls.get())
            assertEquals(0, fake.ticketCalls.get())
        } finally {
            apiServer.shutdown()
        }
    }

    @Test
    fun transcriptAfterTheGrantExpiredReportsAuthRequired() = runBlocking {
        val grant = grant(fake.mint())
        test.client.connect(config(grant)).getOrThrow()
        grant.clear()

        val error = runCatching { test.client.getTranscript("s1") }.exceptionOrNull()

        assertTrue("got $error", error is AuthRequiredException)
        val state = test.client.connectionState.value as ConnectionState.Failed
        assertTrue(state.authRequired)
        assertTrue(gateway.httpLog.none { it.path.startsWith("/api/sessions/") })
    }

    @Test
    fun configToStringNeverPrintsGrantTokens() {
        val text = config(grant(NativeTokens("fake-access-secret", "fake-refresh-secret", nowMs))).toString()
        assertFalse(text.contains("secret"))
        assertTrue(text.contains("NativeGrant"))
    }
}
