package com.hermes.watch.protocol

import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** Regression tests: a ticket endpoint must never send the bearer token off the gateway origin. */
class TicketOriginTest {
    private val base = "https://gw.example"

    private val tricks = listOf(
        "/evil.com?x=://",
        "//evil.com/t",
        "/\\evil.com",
        "https:evil.com",
        "%2F%2Fevil.com",
        "/%2F%2Fevil.com",
        "https://gw.example@evil.com/t",
        "HTTPS://evil.com/t",
        "wss://evil.com/t",
    )

    @Test
    fun resolveNeverChangesHostForRelativeValues() {
        assertEquals("https://gw.example/evil.com?x=://", GatewayUrls.resolve(base, "/evil.com?x=://"))
        assertEquals("https://gw.example/evil.com/t", GatewayUrls.resolve(base, "//evil.com/t"))
        assertEquals("https://gw.example/evil.com", GatewayUrls.resolve(base, "/\\evil.com"))
        assertEquals("https://gw.example/https:evil.com", GatewayUrls.resolve(base, "https:evil.com"))
        assertEquals("https://gw.example/api/auth/ws-ticket", GatewayUrls.resolve("$base/", "/api/auth/ws-ticket"))
        assertEquals("https://other.example/t", GatewayUrls.resolve(base, "https://other.example/t/"))
    }

    @Test
    fun sameOriginUrlRejectsEveryTrickThatLeavesTheGateway() {
        for (trick in tricks) {
            val url = GatewayUrls.sameOriginUrl(base, trick)
            assertTrue("$trick resolved to $url", url == null || url.host == "gw.example")
        }
        assertNull(GatewayUrls.sameOriginUrl(base, "https://gw.example@evil.com/t"))
        assertNull(GatewayUrls.sameOriginUrl(base, "http://gw.example/t"))
        assertNull(GatewayUrls.sameOriginUrl(base, "https://gw.example:8443/t"))
        assertEquals("https://gw.example/api/auth/ws-ticket", GatewayUrls.sameOriginUrl(base, "/api/auth/ws-ticket").toString())
        assertEquals("https://gw.example/t", GatewayUrls.sameOriginUrl(base, "https://gw.example:443/t").toString())
    }

    private lateinit var gateway: FakeGateway
    private lateinit var evil: MockWebServer
    private lateinit var test: TestClient

    @Before
    fun setUp() {
        gateway = FakeGateway()
        evil = MockWebServer().apply { start() }
        evil.enqueue(MockResponse().setBody("""{"ticket":"stolen"}"""))
        test = TestClient()
    }

    @After
    fun tearDown() {
        runBlocking { test.client.disconnect() }
        test.scope.cancel()
        gateway.shutdown()
        evil.shutdown()
    }

    @Test
    fun transportNeverSendsTokenToAnotherOrigin() = runBlocking {
        val evilAuthority = "${evil.hostName}:${evil.port}"
        val gatewayAuthority = gateway.server.url("/").let { "${it.host}:${it.port}" }
        val attacks = listOf(
            "/$evilAuthority?x=://",
            "//$evilAuthority/t",
            "/\\$evilAuthority/t",
            "http:$evilAuthority/t",
            "%2F%2F$evilAuthority/t",
            "http://$gatewayAuthority@$evilAuthority/t",
            evil.url("/t").toString(),
        )
        for (attack in attacks) {
            val config = GatewayConfig(
                baseUrl = gateway.baseUrl,
                token = "secret-token-123",
                ticketEndpoint = attack,
                forceMode = TransportMode.WEBSOCKET_RPC,
            )
            val result = test.client.connect(config)
            assertTrue("$attack should not connect", result.isFailure)
        }
        assertEquals(0, evil.requestCount)
    }

    @Test
    fun crossOriginTicketFailsBeforeAnyRequest() = runBlocking {
        val config = GatewayConfig(
            baseUrl = gateway.baseUrl,
            token = "secret-token-123",
            ticketEndpoint = evil.url("/t").toString(),
            forceMode = TransportMode.WEBSOCKET_RPC,
        )
        val failure = test.client.connect(config).exceptionOrNull()
        assertTrue(failure is GatewayException)
        assertTrue(failure!!.message!!.contains("not on the gateway origin"))
        assertEquals(0, evil.requestCount)
        // Only the public version probe reached the gateway, without a credential.
        assertEquals(0, gateway.requestCountExcludingStatus)
        gateway.httpLog.forEach { assertNull(it.headers["Authorization"]) }
    }
}
