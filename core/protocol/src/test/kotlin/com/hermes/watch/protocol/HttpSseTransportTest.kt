package com.hermes.watch.protocol

import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.concurrent.CopyOnWriteArrayList

class HttpSseTransportTest {
    private lateinit var gateway: FakeGateway
    private lateinit var test: TestClient
    private val client get() = test.client
    private val requests = CopyOnWriteArrayList<RecordedRequest>()

    @Before
    fun setUp() {
        gateway = FakeGateway()
        gateway.upgradeStatus = 404
        gateway.routes["GET /health"] = {
            MockResponse().setBody("""{"status":"ok","platform":"hermes-agent","version":"1.0.3"}""")
        }
        gateway.routes["GET /v1/models"] = { request ->
            requests += request
            MockResponse().setBody("""{"object":"list","data":[{"id":"hermes-agent","object":"model"}]}""")
        }
        test = TestClient()
    }

    @After
    fun tearDown() {
        runBlocking { client.disconnect() }
        test.scope.cancel()
        gateway.shutdown()
    }

    private fun config() = GatewayConfig(baseUrl = gateway.baseUrl + "//", token = "secret-token-123")

    private fun sse(vararg events: Pair<String, String>): MockResponse = MockResponse()
        .setHeader("Content-Type", "text/event-stream")
        .setBody(events.joinToString("") { (name, data) -> "event: $name\ndata: $data\n\n" } + ": keepalive\n\n")

    @Test
    fun transcriptGetsOnlyVisibleMessagesInGatewayOrder() = runBlocking {
        val id = "existing / inbox"
        val path = "/api/sessions/existing%20%2F%20inbox/messages"
        gateway.routes["GET $path"] = { request ->
            requests += request
            MockResponse().setBody("""
                {
                  "object": "list",
                  "session_id": "existing / inbox",
                  "data": [
                    {"role":"system","content":"Internal instructions"},
                    {"role":"user","content":"What needs a reply?"},
                    {"role":"assistant","content":null,"tool_calls":[{}]},
                    {"role":"tool","content":"Mailbox data"},
                    {"role":"assistant","display_kind":"hidden","content":"Hidden handoff"},
                    {"role":"assistant","content":"Three emails.","reasoning":"Private reasoning"},
                    {"role":"user","content":[{"type":"text","text":"Read this."},{"type":"image_url","image_url":{}}]}
                  ],
                  "pagination":{"order":"latest","has_more":true}
                }
            """.trimIndent())
        }
        client.connect(config()).getOrThrow()
        assertEquals(
            SessionTranscript.Available(
                listOf(
                    TranscriptMessage(TranscriptMessage.Speaker.USER, "What needs a reply?"),
                    TranscriptMessage(TranscriptMessage.Speaker.HERMES, "Three emails."),
                    TranscriptMessage(TranscriptMessage.Speaker.USER, "Read this."),
                ),
                hasOlderMessages = true,
            ),
            client.getTranscript(id),
        )
        assertNull(client.activeTurn.value)
        val request = requests.single { it.path.orEmpty().startsWith(path) }
        assertEquals("Bearer secret-token-123", request.getHeader("Authorization"))
        assertEquals("latest", request.requestUrl?.queryParameter("order"))
        assertEquals("true", request.requestUrl?.queryParameter("include_compacted"))
        assertEquals(4, gateway.requestCountExcludingStatus)

        gateway.routes["POST /api/sessions/existing%20%2F%20inbox/chat/stream"] = { request ->
            requests += request
            sse("assistant.completed" to """{"content":"Read."}""", "done" to "{}")
        }
        client.submitPrompt(id, "Read it now.")
        assertEquals(TurnPhase.COMPLETED, client.activeTurn.awaitFirst { it?.phase == TurnPhase.COMPLETED }?.phase)
        assertEquals(5, gateway.requestCountExcludingStatus)
        assertTrue(requests.last().path.orEmpty().endsWith("/chat/stream"))
    }

    @Test
    fun transcriptDistinguishesEmptyUnsupportedAndFailedResponses() = runBlocking {
        gateway.routes["GET /api/sessions/empty/messages"] = {
            MockResponse().setBody("""{"object":"list","data":[]}""")
        }
        gateway.routes["GET /api/sessions/forbidden/messages"] = {
            MockResponse().setResponseCode(403)
        }
        gateway.routes["GET /api/sessions/malformed/messages"] = {
            MockResponse().setBody("""{"messages":[]}""")
        }
        client.connect(config()).getOrThrow()
        assertEquals(SessionTranscript.Available(emptyList()), client.getTranscript("empty"))
        assertEquals(SessionTranscript.Unavailable, client.getTranscript("missing"))
        val forbidden = runCatching { client.getTranscript("forbidden") }.exceptionOrNull() as GatewayException
        assertEquals(403, forbidden.httpCode)
        assertTrue(runCatching { client.getTranscript("malformed") }.exceptionOrNull() is GatewayException)
    }

    @Test
    fun webSocket404FallsBackToHttpSseAndAssemblesStream() = runBlocking {
        gateway.routes["POST /api/sessions"] = { request -> requests += request; MockResponse().setResponseCode(201).setBody("{}") }
        gateway.routes["POST /api/sessions/watch-id1/chat/stream"] = { request ->
            requests += request
            sse(
                "run.started" to "{}",
                "assistant.commentary" to """{"text":"Looking"}""",
                "tool.started" to """{"tool_name":"terminal","preview":"rm -rf /tmp/x"}""",
                "approval.request" to """{"command":"rm -rf /tmp/x","description":"dangerous"}""",
                "tool.completed" to """{"tool_name":"terminal","preview":"rm -rf /tmp/x"}""",
                "assistant.delta" to """{"delta":"Done "}""",
                "assistant.delta" to """{"delta":"now"}""",
                "assistant.completed" to """{"content":"Done now."}""",
                "done" to "{}",
            )
        }

        val connected = client.connect(config()).getOrThrow()
        assertEquals(TransportMode.HTTP_SSE, connected.mode)
        assertFalse(connected.approvalsSupported)
        assertEquals("1.0.3", connected.runtime.serverVersion)
        assertEquals(listOf("hermes-agent"), connected.runtime.models)
        assertEquals(1, gateway.upgradeRequests.size)

        val approval = async(start = CoroutineStart.UNDISPATCHED) {
            withTimeout(5_000) { client.events.filterIsInstance<TurnEvent.ApprovalRequested>().first() }
        }
        val sessionId = client.createSession("Watch chat")
        assertEquals("watch-id1", sessionId)
        client.submitPrompt(sessionId, "clean tmp")

        val done = client.activeTurn.awaitFirst { it?.phase == TurnPhase.COMPLETED }!!
        assertEquals("Done now.", done.text)
        assertEquals(TurnPhase.COMPLETED, done.phase)
        assertEquals(ToolStatus.State.SUCCEEDED, done.tools.single().state)
        assertNull(done.pendingApproval)

        val request = approval.await().request
        assertFalse(request.actionable)
        assertEquals("rm -rf /tmp/x", request.summary)
        val failure = runCatching { client.respondToApproval(request.requestId, ApprovalDecision.ALLOW_ONCE) }.exceptionOrNull()
        assertTrue(failure is UnsupportedOperationException)

        val create = requests.first { it.path == "/api/sessions" }
        val createBody = Json.parseToJsonElement(create.body.readUtf8()).jsonObject
        assertEquals("watch-id1", createBody["id"]!!.jsonPrimitive.content)
        assertEquals("api_server", createBody["source"]!!.jsonPrimitive.content)
        val stream = requests.first { it.path!!.endsWith("/chat/stream") }
        assertEquals("Bearer secret-token-123", stream.getHeader("Authorization"))
        assertEquals("clean tmp", Json.parseToJsonElement(stream.body.readUtf8()).jsonObject["message"]!!.jsonPrimitive.content)
    }

    @Test
    fun missingSessionApiFallsBackToChatCompletions() = runBlocking {
        gateway.routes["POST /v1/chat/completions"] = { request ->
            requests += request
            MockResponse().setHeader("Content-Type", "text/event-stream").setBody(
                "data: {\"choices\":[{\"delta\":{\"content\":\"Hi\"}}]}\n\n" +
                    "data: {\"choices\":[{\"delta\":{\"content\":\" there\"}}]}\n\n" +
                    "data: [DONE]\n\n",
            )
        }
        client.connect(config()).getOrThrow()

        val sessionId = client.createSession(null)
        client.submitPrompt(sessionId, "hello")

        val done = client.activeTurn.awaitFirst { it?.phase == TurnPhase.COMPLETED }!!
        assertEquals("Hi there", done.text)
        val body = Json.parseToJsonElement(requests.first { it.path == "/v1/chat/completions" }.body.readUtf8()).jsonObject
        assertEquals("true", body["stream"]!!.jsonPrimitive.content)
        assertEquals("hello", body["messages"]!!.jsonArray.last().jsonObject["content"]!!.jsonPrimitive.content)
    }

    @Test
    fun completionsHistoryKeepsOnlyCleanlyFinishedTurns() = runBlocking {
        var call = 0
        gateway.routes["POST /v1/chat/completions"] = { request ->
            requests += request
            call++
            val body = if (call == 1) {
                // Cut off mid-reply: no [DONE] and no finish_reason.
                "data: {\"choices\":[{\"delta\":{\"content\":\"Partial\"}}]}\n\n"
            } else {
                "data: {\"choices\":[{\"delta\":{\"content\":\"Reply $call\"},\"finish_reason\":\"stop\"}]}\n\n"
            }
            MockResponse().setHeader("Content-Type", "text/event-stream").setBody(body)
        }
        client.connect(config()).getOrThrow()
        val sessionId = client.createSession(null)

        client.submitPrompt(sessionId, "first")
        val failed = client.activeTurn.awaitFirst { it?.phase == TurnPhase.FAILED }!!
        assertEquals("Reply stream ended early", failed.error)

        client.submitPrompt(sessionId, "second")
        client.activeTurn.awaitFirst { it?.phase == TurnPhase.COMPLETED && it.text == "Reply 2" }
        client.submitPrompt(sessionId, "third")
        client.activeTurn.awaitFirst { it?.phase == TurnPhase.COMPLETED && it.text == "Reply 3" }

        fun messages(i: Int) = Json.parseToJsonElement(requests.filter { it.path == "/v1/chat/completions" }[i].body.readUtf8())
            .jsonObject["messages"]!!.jsonArray.map {
                it.jsonObject["role"]!!.jsonPrimitive.content + ":" + it.jsonObject["content"]!!.jsonPrimitive.content
            }
        // The failed first turn left nothing behind.
        assertEquals(listOf("user:second"), messages(1))
        assertEquals(listOf("user:second", "assistant:Reply 2", "user:third"), messages(2))
    }

    @Test
    fun streamErrorFailsTurn() = runBlocking {
        gateway.routes["POST /api/sessions"] = { MockResponse().setResponseCode(409).setBody("{}") }
        gateway.routes["POST /api/sessions/s9/chat/stream"] = {
            sse("run.started" to "{}", "error" to """{"message":"model overloaded"}""")
        }
        client.connect(config()).getOrThrow()

        client.submitPrompt("s9", "hi")

        val failed = client.activeTurn.awaitFirst { it?.phase == TurnPhase.FAILED }!!
        assertEquals("model overloaded", failed.error)
    }

    @Test
    fun healthCheckReportsHttpModeWhenWebSocketMissing() = runBlocking {
        val health = client.healthCheck(config())
        assertTrue(health.ok)
        assertEquals(TransportMode.HTTP_SSE, health.mode)
        assertEquals("1.0.3", health.serverVersion)
        assertEquals(0L, health.latencyMs)
        assertEquals(ConnectionState.Disconnected, client.connectionState.value)
    }
}
