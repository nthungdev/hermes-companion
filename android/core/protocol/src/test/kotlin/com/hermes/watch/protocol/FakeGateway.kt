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
 * MockWebServer-backed Hermes gateway for tests. Serves `/api/ws` as a Hermes 1.0.3 `hermes-gateway-v1`
 * WebSocket (handshake answered automatically, notifications in the `event` envelope) and any HTTP
 * route registered in [routes].
 */
class FakeGateway {
    companion object {
        const val STATUS_PATH = "/api/status"

        /** The prompt result 1.0.3 sends: no turn id. */
        const val PROMPT_ACCEPTED = """{"status":"streaming","user_row_id":1,"turn_isolation":true,"admission_id":"adm-1"}"""

        private val TURN_NAMING_EVENTS = setOf("message.start", "message.interim", "message.delta")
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

    /**
     * Acts like a 1.0.3 gateway with a session authority: `gateway.ready` says so, and session verbs
     * get the authority's checks. `prompt.submit` needs a `submission_id` and a session this socket
     * created or resumed, and `session.interrupt` needs `execution_generation`. A failed check is the
     * authority's `4001 invalid_params` (or `permission_denied`), and the handler is not called.
     */
    @Volatile var sessionAuthority = false

    /** The `execution_generation` the authority reports in create, resume and prompt results. */
    @Volatile var executionGeneration = 7

    /** When set, numbered events carry it as `replay_epoch`: an authority's own epoch for the session. */
    @Volatile var streamEpoch: String? = null

    private val subscriptions = java.util.concurrent.ConcurrentHashMap<WebSocket, MutableSet<String>>()

    /** What `runtime.describe` lists. 1.0.3 reports no version over the socket. */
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
            if (sendReady) {
                webSocket.send(
                    """{"jsonrpc":"2.0","method":"event","params":{"type":"gateway.ready","payload":""" +
                        """{"skin":{},"skin_etag":"etag","change_events":true,"heartbeat":true,"replay_epoch":"$replayEpoch"""" +
                        (if (sessionAuthority) ""","session_authority":true,"resumed_handshake":true""" else "") + "}}}",
                )
            }
        }

        override fun onMessage(webSocket: WebSocket, text: String) {
            val frame = json.parseToJsonElement(text).jsonObject
            log += frame
            frames += frame
            val method = (frame["method"] as? JsonPrimitive)?.contentOrNull ?: return
            if (sessionAuthority && authorityRefuses(webSocket, frame, method)) return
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

    /** The authority's own checks. Returns true when it answered with an error. */
    private fun authorityRefuses(ws: WebSocket, frame: JsonObject, method: String): Boolean {
        val params = frame["params"] as? JsonObject ?: JsonObject(emptyMap())
        val session = (params["session_id"] as? JsonPrimitive)?.contentOrNull
        val mine = subscriptions.getOrPut(ws) { java.util.concurrent.ConcurrentHashMap.newKeySet() }
        fun refuse(code: Int, reason: String): Boolean {
            ws.send("""{"jsonrpc":"2.0","id":${frame["id"]},"error":{"code":$code,"message":"$reason","data":{"reason":"$reason"}}}""")
            return true
        }
        return when (method) {
            "prompt.submit" -> when {
                (params["submission_id"] as? JsonPrimitive)?.contentOrNull.isNullOrEmpty() -> refuse(4001, "invalid_params")
                session !in mine -> refuse(4003, "permission_denied")
                else -> false
            }
            "approval.respond" -> if (method in rpcHandlers) false else answerPrompt(ws, frame, ::refuse)
            "session.interrupt" -> if ("execution_generation" !in params) refuse(4001, "invalid_params") else false
            "session.resume" -> {
                session?.let(mine::add)
                if (method !in rpcHandlers) reply(ws, frame, """{"session_id":"$session","execution_generation":$executionGeneration,"prompts":${JsonArray(openPrompts.values.toList())}}""")
                method !in rpcHandlers
            }
            else -> false
        }
    }

    /** Marks [session] as created on every open socket, as `session.create` does on the authority. */
    fun subscribeAll(session: String) {
        openSockets.forEach { subscriptions.getOrPut(it) { java.util.concurrent.ConcurrentHashMap.newKeySet() } += session }
    }

    private fun describeResult(): String {
        val capabilities = JsonArray(describeCapabilities.map(::JsonPrimitive))
        return """{"instance_id":"instance-1","profile_id":"default","authority_epoch":1,"capabilities":$capabilities}"""
    }

    fun reply(ws: WebSocket, request: JsonObject, resultJson: String) {
        ws.send("""{"jsonrpc":"2.0","id":${request["id"]},"result":$resultJson}""")
    }

    /**
     * Sends a 1.0.3 turn event. Like the gateway, only `message.start`, `message.interim` and
     * `message.delta` name their turn: [turn] goes into their payload.
     */
    fun turnEvent(ws: WebSocket, seq: Long, type: String, data: String = "{}", session: String = "s1", turn: String = "t1") {
        val payload = json.parseToJsonElement(data).jsonObject
        val named = if (type in TURN_NAMING_EVENTS) JsonObject(mapOf("turn_id" to JsonPrimitive(turn)) + payload) else payload
        event(ws, type, named.toString(), session, seq)
    }

    /** Sends any `event` notification; [seq] is left out when null, as `gateway.ready` does. */
    fun event(ws: WebSocket, type: String, payload: String, session: String? = "s1", seq: Long? = null) {
        val sessionField = session?.let { ""","session_id":"$it"""" }.orEmpty()
        val seqField = seq?.let { ""","seq":$it""" + streamEpoch?.let { e -> ""","replay_epoch":"$e"""" }.orEmpty() }.orEmpty()
        ws.send("""{"jsonrpc":"2.0","method":"event","params":{"type":"$type"$sessionField$seqField,"payload":$payload}}""")
    }

    /** A 1.0.3 `approval` server request: no turn id, as on the wire. */
    fun approvalRequest(ws: WebSocket, rpcId: String, requestId: String) {
        ws.send(
            """{"jsonrpc":"2.0","id":$rpcId,"method":"approval","params":{"request_id":"$requestId",""" +
                """"session_id":"s1","tool_name":"terminal","command":"rm $requestId","description":"Remove $requestId",""" +
                """"choices":["once","session","always","deny"]}}""",
        )
    }

    /**
     * An authority's `approval.request` event, as recorded from [version]. `approval.respond` then gets the
     * authority's checks: the choice must be offered, and since 1.1.0 an allow of a card with jobs must name them.
     */
    fun approvalPrompt(ws: WebSocket, seq: Long, promptId: String, file: String = "prompt-command", version: String = "1.1.1") {
        event(ws, "approval.request", queuePrompt(promptId, file, version).toString(), seq = seq)
    }

    /** Opens a prompt without telling any socket. */
    fun queuePrompt(promptId: String, file: String = "prompt-command", version: String = "1.1.1"): JsonObject =
        JsonObject(recordedPrompt(file, version) + ("prompt_id" to JsonPrimitive(promptId))).also { openPrompts[promptId] = it }

    fun settlePrompt(ws: WebSocket, seq: Long, promptId: String) {
        openPrompts -= promptId
        event(ws, "approval.settled", """{"prompt_id":"$promptId","execution_generation":1}""", seq = seq)
    }

    /** The prompts still open, which a `session.resume` result lists. */
    val openPrompts = java.util.concurrent.ConcurrentHashMap<String, JsonObject>()

    /** Every accepted `approval.respond`, in order. */
    val answers = CopyOnWriteArrayList<JsonObject>()

    /** Runs after an answer is accepted and before its reply, as when 1.1.1 sends the settle event first. */
    @Volatile var beforeAnswerReply: ((WebSocket, String) -> Unit)? = null

    private fun recordedPrompt(file: String, version: String): JsonObject =
        com.hermes.watch.protocol.contract.ContractFixtures("v1").json("approvals/$version/$file.json")
            .jsonObject["params"]!!.jsonObject["payload"]!!.jsonObject

    private fun answerPrompt(ws: WebSocket, frame: JsonObject, refuse: (Int, String) -> Boolean): Boolean {
        val params = frame["params"]!!.jsonObject
        fun text(key: String) = (params[key] as? JsonPrimitive)?.contentOrNull
        val id = text("prompt_id").orEmpty()
        val prompt = openPrompts[id]
        if (prompt == null) {
            reply(ws, frame, """{"status":"already_resolved","prompt_id":"$id"}""")
            return true
        }
        val jobs = (prompt["jobs"] as? JsonArray)?.map { it.jsonObject["index"]!! }
        val include = params["include"] as? JsonArray
        val known = setOf("session_id", "execution_generation", "prompt_id", "choice", "include")
        val valid = (params.keys - known).isEmpty() && text("execution_generation") == "1" &&
            JsonPrimitive(text("choice")) in prompt["choices"] as JsonArray &&
            if (jobs == null) include == null else text("choice") == "deny" || include != null && jobs.containsAll(include)
        if (!valid) return refuse(4001, "invalid_params")
        openPrompts -= id
        answers += params
        beforeAnswerReply?.invoke(ws, id)
        reply(ws, frame, """{"status":"resolved","prompt_id":"$id"}""")
        return true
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
