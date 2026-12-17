package com.hermes.watch.protocol

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

/**
 * MockWebServer-backed Hermes gateway for tests. Serves `/api/ws` as a `hermes-gateway-v1`
 * WebSocket (handshake answered automatically) and any HTTP route registered in [routes].
 */
class FakeGateway {
    companion object {
        const val STATUS_PATH = "/api/status"
    }

    val server = MockWebServer()
    val json = Json { ignoreUnknownKeys = true }

    /** When set, `/api/ws` answers with this HTTP status instead of upgrading. */
    @Volatile var upgradeStatus: Int? = null
    @Volatile var serverRequests: List<String> = listOf("approval")

    /** Runs on each new socket before `gateway.ready`; with [sendReady] false the handshake never completes. */
    @Volatile var beforeReady: ((WebSocket) -> Unit)? = null
    @Volatile var sendReady = true
    @Volatile var replayEpoch = "ep-1"

    /** What `gateway.ready` and `runtime.describe` report. A null version is left out of both. */
    @Volatile var serverVersion: String? = "1.0.3"
    @Volatile var readyProtocol = "hermes-gateway-v1"
    @Volatile var describeCapabilities: List<String> = emptyList()

    /** When set, the upgrade response carries this `Sec-WebSocket-Protocol`. */
    @Volatile var acceptedSubprotocol: String? = null

    /** Handlers for client requests by method, after the handshake methods. */
    val rpcHandlers = mutableMapOf<String, (WebSocket, JsonObject) -> Unit>()

    /** HTTP routes keyed by "METHOD /path" (query string removed). */
    val routes = mutableMapOf<String, (RecordedRequest) -> MockResponse>()

    val sockets = LinkedBlockingQueue<WebSocket>()
    val upgradeRequests = CopyOnWriteArrayList<RecordedRequest>()

    /** One recorded HTTP exchange, with the body read before any route consumes it. */
    data class HttpCall(val method: String, val path: String, val headers: okhttp3.Headers, val body: String)

    /** Every request the server saw (including upgrades), in arrival order. */
    val httpLog = CopyOnWriteArrayList<HttpCall>()
    /** Every client frame in arrival order. */
    val log = CopyOnWriteArrayList<JsonObject>()
    private val frames = LinkedBlockingQueue<JsonObject>()
    private val seenFrames = CopyOnWriteArrayList<JsonObject>()

    init {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.path.orEmpty().substringBefore('?')
                httpLog += HttpCall(request.method.orEmpty(), request.path.orEmpty(), request.headers, request.body.snapshot().utf8())
                if (path == "/api/ws") {
                    upgradeRequests += request
                    upgradeStatus?.let { return MockResponse().setResponseCode(it) }
                    val upgrade = MockResponse()
                    acceptedSubprotocol?.let { upgrade.setHeader("Sec-WebSocket-Protocol", it) }
                    return upgrade.withWebSocketUpgrade(serverListener)
                }
                val route = routes["${request.method} $path"]
                return route?.invoke(request) ?: MockResponse().setResponseCode(404)
            }
        }
        server.start()
    }

    val baseUrl: String get() = server.url("/").toString()

    /** Requests other than the version gate's public `GET /api/status` probe. */
    val requestCountExcludingStatus: Int get() = httpLog.count { it.path.substringBefore('?') != STATUS_PATH }

    /** The next request that is not the `/api/status` probe. */
    fun takeRequestExcludingStatus(): RecordedRequest {
        while (true) {
            val request = server.takeRequest(5, TimeUnit.SECONDS) ?: error("No request")
            if (request.path.orEmpty().substringBefore('?') != STATUS_PATH) return request
        }
    }

    /** Serves `/api/status` as a 1.0.3 gateway would, with [version] (omitted when null). */
    fun serveStatus(version: String? = "1.0.3", authFlows: List<String> = listOf("cookie", "native_pkce")) {
        val versionField = version?.let { "\"version\":\"$it\"," }.orEmpty()
        val flows = authFlows.joinToString(",") { "\"$it\"" }
        routes["GET $STATUS_PATH"] = {
            MockResponse().setBody("{$versionField\"auth_required\":true,\"auth_flows\":[$flows]}")
        }
    }

    private val openSockets = CopyOnWriteArrayList<WebSocket>()

    /** Close codes the client sent, in order. */
    val closeCodes = LinkedBlockingQueue<Int>()

    private val serverListener = object : WebSocketListener() {
        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
            closeCodes += code
            webSocket.close(1000, null)
        }

        override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
            openSockets -= webSocket
        }

        override fun onOpen(webSocket: WebSocket, response: Response) {
            sockets += webSocket
            openSockets += webSocket
            beforeReady?.invoke(webSocket)
            val version = serverVersion?.let { ""","server_version":"$it"""" }.orEmpty()
            if (sendReady) {
                webSocket.send(
                    """{"jsonrpc":"2.0","method":"gateway.ready","params":{"protocol":"$readyProtocol"$version,"replay_epoch":"$replayEpoch"}}""",
                )
            }
        }

        override fun onMessage(webSocket: WebSocket, text: String) {
            val frame = json.parseToJsonElement(text).jsonObject
            log += frame
            frames += frame
            val method = (frame["method"] as? JsonPrimitive)?.contentOrNull ?: return
            when (method) {
                "client.capabilities" -> reply(
                    webSocket,
                    frame,
                    """{"server_requests":${JsonArray(serverRequests.map(::JsonPrimitive))}}""",
                )
                "runtime.describe" -> reply(
                    webSocket, frame,
                    describeResult(),
                )
                else -> rpcHandlers[method]?.invoke(webSocket, frame)
            }
        }
    }

    private fun describeResult(): String {
        val version = serverVersion?.let { """"version":"$it",""" }.orEmpty()
        val capabilities = JsonArray(describeCapabilities.map(::JsonPrimitive))
        return """{$version"models":["hermes-agent","gpt-x"],"default_model":"hermes-agent","capabilities":$capabilities}"""
    }

    fun reply(ws: WebSocket, request: JsonObject, resultJson: String) {
        ws.send("""{"jsonrpc":"2.0","id":${request["id"]},"result":$resultJson}""")
    }

    fun turnEvent(ws: WebSocket, seq: Long, type: String, data: String = "{}", session: String = "s1", turn: String = "t1") {
        ws.send(
            """{"jsonrpc":"2.0","method":"turn.event","params":{"session_id":"$session","turn_id":"$turn","seq":$seq,"type":"$type","data":$data}}""",
        )
    }

    fun approvalRequest(ws: WebSocket, rpcId: String, requestId: String, turn: String = "t1") {
        ws.send(
            """{"jsonrpc":"2.0","id":$rpcId,"method":"approval","params":{"request_id":"$requestId",""" +
                """"session_id":"s1","turn_id":"$turn","tool_name":"terminal","command":"rm $requestId","description":"Remove $requestId"}}""",
        )
    }

    /** Waits for the next client frame matching [predicate], remembering skipped frames. */
    fun awaitFrame(timeoutMs: Long = 5_000, predicate: (JsonObject) -> Boolean): JsonObject {
        seenFrames.firstOrNull(predicate)?.let { seenFrames.remove(it); return it }
        val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMs)
        while (true) {
            val left = deadline - System.nanoTime()
            check(left > 0) { "Timed out waiting for frame; seen=$seenFrames" }
            val frame = frames.poll(left, TimeUnit.NANOSECONDS) ?: continue
            if (predicate(frame)) return frame
            seenFrames += frame
        }
    }

    fun awaitMethod(method: String): JsonObject = awaitFrame { it["method"]?.jsonPrimitive?.contentOrNull == method }

    fun awaitSocket(): WebSocket = checkNotNull(sockets.poll(5, TimeUnit.SECONDS)) { "No WebSocket opened" }

    fun shutdown() {
        openSockets.forEach { it.close(1001, "server shutdown") }
        server.shutdown()
    }
}
