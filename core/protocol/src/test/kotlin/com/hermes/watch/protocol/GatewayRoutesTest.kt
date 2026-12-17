package com.hermes.watch.protocol

import com.hermes.watch.protocol.auth.NativeAuthClient
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GatewayRoutesTest {
    private val gateways = mutableListOf<FakeGateway>()
    private val clients = mutableListOf<TestClient>()

    @After
    fun tearDown() {
        runBlocking { clients.forEach { it.client.disconnect() } }
        clients.forEach { it.scope.cancel() }
        gateways.forEach { it.shutdown() }
    }

    private fun gateway() = FakeGateway().also { gateways += it }

    private fun client() = TestClient().also { clients += it }

    private fun sse(vararg events: Pair<String, String>): MockResponse = MockResponse()
        .setHeader("Content-Type", "text/event-stream")
        .setBody(events.joinToString("") { (name, data) -> "event: $name\ndata: $data\n\n" })

    /** Runs every flow that sends an HTTP request and returns each request as "METHOD /path". */
    private fun callsFromEveryFlow(): List<Pair<String, String>> = runBlocking {
        // WebSocket mode: ticket exchange, upgrade and the dashboard transcript.
        val ws = gateway()
        ws.routes["POST /api/auth/ws-ticket"] = { MockResponse().setBody("""{"ticket":"tk"}""") }
        ws.routes["GET /api/sessions/s1/messages"] = { MockResponse().setBody("""{"messages":[]}""") }
        val wsClient = client().client
        wsClient.connect(GatewayConfig(ws.baseUrl, token = "t", ticketEndpoint = "/api/auth/ws-ticket")).getOrThrow()
        wsClient.getTranscript("s1")

        // HTTP mode with the session API: health, models, list, create, stream and transcript.
        val http = gateway()
        http.upgradeStatus = 404
        http.routes["GET /health"] = { MockResponse().setBody("""{"status":"ok","version":"1.0.3"}""") }
        http.routes["GET /v1/models"] = { MockResponse().setBody("""{"data":[{"id":"hermes-agent"}]}""") }
        http.routes["GET /api/sessions"] = { MockResponse().setBody("""{"data":[]}""") }
        http.routes["POST /api/sessions"] = { MockResponse().setResponseCode(201) }
        http.routes["GET /api/sessions/s2/messages"] = { MockResponse().setBody("""{"data":[]}""") }
        http.routes["POST /api/sessions/s2/chat/stream"] = { sse("assistant.completed" to """{"content":"ok"}""", "done" to "{}") }
        val httpClient = client().client
        httpClient.connect(GatewayConfig(http.baseUrl, token = "k")).getOrThrow()
        httpClient.listSessions()
        httpClient.getTranscript("s2")
        httpClient.submitPrompt("s2", "hi")
        httpClient.activeTurn.awaitFirst { it?.phase == TurnPhase.COMPLETED }

        // HTTP mode without the session API: the completions fallback.
        val completions = gateway()
        completions.upgradeStatus = 404
        completions.routes["GET /health"] = { MockResponse().setBody("""{"status":"ok"}""") }
        completions.routes["GET /v1/models"] = { MockResponse().setBody("""{"data":[]}""") }
        completions.routes["POST /v1/chat/completions"] = {
            MockResponse().setHeader("Content-Type", "text/event-stream").setBody("data: [DONE]\n\n")
        }
        val completionsClient = client().client
        completionsClient.connect(GatewayConfig(completions.baseUrl, token = "k")).getOrThrow()
        completionsClient.submitPrompt(completionsClient.createSession(null), "hi")
        completionsClient.activeTurn.awaitFirst { it?.phase == TurnPhase.COMPLETED }

        // Native sign-in: code exchange and refresh. The authorize URL is opened in a browser.
        val auth = gateway()
        val tokens = """{"access_token":"a","refresh_token":"r","expires_at":1800000000}"""
        auth.routes["POST /auth/native/token"] = { MockResponse().setBody(tokens) }
        auth.routes["POST /auth/native/refresh"] = { MockResponse().setBody(tokens) }
        val native = NativeAuthClient(auth.baseUrl, testHttpClient())
        native.exchange("code", "verifier")
        native.refresh("r")
        val authorize = native.authorizeUrl("challenge", "http://127.0.0.1:1/cb", "state")

        gateways.flatMap { g -> g.httpLog.map { it.method to it.path } } + ("GET" to authorize.encodedPath)
    }

    @Test
    fun routeTableListsEveryEndpointTheAppCalls() {
        val calls = callsFromEveryFlow()
        val unlisted = calls.filter { (method, path) -> GatewayRoutes.find(method, path) == null }
        assertEquals("Requests with no GatewayRoutes entry", emptyList<Pair<String, String>>(), unlisted)

        val used = calls.mapNotNull { (method, path) -> GatewayRoutes.find(method, path)?.let { method to it.path } }.toSet()
        val expected = setOf(
            "GET" to "/api/ws",
            "POST" to "/api/auth/ws-ticket",
            "GET" to "/api/status",
            "GET" to "/auth/native/authorize",
            "POST" to "/auth/native/token",
            "POST" to "/auth/native/refresh",
            "GET" to "/api/sessions/{session_id}/messages",
            "GET" to "/health",
            "GET" to "/v1/models",
            "GET" to "/api/sessions",
            "POST" to "/api/sessions",
            "POST" to "/api/sessions/{session_id}/chat/stream",
            "POST" to "/v1/chat/completions",
        )
        assertEquals(expected, used)
    }

    @Test
    fun everyListedRouteIsInTheTable() {
        assertEquals(GatewayRoutes.all.size, GatewayRoutes.all.toSet().size)
        val listed = GatewayRoutes::class.java.declaredFields
            .filter { it.type == GatewayRoute::class.java }
            .map { it.isAccessible = true; it.get(GatewayRoutes) as GatewayRoute }
        assertEquals(listed.toSet(), GatewayRoutes.all.toSet())
    }

    @Test
    fun credentialsStayOnTheirHost() {
        for (route in GatewayRoutes.on(GatewayHost.API_SERVER)) {
            assertTrue("$route", route.auth == RouteAuth.PUBLIC || route.auth == RouteAuth.API_SERVER_KEY)
        }
        for (route in GatewayRoutes.on(GatewayHost.DASHBOARD)) {
            assertFalse("$route", route.auth == RouteAuth.API_SERVER_KEY)
        }
        val nativeOnly = setOf(RouteAuth.PKCE_CODE, RouteAuth.REFRESH_TOKEN, RouteAuth.SESSION_BEARER, RouteAuth.TICKET)
        GatewayRoutes.all.filter { it.auth in nativeOnly }.forEach { assertEquals(GatewayHost.DASHBOARD, it.host) }
    }

    @Test
    fun retiredTicketPathIsNotARoute() {
        assertNull(GatewayRoutes.find("POST", "/api/ws/ticket"))
        assertEquals(GatewayRoutes.WS_TICKET.path, GatewayUrls.ticketPath("/api/ws/ticket"))
    }

    @Test
    fun expandAndMatchHandlePlaceholders() {
        val route = GatewayRoutes.SESSION_CHAT_STREAM
        assertEquals("/api/sessions/a%20b/chat/stream", route.expand("a%20b"))
        assertTrue(route.matches("post", "/api/sessions/a%20b/chat/stream?x=1"))
        assertFalse(route.matches("POST", "/api/sessions//chat/stream"))
        assertFalse(route.matches("GET", "/api/sessions/a/chat/stream"))
        assertFalse(route.matches("POST", "/api/sessions/a/b/chat/stream"))
        assertEquals("/health", GatewayRoutes.HEALTH.expand())
        assertEquals(GatewayRoutes.SESSION_MESSAGES, GatewayRoutes.find("GET", "/api/sessions/x/messages", GatewayHost.API_SERVER))
        assertEquals(
            GatewayRoutes.DASHBOARD_SESSION_MESSAGES,
            GatewayRoutes.find("GET", "/api/sessions/x/messages", GatewayHost.DASHBOARD),
        )
    }

    @Test(expected = IllegalArgumentException::class)
    fun expandRejectsMissingSegments() {
        GatewayRoutes.SESSION_MESSAGES.expand()
    }
}
