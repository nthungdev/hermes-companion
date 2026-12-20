package com.hermes.watch.protocol

import com.hermes.watch.protocol.transport.TransportListener
import com.hermes.watch.protocol.transport.WebSocketRpcTransport
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.mockwebserver.MockResponse
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.Collections
import java.util.concurrent.TimeUnit

/** Regression tests for the protocol security review (stale approvals and unbounded buffers). */
class SecurityHardeningTest {
    private lateinit var gateway: FakeGateway
    private lateinit var test: TestClient
    private val client get() = test.client
    private val events = Collections.synchronizedList(mutableListOf<TurnEvent>())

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

    private fun config() = GatewayConfig(baseUrl = gateway.baseUrl, token = "secret-token-123")

    private fun resultFrames() = gateway.log.filter { "result" in it || "error" in it }

    @Test
    fun approvalFromDroppedSocketIsNotSentOnReconnectedSocketThatReusesRpcId() = runBlocking {
        gateway.rpcHandlers["prompt.submit"] = { ws, frame ->
            gateway.reply(ws, frame, FakeGateway.PROMPT_ACCEPTED)
            gateway.turnEvent(ws, 1, "message.start")
            gateway.approvalRequest(ws, rpcId = "1", requestId = "ap-A")
        }
        gateway.rpcHandlers["session.events.since"] = { ws, frame ->
            gateway.reply(ws, frame, """{"events":[],"latest_seq":0,"truncated":false,"count":0,"epoch":"ep-1","open_requests":[]}""")
        }
        client.connect(config()).getOrThrow()
        val first = gateway.awaitSocket()
        client.submitPrompt("s1", "go")
        client.activeTurn.awaitFirst { it?.pendingApproval?.requestId == "ap-A" }

        first.close(1001, "going away")
        // The stale card is withdrawn when the socket drops.
        client.activeTurn.awaitFirst { it?.pendingApproval == null }
        client.connectionState.awaitFirst { it is ConnectionState.Connected && gateway.sockets.isNotEmpty() }
        val second = gateway.awaitSocket()
        gateway.approvalRequest(second, rpcId = "1", requestId = "ap-B")
        client.activeTurn.awaitFirst { it?.pendingApproval?.requestId == "ap-B" }

        val stale = runCatching { client.respondToApproval("ap-A", ApprovalDecision.ALLOW_ONCE) }.exceptionOrNull()
        assertTrue("expected GatewayException, got $stale", stale is GatewayException)
        assertEquals(WebSocketRpcTransport.APPROVAL_EXPIRED, stale!!.message)

        client.respondToApproval("ap-B", ApprovalDecision.DECLINE)
        val reply = gateway.awaitFrame { it["id"]?.jsonPrimitive?.contentOrNull == "1" && "result" in it }
        assertEquals("deny", reply["result"]!!.jsonObject["choice"]!!.jsonPrimitive.content)
        // Exactly one answer for rpc id 1 was ever sent, and it is the one for ap-B.
        assertEquals(1, resultFrames().count { it["id"]?.jsonPrimitive?.contentOrNull == "1" })
    }

    @Test
    fun duplicateRequestIdGetsErrorAndKeepsOriginalRpcId() = runBlocking {
        gateway.rpcHandlers["prompt.submit"] = { ws, frame ->
            gateway.reply(ws, frame, FakeGateway.PROMPT_ACCEPTED)
            gateway.turnEvent(ws, 1, "message.start")
            gateway.approvalRequest(ws, rpcId = "5", requestId = "ap-1")
            gateway.approvalRequest(ws, rpcId = "6", requestId = "ap-1")
        }
        client.connect(config()).getOrThrow()
        client.submitPrompt("s1", "go")

        val error = gateway.awaitFrame { it["id"]?.jsonPrimitive?.contentOrNull == "6" }
        assertEquals(-32600, error["error"]!!.jsonObject["code"]!!.jsonPrimitive.int)
        client.respondToApproval("ap-1", ApprovalDecision.ALLOW_ONCE)
        val reply = gateway.awaitFrame { it["id"]?.jsonPrimitive?.contentOrNull == "5" }
        assertEquals("once", reply["result"]!!.jsonObject["choice"]!!.jsonPrimitive.content)
    }

    @Test
    fun failedRespondKeepsApprovalPending() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val requested = CompletableDeferred<Unit>()
        val listener = object : TransportListener {
            override fun onEvent(event: TurnEvent) {
                events += event
                if (event is TurnEvent.ApprovalRequested) requested.complete(Unit)
            }

            override fun onStateChanged(state: ConnectionState) = Unit
        }
        gateway.rpcHandlers["prompt.submit"] = { ws, frame ->
            gateway.reply(ws, frame, FakeGateway.PROMPT_ACCEPTED)
            gateway.turnEvent(ws, 1, "message.start")
            gateway.approvalRequest(ws, rpcId = "9", requestId = "ap-9")
        }
        val transport = WebSocketRpcTransport(config(), testHttpClient(), scope, listener, testTimings)
        try {
            transport.connect()
            transport.submitPrompt("s1", "go", null)
            withTimeout(5_000) { requested.await() }
            transport.close()

            val failure = runCatching { transport.respondToApproval("ap-9", ApprovalDecision.ALLOW_ONCE) }.exceptionOrNull()

            assertTrue(failure is GatewayException)
            assertTrue(transport.hasPendingApproval("ap-9"))
            assertFalse(resultFrames().any { it["id"]?.jsonPrimitive?.contentOrNull == "9" })
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun oversizedFrameClosesSocketWith1009() = runBlocking {
        client.connect(config()).getOrThrow()
        val socket = gateway.awaitSocket()

        val big = "x".repeat((1 shl 20) + 1)
        gateway.turnEvent(socket, 1, "message.delta", """{"text":"$big"}""")

        assertEquals(1009, gateway.closeCodes.poll(5, TimeUnit.SECONDS))
        assertNull(client.activeTurn.value)
    }

    @Test
    fun oversizedSseLineFailsTheTurn() = runBlocking {
        gateway.upgradeStatus = 404
        gateway.routes["GET /health"] = { MockResponse().setBody("""{"status":"ok","version":"1.0.3"}""") }
        gateway.routes["GET /v1/models"] = { MockResponse().setBody("""{"data":[]}""") }
        gateway.routes["POST /api/sessions"] = { MockResponse().setResponseCode(201).setBody("{}") }
        gateway.routes["POST /api/sessions/s1/chat/stream"] = {
            MockResponse().setHeader("Content-Type", "text/event-stream")
                .setBody("event: assistant.delta\ndata: {\"delta\":\"" + "y".repeat((1 shl 20) + 10) + "\"}\n\n")
        }
        client.connect(config()).getOrThrow()

        client.submitPrompt("s1", "go")

        val failed = client.activeTurn.awaitFirst { it?.phase == TurnPhase.FAILED }!!
        assertTrue(failed.error!!.contains("SSE line"))
        assertEquals("", failed.text)
    }
}
