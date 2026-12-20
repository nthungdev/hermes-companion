package com.hermes.watch.protocol

import com.hermes.watch.protocol.auth.NativeGrant
import com.hermes.watch.protocol.auth.NativeTokens
import com.hermes.watch.protocol.auth.TokenRefresher
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * Rule B: once a profile's native sign-in has ended, the static API key is not sent to `/api/ws` or its
 * ticket endpoint on a gateway that lists `native_pkce`. Every other case keeps sending it as before.
 */
class NativeSignInEndedTest {
    private lateinit var gateway: FakeGateway
    private lateinit var test: TestClient
    private val client get() = test.client

    @Before
    fun setUp() {
        gateway = FakeGateway()
        test = TestClient()
        gateway.routes["POST /api/auth/ws-ticket"] = { MockResponse().setBody("""{"ticket":"ticket-1"}""") }
    }

    @After
    fun tearDown() {
        runBlocking { client.disconnect() }
        test.scope.cancel()
        gateway.shutdown()
    }

    private fun config(
        ended: Boolean,
        ticket: String? = null,
        mode: TransportMode? = null,
        credentials: com.hermes.watch.protocol.auth.CredentialSource? = null,
    ) = GatewayConfig(
        baseUrl = gateway.baseUrl,
        token = STATIC_KEY,
        ticketEndpoint = ticket,
        forceMode = mode,
        credentials = credentials,
        nativeSignInEnded = ended,
    )

    /** Requests that carry the static key anywhere: a header, the path or query, or the body. */
    private fun requestsWithStaticKey() = gateway.httpLog.filter { call ->
        STATIC_KEY in call.path || STATIC_KEY in call.body || call.headers.any { (_, value) -> STATIC_KEY in value }
    }

    private fun paths() = gateway.httpLog.map { it.path.substringBefore('?') }

    @Test
    fun endedSignInOnANativeGatewaySendsNoStaticKeyAndAsksToSignIn() = runBlocking {
        gateway.serveStatus(authFlows = listOf("cookie", "native_pkce"))

        val error = client.connect(config(ended = true, ticket = "/api/auth/ws-ticket")).exceptionOrNull()

        assertTrue("got $error", error is AuthRequiredException)
        val failed = client.connectionState.value as ConnectionState.Failed
        assertTrue(failed.authRequired)
        assertEquals(DefaultHermesGatewayClient.NATIVE_SIGN_IN_ENDED, failed.reason)
        // Only the public status probe went out: no ticket exchange, no /api/ws upgrade.
        assertEquals(listOf(FakeGateway.STATUS_PATH), paths())
        assertTrue(requestsWithStaticKey().isEmpty())
    }

    @Test
    fun endedSignInOnAGatewayWithoutNativeSignInStillSendsTheStaticKey() = runBlocking {
        // Without native_pkce we cannot know the gateway refuses the key, so it is tried as before.
        gateway.serveStatus(authFlows = listOf("cookie"))

        client.connect(config(ended = true)).getOrThrow()

        assertEquals("Bearer $STATIC_KEY", gateway.upgradeRequests.single().getHeader("Authorization"))
    }

    @Test
    fun aProfileThatNeverSignedInSendsTheStaticKeyAsToday() = runBlocking {
        gateway.serveStatus(authFlows = listOf("cookie", "native_pkce"))

        client.connect(config(ended = false, ticket = "/api/auth/ws-ticket")).getOrThrow()

        val ticketCall = gateway.httpLog.single { it.path.startsWith("/api/auth/ws-ticket") }
        assertEquals("Bearer $STATIC_KEY", ticketCall.headers["Authorization"])
    }

    @Test
    fun aSignedInGrantIsUnchanged() = runBlocking {
        gateway.serveStatus(authFlows = listOf("cookie", "native_pkce"))
        val grant = NativeGrant(
            initial = NativeTokens(
                accessToken = "grant-access",
                refreshToken = "grant-refresh",
                expiresAtEpochMs = Long.MAX_VALUE,
            ),
            refresher = TokenRefresher { error("no refresh expected") },
            gatewayBaseUrl = gateway.baseUrl,
        )

        // The flag only applies without a grant; a live grant connects through the ticket as before.
        client.connect(config(ended = true, credentials = grant)).getOrThrow()

        val ticketCall = gateway.httpLog.single { it.path.startsWith("/api/auth/ws-ticket") }
        assertEquals("Bearer grant-access", ticketCall.headers["Authorization"])
        assertTrue(requestsWithStaticKey().isEmpty())
    }

    @Test
    fun httpSseToTheApiHostKeepsTheStaticKey() = runBlocking {
        gateway.serveStatus(authFlows = listOf("cookie", "native_pkce"))
        gateway.routes["GET ${GatewayRoutes.HEALTH.path}"] = { MockResponse().setBody("{\"status\":\"ok\"}") }
        gateway.routes["GET ${GatewayRoutes.MODELS.path}"] = { MockResponse().setBody("{\"data\":[{\"id\":\"m1\"}]}") }

        client.connect(config(ended = true, mode = TransportMode.HTTP_SSE))

        assertFalse(paths().contains("/api/ws"))
        assertTrue("the API host requests carry the static key", requestsWithStaticKey().isNotEmpty())
    }

    private companion object {
        const val STATIC_KEY = "static-api-key-123"
    }
}
