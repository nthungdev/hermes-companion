package com.hermes.watch.protocol.transport

import com.hermes.watch.protocol.ApprovalDecision
import com.hermes.watch.protocol.ApprovalPromptEvent
import com.hermes.watch.protocol.ApprovalRequest
import com.hermes.watch.protocol.AttachmentKind
import com.hermes.watch.protocol.AttachmentRules
import com.hermes.watch.protocol.AuthRequiredException
import com.hermes.watch.protocol.ConnectionState
import com.hermes.watch.protocol.GatewayConfig
import com.hermes.watch.protocol.GatewayDialect
import com.hermes.watch.protocol.GatewayDialects
import com.hermes.watch.protocol.GatewayException
import com.hermes.watch.protocol.GatewayFeature
import com.hermes.watch.protocol.GatewayFeatures
import com.hermes.watch.protocol.GatewayMutationResult
import com.hermes.watch.protocol.GatewayOpResult
import com.hermes.watch.protocol.GatewayProject
import com.hermes.watch.protocol.GatewayRoutine
import com.hermes.watch.protocol.GatewaySkill
import com.hermes.watch.protocol.GatewayHello
import com.hermes.watch.protocol.SessionConnectorStatus
import com.hermes.watch.protocol.GatewayNotification
import com.hermes.watch.protocol.GatewayRoutes
import com.hermes.watch.protocol.GatewayUrls
import com.hermes.watch.protocol.ProjectSession
import com.hermes.watch.protocol.PromptRef
import com.hermes.watch.protocol.Redaction
import com.hermes.watch.protocol.ReplayCheckpoint
import com.hermes.watch.protocol.RpcCall
import com.hermes.watch.protocol.RuntimeInfo
import com.hermes.watch.protocol.SessionSummary
import com.hermes.watch.protocol.SessionTranscript
import com.hermes.watch.protocol.StagedDocument
import com.hermes.watch.protocol.StagedImage
import com.hermes.watch.protocol.TransportMode
import com.hermes.watch.protocol.TurnCursor
import com.hermes.watch.protocol.TurnEvent
import com.hermes.watch.protocol.WireApproval
import com.hermes.watch.protocol.WireTurnEvent
import com.hermes.watch.protocol.auth.CredentialSource
import com.hermes.watch.protocol.auth.NativeAuthException
import com.hermes.watch.protocol.dto.TicketResponse
import com.hermes.watch.protocol.rpc.JsonRpcCodec
import com.hermes.watch.protocol.rpc.RpcInbound
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okio.utf8Size
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.longOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

/**
 * `hermes-gateway-v1` JSON-RPC 2.0 over an OkHttp WebSocket. This class owns the socket, the ticket,
 * replay cursors and reconnects. A [GatewayDialect], picked by [GatewayDialects] from the version
 * gate, owns the wire shapes: method names, params, and how results and notifications decode.
 *
 * - Handshake: wait for the dialect's ready notification, send its capability request (approvals
 *   are enabled when the server lists the approval request), then describe the runtime.
 * - Turn events become [TurnEvent]s, de-duplicated per session by `seq`. An event without a turn id
 *   gets the turn its session last named, or else the turn in flight.
 * - When the prompt result has no turn id, [submitPrompt] returns the id from the first turn event.
 * - Approval server requests become [TurnEvent.ApprovalRequested]; [respondToApproval] sends the
 *   dialect's JSON-RPC result. A server cancellation resolves them with no decision.
 * - When the socket drops after a successful handshake, it reconnects with exponential backoff,
 *   re-runs the handshake and replays events since the last `seq` for the in-flight session,
 *   re-delivering any open approval requests.
 */
class WebSocketRpcTransport internal constructor(
    private val config: GatewayConfig,
    private val client: OkHttpClient,
    private val scope: CoroutineScope,
    private val listener: TransportListener,
    private val timings: TransportTimings,
    private val identity: ClientIdentity,
    private val limits: TransportLimits,
    private val dialect: GatewayDialect,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) : GatewayTransport {
    /** Speaks the dialect of every supported gateway, for callers that ran no version gate. */
    constructor(
        config: GatewayConfig,
        client: OkHttpClient,
        scope: CoroutineScope,
        listener: TransportListener,
        timings: TransportTimings = TransportTimings(),
        identity: ClientIdentity = ClientIdentity(),
        limits: TransportLimits = TransportLimits(),
        ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    ) : this(config, client, scope, listener, timings, identity, limits, GatewayDialects.select(null), ioDispatcher)

    override val mode: TransportMode = TransportMode.WEBSOCKET_RPC

    private val json = JsonRpcCodec.json
    private val base = GatewayUrls.normalizeBase(config.baseUrl)
    private val ticketClient = client.newBuilder().followRedirects(false).build()
    private val credentials: CredentialSource = config.credentialSource()

    /** No native grant and no token: a 401 or 403 then means "not signed in", not a wrong setting. */
    private val noCredential = config.credentials == null && config.token.isNullOrEmpty()

    /** The last token handed out by [credentials], kept so error messages can redact it. */
    @Volatile private var lastToken: String? = null
    private val nextId = AtomicLong(1)
    /** Last seen `seq` and optional session epoch, least recently used first. Guarded by [emitLock]. */
    private val replayCursors = BoundedLruMap<String, ReplayCursor>(limits.maxTrackedSessions)
    private var gatewayReplayEpoch: String? = null

    /** Each session's last known `execution_generation`, which a session authority needs to cancel. Guarded by [emitLock]. */
    private val executionGenerations = BoundedLruMap<String, Long>(limits.maxTrackedSessions)

    /** The turn each session is running, from the last event that named one. Guarded by [emitLock]. */
    private val sessionTurns = BoundedLruMap<String, String>(limits.maxTrackedSessions)

    /** The epoch of each session's own event numbering, on a session authority. Guarded by [emitLock]. */
    private val streamEpochs = BoundedLruMap<String, String>(limits.maxTrackedSessions)

    /** The tool each session started last. A live approval does not name its tool. Guarded by [emitLock]. */
    private val sessionTools = BoundedLruMap<String, String>(limits.maxTrackedSessions)
    private var replayGeneration = 0L

    /** Approvals awaiting an answer, each tied to the socket whose rpc id it must be answered on. */
    private val pendingApprovals = ConcurrentHashMap<String, PendingApproval>()

    /** Request ids dropped when their socket closed, so a late answer gets a clear error. Guarded by [emitLock]. */
    private val expiredApprovals = BoundedLruMap<String, Unit>(64)
    private val emitLock = Any()
    private val uploads = Mutex()

    @Volatile private var conn: Connection? = null
    @Volatile private var closedByUser = false
    private var inFlight: InFlightTurn? = null
    @Volatile private var runtime = RuntimeInfo()
    private var reconnectJob: Job? = null

    private class PendingApproval(val conn: Connection, val reply: ApprovalReply, val request: ApprovalRequest) {
        /** The user's answer is on its way as a call, so the gateway's own settle event is ours to report. */
        var answering = false

        /** The gateway settled the prompt while [answering]. */
        var settled = false
    }

    /** Where the answer to an approval goes. */
    private sealed interface ApprovalReply {
        /** The response frame of the server request [rpcId]. */
        data class Response(val rpcId: JsonElement) : ApprovalReply

        /** A call that names a session authority's prompt. */
        data class Prompt(val sessionId: String, val ref: PromptRef) : ApprovalReply
    }

    /** Guarded by [emitLock]. [started] completes with the turn id once it is known. */
    private class InFlightTurn(val sessionId: String, turnId: String? = null) {
        val started = CompletableDeferred<String>()

        var turnId: String? = null
            set(value) {
                field = value
                value?.let(started::complete)
            }

        init {
            this.turnId = turnId
        }
    }

    private data class ReplayCursor(val seq: Long?, val epoch: String?)

    private class Pending(val result: CompletableDeferred<JsonElement?>, val inline: ((JsonElement?) -> Unit)?)

    private inner class Connection {
        lateinit var ws: WebSocket
        /** Bounded frame queue. Closing it (with [closeReason]) ends the processor. */
        val inbound = Channel<String>(limits.inboundQueueCapacity)
        @Volatile var closeReason: String = "closed"
        @Volatile private var inboundEnded = false
        val opened = CompletableDeferred<Unit>()
        /** The `Sec-WebSocket-Protocol` the server accepted, or null when it sent none. */
        @Volatile var acceptedProtocol: String? = null
        val ready = CompletableDeferred<GatewayHello>()
        val pending = ConcurrentHashMap<Long, Pending>()
        @Volatile var handshakeDone = false
        @Volatile var approvalsSupported: Boolean? = null

        /** The gateway put a session authority behind this socket (`gateway.ready`). */
        @Volatile var sessionAuthority = false

        /** Sessions this socket created or resumed: an authority takes prompts only for these. */
        val subscribed: MutableSet<String> = ConcurrentHashMap.newKeySet()

        /** Set under emitLock when the socket's approvals have been expired. */
        @Volatile var lost = false
        var processor: Job? = null

        val socketListener = object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                acceptedProtocol = response.header("Sec-WebSocket-Protocol")?.trim()?.takeIf { it.isNotEmpty() }
                opened.complete(Unit)
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                if (text.length > limits.maxInboundFrameBytes || text.utf8Size() > limits.maxInboundFrameBytes) {
                    webSocket.close(CLOSE_TOO_BIG, "Frame too large")
                    endInbound("Frame larger than ${limits.maxInboundFrameBytes} bytes")
                    return
                }
                if (inbound.trySend(text).isFailure && !inboundEnded) {
                    webSocket.close(CLOSE_POLICY, "Too many queued frames")
                    endInbound("More than ${limits.inboundQueueCapacity} queued frames")
                }
            }

            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                webSocket.close(1000, null)
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                endInbound("Closed by server ($code)")
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                val code = response?.code
                response?.close()
                if (!opened.isCompleted) {
                    val message = when {
                        code != null && code in AUTH_CODES -> upgradeAuthMessage(code)
                        code != null -> "WebSocket upgrade failed with HTTP $code"
                        else -> "WebSocket connection failed: " + redact(t.message ?: t.javaClass.simpleName)
                    }
                    opened.completeExceptionally(
                        GatewayException(
                            message,
                            httpCode = code,
                            fallbackEligible = code != null && code in FALLBACK_CODES,
                            authFailed = code != null && code in AUTH_CODES,
                        ),
                    )
                }
                endInbound(redact(t.message ?: t.javaClass.simpleName))
            }
        }

        /** Stops accepting frames. The first reason wins; queued frames are still processed. */
        fun endInbound(reason: String) {
            synchronized(this) {
                if (inboundEnded) return
                inboundEnded = true
                closeReason = reason
                inbound.close()
            }
        }
    }

    override suspend fun connect(): ConnectionState.Connected {
        closedByUser = false
        return establish()
    }

    /** Opens a socket, runs the handshake and installs it as the current connection. */
    private suspend fun establish(): ConnectionState.Connected {
        val c = Connection()
        val request = buildUpgradeRequest()
        c.ws = client.newWebSocket(request, c.socketListener)
        try {
            withTimeoutOrNull(timings.handshakeTimeoutMs) { c.opened.await() }
                ?: throw GatewayException("WebSocket upgrade timed out")
            conn = c
            c.processor = scope.launch { process(c) }
            val ready = withTimeoutOrNull(timings.handshakeTimeoutMs) { c.ready.await() }
                ?: throw GatewayException("No ${dialect.readyNotification} from server", fallbackEligible = true)
            c.sessionAuthority = ready.sessionAuthority
            val handshake = dialect.handshake(identity)
            rawCall(c, handshake.capabilities) { result ->
                c.approvalsSupported = handshake.approvalsNegotiated(result)
            }
            val approvalsSupported = c.approvalsSupported
                ?: throw GatewayException("Malformed ${handshake.capabilities.method} result")
            val describe = call(c, dialect.describe(), dialect::decodeRuntime)
            runtime = RuntimeInfo(
                serverVersion = describe.version ?: ready.serverVersion,
                // A protocol other than the dialect's wins, so the version gate sees the mismatch.
                protocol = listOfNotNull(c.acceptedProtocol, ready.protocol).firstOrNull { it != dialect.subprotocol }
                    ?: dialect.subprotocol,
                models = describe.models,
                defaultModel = describe.defaultModel,
                capabilities = describe.capabilities,
            )
            c.handshakeDone = true
            val (epoch, gen) = synchronized(emitLock) { gatewayReplayEpoch to replayGeneration }
            return ConnectionState.Connected(
                TransportMode.WEBSOCKET_RPC,
                runtime,
                approvalsSupported,
                replayEpoch = epoch,
                replayGeneration = gen,
                features = GatewayFeatures(sessionAuthority = c.sessionAuthority),
            )
        } catch (e: Throwable) {
            discard(c, e.message ?: "Handshake failed")
            throw e
        }
    }

    /**
     * Tears down a connection that never finished its handshake. Its processor is cancelled, so
     * [onConnectionLost] will not run: fail its pending calls and expire any approval it delivered
     * during the handshake window here instead.
     */
    private fun discard(c: Connection, reason: String) {
        if (conn === c) conn = null
        c.processor?.cancel()
        c.ws.cancel()
        val error = GatewayException("Connection discarded: ${redact(reason)}")
        c.pending.values.forEach { it.result.completeExceptionally(error) }
        c.pending.clear()
        expireApprovals(c)
    }

    /**
     * A gated Hermes gateway reads only `?ticket=`, `?token=`, a ticket subprotocol or native grant
     * headers on `/api/ws`. It ignores `Authorization`, so a 401 or 403 is a credential problem, never
     * a reason to fall back to HTTP/SSE.
     */
    private fun upgradeAuthMessage(code: Int): String =
        if (noCredential) {
            noSignInMessage(code)
        } else if (ticketEndpoint() == null) {
            "Gateway refused the WebSocket sign-in (HTTP $code). /api/ws needs a ticket: " +
                "set the ticket endpoint to ${GatewayRoutes.WS_TICKET.path}"
        } else {
            "Gateway refused the WebSocket ticket (HTTP $code)"
        }

    /**
     * With a ticket endpoint, the token goes only to that endpoint and the upgrade carries the
     * ticket. Without one, the bearer header is still sent on the upgrade for gateways or proxies that
     * read it, but a gated Hermes gateway does not.
     */
    private suspend fun buildUpgradeRequest(): Request {
        val builder = Request.Builder().header("Sec-WebSocket-Protocol", dialect.subprotocol)
        var url = GatewayUrls.toWebSocketUrl(base, GatewayRoutes.WEBSOCKET.path)
        val ticket = acquireTicket(credentials)
        if (ticket != null) {
            url += "?ticket=" + java.net.URLEncoder.encode(ticket, Charsets.UTF_8)
        } else {
            currentToken(credentials)?.let { builder.header("Authorization", "Bearer $it") }
        }
        return builder.url(url).build()
    }

    /** The configured ticket endpoint. A refreshable grant only works with a ticket, so it gets the default. */
    private fun ticketEndpoint(): String? =
        config.ticketEndpoint?.takeIf { it.isNotBlank() }
            ?: GatewayRoutes.WS_TICKET.path.takeIf { credentials.refreshable }

    /**
     * Asks [credentials] for a token (a native grant refreshes here when it is about to expire). Maps
     * an expired session to [AuthRequiredException] and an unreachable refresh to a retryable error.
     */
    private suspend fun currentToken(credentials: CredentialSource): String? {
        if (!credentials.isFor(base)) {
            throw GatewayException("This sign-in belongs to another gateway host; the token was not sent")
        }
        val token = try {
            credentials.accessToken()
        } catch (e: NativeAuthException.SessionExpired) {
            throw AuthRequiredException("Signed out: the gateway session expired. Sign in again")
        } catch (e: NativeAuthException) {
            // No httpCode: a refresh failure must not read as the gateway refusing the ticket.
            throw GatewayException("Could not refresh the sign-in: " + redact(e.message ?: "error"))
        }
        lastToken = token
        return token
    }

    /**
     * The credential step of a connect, kept apart from the RPC handshake. Returns null when no
     * ticket endpoint applies. Otherwise it gets a token from [credentials] and exchanges it for a
     * ticket. When the gateway refuses a refreshable token, the grant is invalidated, refreshed once
     * and the ticket call retried once. A second refusal is [AuthRequiredException].
     */
    private suspend fun acquireTicket(credentials: CredentialSource): String? {
        val endpoint = ticketEndpoint()?.let(GatewayUrls::ticketPath) ?: return null
        val token = currentToken(credentials)
        try {
            return fetchTicket(endpoint, token)
        } catch (e: GatewayException) {
            if (!e.authFailed || !credentials.refreshable) throw e
        }
        credentials.invalidate(token)
        val fresh = currentToken(credentials)
        try {
            return fetchTicket(endpoint, fresh)
        } catch (e: GatewayException) {
            if (e.authFailed) {
                throw AuthRequiredException("Ticket exchange refused the refreshed sign-in (HTTP ${e.httpCode}). Sign in again")
            }
            throw e
        }
    }

    private suspend fun fetchTicket(endpoint: String, token: String?): String = redactingIo("Ticket exchange", token, config.token) {
        // Defense in depth: the bearer token goes only to the gateway's own scheme, host and port.
        val ticketUrl = GatewayUrls.sameOriginUrl(base, endpoint)
            ?: throw GatewayException("Ticket endpoint is not on the gateway origin; the token was not sent")
        val request = Request.Builder()
            .url(ticketUrl)
            .apply { token?.takeIf { it.isNotEmpty() }?.let { header("Authorization", "Bearer $it") } }
            .post("{}".toRequestBody(JSON_MEDIA))
            .build()
        withContext(ioDispatcher) {
            ticketClient.newCall(request).await().use { response ->
                if (!response.isSuccessful) {
                    val auth = response.code in AUTH_CODES
                    throw GatewayException(
                        if (auth && token.isNullOrEmpty()) {
                            noSignInMessage(response.code)
                        } else if (auth) {
                            "Ticket exchange refused the token (HTTP ${response.code})"
                        } else {
                            "Ticket exchange failed with HTTP ${response.code}"
                        },
                        httpCode = response.code,
                        fallbackEligible = response.code in FALLBACK_CODES,
                        authFailed = auth,
                    )
                }
                val body = response.body.string()
                val ticket = runCatching { json.decodeFromString(TicketResponse.serializer(), body).ticket }.getOrNull()
                if (ticket.isNullOrEmpty()) throw GatewayException("Ticket exchange returned no ticket")
                ticket
            }
        }
    }

    /** Single consumer for one connection's frames, so events keep their order. */
    private suspend fun process(c: Connection) {
        for (text in c.inbound) handleFrame(c, text)
        onConnectionLost(c, c.closeReason)
    }

    private fun handleFrame(c: Connection, text: String) {
        when (val frame = JsonRpcCodec.decode(text)) {
            is RpcInbound.Response -> {
                val id = (frame.id as? JsonPrimitive)?.contentOrNull?.toLongOrNull() ?: return
                val pending = c.pending.remove(id) ?: return
                if (frame.error != null) {
                    val data = frame.error.data as? JsonObject
                    val reason = (data?.get("reason") as? JsonPrimitive)?.contentOrNull
                    val currentRevision = (data?.get("current_revision") as? JsonPrimitive)?.longOrNull
                        ?: (data?.get("revision") as? JsonPrimitive)?.longOrNull
                    pending.result.completeExceptionally(
                        GatewayException.Refused(
                            frame.error.code,
                            "RPC error ${frame.error.code}: ${redact(frame.error.message)}" + refusedFields(frame.error.data),
                            reason = reason?.let { redact(it) },
                            currentRevision = currentRevision,
                        ),
                    )
                } else {
                    try {
                        pending.inline?.invoke(frame.result)
                    } catch (_: Exception) {
                        // A malformed replay must not break the frame loop.
                    }
                    pending.result.complete(frame.result)
                }
            }
            is RpcInbound.Notification -> when (val notification = dialect.decodeNotification(frame.method, frame.params)) {
                is GatewayNotification.Ready -> if (!c.ready.isCompleted) {
                    val ready = notification.hello
                    synchronized(emitLock) { ready.replayEpoch?.let(::adoptGatewayReplayEpoch) }
                    c.ready.complete(ready)
                } else Unit
                is GatewayNotification.Turn -> handleTurnEvent(c, notification.event)
                is GatewayNotification.ApprovalCancelled -> handleApprovalCancelled(c, notification)
                is GatewayNotification.RequestCancelled -> handleRequestCancelled(c, notification)
                null -> Unit
            }
            is RpcInbound.Request -> if (dialect.isApprovalRequest(frame.method)) {
                handleApprovalRequest(c, frame.id, frame.params)
            } else {
                c.ws.send(JsonRpcCodec.encodeError(frame.id, -32601, "Method not found"))
            }
            is RpcInbound.Malformed -> Unit
        }
    }

    /** [firstSeq] is set for a replayed event that stands for several numbers, up to its own. */
    private fun handleTurnEvent(c: Connection, p: WireTurnEvent, firstSeq: Long? = null) {
        synchronized(emitLock) {
            val seq = p.seq
            val session = p.sessionId
            if (seq != null && session != null) {
                p.replayEpoch?.let { adoptSessionReplayEpoch(session, it) }
                p.streamEpoch?.let { adoptStreamEpoch(session, it) }
                val cursor = replayCursors.get(session)
                val last = cursor?.seq
                if (last != null && seq <= last) return
                replayCursors.put(session, ReplayCursor(seq, cursor?.epoch))
            }
            val epoch = session?.let { replayCursors.get(it)?.epoch } ?: gatewayReplayEpoch
            val turn = inFlight?.takeIf { it.sessionId == session }
            // Only some events name their turn. The others belong to the turn the session last
            // named, which a gateway runs one at a time per session, or else to the turn in flight.
            if (session != null && p.turnId != null) sessionTurns.put(session, p.turnId)
            val turnId = p.turnId ?: session?.let { sessionTurns.get(it) } ?: turn?.turnId
            val wire = if (turnId != p.turnId) p.copy(turnId = turnId) else p
            // The gateway numbers every event of a session, shown or not. A numbered event the app does
            // not show still moves the turn's cursor, so the next shown event is not mistaken for a gap.
            val prompt = session?.let { dialect.approvalPrompt(wire) }
            if (prompt != null && handleApprovalPrompt(c, prompt, session, turnId, seq, epoch)) return
            val event = dialect.toTurnEvent(wire, c.approvalsSupported == true, epoch)
                ?: if (seq != null && session != null && turnId != null) {
                    TurnEvent.Progress(session, turnId, seq, epoch)
                } else {
                    return
                }
            if (session != null && (event is TurnEvent.TurnCompleted || event is TurnEvent.TurnFailed)) {
                sessionTurns.remove(session)
            }
            if (session != null && event is TurnEvent.ToolStarted) sessionTools.put(session, event.toolName)
            // A failure outside any turn (a failed model switch) must not end a later turn.
            if (event is TurnEvent.TurnFailed && event.turnId == null && turn == null) return
            if (event is TurnEvent.ApprovalRequested) {
                // Approvals the server announces as events (not as requests) cannot be answered here.
                if (!pendingApprovals.containsKey(event.request.requestId)) {
                    listener.onEvent(event.copy(request = event.request.copy(actionable = false)))
                }
                return
            }
            if (turn != null && (turn.turnId == null || event.turnId == null || turn.turnId == event.turnId)) {
                turn.turnId = turn.turnId ?: event.turnId
                if (event is TurnEvent.TurnCompleted || event is TurnEvent.TurnFailed) inFlight = null
            }
            listener.onEvent(if (firstSeq != null) event.startingAt(firstSeq) else event)
        }
    }

    /** Only text and events the app does not show are ever joined. A jump before any other event is a loss. */
    private fun TurnEvent.startingAt(firstSeq: Long): TurnEvent = when (this) {
        is TurnEvent.TextDelta -> copy(firstSeq = firstSeq)
        is TurnEvent.Progress -> copy(firstSeq = firstSeq)
        else -> this
    }

    private fun handleApprovalRequest(
        c: Connection,
        rpcId: JsonElement,
        params: JsonElement?,
        fallbackSessionId: String? = null,
        fromReplay: Boolean = false,
    ) {
        if (c.approvalsSupported != true) {
            c.ws.send(JsonRpcCodec.encodeError(rpcId, -32601, "Approval requests were not negotiated"))
            return
        }
        val p = dialect.decodeApprovalRequest(rpcId, params)
        val effectiveSessionId = p.sessionId ?: fallbackSessionId ?: synchronized(emitLock) { inFlight?.sessionId }
        val turnId = p.turnId ?: synchronized(emitLock) {
            effectiveSessionId?.let { sessionTurns.get(it) } ?: inFlight?.takeIf { it.sessionId == effectiveSessionId }?.turnId
        }
        val requestId = p.requestId
        val runningTool = effectiveSessionId?.let { synchronized(emitLock) { sessionTools.get(it) } }
        val request = p.toRequest(effectiveSessionId, turnId, actionable = true, runningTool = runningTool)
        val reply = ApprovalReply.Response(rpcId)
        synchronized(emitLock) {
            val existing = pendingApprovals.putIfAbsent(requestId, PendingApproval(c, reply, request))
            if (existing != null) {
                if (fromReplay && existing.conn === c) {
                    if (existing.request.sessionId == null || existing.request.sessionId == effectiveSessionId) {
                        // request_id is the durable identity; the answer must go to the latest rpc id.
                        if (existing.reply != reply) {
                            pendingApprovals.replace(requestId, existing, PendingApproval(c, reply, existing.request))
                        }
                        listener.onEvent(
                            TurnEvent.ApprovalRequested(
                                effectiveSessionId,
                                existing.request.turnId ?: turnId,
                                existing.request,
                            ),
                        )
                    }
                    return
                }
                // Never let a second request overwrite the rpc id the user's answer goes to.
                c.ws.send(JsonRpcCodec.encodeError(rpcId, -32600, "Duplicate approval request_id"))
                return
            }
            listener.onEvent(TurnEvent.ApprovalRequested(effectiveSessionId, turnId, request))
        }
    }

    private fun WireApproval.toRequest(session: String?, turn: String?, actionable: Boolean, runningTool: String?) =
        ApprovalRequest(
            requestId = requestId,
            sessionId = session,
            turnId = turn,
            toolName = toolName ?: runningTool ?: "command",
            summary = summary,
            argumentsJson = argumentsJson,
            actionable = actionable,
            decisions = decisions,
            jobs = jobs,
        )

    /**
     * An approval prompt a session authority opened or settled. Called under [emitLock]. Returns false when
     * there is nothing to report, so the event only moves the turn's cursor.
     */
    private fun handleApprovalPrompt(
        c: Connection,
        event: ApprovalPromptEvent,
        session: String,
        turnId: String?,
        seq: Long?,
        epoch: String?,
    ): Boolean {
        when (event) {
            is ApprovalPromptEvent.Opened -> {
                val id = event.prompt.promptId
                val supported = c.approvalsSupported == true
                val existing = pendingApprovals[id]?.takeIf { it.conn === c }
                if (existing?.answering == true) return false
                val request = existing?.request
                    ?: event.approval.toRequest(session, turnId, actionable = supported, runningTool = sessionTools.get(session))
                if (existing == null && supported) {
                    pendingApprovals[id] = PendingApproval(c, ApprovalReply.Prompt(session, event.prompt), request)
                }
                listener.onEvent(TurnEvent.ApprovalRequested(session, request.turnId ?: turnId, request, seq, epoch))
            }
            is ApprovalPromptEvent.Settled -> {
                val entry = pendingApprovals[event.promptId]?.takeIf { it.conn === c } ?: return false
                if (entry.answering) {
                    entry.settled = true
                    return false
                }
                if (!pendingApprovals.remove(event.promptId, entry)) return false
                expiredApprovals.put(event.promptId, Unit)
                listener.onEvent(
                    TurnEvent.ApprovalResolved(session, entry.request.turnId ?: turnId, event.promptId, null, seq, epoch),
                )
            }
        }
        return true
    }

    private fun handleApprovalCancelled(c: Connection, p: GatewayNotification.ApprovalCancelled) {
        synchronized(emitLock) {
            for (requestId in p.requestIds) {
                val entry = pendingApprovals[requestId] ?: continue
                if (entry.conn !== c) continue
                if (!pendingApprovals.remove(requestId, entry)) continue
                expiredApprovals.put(requestId, Unit)
                listener.onEvent(
                    TurnEvent.ApprovalResolved(
                        entry.request.sessionId ?: p.sessionId,
                        entry.request.turnId,
                        requestId,
                        null,
                    ),
                )
            }
        }
    }

    /** The server withdrew a request it sent on [c]: an approval asked with that rpc id resolves with no decision. */
    private fun handleRequestCancelled(c: Connection, p: GatewayNotification.RequestCancelled) {
        synchronized(emitLock) {
            val (requestId, entry) = pendingApprovals.entries
                .firstOrNull { (_, e) ->
                    e.conn === c && ((e.reply as? ApprovalReply.Response)?.rpcId as? JsonPrimitive)?.contentOrNull == p.rpcId
                }
                ?.toPair() ?: return
            if (!pendingApprovals.remove(requestId, entry)) return
            expiredApprovals.put(requestId, Unit)
            listener.onEvent(
                TurnEvent.ApprovalResolved(entry.request.sessionId ?: p.sessionId, entry.request.turnId, requestId, null),
            )
        }
    }

    private fun onConnectionLost(c: Connection, reason: String) {
        // Mark first, so a call failing below already sees the connection as lost.
        c.lost = true
        val error = GatewayException("Connection lost: $reason")
        c.pending.values.forEach { it.result.completeExceptionally(error) }
        c.pending.clear()
        expireApprovals(c)
        if (conn !== c) return
        conn = null
        if (closedByUser || !c.handshakeDone) return
        reconnectJob = scope.launch { reconnectLoop(reason) }
    }

    /**
     * Drops approvals that belong to [c]. Their rpc ids mean nothing on a new socket (the server may
     * reuse them), so the UI gets [TurnEvent.ApprovalResolved] with a null decision and disables the card.
     */
    private fun expireApprovals(c: Connection) {
        synchronized(emitLock) {
            c.lost = true
            val stale = pendingApprovals.entries.filter { it.value.conn === c }
            for ((requestId, entry) in stale) {
                if (!pendingApprovals.remove(requestId, entry)) continue
                expiredApprovals.put(requestId, Unit)
                listener.onEvent(TurnEvent.ApprovalResolved(entry.request.sessionId, entry.request.turnId, requestId, null))
            }
        }
    }

    @Volatile private var reconnectWake: CompletableDeferred<Unit>? = null

    override fun wakeReconnect() {
        reconnectWake?.complete(Unit)
    }

    private suspend fun reconnectLoop(initialError: String) {
        var lastError: String? = initialError
        var attempt = 0
        while (scope.isActive && !closedByUser && attempt < timings.maxReconnectAttempts) {
            attempt++
            // Publish the signal first so a send triggered by Reconnecting cannot miss it.
            val wake = CompletableDeferred<Unit>()
            reconnectWake = wake
            try {
                listener.onStateChanged(ConnectionState.Reconnecting(attempt, lastError))
                withTimeoutOrNull(timings.backoffDelay(attempt)) { wake.await() }
            } finally {
                reconnectWake = null
            }
            if (closedByUser) return
            try {
                val turn = synchronized(emitLock) { inFlight }
                val previousEpoch = synchronized(emitLock) {
                    turn?.let { replayCursors.get(it.sessionId)?.epoch } ?: gatewayReplayEpoch
                }
                val connected = establish()
                val c = conn
                var replayReset = false
                if (turn != null) {
                    try {
                        val replayed = resume(turn)
                        val newEpoch = synchronized(emitLock) {
                            replayCursors.get(turn.sessionId)?.epoch ?: gatewayReplayEpoch
                        }
                        replayReset = !replayed || (previousEpoch != null && newEpoch != null && previousEpoch != newEpoch)
                    } catch (e: kotlinx.coroutines.CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        // The socket died during resume: onConnectionLost already started a new loop.
                        if (c == null || c.lost || conn !== c) return
                        // The socket is healthy but the turn cannot be rebuilt. Keep the connection
                        // (no second socket is opened) and end the turn so the UI does not hang.
                        synchronized(emitLock) {
                            failReplay(turn, redact(e.message ?: "error"))
                        }
                        replayReset = true
                    }
                }
                val (activeEpoch, gen) = synchronized(emitLock) {
                    (turn?.let { replayCursors.get(it.sessionId)?.epoch } ?: gatewayReplayEpoch) to replayGeneration
                }
                if (c == null || c.lost || conn !== c) return
                listener.onStateChanged(
                    connected.copy(replayEpoch = activeEpoch, replayReset = replayReset, replayGeneration = gen),
                )
                return
            } catch (e: GatewayException) {
                if (e is AuthRequiredException || e.httpCode == 401 || e.httpCode == 403) {
                    listener.onStateChanged(
                        ConnectionState.Failed(e.message ?: "Unauthorized", authRequired = e is AuthRequiredException),
                    )
                    return
                }
                lastError = e.message
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                lastError = redact(e.message ?: e.javaClass.simpleName)
            }
        }
        if (!closedByUser) listener.onStateChanged(ConnectionState.Failed("Gave up reconnecting: ${lastError.orEmpty()}"))
    }

    override suspend fun close() {
        closedByUser = true
        reconnectJob?.cancel()
        val c = conn
        conn = null
        c?.ws?.close(1000, "client closing")
        c?.processor?.cancel()
        c?.pending?.values?.forEach { it.result.completeExceptionally(GatewayException("Closed")) }
    }

    override suspend fun describeRuntime(): RuntimeInfo {
        val c = current()
        val describe = call(c, dialect.describe(), dialect::decodeRuntime)
        runtime = runtime.copy(
            serverVersion = describe.version ?: runtime.serverVersion,
            models = describe.models,
            defaultModel = describe.defaultModel,
            capabilities = describe.capabilities.ifEmpty { runtime.capabilities },
        )
        return runtime
    }

    override suspend fun listSessions(limit: Int): List<SessionSummary> {
        return call(current(), dialect.listSessions(limit), dialect::decodeSessions)
    }

    // The gateway exposes transcript history on its authenticated HTTP session endpoint.
    override suspend fun getTranscript(sessionId: String): SessionTranscript {
        val token = try {
            currentToken(credentials)
        } catch (e: AuthRequiredException) {
            // The open socket outlives the grant; tell the client so the UI can ask for sign-in.
            listener.onStateChanged(ConnectionState.Failed(e.message ?: "Sign in again", authRequired = true))
            throw e
        }
        return readSessionTranscript(client, base, GatewayRoutes.DASHBOARD_SESSION_MESSAGES, token, sessionId, ioDispatcher)
    }

    override suspend fun createSession(title: String?): String {
        val c = current()
        val result = rawCall(c, dialect.createSession(title), inline = null)
        val sessionId = dialect.decodeCreatedSession(result)
        // Creating a session subscribes this socket to it.
        c.subscribed += sessionId
        recordGeneration(sessionId, result)
        return sessionId
    }

    private fun recordGeneration(sessionId: String, result: JsonElement?) {
        val generation = dialect.executionGeneration(result) ?: return
        synchronized(emitLock) { executionGenerations.put(sessionId, generation) }
    }

    /**
     * On a session authority, resumes [sessionId] on [c] once, so it takes prompts and sends live
     * events there. Returns true only when this call subscribed it.
     */
    private suspend fun ensureSubscribed(c: Connection, sessionId: String): Boolean {
        if (!c.sessionAuthority || sessionId in c.subscribed) return false
        val call = dialect.subscribe(sessionId) ?: return false
        // Prompts opened before this socket subscribed come only with this result. Read them in frame
        // order, before a later event can settle one.
        val result = rawCall(c, call) { subscribed ->
            synchronized(emitLock) {
                for (prompt in dialect.openApprovalPrompts(subscribed)) {
                    // A replay on this socket may have reported it already.
                    if (pendingApprovals[prompt.prompt.promptId]?.conn === c) continue
                    handleApprovalPrompt(c, prompt, sessionId, sessionTurns.get(sessionId) ?: turnInFlight(sessionId), null, null)
                }
            }
        }
        recordGeneration(sessionId, result)
        c.subscribed += sessionId
        return true
    }

    private fun turnInFlight(sessionId: String): String? = inFlight?.takeIf { it.sessionId == sessionId }?.turnId

    override suspend fun submitPrompt(sessionId: String, text: String, model: String?): String =
        submit(sessionId, text, model, emptyList())

    override suspend fun submitPromptWithImages(
        sessionId: String,
        text: String,
        images: List<StagedImage>,
        model: String?,
    ): String {
        if (images.isNotEmpty()) {
            if (images.any { it.sessionId != sessionId }) throw GatewayException.NotSent("An image belongs to another chat")
            if (!hasAttachFeature(GatewayFeature.IMAGE_ATTACH)) throw GatewayException.NotSent("This gateway cannot take images")
        }
        return submit(sessionId, text, model, images)
    }

    private suspend fun submit(sessionId: String, text: String, model: String?, images: List<StagedImage>): String {
        val turn = InFlightTurn(sessionId)
        synchronized(emitLock) {
            inFlight = turn
            // A new turn starts here: events before its message.start must not inherit the last one.
            sessionTurns.remove(sessionId)
        }
        try {
            val c = current()
            ensureSubscribed(c, sessionId)
            // An authority needs a fresh submission id per prompt: its idempotency key.
            val submissionId = if (c.sessionAuthority) java.util.UUID.randomUUID().toString() else null
            val result = try {
                rawCall(c, dialect.submitPrompt(sessionId, text, model, submissionId, images), inline = null)
            } catch (e: GatewayException.Refused) {
                // The authority may have dropped the subscription (permission_denied): resume again next time.
                c.subscribed -= sessionId
                throw e
            }
            recordGeneration(sessionId, result)
            val resultTurnId = dialect.decodeTurnId(result)
            if (resultTurnId != null) {
                synchronized(emitLock) { turn.turnId = resultTurnId }
                return resultTurnId
            }
            // The id comes with the turn's first event, which may have arrived before the result.
            return withTimeoutOrNull(timings.requestTimeoutMs) { turn.started.await() }
                ?: throw GatewayException("The gateway accepted the prompt but started no turn")
        } catch (e: Throwable) {
            // A prompt that started no turn must not keep catching the session's later events.
            synchronized(emitLock) { if (inFlight === turn && turn.turnId == null) inFlight = null }
            throw e
        }
    }

    override suspend fun resumeSession(sessionId: String) {
        val turn = synchronized(emitLock) {
            inFlight?.takeIf { it.sessionId == sessionId } ?: InFlightTurn(sessionId).also { inFlight = it }
        }
        resume(turn)
    }

    override suspend fun resumeTurn(sessionId: String, turnId: String, cursor: TurnCursor?): Boolean {
        val turn = InFlightTurn(sessionId, turnId)
        val checkpoint = synchronized(emitLock) {
            val knownEpoch = replayCursors.get(sessionId)?.epoch ?: gatewayReplayEpoch
            if (cursor?.epoch != null && knownEpoch != null && cursor.epoch != knownEpoch) return false
            val epoch = cursor?.epoch ?: knownEpoch
            replayCursors.put(sessionId, ReplayCursor(cursor?.seq, epoch))
            inFlight = turn
            ReplayCheckpoint(sessionId, cursor?.seq, epoch)
        }
        var resumed = false
        try {
            resumed = resume(turn, checkpoint)
            return resumed
        } finally {
            if (!resumed) synchronized(emitLock) {
                if (inFlight === turn) inFlight = null
            }
        }
    }

    private suspend fun resume(
        turn: InFlightTurn,
        checkpoint: ReplayCheckpoint? = null,
        afterSubscribe: Boolean = false,
    ): Boolean {
        val sessionId = turn.sessionId
        val c = current()
        val params = checkpoint ?: synchronized(emitLock) {
            val cursor = replayCursors.get(sessionId)
            ReplayCheckpoint(sessionId, cursor?.seq, cursor?.epoch ?: gatewayReplayEpoch)
        }
        val knownStreamEpoch = synchronized(emitLock) { streamEpochs.get(sessionId) }
        // Replayed events are applied inside the frame processor, before any later live frame.
        var replayed = false
        var learnedEpoch = false
        rawCall(c, dialect.eventsSince(params.copy(replayEpoch = knownStreamEpoch ?: params.replayEpoch))) { result ->
            val replay = dialect.decodeReplay(result)
            if (replay == null) {
                if (checkpoint == null) synchronized(emitLock) { failReplay(turn, "replay result was invalid") }
                return@rawCall
            }
            // Asked for a whole session without knowing its epoch, the authority only names it. Ask again with it.
            if (replay.streamEpoch != null && knownStreamEpoch == null && params.lastSeen == null) {
                synchronized(emitLock) { streamEpochs.put(sessionId, replay.streamEpoch) }
                learnedEpoch = true
                return@rawCall
            }
            val resultEpoch = replay.replayEpoch ?: replay.epoch
            val epochMismatch = params.replayEpoch != null && resultEpoch != null && params.replayEpoch != resultEpoch
            val cursorAhead = params.lastSeen != null && replay.latestSeq != null && params.lastSeen > replay.latestSeq
            synchronized(emitLock) {
                replay.streamEpoch?.let { adoptStreamEpoch(sessionId, it) }
                val changed = replay.replayEpoch?.let { adoptSessionReplayEpoch(sessionId, it, forceReset = epochMismatch) }
                    ?: replay.epoch?.let(::adoptGatewayReplayEpoch)
                    ?: false
                if (changed || epochMismatch || cursorAhead) {
                    if (!changed) {
                        if (epochMismatch) {
                            adoptSessionReplayEpoch(sessionId, resultEpoch, forceReset = true)
                        } else {
                            replayCursors.remove(sessionId)
                            sessionTurns.remove(sessionId)
                            replayGeneration++
                            listener.onReplayCursorReset(sessionId)
                        }
                    }
                    if (replay.truncated && checkpoint == null) failReplay(turn, "replay was truncated")
                    return@rawCall
                }
                if (replay.truncated) {
                    // This transport cannot fetch a replacement transcript for the partial turn.
                    if (checkpoint == null) failReplay(turn, "replay was truncated")
                    return@rawCall
                }
            }
            // The replay is complete, so an event that skips numbers covers them: since 1.1.2 the gateway joins
            // streamed text into one event with the last number. The cursor asked for is the number before the first.
            var previousSeq = params.lastSeen
            replay.events.forEach { event ->
                val seq = event.seq
                val firstSeq = previousSeq?.plus(1)?.takeIf { seq != null && it < seq }
                if (seq != null) previousSeq = maxOf(seq, previousSeq ?: seq)
                val expectedSession = event.sessionId == null || event.sessionId == sessionId
                val expectedTurn = checkpoint == null || event.turnId == null || event.turnId == turn.turnId
                if (expectedSession && expectedTurn) handleTurnEvent(c, event.copy(sessionId = sessionId), firstSeq)
            }
            replayed = true
            replay.openRequests.forEach { req ->
                if (dialect.isApprovalRequest(req.method)) {
                    handleApprovalRequest(
                        c,
                        JsonPrimitive(req.id),
                        req.params,
                        fallbackSessionId = sessionId,
                        fromReplay = true,
                    )
                }
            }
        }
        if (learnedEpoch) return resume(turn, checkpoint, afterSubscribe)
        // A session authority sends live events only to a subscribed socket. Subscribe, then read once
        // more from the new cursor, so nothing sent between the two calls is missed. At most once.
        if (replayed && !afterSubscribe && ensureSubscribed(c, sessionId)) {
            return resume(turn, afterSubscribe = true)
        }
        return replayed
    }

    private fun failReplay(turn: InFlightTurn, reason: String) {
        if (inFlight !== turn) return
        inFlight = null
        listener.onEvent(TurnEvent.TurnFailed(turn.sessionId, turn.turnId, "Could not resume the turn: $reason", replayUnavailable = true))
    }

    /** Called under [emitLock]. Returns true when a previously known epoch changed. */
    private fun adoptGatewayReplayEpoch(epoch: String): Boolean {
        val changed = gatewayReplayEpoch != null && gatewayReplayEpoch != epoch
        gatewayReplayEpoch = epoch
        if (changed) {
            replayCursors.clear()
            sessionTurns.clear()
            streamEpochs.clear()
            replayGeneration++
            listener.onReplayCursorReset(null)
        }
        return changed
    }

    /** Called under [emitLock]. A session whose numbering started over must not have its new events dropped as old. */
    private fun adoptStreamEpoch(sessionId: String, epoch: String) {
        val known = streamEpochs.get(sessionId)
        if (known == epoch) return
        streamEpochs.put(sessionId, epoch)
        if (known == null) return
        replayCursors.remove(sessionId)
        sessionTurns.remove(sessionId)
        replayGeneration++
        listener.onReplayCursorReset(sessionId)
    }

    private fun adoptSessionReplayEpoch(sessionId: String, epoch: String, forceReset: Boolean = false): Boolean {
        val cursor = replayCursors.get(sessionId)
        val knownEpoch = cursor?.epoch ?: gatewayReplayEpoch
        val changed = forceReset || (knownEpoch != null && knownEpoch != epoch)
        replayCursors.put(sessionId, ReplayCursor(if (changed) null else cursor?.seq, epoch))
        if (changed) sessionTurns.remove(sessionId)
        if (changed && (cursor != null || forceReset)) {
            replayGeneration++
            listener.onReplayCursorReset(sessionId)
        }
        return changed
    }

    override suspend fun respondToApproval(requestId: String, decision: ApprovalDecision) =
        respondToApproval(requestId, decision, expected = null)

    override suspend fun respondToApproval(request: ApprovalRequest, decision: ApprovalDecision) =
        respondToApproval(request.requestId, decision, expected = request)

    private suspend fun respondToApproval(requestId: String, decision: ApprovalDecision, expected: ApprovalRequest?) {
        // Validate everything before consuming the entry, so a failed call can be retried.
        val entry = pendingApprovals[requestId]
        if (entry == null) {
            val expired = synchronized(emitLock) { expiredApprovals.get(requestId) != null }
            if (expired) throw GatewayException(APPROVAL_EXPIRED)
            throw IllegalArgumentException("No pending approval with id $requestId")
        }
        if (expected != null && entry.request !== expected) throw GatewayException(APPROVAL_EXPIRED)
        val c = current()
        if (entry.conn !== c) {
            if (pendingApprovals.remove(requestId, entry)) synchronized(emitLock) { expiredApprovals.put(requestId, Unit) }
            throw GatewayException(APPROVAL_EXPIRED)
        }
        if (decision !in entry.request.decisions) throw GatewayException(DECISION_NOT_OFFERED)
        when (val reply = entry.reply) {
            is ApprovalReply.Response -> sendApprovalResponse(c, entry, reply, decision)
            is ApprovalReply.Prompt -> answerPrompt(c, entry, reply, decision)
        }
        val request = entry.request
        synchronized(emitLock) {
            listener.onEvent(TurnEvent.ApprovalResolved(request.sessionId, request.turnId, requestId, decision))
        }
    }

    private fun sendApprovalResponse(
        c: Connection,
        entry: PendingApproval,
        reply: ApprovalReply.Response,
        decision: ApprovalDecision,
    ) {
        val requestId = entry.request.requestId
        if (!pendingApprovals.remove(requestId, entry)) throw IllegalArgumentException("Approval $requestId was already answered")
        val frame = JsonRpcCodec.encodeResult(
            reply.rpcId,
            dialect.approvalResult(decision, entry.request.jobs),
        )
        if (!c.ws.send(frame)) {
            // Restore only while this socket is still live; once expireApprovals ran the entry is stale.
            synchronized(emitLock) {
                if (!c.lost && conn === c) pendingApprovals.putIfAbsent(requestId, entry)
            }
            throw GatewayException("Could not send approval result")
        }
    }

    /**
     * Returns only when the authority says this answer settled the prompt. After a refusal the prompt stays
     * open here. A prompt that something else settled is reported without a decision.
     */
    private suspend fun answerPrompt(
        c: Connection,
        entry: PendingApproval,
        reply: ApprovalReply.Prompt,
        decision: ApprovalDecision,
    ) {
        val requestId = entry.request.requestId
        synchronized(emitLock) {
            if (entry.answering || pendingApprovals[requestId] !== entry) {
                throw IllegalArgumentException("Approval $requestId was already answered")
            }
            entry.answering = true
        }
        var accepted: Boolean? = null
        try {
            accepted = call(c, dialect.answerPrompt(reply.sessionId, reply.ref, decision, entry.request.jobs), dialect::decodePromptAnswer)
        } finally {
            synchronized(emitLock) {
                entry.answering = false
                // Still tracked unless the socket was lost meanwhile, which already withdrew the request.
                if ((accepted != null || entry.settled) && pendingApprovals.remove(requestId, entry)) {
                    expiredApprovals.put(requestId, Unit)
                    if (accepted != true) {
                        listener.onEvent(TurnEvent.ApprovalResolved(entry.request.sessionId, entry.request.turnId, requestId, null))
                    }
                }
            }
        }
        if (!accepted) throw GatewayException(APPROVAL_SETTLED)
    }

    override suspend fun cancelTurn(sessionId: String) {
        val generation = synchronized(emitLock) { executionGenerations.get(sessionId) }
        recordGeneration(sessionId, rawCall(current(), dialect.cancel(sessionId, generation), inline = null))
    }

    override suspend fun listProjects(): GatewayOpResult<List<GatewayProject>> = projectOperation(
        GatewayFeature.PROJECTS_LIST,
        dialect::listProjects,
        dialect::decodeProjects,
    )

    override suspend fun projectSessions(projectId: String): GatewayOpResult<List<ProjectSession>> {
        if (projectId.isBlank()) return GatewayOpResult.Malformed
        return projectOperation(
            GatewayFeature.PROJECT_SESSIONS,
            { dialect.projectSessions(projectId) },
            dialect::decodeProjectSessions,
        )
    }

    override suspend fun createScopedSession(projectId: String, cwd: String, cwdExplicit: Boolean): GatewayOpResult<String> {
        if (projectId.isBlank() || cwd.isBlank() || !cwdExplicit) return GatewayOpResult.Malformed
        return projectOperation(
            GatewayFeature.SESSION_CREATE_SCOPED,
            { dialect.createScopedSession(projectId, cwd, cwdExplicit) },
            dialect::decodeScopedSession,
        )
    }

    override suspend fun listRoutines(): GatewayOpResult<List<GatewayRoutine>> = projectOperation(
        GatewayFeature.ROUTINES_LIST,
        dialect::listRoutines,
        dialect::decodeRoutines,
    )

    override suspend fun pauseRoutine(jobId: String): GatewayOpResult<GatewayRoutine> =
        toggleRoutine(GatewayFeature.ROUTINE_PAUSE, jobId, paused = true)

    override suspend fun resumeRoutine(jobId: String): GatewayOpResult<GatewayRoutine> =
        toggleRoutine(GatewayFeature.ROUTINE_RESUME, jobId, paused = false)

    private suspend fun toggleRoutine(feature: GatewayFeature, jobId: String, paused: Boolean): GatewayOpResult<GatewayRoutine> {
        if (jobId.isBlank()) return GatewayOpResult.Malformed
        return projectOperation(
            feature,
            { dialect.setRoutinePaused(jobId, paused) },
            { dialect.decodeRoutineToggle(it, jobId, paused) },
        )
    }

    override suspend fun removeRoutine(jobId: String): GatewayOpResult<Unit> {
        if (jobId.isBlank()) return GatewayOpResult.Malformed
        return projectOperation(
            GatewayFeature.ROUTINE_REMOVE,
            { dialect.removeRoutine(jobId) },
            { dialect.decodeRoutineRemoval(it, jobId) },
        )
    }

    override suspend fun listSkills(): GatewayOpResult<List<GatewaySkill>> = projectOperation(
        GatewayFeature.SKILLS_LIST,
        dialect::listSkills,
        dialect::decodeSkills,
    )

    override suspend fun listConnectors(sessionId: String): GatewayOpResult<SessionConnectorStatus> {
        if (!hasProjectFeature(GatewayFeature.CONNECTORS_LIST)) return GatewayOpResult.Unavailable
        if (sessionId.isBlank()) return GatewayOpResult.Failed(CONNECTORS_FAILED)
        return try {
            GatewayOpResult.Ok(call(current(), dialect.listConnectors(sessionId), dialect::decodeConnectors))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            mapConnectorFailure(e)
        }
    }

    /**
     * Connector refusals use their own codes and reasons. Gateway text is dropped, because it can
     * name an account or a link.
     */
    private fun <T> mapConnectorFailure(error: Exception): GatewayOpResult<T> {
        val refused = error as? GatewayException.Refused
        return when {
            refused?.rpcCode == 4030 || refused?.rpcCode == 4032 -> GatewayOpResult.Denied
            refused?.reason == "INVALID_PARAMS" -> GatewayOpResult.Malformed
            // Shares code 4001 with invalid parameters: the session is not attached to this connection.
            refused?.reason == "NOT_OWNER" -> GatewayOpResult.Failed(CONNECTORS_FAILED, rejected = true)
            else -> when (val mapped = mapProjectFailure<T>(error)) {
                is GatewayOpResult.Failed -> mapped.copy(redactedMessage = CONNECTORS_FAILED)
                else -> mapped
            }
        }
    }

    override suspend fun rename(sessionId: String, title: String, expectedRevision: Long, requestId: String): GatewayMutationResult =
        mutateProjectSession(GatewayFeature.SESSION_RENAME, "rename", sessionId, expectedRevision, requestId, JsonObject(mapOf("title" to JsonPrimitive(title))))

    override suspend fun setArchived(sessionId: String, archived: Boolean, expectedRevision: Long, requestId: String): GatewayMutationResult =
        mutateProjectSession(GatewayFeature.SESSION_ARCHIVE, "archive", sessionId, expectedRevision, requestId, JsonObject(mapOf("archived" to JsonPrimitive(archived))))

    private suspend fun mutateProjectSession(
        feature: GatewayFeature,
        operation: String,
        sessionId: String,
        expectedRevision: Long,
        requestId: String,
        payload: JsonObject,
    ): GatewayMutationResult {
        if (sessionId.isBlank() || expectedRevision < 0 || requestId.isBlank()) return GatewayMutationResult.Malformed
        if (operation == "rename" && (payload["title"] as? JsonPrimitive)?.contentOrNull.isNullOrBlank()) return GatewayMutationResult.Malformed
        if (!hasProjectFeature(feature)) return GatewayMutationResult.Unavailable
        return try {
            if (!current().sessionAuthority) return GatewayMutationResult.Unavailable
            val receipt = call(current(), dialect.mutateSession(sessionId, operation, payload, expectedRevision, requestId)) {
                dialect.decodeMutation(it, sessionId, operation, payload)
            }
            GatewayMutationResult.Confirmed(receipt)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            mapProjectMutationFailure(e)
        }
    }

    private fun mapProjectMutationFailure(error: Exception): GatewayMutationResult = when (val result = mapProjectFailure<Nothing>(error)) {
        GatewayOpResult.Unavailable -> GatewayMutationResult.Unavailable
        GatewayOpResult.Denied -> GatewayMutationResult.Denied
        GatewayOpResult.Malformed -> GatewayMutationResult.Malformed
        is GatewayOpResult.Conflict -> GatewayMutationResult.Conflict(result.currentRevision)
        is GatewayOpResult.Failed -> GatewayMutationResult.Failed(result.redactedMessage)
        is GatewayOpResult.Ok -> error("Mutation failure mapper cannot produce success")
    }

    override suspend fun attachDocument(
        sessionId: String,
        name: String,
        mimeType: String?,
        bytes: ByteArray,
    ): GatewayOpResult<StagedDocument> {
        val fileName = AttachmentRules.displayName(name)
        val type = AttachmentRules.documentType(fileName, mimeType)
        if (type == null || AttachmentRules.rejection(AttachmentKind.DOCUMENT, fileName, mimeType, bytes) != null) {
            return GatewayOpResult.Malformed
        }
        return attach(GatewayFeature.FILE_ATTACH, sessionId, { dialect.attachDocument(sessionId, fileName, type, bytes) }) {
            dialect.decodeDocumentAttachment(it, sessionId)
        }
    }

    override suspend fun attachImage(sessionId: String, name: String, bytes: ByteArray): GatewayOpResult<StagedImage> {
        val fileName = AttachmentRules.displayName(name)
        if (AttachmentRules.rejection(AttachmentKind.IMAGE, fileName, null, bytes) != null) return GatewayOpResult.Malformed
        return attach(GatewayFeature.IMAGE_ATTACH, sessionId, { dialect.attachImage(sessionId, fileName, bytes) }) {
            dialect.decodeImageAttachment(it, sessionId, fileName)
        }
    }

    /** One upload at a time, so queued frames stay under the socket's send limit. */
    private suspend fun <T> attach(
        feature: GatewayFeature,
        sessionId: String,
        rpc: () -> RpcCall,
        decode: (JsonElement?) -> T,
    ): GatewayOpResult<T> {
        if (sessionId.isBlank()) return GatewayOpResult.Malformed
        if (!hasAttachFeature(feature)) return GatewayOpResult.Unavailable
        return uploads.withLock {
            var used: Connection? = null
            try {
                val c = current().also { used = it }
                ensureSubscribed(c, sessionId)
                val answer = withTimeoutOrNull(timings.uploadTimeoutMs) {
                    // A cancelled upload can still be queued, and two large frames overflow the send
                    // queue, which closes the socket. The wait shares the upload's time limit.
                    while (c.ws.queueSize() > 0) delay(QUEUE_POLL_MS)
                    decode(rawCall(c, rpc(), timings.uploadTimeoutMs, inline = null))
                } ?: throw GatewayException("The upload timed out")
                GatewayOpResult.Ok(answer)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val failure = mapProjectFailure<T>(e)
                // The authority may have dropped the subscription (permission_denied): resume again next time.
                if (failure == GatewayOpResult.Denied) used?.subscribed?.remove(sessionId)
                failure
            }
        }
    }

    private fun hasAttachFeature(feature: GatewayFeature): Boolean = GatewayFeatures(
        capabilities = runtime.capabilities,
        sessionAuthority = conn?.sessionAuthority == true,
    ).has(feature)

    private suspend fun <T> projectOperation(
        feature: GatewayFeature,
        rpc: () -> RpcCall,
        decode: (JsonElement?) -> T,
    ): GatewayOpResult<T> {
        if (!hasProjectFeature(feature)) return GatewayOpResult.Unavailable
        return try {
            GatewayOpResult.Ok(call(current(), rpc(), decode))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            mapProjectFailure(e)
        }
    }

    /** Only for the features `runtime.describe.capabilities` names. */
    private fun hasProjectFeature(feature: GatewayFeature): Boolean =
        GatewayFeatures(capabilities = runtime.capabilities).has(feature)

    private fun <T> mapProjectFailure(error: Exception): GatewayOpResult<T> = when (error) {
        is GatewayException.Malformed -> GatewayOpResult.Malformed
        is GatewayException.Rejected -> GatewayOpResult.Failed(redact(error.message.orEmpty()), rejected = true)
        is GatewayException.Refused -> when {
            error.rpcCode == -32601 || error.reason == "method_not_found" -> GatewayOpResult.Unavailable
            error.rpcCode == 4003 || error.reason == "permission_denied" -> GatewayOpResult.Denied
            error.rpcCode == 4001 || error.reason == "invalid_params" || error.reason == "invalid_revision" -> GatewayOpResult.Malformed
            error.rpcCode == 409 || error.reason == "revision_conflict" -> GatewayOpResult.Conflict(error.currentRevision)
            else -> GatewayOpResult.Failed(redact(error.message ?: "Gateway operation failed"))
        }
        else -> GatewayOpResult.Failed(redact(error.message ?: "Gateway operation failed"))
    }

    private fun current(): Connection = conn?.takeIf { it.handshakeDone }
        ?: throw GatewayException("Not connected")

    /** Sends [rpc] and decodes its result with the dialect's [decode], which throws on a malformed result. */
    private suspend fun <T> call(c: Connection, rpc: RpcCall, decode: (JsonElement?) -> T): T = decode(rawCall(c, rpc, inline = null))

    private suspend fun rawCall(
        c: Connection,
        rpc: RpcCall,
        timeoutMs: Long = timings.requestTimeoutMs,
        inline: ((JsonElement?) -> Unit)?,
    ): JsonElement? {
        val (method, params) = rpc
        val id = nextId.getAndIncrement()
        val deferred = CompletableDeferred<JsonElement?>()
        c.pending[id] = Pending(deferred, inline)
        try {
            if (!c.ws.send(JsonRpcCodec.encodeRequest(id, method, params))) {
                throw GatewayException("Could not send $method: socket closed")
            }
            val outcome = withTimeoutOrNull(timeoutMs) {
                try {
                    Result.success(deferred.await())
                } catch (e: GatewayException) {
                    Result.failure(e)
                }
            }
                ?: throw GatewayException("$method timed out")
            return outcome.getOrThrow()
        } finally {
            c.pending.remove(id)
        }
    }

    private fun redact(text: String): String = Redaction.redact(text, config.token, lastToken)

    /**
     * The parameter names a session authority lists in `error.data.fields` (keys only, never values),
     * so "invalid_params" says which parameter was refused.
     */
    private fun refusedFields(data: JsonElement?): String {
        val fields = (data as? JsonObject)?.get("fields") ?: return ""
        val names = when (fields) {
            is JsonObject -> fields.keys
            is JsonArray -> fields.mapNotNull { (it as? JsonPrimitive)?.contentOrNull ?: ((it as? JsonObject)?.get("field") as? JsonPrimitive)?.contentOrNull }
            else -> emptyList()
        }.take(MAX_REFUSED_FIELDS).filter { it.length <= MAX_FIELD_NAME_CHARS && FIELD_NAME.matches(it) }
        return if (names.isEmpty()) "" else " (${names.joinToString(", ")})"
    }

    /** Test hook: whether [requestId] can still be answered. */
    internal fun hasPendingApproval(requestId: String): Boolean = pendingApprovals.containsKey(requestId)

    companion object {
        const val APPROVAL_EXPIRED = "Approval expired after reconnect"
        const val APPROVAL_SETTLED = "This request was already settled"
        const val DECISION_NOT_OFFERED = "The gateway does not offer this answer for this request"
        private const val CONNECTORS_FAILED = "Couldn't load connectors"

        /** What a refusal means when the app sent no credential at all. */
        internal fun noSignInMessage(code: Int): String =
            "Gateway refused the connection (HTTP $code) because this profile is not signed in. " +
                "Tap Sign in with Hermes first, or enter an API key."
        private const val MAX_REFUSED_FIELDS = 5
        private const val MAX_FIELD_NAME_CHARS = 64
        private val FIELD_NAME = Regex("[A-Za-z0-9_.\\[\\]]+")
        private const val CLOSE_TOO_BIG = 1009
        private const val CLOSE_POLICY = 1008
        private const val QUEUE_POLL_MS = 20L

        /** Upgrade responses that suggest the WebSocket endpoint does not exist on this server. */
        val FALLBACK_CODES = setOf(400, 404, 405, 426, 501)

        /** Responses that mean the gateway rejected the credentials. Never fallback-eligible. */
        val AUTH_CODES = setOf(401, 403)
        private val JSON_MEDIA = "application/json".toMediaType()
    }
}
