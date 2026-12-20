package com.hermes.watch.protocol.contract

import com.hermes.watch.protocol.ApprovalDecision
import com.hermes.watch.protocol.FakeGateway
import com.hermes.watch.protocol.GatewayConfig
import com.hermes.watch.protocol.GatewayException
import com.hermes.watch.protocol.TestClient
import com.hermes.watch.protocol.ToolStatus
import com.hermes.watch.protocol.TurnEvent
import com.hermes.watch.protocol.TurnPhase
import com.hermes.watch.protocol.awaitFirst
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.WebSocket
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import java.util.Collections

/**
 * Plays the recorded Hermes 1.0.3 turns (`contract/v1/rpc/turn-*.jsonl`) from a fake gateway through
 * the real client, and checks the turn events the app receives: a chat turn with tool calls and an
 * approval, a cancelled turn, a failed one, and a long reply with the events the app does not show. The fixtures were written from the 1.0.3 source, not
 * recorded from a live gateway.
 */
class V1TurnFixturesTest {
    private val contract = ContractFixtures("v1")
    private lateinit var gateway: FakeGateway
    private lateinit var test: TestClient
    private val client get() = test.client
    private val events = Collections.synchronizedList(mutableListOf<TurnEvent>())

    @Before
    fun setUp() {
        gateway = FakeGateway()
        gateway.replayEpoch = "epoch-fixture"
        gateway.serveStatus("1.0.3")
        test = TestClient()
    }

    @After
    fun tearDown() {
        runBlocking { client.disconnect() }
        test.scope.cancel()
        gateway.shutdown()
    }

    private fun config() = GatewayConfig(baseUrl = gateway.baseUrl, token = "fixture-key")

    private fun result(file: String) = contract.json(file).jsonObject["result"].toString()

    private fun WebSocket.play(frames: List<JsonObject>) = frames.forEach { send(it.toString()) }

    /** The frames of [file] up to and including the first server request, and the rest. */
    private fun splitAtRequest(file: String): Pair<List<JsonObject>, List<JsonObject>> {
        val frames = contract.frames(file)
        val request = frames.indexOfFirst { "id" in it && "method" in it } + 1
        return frames.take(request) to frames.drop(request)
    }

    private fun startTurn(file: String): List<JsonObject> {
        val (head, tail) = splitAtRequest(file)
        gateway.rpcHandlers["prompt.submit"] = { ws, frame ->
            gateway.reply(ws, frame, result("rpc/prompt.submit.json"))
            ws.play(head)
        }
        return tail
    }

    private suspend fun connectAndCollect() {
        client.connect(config()).getOrThrow()
        test.scope.launch(Dispatchers.Unconfined) { client.events.collect { events += it } }
    }

    private fun describe(e: TurnEvent): String = when (e) {
        is TurnEvent.TurnStarted -> "start"
        is TurnEvent.Progress -> "progress ${e.seq}"
        is TurnEvent.Commentary -> "commentary ${e.text}"
        is TurnEvent.ToolStarted -> "tool ${e.callId} ${e.toolName} ${e.summary}"
        is TurnEvent.ToolFinished -> "tool done ${e.callId} ${e.success} ${e.summary}"
        is TurnEvent.TextDelta -> "delta ${e.text}"
        is TurnEvent.ApprovalRequested -> "approval ${e.request.requestId} ${e.request.summary} actionable=${e.request.actionable}"
        is TurnEvent.ApprovalResolved -> "resolved ${e.requestId} ${e.decision}"
        is TurnEvent.TurnCompleted -> "complete ${e.finalText}"
        is TurnEvent.TurnFailed -> "failed ${e.message} cancelled=${e.cancelled}"
    }

    @Test
    fun cancelledSubmissionStartsNoTurnAndAllowsTheNextPrompt() = runBlocking {
        gateway.serveStatus("1.0.8")
        gateway.rpcHandlers["prompt.submit"] = { ws, frame ->
            gateway.reply(ws, frame, result("compat/prompt.submit-cancelled.json"))
        }
        connectAndCollect()
        val failure = runCatching { client.submitPrompt("sess-fixture-1", "Hello") }.exceptionOrNull()
        assertEquals(GatewayException.PromptCancelled::class.java, failure?.javaClass)
        assertEquals("The gateway cancelled the prompt before starting a turn", failure?.message)

        startTurn("rpc/turn-cancel.jsonl")
        assertEquals("turn-fixture-2", client.submitPrompt("sess-fixture-1", "Try again"))
    }

    @Test
    fun cancelledSubmissionUnderSessionAuthorityAllowsNextPromptWithFreshSubmissionId() = runBlocking {
        gateway.serveStatus("1.0.8")
        gateway.sessionAuthority = true
        var prompts = 0
        val submissionIds = Collections.synchronizedList(mutableListOf<String>())
        gateway.rpcHandlers["prompt.submit"] = { ws, frame ->
            prompts++
            frame["params"]?.jsonObject?.get("submission_id")?.jsonPrimitive?.content?.let { submissionIds += it }
            if (prompts == 1) {
                gateway.reply(ws, frame, result("compat/prompt.submit-cancelled.json"))
            } else {
                gateway.reply(ws, frame, """{"admission_id":"adm-2","status":"accepted","execution_generation":2}""")
                gateway.turnEvent(ws, 1, "message.start", session = "sess-fixture-1", turn = "turn-authority-2")
            }
        }
        connectAndCollect()

        val failure = runCatching { client.submitPrompt("sess-fixture-1", "Hello") }.exceptionOrNull()
        assertEquals(GatewayException.PromptCancelled::class.java, failure?.javaClass)
        assertEquals("The gateway cancelled the prompt before starting a turn", failure?.message)

        assertEquals("turn-authority-2", client.submitPrompt("sess-fixture-1", "Try again"))
        assertEquals(2, submissionIds.size)
        assertEquals(2, submissionIds.toSet().size)
    }

    @Test
    fun cancelledInFlightTurnAllowsNextPromptOn103() = runBlocking {
        val tail = startTurn("rpc/turn-cancel.jsonl")
        val interruptResult = tail.first { "result" in it }
        gateway.rpcHandlers["session.interrupt"] = { ws, frame ->
            gateway.reply(ws, frame, interruptResult["result"].toString())
            ws.play(tail - interruptResult)
        }
        connectAndCollect()

        assertEquals("turn-fixture-2", client.submitPrompt("sess-fixture-1", "Reply to the email"))
        client.activeTurn.awaitFirst { it?.pendingApproval?.requestId == "apr-fixture-2" }
        client.cancelTurn("sess-fixture-1")
        client.activeTurn.awaitFirst { it?.phase == TurnPhase.CANCELLED }

        gateway.rpcHandlers["prompt.submit"] = { ws, frame ->
            gateway.reply(ws, frame, result("rpc/prompt.submit.json"))
            gateway.turnEvent(ws, 25, "message.start", session = "sess-fixture-1", turn = "turn-fixture-next")
            gateway.turnEvent(ws, 26, "message.complete", """{"text":"Next reply","status":"complete"}""", session = "sess-fixture-1", turn = "turn-fixture-next")
        }
        assertEquals("turn-fixture-next", client.submitPrompt("sess-fixture-1", "Follow up"))
        val done = client.activeTurn.awaitFirst { it?.turnId == "turn-fixture-next" && it.phase == TurnPhase.COMPLETED }!!
        assertEquals("Next reply", done.text)
    }

    @Test
    fun chatTurnWithToolsAndAnApprovalDecodesIntoTurnEvents() = runBlocking {
        val tail = startTurn("rpc/turn-chat.jsonl")
        connectAndCollect()
        val socket = gateway.awaitSocket()

        assertEquals("turn-fixture-1", client.submitPrompt("sess-fixture-1", "What is on my calendar today?"))
        val asked = client.activeTurn.awaitFirst { it?.pendingApproval != null }!!
        client.respondToApproval(asked.pendingApproval!!, ApprovalDecision.ALLOW_ONCE)
        val answer = gateway.awaitFrame { it["id"]?.jsonPrimitive?.content == "srq-0a1b2c3d4e5f" }
        assertEquals("once", answer["result"]!!.jsonObject["choice"]!!.jsonPrimitive.content)
        socket.play(tail)

        val done = client.activeTurn.awaitFirst { it?.phase == TurnPhase.COMPLETED }!!
        assertEquals(
            listOf(
                "start",
                "commentary Thinking",
                "commentary Let me check your calendar.",
                "tool call-fixture-1 calendar_list calendar_list today",
                "progress 5",
                "tool done call-fixture-1 true 2 events",
                "approval apr-fixture-1 rm -rf build/ actionable=true",
                "resolved apr-fixture-1 ALLOW_ONCE",
                "tool call-fixture-2 terminal null",
                "tool done call-fixture-2 true exit 0",
                "delta You have two meetings: ",
                "delta standup at 09:30 and a review at 14:00.",
                "complete You have two meetings: standup at 09:30 and a review at 14:00.",
            ),
            events.map(::describe),
        )
        assertEquals(setOf("turn-fixture-1"), events.map { it.turnId }.toSet())
        assertEquals(setOf("sess-fixture-1"), events.map { it.sessionId }.toSet())
        assertEquals("You have two meetings: standup at 09:30 and a review at 14:00.", done.text)
        assertEquals(
            listOf(
                ToolStatus("call-fixture-1", "calendar_list", "2 events", ToolStatus.State.SUCCEEDED),
                ToolStatus("call-fixture-2", "terminal", "exit 0", ToolStatus.State.SUCCEEDED),
            ),
            done.tools,
        )
        assertEquals(11L, done.lastSeq)
    }

    @Test
    fun longTurnKeepsEveryNumberedEventSoTheCursorHasNoGap() = runBlocking {
        gateway.rpcHandlers["prompt.submit"] = { ws, frame ->
            gateway.reply(ws, frame, result("rpc/prompt.submit.json"))
            ws.play(contract.frames("rpc/turn-long.jsonl"))
        }
        connectAndCollect()

        client.submitPrompt("sess-fixture-1", "Write a 600 word story about a lighthouse keeper.")
        val done = client.activeTurn.awaitFirst { it?.phase == TurnPhase.COMPLETED }!!

        // session.info, agent.step, thinking.delta and session.usage arrive as Progress, so every
        // seq from message.start to message.complete reaches the app exactly once, in order.
        val seqs = events.map { it.seq!! }
        assertEquals((2L..58L).toList(), seqs)
        assertEquals("start", describe(events.first()))
        assertEquals(40, events.count { it is TurnEvent.TextDelta })
        assertEquals(13, events.count { it is TurnEvent.Progress })
        assertEquals(setOf("turn-fixture-4"), events.map { it.turnId }.toSet())
        val words = (1..40).joinToString(" ") { "word$it" }
        assertEquals("complete $words", describe(events.last()))
        assertEquals(words, done.text.trim())
        assertEquals(58L, done.lastSeq)
    }

    @Test
    fun cancelledTurnWithdrawsItsApprovalAndEndsCancelled() = runBlocking {
        val tail = startTurn("rpc/turn-cancel.jsonl")
        val interruptResult = tail.first { "result" in it }
        gateway.rpcHandlers["session.interrupt"] = { ws, frame ->
            gateway.reply(ws, frame, interruptResult["result"].toString())
            ws.play(tail - interruptResult)
        }
        connectAndCollect()

        assertEquals("turn-fixture-2", client.submitPrompt("sess-fixture-1", "Reply to the email"))
        client.activeTurn.awaitFirst { it?.pendingApproval?.requestId == "apr-fixture-2" }
        client.cancelTurn("sess-fixture-1")

        val cancelled = client.activeTurn.awaitFirst { it?.phase == TurnPhase.CANCELLED }!!
        assertEquals("sess-fixture-1", gateway.awaitMethod("session.interrupt")["params"]!!.jsonObject["session_id"]!!.jsonPrimitive.content)
        assertEquals(
            listOf(
                "start",
                "delta Drafting the reply",
                "approval apr-fixture-2 send_email actionable=true",
                "resolved apr-fixture-2 null",
                "failed Cancelled cancelled=true",
            ),
            events.map(::describe),
        )
        assertEquals(setOf("turn-fixture-2"), events.map { it.turnId }.toSet())
        assertEquals("Drafting the reply", cancelled.text)
    }

    @Test
    fun failedTurnEndsWithTheProvidersErrorAndTheLaterSessionErrorIsDropped() = runBlocking {
        gateway.rpcHandlers["prompt.submit"] = { ws, frame ->
            gateway.reply(ws, frame, result("rpc/prompt.submit.json"))
            ws.play(contract.frames("rpc/turn-error.jsonl"))
        }
        connectAndCollect()

        assertEquals("turn-fixture-3", client.submitPrompt("sess-fixture-1", "Hello"))
        val failed = client.activeTurn.awaitFirst { it?.phase == TurnPhase.FAILED }!!
        // Frames are handled in order, so this answer comes after the trailing `error` event.
        client.describeRuntime()

        assertEquals("The model provider returned HTTP 529", failed.error)
        assertEquals(listOf("start", "failed The model provider returned HTTP 529 cancelled=false"), events.map(::describe))
    }
}
