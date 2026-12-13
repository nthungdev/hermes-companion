package com.hermes.watch.protocol.transport

import com.hermes.watch.protocol.ApprovalDecision
import com.hermes.watch.protocol.ConnectionState
import com.hermes.watch.protocol.GatewayConfig
import com.hermes.watch.protocol.GatewayException
import com.hermes.watch.protocol.GatewayUrls
import com.hermes.watch.protocol.Redaction
import com.hermes.watch.protocol.RuntimeInfo
import com.hermes.watch.protocol.SessionSummary
import com.hermes.watch.protocol.SessionTranscript
import com.hermes.watch.protocol.TranscriptMessage
import com.hermes.watch.protocol.TransportMode
import com.hermes.watch.protocol.TurnEvent
import com.hermes.watch.protocol.dto.ApiErrorEnvelope
import com.hermes.watch.protocol.dto.ChatCompletionChunk
import com.hermes.watch.protocol.dto.ChatCompletionRequest
import com.hermes.watch.protocol.dto.ChatMessage
import com.hermes.watch.protocol.dto.ChatStreamBody
import com.hermes.watch.protocol.dto.CreateSessionBody
import com.hermes.watch.protocol.dto.HealthResponse
import com.hermes.watch.protocol.dto.ModelsResponse
import com.hermes.watch.protocol.dto.SessionMessagesResponse
import com.hermes.watch.protocol.dto.WireSession
import com.hermes.watch.protocol.rpc.JsonRpcCodec
import com.hermes.watch.protocol.sse.HermesEventMapper
import com.hermes.watch.protocol.sse.SseEvent
import com.hermes.watch.protocol.sse.SseParser
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.KSerializer
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import okhttp3.Call
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/**
 * Hermes API server transport (verified against Hermes Agent 0.21.5).
 *
 * - Turns stream from `POST /api/sessions/{id}/chat/stream` as SSE. Sessions are created on demand
 *   with `POST /api/sessions` (201 and 409 both count as ready).
 * - When `POST /api/sessions` returns 404 the server has no session API, so turns go to
 *   `POST /v1/chat/completions` with `stream: true` and the transport keeps the history in memory.
 * - `approval.request` events become non-actionable [com.hermes.watch.protocol.ApprovalRequest]s;
 *   [respondToApproval] throws [UnsupportedOperationException].
 */
class HttpSseTransport(
    private val config: GatewayConfig,
    private val client: OkHttpClient,
    private val scope: CoroutineScope,
    private val listener: TransportListener,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val idGenerator: () -> String = { UUID.randomUUID().toString() },
    private val limits: TransportLimits = TransportLimits(),
) : GatewayTransport {
    override val mode: TransportMode = TransportMode.HTTP_SSE

    private val json = JsonRpcCodec.json
    private val base = GatewayUrls.normalizeBase(config.baseUrl)
    private val streamClient = client.newBuilder().readTimeout(0, TimeUnit.MILLISECONDS).build()

    @Volatile private var runtime = RuntimeInfo()
    @Volatile var completionsMode: Boolean = false
        private set

    private val knownSessions = ConcurrentHashMap.newKeySet<String>()
    private val localSessions = ConcurrentHashMap<String, SessionSummary>()
    private val histories = ConcurrentHashMap<String, MutableList<ChatMessage>>()
    private val active = ConcurrentHashMap<String, ActiveTurn>()

    private class ActiveTurn(val turnId: String, @Volatile var call: Call, @Volatile var job: Job? = null)

    override suspend fun connect(): ConnectionState.Connected {
        val health = get("/health", auth = false).use { response ->
            if (!response.isSuccessful) {
                throw GatewayException("Health check failed with HTTP ${response.code}", httpCode = response.code)
            }
            decodeOrNull(HealthResponse.serializer(), response.body.string()) ?: HealthResponse()
        }
        val models = get("/v1/models", auth = true).use { response ->
            when {
                response.code == 401 || response.code == 403 ->
                    throw GatewayException("Unauthorized (HTTP ${response.code}): check the API key", httpCode = response.code)
                response.isSuccessful ->
                    decodeOrNull(ModelsResponse.serializer(), response.body.string())?.data?.map { it.id }.orEmpty()
                else -> emptyList()
            }
        }
        runtime = RuntimeInfo(
            serverVersion = health.version,
            protocol = health.platform ?: "hermes-api-server",
            models = models,
            defaultModel = models.firstOrNull(),
        )
        return ConnectionState.Connected(TransportMode.HTTP_SSE, runtime, approvalsSupported = false)
    }

    override suspend fun close() {
        active.values.forEach { turn ->
            turn.call.cancel()
            turn.job?.cancel()
        }
        active.clear()
    }

    override suspend fun describeRuntime(): RuntimeInfo = runtime

    override suspend fun listSessions(limit: Int): List<SessionSummary> {
        val remote = redactingIo("List sessions", config.token) {
            get("/api/sessions?limit=$limit", auth = true).use { response ->
                when (response.code) {
                    404, 405, 501 -> null
                    in 200..299 -> parseSessionList(response.body.string())
                    else -> throw GatewayException("Could not list sessions: HTTP ${response.code}", httpCode = response.code)
                }
            }
        }
        return remote ?: localSessions.values
            .sortedByDescending { it.updatedAtEpochMs ?: 0L }
            .take(limit)
    }

    override suspend fun getTranscript(sessionId: String): SessionTranscript = withContext(ioDispatcher) {
        if (completionsMode) return@withContext SessionTranscript.Unavailable
        require(sessionId.isNotBlank() && sessionId != "." && sessionId != "..") { "Invalid session id" }
        val segment = sessionPathSegment(sessionId)
        // The Hermes session API returns its latest page in chronological display order.
        val path = "/api/sessions/$segment/messages?order=latest&limit=500&include_compacted=true&tool_preview_chars=256"
        redactingIo("Read session transcript", config.token) {
            get(path, auth = true).use { response ->
                when (response.code) {
                    404, 405, 501 -> return@use SessionTranscript.Unavailable
                }
                if (!response.isSuccessful) {
                    throw GatewayException("Could not read transcript: HTTP ${response.code}", httpCode = response.code)
                }
                val source = response.body.source()
                if (source.request(MAX_TRANSCRIPT_BYTES + 1)) {
                    throw GatewayException("Session transcript is too large")
                }
                val page = decodeOrNull(SessionMessagesResponse.serializer(), source.readUtf8())
                    ?: throw GatewayException("Invalid session transcript")
                val messages = page.data.mapNotNull { message ->
                    if (message.displayKind == "hidden") return@mapNotNull null
                    val speaker = when (message.role) {
                        "user" -> TranscriptMessage.Speaker.USER
                        "assistant" -> TranscriptMessage.Speaker.HERMES
                        else -> return@mapNotNull null
                    }
                    val content = when (val value = message.content) {
                        is JsonPrimitive -> value.textContent().orEmpty()
                        is JsonArray -> value.mapNotNull textBlock@{ part ->
                            val block = part as? JsonObject ?: return@textBlock null
                            val type = (block["type"] as? JsonPrimitive)?.textContent()
                            if (type == "text") (block["text"] as? JsonPrimitive)?.textContent() else null
                        }.joinToString("\n")
                        else -> ""
                    }
                    content.takeIf { it.isNotBlank() }?.let { TranscriptMessage(speaker, it) }
                }
                knownSessions += sessionId
                SessionTranscript.Available(messages, hasOlderMessages = page.pagination?.hasMore == true)
            }
        }
    }

    override suspend fun createSession(title: String?): String {
        val id = "watch-" + idGenerator()
        ensureSession(id, title)
        localSessions[id] = SessionSummary(id, title, System.currentTimeMillis(), null)
        return id
    }

    /** Creates [sessionId] on the server unless it is already known. Switches to completions mode on 404. */
    private suspend fun ensureSession(sessionId: String, title: String?) {
        if (completionsMode || sessionId in knownSessions) return
        var code = postSession(CreateSessionBody(id = sessionId, title = title))
        if (code.first == 400 && title != null && code.second?.contains("title", ignoreCase = true) == true) {
            code = postSession(CreateSessionBody(id = sessionId))
        }
        when (code.first) {
            200, 201, 409 -> knownSessions += sessionId
            404 -> completionsMode = true
            401, 403 -> throw GatewayException("Unauthorized (HTTP ${code.first})", httpCode = code.first)
            else -> throw GatewayException("Could not create session: HTTP ${code.first}", httpCode = code.first)
        }
    }

    /** Returns the status code and the error code or message, if any. */
    private suspend fun postSession(body: CreateSessionBody): Pair<Int, String?> =
        post("/api/sessions", json.encodeToString(CreateSessionBody.serializer(), body)).use { response ->
            val text = response.body.string()
            val error = decodeOrNull(ApiErrorEnvelope.serializer(), text)?.error
            response.code to (error?.code ?: error?.message)
        }

    override suspend fun submitPrompt(sessionId: String, text: String, model: String?): String {
        ensureSession(sessionId, null)
        val turnId = "turn-" + idGenerator()
        val effectiveModel = model ?: config.model
        val call = if (completionsMode) completionsCall(sessionId, text, effectiveModel) else sessionStreamCall(sessionId, text, effectiveModel)
        active.remove(sessionId)?.let { it.call.cancel(); it.job?.cancel() }
        val turn = ActiveTurn(turnId, call)
        active[sessionId] = turn
        listener.onEvent(TurnEvent.TurnStarted(sessionId, turnId))
        turn.job = scope.launch {
            try {
                runTurn(sessionId, turnId, text, effectiveModel, call)
            } finally {
                active.remove(sessionId, turn)
            }
        }
        return turnId
    }

    private suspend fun runTurn(sessionId: String, turnId: String, text: String, model: String?, firstCall: Call) {
        val emitter = TurnEmitter(sessionId, turnId)
        try {
            var call = firstCall
            var response = call.await()
            if (response.code == 404 && !completionsMode) {
                // The server may have forgotten the session. Re-create it once and retry.
                response.close()
                knownSessions -= sessionId
                ensureSession(sessionId, null)
                call = if (completionsMode) completionsCall(sessionId, text, model) else sessionStreamCall(sessionId, text, model)
                active[sessionId]?.takeIf { it.turnId == turnId }?.call = call
                response = call.await()
            }
            val isCompletions = call.request().url.encodedPath.endsWith("/chat/completions")
            response.use {
                if (!it.isSuccessful) {
                    val body = runCatching { it.body.string() }.getOrDefault("")
                    val message = decodeOrNull(ApiErrorEnvelope.serializer(), body)?.error?.message ?: "HTTP ${it.code}"
                    emitter.emit(TurnEvent.TurnFailed(sessionId, turnId, redact(message)))
                    return
                }
                if (isCompletions) readCompletions(it, emitter, sessionId, text) else readSessionStream(it, emitter)
            }
            if (!emitter.terminated) {
                emitter.emit(TurnEvent.TurnFailed(sessionId, turnId, "Reply stream ended early", replayUnavailable = true))
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (firstCall.isCanceled() || active[sessionId]?.turnId != turnId) return
            emitter.emit(TurnEvent.TurnFailed(
                sessionId, turnId, redact(e.message ?: e.javaClass.simpleName), replayUnavailable = true,
            ))
        }
    }

    private suspend fun readSessionStream(response: Response, emitter: TurnEmitter) {
        readSse(response) { sse ->
            if (sse.event == HermesEventMapper.RUN_STARTED) return@readSse
            val data = parseObject(sse.data)
            HermesEventMapper.map(sse.event, data, emitter.sessionId, emitter.turnId, seq = null, approvalsActionable = false)
                ?.let(emitter::emit)
        }
    }

    /**
     * Streams a `/v1/chat/completions` reply. The user and assistant messages join the local history
     * together, and only when the stream ends cleanly (`[DONE]` or a `finish_reason`), so failed or
     * cut-off turns never leave a dangling user message or a truncated answer behind.
     */
    private suspend fun readCompletions(response: Response, emitter: TurnEmitter, sessionId: String, userText: String) {
        val text = StringBuilder()
        var finished = false
        readSse(response) { sse ->
            if (sse.data.trim() == "[DONE]") {
                finished = true
                return@readSse
            }
            val chunk = decodeOrNull(ChatCompletionChunk.serializer(), sse.data) ?: return@readSse
            val choice = chunk.choices.firstOrNull()
            val delta = choice?.delta?.content
            if (!delta.isNullOrEmpty()) {
                text.append(delta)
                emitter.emit(TurnEvent.TextDelta(emitter.sessionId, emitter.turnId, delta))
            }
            if (choice?.finishReason != null) finished = true
        }
        if (!finished) {
            emitter.emit(TurnEvent.TurnFailed(
                emitter.sessionId, emitter.turnId, "Reply stream ended early", replayUnavailable = true,
            ))
            return
        }
        val history = histories.getOrPut(sessionId) { mutableListOf() }
        synchronized(history) {
            history.add(ChatMessage("user", userText))
            history.add(ChatMessage("assistant", text.toString()))
        }
        emitter.emit(TurnEvent.TurnCompleted(emitter.sessionId, emitter.turnId, text.toString()))
    }

    private suspend fun readSse(response: Response, onEvent: (SseEvent) -> Unit) = withContext(ioDispatcher) {
        SseParser(limits.maxSseLineBytes, limits.maxSseEventBytes, onEvent).readAll(response.body.source())
    }

    private inner class TurnEmitter(val sessionId: String, val turnId: String) {
        var terminated = false

        fun emit(event: TurnEvent) {
            if (terminated) return
            if (event is TurnEvent.TurnCompleted || event is TurnEvent.TurnFailed) terminated = true
            listener.onEvent(event)
        }
    }

    private fun sessionStreamCall(sessionId: String, text: String, model: String?): Call {
        val path = "/api/sessions/${sessionPathSegment(sessionId)}/chat/stream"
        val body = json.encodeToString(ChatStreamBody.serializer(), ChatStreamBody(message = text, model = model))
        return streamClient.newCall(postRequest(path, body, sse = true))
    }

    private fun completionsCall(sessionId: String, text: String, model: String?): Call {
        // History is committed in readCompletions after a clean finish; this request only reads it.
        val history = histories.getOrPut(sessionId) { mutableListOf() }
        val messages = synchronized(history) { history.toList() } + ChatMessage("user", text)
        val request = ChatCompletionRequest(
            model = model ?: runtime.defaultModel ?: "hermes-agent",
            messages = messages,
            stream = true,
        )
        return streamClient.newCall(postRequest("/v1/chat/completions", json.encodeToString(ChatCompletionRequest.serializer(), request), sse = true))
    }

    override suspend fun resumeSession(sessionId: String) {
        // The HTTP API has no event replay. The caller reloads history from the session messages instead.
        ensureSession(sessionId, null)
    }

    override suspend fun respondToApproval(requestId: String, decision: ApprovalDecision) {
        throw UnsupportedOperationException("Approvals are not supported in HTTP/SSE mode. Approve in Hermes WebUI or Discord.")
    }

    override suspend fun cancelTurn(sessionId: String) {
        val turn = active.remove(sessionId) ?: return
        turn.call.cancel()
        turn.job?.cancel()
        listener.onEvent(TurnEvent.TurnFailed(sessionId, turn.turnId, "Cancelled", cancelled = true))
    }

    private fun parseSessionList(body: String): List<SessionSummary>? {
        val root = runCatching { json.parseToJsonElement(body) }.getOrNull() ?: return null
        val array = when (root) {
            is JsonArray -> root
            is JsonObject -> (root["sessions"] ?: root["data"] ?: root["items"]) as? JsonArray
            else -> null
        } ?: return null
        return array.mapNotNull { element ->
            val s = runCatching { json.decodeFromJsonElement(WireSession.serializer(), element) }.getOrNull() ?: return@mapNotNull null
            val id = s.id ?: s.sessionId ?: return@mapNotNull null
            val updated = (s.updatedAt as? JsonPrimitive)?.contentOrNull?.toDoubleOrNull()?.let { if (it < 1e11) (it * 1000).toLong() else it.toLong() }
            SessionSummary(id, s.title, updated, s.preview ?: s.lastMessage)
        }
    }

    private suspend fun get(path: String, auth: Boolean): Response = redactingIo("GET $path", config.token) {
        val builder = Request.Builder().url(GatewayUrls.httpUrl(base, path)).get()
        if (auth) authorize(builder)
        client.newCall(builder.build()).await()
    }

    private suspend fun post(path: String, body: String): Response = redactingIo("POST $path", config.token) {
        client.newCall(postRequest(path, body, sse = false)).await()
    }

    private fun postRequest(path: String, body: String, sse: Boolean): Request {
        val builder = Request.Builder()
            .url(GatewayUrls.httpUrl(base, path))
            .post(body.toRequestBody(JSON_MEDIA))
        if (sse) builder.header("Accept", "text/event-stream")
        authorize(builder)
        return builder.build()
    }

    private fun authorize(builder: Request.Builder) {
        config.token?.takeIf { it.isNotEmpty() }?.let { builder.header("Authorization", "Bearer $it") }
    }

    private fun parseObject(data: String): JsonObject? =
        runCatching { json.parseToJsonElement(data) as? JsonObject }.getOrNull()

    private fun <T> decodeOrNull(serializer: KSerializer<T>, text: String): T? =
        runCatching { json.decodeFromString(serializer, text) }.getOrNull()

    private fun redact(text: String): String = Redaction.redact(text, config.token)

    private companion object {
        const val MAX_TRANSCRIPT_BYTES = 4L * 1024 * 1024

        fun sessionPathSegment(id: String): String = java.net.URLEncoder.encode(id, Charsets.UTF_8).replace("+", "%20")

        fun JsonPrimitive.textContent(): String? = contentOrNull.takeIf { isString }

        val JSON_MEDIA = "application/json".toMediaType()
    }
}
