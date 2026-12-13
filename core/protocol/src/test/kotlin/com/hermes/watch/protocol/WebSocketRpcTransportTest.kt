package com.hermes.watch.protocol

import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import okhttp3.mockwebserver.MockResponse
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.Collections

class WebSocketRpcTransportTest {
    private lateinit var gateway: FakeGateway
    private lateinit var test: TestClient
    private val client get() = test.client

    @Before
    fun setUp() {
        gateway = FakeGateway()
        test = TestClient()
    }

    @After
    fun tearDown() {
        runBlocking { client.disconnect() }
        test.scope.cancel()
        gateway.shutdown()
    }

    private fun config(token: String? = "secret-token-123", ticket: String? = null) =
        GatewayConfig(baseUrl = gateway.baseUrl, token = token, ticketEndpoint = ticket)

    @Test
    fun handshakeSendsCapabilitiesThenDescribeAndConnects() = runBlocking {
        val result = client.connect(config())

        val connected = result.getOrThrow()
        assertEquals(TransportMode.WEBSOCKET_RPC, connected.mode)
        assertTrue(connected.approvalsSupported)
        assertEquals("0.21.5", connected.runtime.serverVersion)
        assertEquals("hermes-gateway-v1", connected.runtime.protocol)
        assertEquals(listOf("hermes-agent", "gpt-x"), connected.runtime.models)
        assertEquals(connected, client.connectionState.value)

        val methods = gateway.log.map { it["method"]?.jsonPrimitive?.contentOrNull }
        assertEquals(listOf("client.capabilities", "runtime.describe"), methods.take(2))
        val caps = gateway.log[0]["params"]!!.jsonObject
        assertTrue(caps["server_requests"]!!.jsonPrimitive.boolean)
        assertEquals("hermes-watch", caps["client"]!!.jsonObject["name"]!!.jsonPrimitive.content)
        assertEquals("wear-os", caps["client"]!!.jsonObject["kind"]!!.jsonPrimitive.content)
        assertEquals("0.1.0", caps["client"]!!.jsonObject["version"]!!.jsonPrimitive.content)
    }

    @Test
    fun bearerHeaderIsSentOnUpgradeWhenNoTicketEndpoint() = runBlocking {
        client.connect(config()).getOrThrow()

        val upgrade = gateway.upgradeRequests.single()
        assertEquals("Bearer secret-token-123", upgrade.getHeader("Authorization"))
        assertEquals("hermes-gateway-v1", upgrade.getHeader("Sec-WebSocket-Protocol"))
        assertEquals("/api/ws", upgrade.path)
    }

    @Test
    fun ticketIsExchangedAndPassedAsQueryParameter() = runBlocking {
        var ticketAuth: String? = null
        gateway.routes["POST /api/ws/ticket"] = { request ->
            ticketAuth = request.getHeader("Authorization")
            MockResponse().setBody("""{"ticket":"tk-42"}""")
        }

        client.connect(config(ticket = "/api/ws/ticket")).getOrThrow()

        assertEquals("Bearer secret-token-123", ticketAuth)
        val upgrade = gateway.upgradeRequests.single()
        assertEquals("/api/ws?ticket=tk-42", upgrade.path)
        assertNull(upgrade.getHeader("Authorization"))
    }

    @Test
    fun ticketExchangeRejectsRedirects() = runBlocking {
        gateway.routes["POST /api/ws/ticket"] = {
            MockResponse().setResponseCode(307).setHeader("Location", "/redirected-ticket")
        }
        gateway.routes["POST /redirected-ticket"] = {
            MockResponse().setBody("""{"ticket":"redirected"}""")
        }

        val result = client.connect(config(ticket = "/api/ws/ticket"))

        assertEquals(307, (result.exceptionOrNull() as? GatewayException)?.httpCode)
        assertEquals(1, gateway.server.requestCount)
        assertTrue(gateway.upgradeRequests.isEmpty())
    }

    @Test
    fun serverWithoutServerRequestsDisablesApprovals() = runBlocking {
        gateway.serverRequests = emptyList()
        val connected = client.connect(config()).getOrThrow()
        assertEquals(false, connected.approvalsSupported)
    }

    @Test
    fun serverRequestsWithoutApprovalDisablesApprovals() = runBlocking {
        gateway.serverRequests = listOf("clarify")
        val connected = client.connect(config()).getOrThrow()
        assertEquals(false, connected.approvalsSupported)
    }

    @Test
    fun streamingTurnEventsAssembleIntoSnapshot() = runBlocking {
        gateway.rpcHandlers["prompt.submit"] = { ws, frame ->
            gateway.reply(ws, frame, """{"turn_id":"t1"}""")
            gateway.turnEvent(ws, 1, "run.started")
            gateway.turnEvent(ws, 2, "assistant.commentary", """{"text":"Planning"}""")
            gateway.turnEvent(ws, 3, "tool.started", """{"call_id":"c1","tool_name":"terminal","preview":"ls"}""")
            gateway.turnEvent(ws, 4, "tool.completed", """{"call_id":"c1","tool_name":"terminal","preview":"ls"}""")
            gateway.turnEvent(ws, 5, "assistant.delta", """{"delta":"Hel"}""")
            gateway.turnEvent(ws, 6, "assistant.delta", """{"delta":"lo"}""")
            gateway.turnEvent(ws, 7, "assistant.completed", """{"content":"Hello"}""")
        }
        client.connect(config()).getOrThrow()

        val turnId = client.submitPrompt("s1", "hi")

        assertEquals("t1", turnId)
        val done = client.activeTurn.awaitFirst { it?.phase == TurnPhase.COMPLETED }!!
        assertEquals("Hello", done.text)
        assertEquals("s1", done.sessionId)
        assertEquals(listOf(ToolStatus("c1", "terminal", "ls", ToolStatus.State.SUCCEEDED)), done.tools)
        assertEquals(7L, done.lastSeq)
        val submit = gateway.awaitMethod("prompt.submit")["params"]!!.jsonObject
        assertEquals("hi", submit["text"]!!.jsonPrimitive.content)
    }

    @Test
    fun reconnectMidTurnResumesFromLastSeqWithoutDuplicates() = runBlocking {
        gateway.rpcHandlers["prompt.submit"] = { ws, frame ->
            gateway.reply(ws, frame, """{"turn_id":"t1"}""")
            gateway.turnEvent(ws, 1, "run.started")
            gateway.turnEvent(ws, 2, "assistant.delta", """{"delta":"Hello"}""")
            gateway.turnEvent(ws, 3, "assistant.delta", """{"delta":" "}""")
        }
        var sinceParams: kotlinx.serialization.json.JsonObject? = null
        gateway.rpcHandlers["session.events.since"] = { ws, frame ->
            sinceParams = frame["params"]!!.jsonObject
            // Replays seq 2 and 3 again (using upstream `payload` field), then continues.
            gateway.reply(
                ws, frame,
                """{"events":[
                  {"session_id":"s1","turn_id":"t1","seq":2,"type":"assistant.delta","payload":{"delta":"Hello"}},
                  {"session_id":"s1","turn_id":"t1","seq":3,"type":"assistant.delta","payload":{"delta":" "}},
                  {"session_id":"s1","turn_id":"t1","seq":4,"type":"assistant.delta","payload":{"delta":"world"}}
                ],"latest_seq":9,"truncated":false,"count":3,"epoch":"ep-1","open_requests":[]}""",
            )
            gateway.turnEvent(ws, 3, "assistant.delta", """{"delta":" "}""")
            gateway.turnEvent(ws, 5, "done")
        }
        client.connect(config()).getOrThrow()
        val firstSocket = gateway.awaitSocket()
        val deltas = Collections.synchronizedList(mutableListOf<String>())
        val states = Collections.synchronizedList(mutableListOf<ConnectionState>())
        // Observe callbacks as they arrive so StateFlow cannot conflate the short reconnect state.
        val collector = launch(Dispatchers.Unconfined) {
            client.events.filterIsInstance<TurnEvent.TextDelta>().collect { deltas += it.text }
        }
        val stateWatcher = launch(Dispatchers.Unconfined) {
            client.connectionState.collect { states += it }
        }

        client.submitPrompt("s1", "hi")
        client.activeTurn.awaitFirst { it?.text == "Hello " }
        // Server-initiated close after a few deltas: the client must reconnect and replay via session.events.since.
        firstSocket.close(1001, "going away")

        val done = client.activeTurn.awaitFirst { it?.phase == TurnPhase.COMPLETED }!!
        client.connectionState.awaitFirst { it is ConnectionState.Connected }
        collector.cancel()
        stateWatcher.cancel()

        assertEquals("Hello world", done.text)
        assertEquals(listOf("Hello", " ", "world"), deltas.toList())
        assertEquals("s1", sinceParams!!["session_id"]!!.jsonPrimitive.content)
        assertEquals(3L, sinceParams!!["last_seen"]!!.jsonPrimitive.long)
        assertEquals("ep-1", sinceParams!!["replay_epoch"]!!.jsonPrimitive.content)
        assertTrue(states.any { it is ConnectionState.Reconnecting })
        assertTrue(client.connectionState.value is ConnectionState.Connected)
        assertEquals(2, gateway.upgradeRequests.size)
    }

    @Test
    fun reconnectDropsTheOldCursorWhenGatewayReadyChangesEpoch() = reconnectWithNewEpoch(changedOnReady = true)

    @Test
    fun reconnectAcceptsLowerLiveSequencesWhenReplayResultChangesEpoch() = reconnectWithNewEpoch(changedOnReady = false)

    private fun reconnectWithNewEpoch(changedOnReady: Boolean) = runBlocking {
        gateway.rpcHandlers["prompt.submit"] = { ws, frame ->
            gateway.reply(ws, frame, """{"turn_id":"t1"}""")
            gateway.turnEvent(ws, 97, "assistant.delta", """{"delta":"Hello"}""")
        }
        gateway.rpcHandlers["session.events.since"] = { ws, frame ->
            gateway.reply(ws, frame, """{"events":[],"latest_seq":0,"truncated":false,"epoch":"ep-2"}""")
            gateway.turnEvent(ws, 1, "assistant.delta", """{"delta":" world"}""")
            gateway.turnEvent(ws, 2, "done")
        }
        client.connect(config()).getOrThrow()
        val first = gateway.awaitSocket()
        client.submitPrompt("s1", "hi")
        client.activeTurn.awaitFirst { it?.text == "Hello" }

        if (changedOnReady) gateway.replayEpoch = "ep-2"
        first.close(1001, "going away")

        val params = gateway.awaitMethod("session.events.since")["params"]!!.jsonObject
        assertEquals(if (changedOnReady) "ep-2" else "ep-1", params["replay_epoch"]!!.jsonPrimitive.content)
        assertEquals(if (changedOnReady) null else 97L, params["last_seen"]?.jsonPrimitive?.contentOrNull?.toLong())
        val done = client.activeTurn.awaitFirst { it?.phase == TurnPhase.COMPLETED }!!
        assertEquals("Hello world", done.text)
        assertEquals(2L, done.lastSeq)
    }

    @Test
    fun truncatedReplayFailsThePartialTurnWithoutDroppingLiveEvents() = runBlocking {
        gateway.rpcHandlers["prompt.submit"] = { ws, frame ->
            gateway.reply(ws, frame, """{"turn_id":"t1"}""")
            gateway.turnEvent(ws, 4, "assistant.delta", """{"delta":"partial"}""")
        }
        gateway.rpcHandlers["session.events.since"] = { ws, frame ->
            gateway.reply(
                ws, frame,
                """{"events":[{"session_id":"s1","turn_id":"t1","seq":8,"type":"assistant.delta","payload":{"delta":" tail"}}],
                   "latest_seq":12,"truncated":true,"epoch":"ep-1"}""",
            )
        }
        client.connect(config()).getOrThrow()
        val first = gateway.awaitSocket()
        client.submitPrompt("s1", "hi")
        client.activeTurn.awaitFirst { it?.text == "partial" }
        val failureEvent = async(start = CoroutineStart.UNDISPATCHED) {
            withTimeout(5_000) { client.events.filterIsInstance<TurnEvent.TurnFailed>().first() }
        }

        first.close(1001, "going away")

        val failed = client.activeTurn.awaitFirst { it?.phase == TurnPhase.FAILED }!!
        assertEquals("t1", failureEvent.await().turnId)
        assertTrue(failed.error!!.contains("truncated"))
        assertEquals("partial", failed.text)
        client.connectionState.awaitFirst { it is ConnectionState.Connected }
        val second = gateway.awaitSocket()
        gateway.turnEvent(second, 10, "done", """{"text":"new turn"}""", turn = "t2")
        val done = client.activeTurn.awaitFirst { it?.turnId == "t2" && it.phase == TurnPhase.COMPLETED }!!
        assertEquals(10L, done.lastSeq)
    }

    @Test
    fun reconnectReDeliversApprovalWithTheSameRequestIdOnTheNewSocket() = runBlocking {
        gateway.rpcHandlers["prompt.submit"] = { ws, frame ->
            gateway.reply(ws, frame, """{"turn_id":"t1"}""")
            gateway.turnEvent(ws, 1, "run.started")
            gateway.approvalRequest(ws, "\"srv-old\"", "ap-reopen")
        }
        gateway.rpcHandlers["session.events.since"] = { ws, frame ->
            gateway.reply(
                ws, frame,
                """{"events":[],"latest_seq":1,"truncated":false,"count":0,"epoch":"ep-1","open_requests":[
                  {"id":"srv-99","method":"approval","params":{"request_id":"ap-reopen","session_id":"s1","turn_id":"t1","tool_name":"terminal","command":"ls -la","description":"List files"}}
                ]}""",
            )
        }
        client.connect(config()).getOrThrow()
        val firstSocket = gateway.awaitSocket()
        client.submitPrompt("s1", "hi")
        client.activeTurn.awaitFirst { it?.pendingApproval?.requestId == "ap-reopen" }

        firstSocket.close(1001, "going away")

        val waiting = client.activeTurn.awaitFirst { it?.pendingApproval?.summary == "ls -la" }!!
        assertEquals("ap-reopen", waiting.pendingApproval!!.requestId)
        assertEquals("terminal", waiting.pendingApproval.toolName)
        client.respondToApproval("ap-reopen", ApprovalDecision.ALLOW_ONCE)

        val reply = gateway.awaitFrame { it["id"]?.jsonPrimitive?.contentOrNull == "srv-99" }
        assertEquals("once", reply["result"]!!.jsonObject["choice"]!!.jsonPrimitive.content)
        assertTrue(gateway.log.none { it["id"]?.jsonPrimitive?.contentOrNull == "srv-old" })
    }

    @Test
    fun failedResumeKeepsTheNewSocketAndFailsTheTurn() = runBlocking {
        gateway.rpcHandlers["prompt.submit"] = { ws, frame ->
            gateway.reply(ws, frame, """{"turn_id":"t1"}""")
            gateway.turnEvent(ws, 1, "assistant.delta", """{"delta":"Hi"}""")
        }
        gateway.rpcHandlers["session.events.since"] = { ws, frame ->
            ws.send("""{"jsonrpc":"2.0","id":${frame["id"]},"error":{"code":-32004,"message":"unknown session"}}""")
        }
        client.connect(config()).getOrThrow()
        val firstSocket = gateway.awaitSocket()
        client.submitPrompt("s1", "hi")
        client.activeTurn.awaitFirst { it?.text == "Hi" }

        firstSocket.close(1001, "going away")

        val failed = client.activeTurn.awaitFirst { it?.phase == TurnPhase.FAILED }!!
        assertTrue(failed.error!!.contains("Could not resume"))
        client.connectionState.awaitFirst { it is ConnectionState.Connected }
        // The resumed socket is kept: no third upgrade, and it still answers calls.
        assertEquals(listOf("hermes-agent", "gpt-x"), client.describeRuntime().models)
        assertEquals(2, gateway.upgradeRequests.size)
    }

    @Test
    fun reconnectRejectsApprovalsWhenTheNewSocketDoesNotAdvertiseThem() = runBlocking {
        gateway.rpcHandlers["prompt.submit"] = { ws, frame ->
            gateway.reply(ws, frame, """{"turn_id":"t1"}""")
            gateway.turnEvent(ws, 1, "run.started")
        }
        gateway.rpcHandlers["session.events.since"] = { ws, frame ->
            gateway.reply(
                ws, frame,
                """{"events":[],"open_requests":[
                  {"id":"replayed","method":"approval","params":{"request_id":"ap-replayed","session_id":"s1","turn_id":"t1"}}
                ]}""",
            )
            gateway.approvalRequest(ws, "\"live\"", "ap-live")
        }
        client.connect(config()).getOrThrow()
        val first = gateway.awaitSocket()
        client.submitPrompt("s1", "hi")
        client.activeTurn.awaitFirst { it?.phase == TurnPhase.THINKING }

        gateway.serverRequests = listOf("clarify")
        first.close(1001, "going away")

        for (id in listOf("replayed", "live")) {
            val reply = gateway.awaitFrame { it["id"]?.jsonPrimitive?.contentOrNull == id }
            assertEquals(-32601, reply["error"]!!.jsonObject["code"]!!.jsonPrimitive.int)
        }
        assertNull(client.activeTurn.value!!.pendingApproval)
    }

    @Test
    fun approvalBeforeCapabilityNegotiationIsRejected() = runBlocking {
        gateway.sendReady = false
        gateway.beforeReady = { ws -> gateway.approvalRequest(ws, "\"r1\"", "early") }
        val connected = async(Dispatchers.Default) { client.connect(config()) }

        val reply = gateway.awaitFrame { it["id"]?.jsonPrimitive?.contentOrNull == "r1" }
        assertEquals(-32601, reply["error"]!!.jsonObject["code"]!!.jsonPrimitive.int)
        assertTrue(connected.await().isFailure)
    }

    @Test
    fun approvalAllowOnceRoundTrip() = approvalRoundTrip(ApprovalDecision.ALLOW_ONCE, "once")

    @Test
    fun approvalAlwaysAllowRoundTrip() = approvalRoundTrip(ApprovalDecision.ALWAYS_ALLOW_SESSION, "session")

    @Test
    fun approvalDeclineRoundTrip() = approvalRoundTrip(ApprovalDecision.DECLINE, "deny")

    private fun approvalRoundTrip(decision: ApprovalDecision, expectedChoice: String) = runBlocking {
        gateway.rpcHandlers["prompt.submit"] = { ws, frame ->
            gateway.reply(ws, frame, """{"turn_id":"t1"}""")
            gateway.turnEvent(ws, 1, "run.started")
            ws.send(
                """{"jsonrpc":"2.0","id":"srv-7","method":"approval","params":{"request_id":"ap-1",
                  "session_id":"s1","turn_id":"t1","tool_name":"terminal","command":"rm -rf build",
                  "description":"Clean build directory"}}""",
            )
        }
        client.connect(config()).getOrThrow()
        val requested = async(start = CoroutineStart.UNDISPATCHED) {
            withTimeout(5_000) { client.events.filterIsInstance<TurnEvent.ApprovalRequested>().first() }
        }

        client.submitPrompt("s1", "clean")
        val event = requested.await()
        assertEquals("ap-1", event.request.requestId)
        assertEquals("terminal", event.request.toolName)
        assertEquals("rm -rf build", event.request.summary)
        assertTrue(event.request.actionable)
        assertTrue(event.request.argumentsJson.contains("\"command\""))
        val waiting = client.activeTurn.awaitFirst { it?.pendingApproval != null }!!
        assertEquals(TurnPhase.AWAITING_APPROVAL, waiting.phase)

        client.respondToApproval("ap-1", decision)

        val reply = gateway.awaitFrame { it["id"]?.jsonPrimitive?.contentOrNull == "srv-7" && "result" in it }
        assertEquals(expectedChoice, reply["result"]!!.jsonObject["choice"]!!.jsonPrimitive.content)
        val cleared = client.activeTurn.value!!
        assertNull(cleared.pendingApproval)
        assertEquals(TurnPhase.THINKING, cleared.phase)
    }

    @Test
    fun approvalCancelledNotificationClearsPendingApproval() = runBlocking {
        gateway.rpcHandlers["prompt.submit"] = { ws, frame ->
            gateway.reply(ws, frame, """{"turn_id":"t1"}""")
            gateway.turnEvent(ws, 1, "run.started")
            gateway.approvalRequest(ws, "\"srv-11\"", "ap-cancel")
        }
        client.connect(config()).getOrThrow()
        val socket = gateway.awaitSocket()
        client.submitPrompt("s1", "clean")
        client.activeTurn.awaitFirst { it?.pendingApproval?.requestId == "ap-cancel" }

        socket.send(
            """{"jsonrpc":"2.0","method":"approval.cancelled","params":{"session_id":"s1","stored_session_id":"s1","reason":"interrupt","cancelled_count":1,"request_ids":["ap-cancel"]}}""",
        )

        val cleared = client.activeTurn.awaitFirst { it?.pendingApproval == null && it?.phase == TurnPhase.THINKING }!!
        assertNull(cleared.pendingApproval)
    }

    @Test
    fun requestTimesOutWhenServerNeverAnswers() = runBlocking {
        client.connect(config()).getOrThrow()
        val failure = runCatching { client.createSession("x") }.exceptionOrNull()
        assertTrue(failure is GatewayException)
        assertTrue(failure!!.message!!.contains("timed out"))
    }

    @Test
    fun unauthorizedUpgradeFailsWithoutFallbackAndWithoutLeakingToken() = runBlocking {
        gateway.upgradeStatus = 401
        val result = client.connect(config())

        assertTrue(result.isFailure)
        val state = client.connectionState.value as ConnectionState.Failed
        assertTrue(state.reason.contains("401"))
        assertTrue(!state.reason.contains("secret-token-123"))
        assertEquals(1, gateway.server.requestCount)
    }

    @Test
    fun resumeSessionOnLiveSocketReEmitsTrackedApprovalWithoutError() = runBlocking {
        gateway.rpcHandlers["prompt.submit"] = { ws, frame ->
            gateway.reply(ws, frame, """{"turn_id":"t1"}""")
            gateway.turnEvent(ws, 1, "run.started")
            gateway.approvalRequest(ws, "\"srv-live\"", "ap-live-1")
        }
        gateway.rpcHandlers["session.events.since"] = { ws, frame ->
            gateway.reply(
                ws,
                frame,
                """{"events":[],"latest_seq":1,"truncated":false,"count":0,"epoch":"ep-1","open_requests":[
                  {"id":"srv-live","method":"approval","params":{"request_id":"ap-live-1","session_id":"s1","turn_id":"t1","tool_name":"terminal","command":"ls"}}
                ]}""",
            )
        }
        client.connect(config()).getOrThrow()
        client.submitPrompt("s1", "list")
        client.activeTurn.awaitFirst { it?.pendingApproval?.requestId == "ap-live-1" }

        val replayed = async(start = CoroutineStart.UNDISPATCHED) {
            withTimeout(2_000) {
                client.events
                    .filterIsInstance<TurnEvent.ApprovalRequested>()
                    .first { it.request.requestId == "ap-live-1" }
            }
        }
        client.resumeSession("s1")
        assertEquals("ap-live-1", replayed.await().request.requestId)

        client.respondToApproval("ap-live-1", ApprovalDecision.ALLOW_ONCE)
        val reply = gateway.awaitFrame { it["id"]?.jsonPrimitive?.contentOrNull == "srv-live" }
        assertEquals("once", reply["result"]!!.jsonObject["choice"]!!.jsonPrimitive.content)
    }

    @Test
    fun replayWithNewRpcIdRoutesTheAnswerToTheLatestRpcId() = runBlocking {
        gateway.rpcHandlers["prompt.submit"] = { ws, frame ->
            gateway.reply(ws, frame, """{"turn_id":"t1"}""")
            gateway.turnEvent(ws, 1, "run.started")
            gateway.approvalRequest(ws, "\"srv-old\"", "ap-reissued")
        }
        gateway.rpcHandlers["session.events.since"] = { ws, frame ->
            gateway.reply(
                ws,
                frame,
                """{"events":[],"latest_seq":1,"truncated":false,"count":0,"epoch":"ep-1","open_requests":[
                  {"id":"srv-new","method":"approval","params":{"request_id":"ap-reissued","session_id":"s1","turn_id":"t1","tool_name":"terminal","command":"ls"}}
                ]}""",
            )
        }
        client.connect(config()).getOrThrow()
        client.submitPrompt("s1", "list")
        client.activeTurn.awaitFirst { it?.pendingApproval?.requestId == "ap-reissued" }

        client.resumeSession("s1")
        client.respondToApproval("ap-reissued", ApprovalDecision.ALLOW_ONCE)

        val reply = gateway.awaitFrame { it["id"]?.jsonPrimitive?.contentOrNull == "srv-new" && "result" in it }
        assertEquals("once", reply["result"]!!.jsonObject["choice"]!!.jsonPrimitive.content)
        assertTrue(gateway.log.none { it["id"]?.jsonPrimitive?.contentOrNull == "srv-old" && "result" in it })
    }
}
