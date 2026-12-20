package com.hermes.watch.protocol.auth

import com.hermes.watch.protocol.testHttpClient
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import java.util.Base64

class NativeAuthClientTest {
    private lateinit var server: MockWebServer
    private lateinit var auth: NativeAuthClient

    @Before
    fun setUp() {
        server = MockWebServer().apply { start() }
        auth = NativeAuthClient(server.url("/").toString(), testHttpClient())
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    @Test
    fun s256MatchesRfc7636AppendixB() {
        val octets = intArrayOf(
            116, 24, 223, 180, 151, 153, 224, 37, 79, 250, 96, 125, 216, 173, 187, 186,
            22, 212, 37, 77, 105, 214, 191, 240, 91, 88, 5, 88, 83, 132, 141, 121,
        ).map { it.toByte() }.toByteArray()
        val verifier = Base64.getUrlEncoder().withoutPadding().encodeToString(octets)
        assertEquals("dBjftJeZ4CVP-mB92K27uhbUJU1p1r_wW1gFWFOEjXk", verifier)
        assertEquals("E9Melhoa2OwvFrEMTJguCHaoeK1t8URWbuGJSstw-cM", NativeAuthClient.challengeFor(verifier))
    }

    @Test
    fun pkcePairIsUnreservedAndFresh() {
        val a = auth.pkcePair()
        val b = auth.pkcePair()
        assertEquals(86, a.verifier.length)
        assertTrue(a.verifier.matches(Regex("^[A-Za-z0-9._~-]{43,128}$")))
        assertEquals(NativeAuthClient.challengeFor(a.verifier), a.challenge)
        assertEquals(43, a.challenge.length)
        assertNotEquals(a.verifier, b.verifier)
        assertNotEquals(auth.newState(), auth.newState())
    }

    @Test
    fun stateCheckNeedsAnExactMatch() {
        assertTrue(NativeAuthClient.stateMatches("st-1", "st-1"))
        assertFalse(NativeAuthClient.stateMatches("st-1", "st-2"))
        assertFalse(NativeAuthClient.stateMatches("st-1", null))
        assertFalse(NativeAuthClient.stateMatches("", ""))
    }

    @Test
    fun authorizeUrlEncodesEveryParameter() {
        val url = auth.authorizeUrl("chal-lenge_1", "http://127.0.0.1:37619/cb", "a b&c=d")
        assertEquals("/auth/native/authorize", url.encodedPath)
        assertEquals("chal-lenge_1", url.queryParameter("code_challenge"))
        assertEquals("S256", url.queryParameter("code_challenge_method"))
        assertEquals("http://127.0.0.1:37619/cb", url.queryParameter("redirect_uri"))
        assertEquals("a b&c=d", url.queryParameter("state"))
        assertNull(url.queryParameter("provider"))
        assertTrue(url.encodedQuery!!.contains("redirect_uri=http%3A%2F%2F127.0.0.1%3A37619%2Fcb"))
        assertTrue(url.encodedQuery!!.contains("state=a%20b%26c%3Dd"))
        assertEquals("basic", auth.authorizeUrl("c", "http://[::1]:1/cb", "s", provider = "basic").queryParameter("provider"))
    }

    @Test
    fun authorizeUrlKeepsTheBasePathPrefix() {
        val prefixed = NativeAuthClient("https://gw.example/hermes/", testHttpClient())
        assertEquals("/hermes/auth/native/authorize", prefixed.authorizeUrl("c", "http://127.0.0.1:1/cb", "s").encodedPath)
    }

    @Test
    fun exchangePostsJsonAndParsesTokens() = runBlocking {
        server.enqueue(
            MockResponse().setBody(
                """{"access_token":"fake-access","refresh_token":"fake-refresh","token_type":"Bearer",""" +
                    """"expires_at":1800000000,"provider":"basic","user_id":"u1"}""",
            ),
        )
        val tokens = auth.exchange("fake-code", "fake-verifier")
        val request = server.takeRequest()
        assertEquals("POST", request.method)
        assertEquals("/auth/native/token", request.path)
        assertTrue(request.getHeader("Content-Type")!!.startsWith("application/json"))
        val body = Json.parseToJsonElement(request.body.readUtf8()).jsonObject
        assertEquals(setOf("code", "code_verifier"), body.keys)
        assertEquals("fake-code", body["code"]!!.jsonPrimitive.content)
        assertEquals("fake-verifier", body["code_verifier"]!!.jsonPrimitive.content)
        assertNull(request.getHeader("Authorization"))
        assertEquals(NativeTokens("fake-access", "fake-refresh", 1_800_000_000_000L, "Bearer", "basic", "u1"), tokens)
    }

    @Test
    fun refreshPostsOnlyTheRefreshTokenAndReturnsTheRotatedPair() = runBlocking {
        server.enqueue(MockResponse().setBody("""{"access_token":"fake-access-2","refresh_token":"fake-refresh-2","expires_at":1800000000}"""))
        val tokens = auth.refresh("fake-refresh-1")
        val request = server.takeRequest()
        assertEquals("/auth/native/refresh", request.path)
        val body = Json.parseToJsonElement(request.body.readUtf8()).jsonObject
        assertEquals(setOf("refresh_token"), body.keys)
        assertEquals("fake-refresh-1", body["refresh_token"]!!.jsonPrimitive.content)
        assertEquals("fake-access-2", tokens.accessToken)
        assertEquals("fake-refresh-2", tokens.refreshToken)
    }

    @Test
    fun expiresAtAcceptsSecondsMillisAndIso() {
        fun parse(expires: String) =
            NativeAuthClient.parseTokens("""{"access_token":"a","refresh_token":"r","expires_at":$expires}""")?.expiresAtEpochMs
        assertEquals(1_800_000_000_000L, parse("1800000000"))
        assertEquals(1_800_000_000_500L, parse("1800000000.5"))
        assertEquals(1_800_000_000_000L, parse("1800000000000"))
        assertEquals(1_800_000_000_000L, parse("\"1800000000\""))
        assertEquals(1_800_000_000_000L, parse("\"2027-01-15T08:00:00Z\""))
        assertNull(parse("null"))
        assertNull(parse("\"soon\""))
        assertNull(parse("-1"))
    }

    @Test
    fun malformedTokenBodiesAreRejected() {
        assertNull(NativeAuthClient.parseTokens("not json"))
        assertNull(NativeAuthClient.parseTokens("""{"refresh_token":"r","expires_at":1}"""))
        assertNull(NativeAuthClient.parseTokens("""{"access_token":"","refresh_token":"r","expires_at":1}"""))
        assertNull(NativeAuthClient.parseTokens("""{"access_token":"a","expires_at":1}"""))
        assertNull(NativeAuthClient.parseTokens("""{"access_token":"a","refresh_token":"r"}"""))
        assertNull(NativeAuthClient.parseTokens("""{"access_token":1,"refresh_token":"r","expires_at":1}"""))
    }

    @Test
    fun malformedSuccessIsUnexpectedResponse() = runBlocking {
        server.enqueue(MockResponse().setBody("""{"ok":true}"""))
        assertThrows<NativeAuthException.UnexpectedResponse> { auth.exchange("c", "v") }
        Unit
    }

    @Test
    fun exchange400IsInvalidCode() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(400).setBody("""{"error":"Invalid or expired authorization code."}"""))
        val e = assertThrows<NativeAuthException.InvalidCode> { auth.exchange("fake-code", "fake-verifier") }
        assertTrue(e.message!!.contains("HTTP 400"))
        assertTrue(e.message!!.contains("Invalid or expired authorization code."))
    }

    @Test
    fun refresh401SessionExpiredIsSessionExpired() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(401).setBody("""{"error":"session_expired"}"""))
        assertThrows<NativeAuthException.SessionExpired> { auth.refresh("fake-refresh") }
        Unit
    }

    @Test
    fun refresh401WithoutSessionExpiredIsNotASignOut() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(401).setBody("""{"error":"unauthorized"}"""))
        assertThrows<NativeAuthException.UnexpectedResponse> { auth.refresh("fake-refresh") }
        server.enqueue(MockResponse().setResponseCode(401).setBody("<html>Access denied</html>"))
        assertThrows<NativeAuthException.UnexpectedResponse> { auth.refresh("fake-refresh") }
        Unit
    }

    @Test
    fun serverErrorsAndRateLimitsAreUnavailable() = runBlocking {
        for (code in listOf(503, 502, 500, 429)) {
            server.enqueue(MockResponse().setResponseCode(code).setBody("""{"detail":"identity provider unreachable"}"""))
            val e = assertThrows<NativeAuthException.Unavailable> { auth.refresh("fake-refresh") }
            assertEquals(code, e.httpCode)
        }
    }

    @Test
    fun ioErrorIsUnavailable() = runBlocking {
        server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AT_START))
        assertThrows<NativeAuthException.Unavailable> { auth.refresh("fake-refresh") }
        Unit
    }

    @Test
    fun redirectsAreNotFollowed() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(307).setHeader("Location", "/elsewhere"))
        val e = assertThrows<NativeAuthException.UnexpectedResponse> { auth.refresh("fake-refresh") }
        assertEquals(307, e.httpCode)
        assertEquals(1, server.requestCount)
    }

    @Test
    fun errorMessagesNeverEchoSecrets() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(400).setBody("""{"error":"bad refresh_token fake-refresh-secret"}"""))
        val e = assertThrows<NativeAuthException> { auth.refresh("fake-refresh-secret") }
        assertFalse(e.message!!.contains("fake-refresh-secret"))
        server.enqueue(MockResponse().setResponseCode(400).setBody("""{"error":"code fake-code-secret, verifier fake-verifier-secret"}"""))
        val x = assertThrows<NativeAuthException> { auth.exchange("fake-code-secret", "fake-verifier-secret") }
        assertFalse(x.message!!.contains("fake-code-secret"))
        assertFalse(x.message!!.contains("fake-verifier-secret"))
    }

    @Test
    fun toStringRedactsTokensAndVerifier() {
        val tokens = NativeTokens("fake-access-secret", "fake-refresh-secret", 1L)
        assertFalse(tokens.toString().contains("secret"))
        val pair = PkcePair("fake-verifier-secret", "challenge")
        assertFalse(pair.toString().contains("secret"))
        assertTrue(pair.toString().contains("challenge"))
    }

    private suspend inline fun <reified T : Throwable> assertThrows(block: suspend () -> Unit): T {
        try {
            block()
        } catch (e: Throwable) {
            if (e is T) return e
            throw AssertionError("Expected ${T::class.simpleName}, got $e", e)
        }
        fail("Expected ${T::class.simpleName}")
        throw IllegalStateException()
    }
}
