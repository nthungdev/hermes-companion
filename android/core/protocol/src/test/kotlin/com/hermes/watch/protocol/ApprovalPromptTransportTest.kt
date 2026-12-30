package com.hermes.watch.protocol

import com.hermes.watch.protocol.contract.ContractFixtures
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.WebSocket
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Approvals on a gateway with a session authority, which announces them as `approval.request` events and
 * takes `approval.respond` calls. The owner's gateway works this way on 1.0.3, and so do 1.1.1 and 1.1.2.
 */
class ApprovalPromptTransportTest {
    private lateinit var gateway: FakeGateway
    private lateinit var test: TestClient
    private val client get() = test.client
    private val events = CopyOnWriteArrayList<TurnEvent>()

    @Before
    fun setUp() {
        gateway = FakeGateway()
        gateway.sessionAuthority = true
        gateway.rpcHandlers["prompt.submit"] = { ws, frame ->
            gateway.reply(ws, frame, """{"status":"queued","execution_generation":null}""")
            gateway.turnEvent(ws, 1, "message.start")
            gateway.turnEvent(ws, 2, "tool.start", """{"tool_id":"c1","name":"terminal"}""")
        }
        test = TestClient()
        test.scope.launch(Dispatchers.Unconfined) { client.events.collect { events += it } }
    }

    @After
    fun tearDown() {
        runBlocking { client.disconnect() }
        test.scope.cancel()
        gateway.shutdown()
    }

    private suspend fun startTurn(): WebSocket {
        client.connect(GatewayConfig(baseUrl = gateway.baseUrl, token = "t")).getOrThrow()
        client.submitPrompt("s1", "hi")
        gateway.awaitMethod("session.resume")
        return gateway.awaitSocket()
    }

    private suspend fun awaitApproval(id: String): ApprovalRequest =
        client.activeTurn.awaitFirst { it?.pendingApproval?.requestId == id }!!.pendingApproval!!

    private fun resolved() = events.filterIsInstance<TurnEvent.ApprovalResolved>().map { it.requestId to it.decision }

    private fun answer() = gateway.answers.single().let { a ->
        a["choice"]!!.jsonPrimitive.content to a["include"]?.toString()
    }

    @Test
    fun approveAndDenyReachEveryVersion() = runBlocking {
        val ws = startTurn()
        var seq = 2L
        for (version in listOf("1.0.3", "1.1.1", "1.1.2")) for (decision in ApprovalDecision.entries) {
            val id = "$version-$decision"
            gateway.approvalPrompt(ws, ++seq, id, version = version)
            val request = awaitApproval(id)
            assertTrue(request.actionable)
            assertEquals("terminal", request.toolName)
            assertEquals("rm -rf /tmp/build", request.summary)
            client.respondToApproval(request, decision)
            client.activeTurn.awaitFirst { it?.pendingApproval == null }
        }
        assertEquals(List(3) { listOf("once", "session", "deny") }.flatten(), gateway.answers.map { it["choice"]!!.jsonPrimitive.content })
        assertTrue(gateway.answers.all { it["session_id"]!!.jsonPrimitive.content == "s1" && it["execution_generation"]!!.jsonPrimitive.content == "1" })
    }

    @Test
    fun allowingACardWithJobsNamesThem() = runBlocking {
        val ws = startTurn()
        gateway.approvalPrompt(ws, 3, "p1", "prompt-jobs")
        val request = awaitApproval("p1")
        assertEquals("scheduled job", request.toolName)
        client.respondToApproval(request, ApprovalDecision.ALLOW_ONCE)
        assertEquals("once" to "[1,2]", answer())
    }

    /** 1.1.1 sends the settle event before the reply. That must not read as withdrawn by someone else. */
    @Test
    fun ourOwnSettleEventDoesNotHideTheDecision() = runBlocking {
        val ws = startTurn()
        gateway.beforeAnswerReply = { socket, id -> gateway.settlePrompt(socket, 4, id) }
        gateway.approvalPrompt(ws, 3, "p1")
        client.respondToApproval(awaitApproval("p1"), ApprovalDecision.ALLOW_ONCE)
        gateway.turnEvent(ws, 5, "message.delta", """{"text":"done"}""")
        client.activeTurn.awaitFirst { it?.text == "done" }
        assertEquals(listOf<Pair<String, ApprovalDecision?>>("p1" to ApprovalDecision.ALLOW_ONCE), resolved())
    }

    @Test
    fun anAnswerFromAnotherDeviceWithdrawsTheRequest() = runBlocking {
        val ws = startTurn()
        gateway.approvalPrompt(ws, 3, "p1")
        val request = awaitApproval("p1")
        gateway.settlePrompt(ws, 4, "p1")
        client.activeTurn.awaitFirst { it != null && it.pendingApproval == null }
        val error = runCatching { client.respondToApproval(request, ApprovalDecision.ALLOW_ONCE) }.exceptionOrNull()
        assertTrue("$error", error is GatewayException)
        assertEquals(emptyList<Any>(), gateway.answers)
    }

    @Test
    fun alreadyResolvedIsNotReportedAsApproved() = runBlocking {
        val ws = startTurn()
        gateway.approvalPrompt(ws, 3, "p1")
        val request = awaitApproval("p1")
        gateway.openPrompts.clear()
        val error = runCatching { client.respondToApproval(request, ApprovalDecision.ALLOW_ONCE) }.exceptionOrNull()
        assertTrue("$error", error is GatewayException)
        client.activeTurn.awaitFirst { it?.pendingApproval == null }
        assertEquals(listOf<Pair<String, ApprovalDecision?>>("p1" to null), resolved())
    }

    @Test
    fun aRefusedAnswerKeepsTheRequestOpenForAnotherTry() = runBlocking {
        val ws = startTurn()
        gateway.approvalPrompt(ws, 3, "p1")
        val request = awaitApproval("p1")
        gateway.rpcHandlers["approval.respond"] = { socket, frame ->
            socket.send("""{"jsonrpc":"2.0","id":${frame["id"]},"error":{"code":4003,"message":"permission_denied"}}""")
        }
        assertTrue(runCatching { client.respondToApproval(request, ApprovalDecision.ALLOW_ONCE) }.exceptionOrNull() is GatewayException.Refused)
        assertEquals("p1", client.activeTurn.value?.pendingApproval?.requestId)
        assertEquals(emptyList<Any>(), resolved())
        gateway.rpcHandlers -= "approval.respond"
        client.respondToApproval(request, ApprovalDecision.DECLINE)
        assertEquals("deny" to null, answer())
    }

    @Test
    fun anUnreadableReplyIsNotReportedAsApproved() = runBlocking {
        val ws = startTurn()
        gateway.approvalPrompt(ws, 3, "p1")
        val request = awaitApproval("p1")
        gateway.rpcHandlers["approval.respond"] = { socket, frame -> gateway.reply(socket, frame, """{"status":"accepted"}""") }
        assertTrue(runCatching { client.respondToApproval(request, ApprovalDecision.ALLOW_ONCE) }.exceptionOrNull() is GatewayException.Malformed)
        assertEquals(emptyList<Any>(), resolved())
    }

    @Test
    fun anAnswerTheGatewayDoesNotOfferIsNeverSent() = runBlocking {
        val ws = startTurn()
        gateway.approvalPrompt(ws, 3, "p1", "prompt-connector")
        val request = awaitApproval("p1")
        assertTrue(runCatching { client.respondToApproval(request, ApprovalDecision.ALWAYS_ALLOW_SESSION) }.exceptionOrNull() is GatewayException)
        assertEquals(0, gateway.log.count { it["method"]?.jsonPrimitive?.content == "approval.respond" })
        client.respondToApproval(request, ApprovalDecision.ALLOW_ONCE)
        assertEquals("once" to null, answer())
    }

    /**
     * `session.events.since` as the authority answers it: each session has its own epoch, a request that names
     * another one gets `truncated` and no events, and the answer always names the right one.
     */
    private fun serveReplay(events: String = "[]", latest: Int = 3) {
        gateway.streamEpoch = "session-epoch"
        gateway.rpcHandlers["session.events.since"] = { ws, frame ->
            val known = frame["params"]!!.jsonObject["replay_epoch"]?.jsonPrimitive?.content == "session-epoch"
            gateway.reply(
                ws, frame,
                """{"events":${if (known) events else "[]"},"latest_seq":$latest,"truncated":${!known},""" +
                    """"epoch":"session-epoch","replay_epoch":"session-epoch","open_requests":[]}""",
            )
        }
    }

    /** The event is behind the replay cursor, so only the resume result still lists the open request. */
    @Test
    fun aRequestStillOpenAfterAReconnectCanBeAnswered() = runBlocking {
        serveReplay()
        val ws = startTurn()
        gateway.approvalPrompt(ws, 3, "p1")
        val before = awaitApproval("p1")
        ws.close(1001, "going away")
        client.activeTurn.awaitFirst { it?.pendingApproval == null }

        val again = awaitApproval("p1")
        assertTrue(runCatching { client.respondToApproval(before, ApprovalDecision.ALLOW_ONCE) }.exceptionOrNull() is GatewayException)
        client.respondToApproval(again, ApprovalDecision.ALLOW_ONCE)
        assertEquals("once" to null, answer())
        assertEquals("t1", again.turnId)
        val connected = client.connectionState.awaitFirst { it is ConnectionState.Connected } as ConnectionState.Connected
        assertEquals("the app keeps comparing with the gateway's epoch", "ep-1", connected.replayEpoch)
    }

    @Test
    fun aRequestAnsweredElsewhereWhileOfflineStaysClosed() = runBlocking {
        serveReplay()
        val ws = startTurn()
        gateway.approvalPrompt(ws, 3, "p1")
        val before = awaitApproval("p1")
        gateway.openPrompts.clear()
        ws.close(1001, "going away")
        gateway.awaitSocket()
        gateway.awaitMethod("session.resume")
        client.connectionState.awaitFirst { it is ConnectionState.Connected }
        assertTrue(runCatching { client.respondToApproval(before, ApprovalDecision.ALLOW_ONCE) }.exceptionOrNull() is GatewayException)
        assertNull(client.activeTurn.value?.pendingApproval)
        assertEquals(emptyList<Any>(), gateway.answers)
    }

    /** A request that opened while offline comes with the replayed events and again with the resume result. */
    @Test
    fun aRequestReplayedAndListedAsOpenIsReportedOnce() = runBlocking {
        val prompt = gateway.queuePrompt("p1")
        gateway.openPrompts.clear()
        gateway.streamEpoch = "session-epoch"
        val ws = startTurn()
        gateway.turnEvent(ws, 3, "message.delta", """{"text":"x"}""")
        client.activeTurn.awaitFirst { it?.text == "x" }
        events.clear()
        serveReplay(events = """[{"type":"approval.request","session_id":"s1","seq":4,"payload":$prompt}]""", latest = 4)
        gateway.queuePrompt("p1")
        ws.close(1001, "going away")

        gateway.awaitMethod("session.resume")
        gateway.awaitFrame { it["method"]?.jsonPrimitive?.content == "session.events.since" }
        client.connectionState.awaitFirst { it is ConnectionState.Connected }
        awaitApproval("p1")
        gateway.turnEvent(gateway.awaitSocket(), 5, "message.delta", """{"text":"y"}""")
        client.activeTurn.awaitFirst { it?.text == "xy" }
        assertEquals(1, events.filterIsInstance<TurnEvent.ApprovalRequested>().size)
    }

    /**
     * 1.1.2 joins the text missed while offline into one event with the last number (recorded in
     * `replays/1.1.2`). The event must say which numbers it covers, or the phone takes the jump for a loss.
     */
    @Test
    fun aJoinedReplaySaysWhichNumbersItCovers() = runBlocking {
        val recorded = ContractFixtures("v1").json("replays/1.1.2/joined-text.json")
            .jsonObject["result"]!!.jsonObject["events"]!!.toString()
            .replace("sess-fixture-1", "s1").replace("turn-fixture-1", "t1").replace("epoch-fixture", "session-epoch")
        gateway.streamEpoch = "session-epoch"
        val ws = startTurn()
        gateway.turnEvent(ws, 3, "message.delta", """{"text":"Line 3 of the long reply.\n\n"}""")
        client.activeTurn.awaitFirst { it?.text?.isNotEmpty() == true }
        events.clear()
        serveReplay(events = recorded, latest = 13)
        ws.close(1001, "going away")

        client.activeTurn.awaitFirst { it?.phase == TurnPhase.COMPLETED }
        val joined = events.filterIsInstance<TurnEvent.TextDelta>().single()
        assertEquals((4..8).joinToString("") { "Line $it of the long reply.\n\n" }, joined.text)
        assertEquals(4L to 8L, joined.firstSeq to joined.seq)
        val numbered = events.filter { it.seq != null }
        assertEquals((9L..12L).toList(), numbered.drop(1).map { it.seq }.take(4))
        assertTrue(numbered.drop(1).all { it.firstSeq == it.seq })
    }

    /** Only text and hidden events are joined, so a jump before anything else still reads as a loss. */
    @Test
    fun aJumpBeforeAnotherReplayedEventIsNotCovered() = runBlocking {
        val ws = startTurn()
        gateway.streamEpoch = "session-epoch"
        gateway.turnEvent(ws, 3, "message.delta", """{"text":"x"}""")
        client.activeTurn.awaitFirst { it?.text == "x" }
        events.clear()
        serveReplay(events = """[{"type":"tool.complete","session_id":"s1","seq":6,"payload":{"tool_id":"c1","name":"terminal"}}]""", latest = 6)
        ws.close(1001, "going away")

        val finished = withTimeout(5_000) {
            while (events.none { it is TurnEvent.ToolFinished }) delay(10)
            events.first { it is TurnEvent.ToolFinished }
        }
        assertEquals(6L, finished.firstSeq)
    }

    /** A chat opened from another device, as after "Continue on phone", has no cursor and no epoch yet. */
    @Test
    fun aSessionOpenedFromAnotherDeviceShowsItsOpenRequest() = runBlocking {
        serveReplay(events = """[{"type":"message.start","session_id":"s1","seq":1,"payload":{"turn_id":"t1"}}]""")
        gateway.queuePrompt("p1")
        client.connect(GatewayConfig(baseUrl = gateway.baseUrl, token = "t")).getOrThrow()
        client.resumeSession("s1")
        client.respondToApproval(awaitApproval("p1"), ApprovalDecision.DECLINE)
        assertEquals("deny" to null, answer())
    }

    @Test
    fun aRequestIsReadOnlyWhenApprovalsWereNotNegotiated() = runBlocking {
        gateway.serverRequests = emptyList()
        val ws = startTurn()
        gateway.approvalPrompt(ws, 3, "p1")
        val request = awaitApproval("p1")
        assertEquals(false, request.actionable)
        assertTrue(runCatching { client.respondToApproval(request, ApprovalDecision.ALLOW_ONCE) }.isFailure)
        assertNull(gateway.answers.firstOrNull())
    }
}
