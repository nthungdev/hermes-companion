package com.hermes.watch.protocol.transport

import com.hermes.watch.protocol.ApprovalDecision
import com.hermes.watch.protocol.ApprovalRequest
import com.hermes.watch.protocol.AuthRequiredException
import com.hermes.watch.protocol.ConnectionState
import com.hermes.watch.protocol.GatewayConfig
import com.hermes.watch.protocol.GatewayException
import com.hermes.watch.protocol.GatewayRoutes
import com.hermes.watch.protocol.GatewayUrls
import com.hermes.watch.protocol.Redaction
import com.hermes.watch.protocol.RuntimeInfo
import com.hermes.watch.protocol.SessionSummary
import com.hermes.watch.protocol.SessionTranscript
import com.hermes.watch.protocol.TransportMode
import com.hermes.watch.protocol.TurnCursor
import com.hermes.watch.protocol.TurnEvent
import com.hermes.watch.protocol.auth.CredentialSource
import com.hermes.watch.protocol.auth.NativeAuthException
import com.hermes.watch.protocol.dto.ApprovalCancelledParams
import com.hermes.watch.protocol.dto.ApprovalRequestParams
import com.hermes.watch.protocol.dto.ApprovalResultPayload
import com.hermes.watch.protocol.dto.ClientCapabilitiesParams
import com.hermes.watch.protocol.dto.ClientCapabilitiesResult
import com.hermes.watch.protocol.dto.ClientInfo
import com.hermes.watch.protocol.dto.GatewayReadyParams
import com.hermes.watch.protocol.dto.PromptSubmitParams
import com.hermes.watch.protocol.dto.PromptSubmitResult
import com.hermes.watch.protocol.dto.RuntimeDescribeResult
import com.hermes.watch.protocol.dto.SessionCreateParams
import com.hermes.watch.protocol.dto.SessionCreateResult
import com.hermes.watch.protocol.dto.SessionEventsSinceParams
import com.hermes.watch.protocol.dto.SessionEventsSinceResult
import com.hermes.watch.protocol.dto.SessionListParams
import com.hermes.watch.protocol.dto.SessionListResult
import com.hermes.watch.protocol.dto.TicketResponse
import com.hermes.watch.protocol.dto.TurnCancelParams
import com.hermes.watch.protocol.dto.TurnEventParams
import com.hermes.watch.protocol.rpc.JsonRpcCodec
import com.hermes.watch.protocol.rpc.RpcInbound
import com.hermes.watch.protocol.rpc.RpcMethods
import com.hermes.watch.protocol.sse.HermesEventMapper
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import okio.utf8Size
import kotlinx.serialization.KSerializer
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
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
 * `hermes-gateway-v1` JSON-RPC 2.0 over an OkHttp WebSocket.
 *
 * - Handshake: wait for `gateway.ready`, send `client.capabilities` with `server_requests: true`
 *   (approvals are enabled when `"approval"` is returned in `server_requests`), then
 *   `runtime.describe`.
 * - `turn.event` notifications become [TurnEvent]s, de-duplicated per session by `seq`.
 * - `approval` (and legacy `approval.request`) server requests become [TurnEvent.ApprovalRequested];
 *   [respondToApproval] sends the JSON-RPC `choice` result (`once`, `session`, `deny`).
 * - When the socket drops after a successful handshake, it reconnects with exponential backoff,
 *   re-runs the handshake and calls `session.events.since` with `last_seen` and `replay_epoch`
 *   for the in-flight session, re-delivering any open approval requests.
 */
class WebSocketRpcTransport(
    private val config: GatewayConfig,
    private val client: OkHttpClient,
    private val scope: CoroutineScope,
    private val listener: TransportListener,
    private val timings: TransportTimings = TransportTimings(),
    private val identity: ClientIdentity = ClientIdentity(),
    private val limits: TransportLimits = TransportLimits(),
) : GatewayTransport {
    override val mode: TransportMode = TransportMode.WEBSOCKET_RPC

    private val json = JsonRpcCodec.json
    private val base = GatewayUrls.normalizeBase(config.baseUrl)
    private val ticketClient = client.newBuilder().followRedirects(false).build()
    private val credentials: CredentialSource = config.credentialSource()

    /** The last token handed out by [credentials], kept so error messages can redact it. */
    @Volatile private var lastToken: String? = null
    private val nextId = AtomicLong(1)
    /** Last seen `seq` and optional session epoch, least recently used first. Guarded by [emitLock]. */
    private val replayCursors = BoundedLruMap<String, ReplayCursor>(limits.maxTrackedSessions)
    private var gatewayReplayEpoch: String? = null
    private var replayGeneration = 0L

    /** Approvals awaiting an answer, each tied to the socket whose rpc id it must be answered on. */
    private val pendingApprovals = ConcurrentHashMap<String, PendingApproval>()

    /** Request ids dropped when their socket closed, so a late answer gets a clear error. Guarded by [emitLock]. */
    private val expiredApprovals = BoundedLruMap<String, Unit>(64)
    private val emitLock = Any()

    @Volatile private var conn: Connection? = null
    @Volatile private var closedByUser = false
    private var inFlight: InFlightTurn? = null
    @Volatile private var runtime = RuntimeInfo()
    private var reconnectJob: Job? = null

    private class PendingApproval(val conn: Connection, val rpcId: JsonElement, val request: ApprovalRequest)

    /** Guarded by [emitLock]. */
    private class InFlightTurn(val sessionId: String, var turnId: String? = null)

    private data class ReplayCursor(val seq: Long?, val epoch: String?)

    private class Pending(val result: CompletableDeferred<JsonElement?>, val inline: ((JsonElement?) -> Unit)?)

    private inner class Connection {
        lateinit var ws: WebSocket
        /** Bounded frame queue. Closing it (with [closeReason]) ends the processor. */
        val inbound = Channel<String>(limits.inboundQueueCapacity)
        @Volatile var closeReason: String = "closed"
        @Volatile private var inboundEnded = false
        val opened = CompletableDeferred<Unit>()
        val ready = CompletableDeferred<GatewayReadyParams>()
        val pending = ConcurrentHashMap<Long, Pending>()
        @Volatile var handshakeDone = false
        @Volatile var approvalsSupported: Boolean? = null

        /** Set under emitLock when the socket's approvals have been expired. */
        @Volatile var lost = false
        var processor: Job? = null

        val socketListener = object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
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
                ?: throw GatewayException("No ${RpcMethods.GATEWAY_READY} from server", fallbackEligible = true)
            rawCall(
                c, RpcMethods.CLIENT_CAPABILITIES,
                encode(
                    ClientCapabilitiesParams.serializer(),
                    ClientCapabilitiesParams(true, ClientInfo(identity.name, identity.version, identity.platform)),
                ),
            ) { result ->
                c.approvalsSupported = result
                    ?.let { decodeOrNull(ClientCapabilitiesResult.serializer(), it) }
                    ?.let { RpcMethods.APPROVAL in it.serverRequests }
            }
            val approvalsSupported = c.approvalsSupported
                ?: throw GatewayException("Malformed ${RpcMethods.CLIENT_CAPABILITIES} result")
            val describe = call(c, RpcMethods.RUNTIME_DESCRIBE, null, RuntimeDescribeResult.serializer())
            runtime = RuntimeInfo(
                serverVersion = describe.version ?: ready.serverVersion,
                protocol = ready.protocol ?: RpcMethods.SUBPROTOCOL,
                models = describe.models.mapNotNull { modelId(it) },
                defaultModel = describe.defaultModel,
            )
            c.handshakeDone = true
            val (epoch, gen) = synchronized(emitLock) { gatewayReplayEpoch to replayGeneration }
            return ConnectionState.Connected(
                TransportMode.WEBSOCKET_RPC,
                runtime,
                approvalsSupported,
                replayEpoch = epoch,
                replayGeneration = gen,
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
        if (ticketEndpoint() == null) {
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
        val builder = Request.Builder().header("Sec-WebSocket-Protocol", RpcMethods.SUBPROTOCOL)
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
        ticketClient.newCall(request).await().use { response ->
            if (!response.isSuccessful) {
                val auth = response.code in AUTH_CODES
                throw GatewayException(
                    if (auth) {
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
                    pending.result.completeExceptionally(
                        GatewayException("RPC error ${frame.error.code}: ${redact(frame.error.message)}"),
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
            is RpcInbound.Notification -> when (frame.method) {
                RpcMethods.GATEWAY_READY -> if (!c.ready.isCompleted) {
                    val ready = frame.params?.let { decodeOrNull(GatewayReadyParams.serializer(), it) }
                        ?: GatewayReadyParams()
                    synchronized(emitLock) { ready.replayEpoch?.let(::adoptGatewayReplayEpoch) }
                    c.ready.complete(ready)
                } else Unit
                RpcMethods.TURN_EVENT -> frame.params
                    ?.let { decodeOrNull(TurnEventParams.serializer(), it) }
                    ?.let { handleTurnEvent(c, it) }
                RpcMethods.APPROVAL_CANCELLED -> frame.params
                    ?.let { decodeOrNull(ApprovalCancelledParams.serializer(), it) }
                    ?.let { handleApprovalCancelled(c, it) }
                else -> Unit
            }
            is RpcInbound.Request -> when (frame.method) {
                RpcMethods.APPROVAL, RpcMethods.APPROVAL_REQUEST -> handleApprovalRequest(c, frame.id, frame.params)
                else -> c.ws.send(JsonRpcCodec.encodeError(frame.id, -32601, "Method not found"))
            }
            is RpcInbound.Malformed -> Unit
        }
    }

    private fun handleTurnEvent(c: Connection, p: TurnEventParams) {
        synchronized(emitLock) {
            val seq = p.seq
            val session = p.sessionId
            if (seq != null && session != null) {
                p.replayEpoch?.let { adoptSessionReplayEpoch(session, it) }
                val cursor = replayCursors.get(session)
                val last = cursor?.seq
                if (last != null && seq <= last) return
                replayCursors.put(session, ReplayCursor(seq, cursor?.epoch))
            }
            val epoch = session?.let { replayCursors.get(it)?.epoch } ?: gatewayReplayEpoch
            val event = HermesEventMapper.map(
                p.type, p.effectiveData(), session, p.turnId, seq, c.approvalsSupported == true, epoch,
            ) ?: return
            if (event is TurnEvent.ApprovalRequested) {
                // Approvals the server announces as events (not as requests) cannot be answered here.
                if (!pendingApprovals.containsKey(event.request.requestId)) {
                    listener.onEvent(event.copy(request = event.request.copy(actionable = false)))
                }
                return
            }
            val turn = inFlight?.takeIf { it.sessionId == session }
            if (turn != null && (turn.turnId == null || event.turnId == null || turn.turnId == event.turnId)) {
                turn.turnId = turn.turnId ?: event.turnId
                if (event is TurnEvent.TurnCompleted || event is TurnEvent.TurnFailed) inFlight = null
            }
            listener.onEvent(event)
        }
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
        val p = params?.let { decodeOrNull(ApprovalRequestParams.serializer(), it) } ?: ApprovalRequestParams()
        val effectiveSessionId = p.sessionId ?: fallbackSessionId ?: synchronized(emitLock) { inFlight?.sessionId }
        val requestId = p.requestId ?: (rpcId as? JsonPrimitive)?.contentOrNull ?: rpcId.toString()
        val toolName = p.toolName ?: p.tool ?: p.kind ?: "tool"
        val summary = p.summary?.takeIf { it.isNotBlank() }
            ?: p.command?.takeIf { it.isNotBlank() }
            ?: p.description?.takeIf { it.isNotBlank() }
            ?: p.label?.takeIf { it.isNotBlank() }
            ?: listOfNotNull(p.access?.takeIf { it.isNotBlank() }, p.path?.takeIf { it.isNotBlank() })
                .joinToString(" ").takeIf { it.isNotBlank() }
            ?: p.host?.takeIf { it.isNotBlank() }
            ?: p.toolName?.takeIf { it.isNotBlank() }
            ?: p.tool?.takeIf { it.isNotBlank() }
            ?: "Tool action"
        val request = ApprovalRequest(
            requestId = requestId,
            sessionId = effectiveSessionId,
            turnId = p.turnId,
            toolName = toolName,
            summary = summary,
            argumentsJson = HermesEventMapper.prettyJson(p.arguments ?: params ?: JsonNull),
            actionable = true,
        )
        synchronized(emitLock) {
            val existing = pendingApprovals.putIfAbsent(requestId, PendingApproval(c, rpcId, request))
            if (existing != null) {
                if (fromReplay && existing.conn === c) {
                    if (existing.request.sessionId == null || existing.request.sessionId == effectiveSessionId) {
                        // request_id is the durable identity; the answer must go to the latest rpc id.
                        if (existing.rpcId != rpcId) {
                            pendingApprovals.replace(requestId, existing, PendingApproval(c, rpcId, existing.request))
                        }
                        listener.onEvent(
                            TurnEvent.ApprovalRequested(
                                effectiveSessionId,
                                existing.request.turnId ?: p.turnId,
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
            listener.onEvent(TurnEvent.ApprovalRequested(effectiveSessionId, p.turnId, request))
        }
    }

    private fun handleApprovalCancelled(c: Connection, p: ApprovalCancelledParams) {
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

    private suspend fun reconnectLoop(initialError: String) {
        var lastError: String? = initialError
        var attempt = 0
        while (scope.isActive && !closedByUser && attempt < timings.maxReconnectAttempts) {
            attempt++
            listener.onStateChanged(ConnectionState.Reconnecting(attempt, lastError))
            delay(timings.backoffDelay(attempt))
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
        val describe = call(c, RpcMethods.RUNTIME_DESCRIBE, null, RuntimeDescribeResult.serializer())
        runtime = runtime.copy(
            serverVersion = describe.version ?: runtime.serverVersion,
            models = describe.models.mapNotNull { modelId(it) },
            defaultModel = describe.defaultModel,
        )
        return runtime
    }

    override suspend fun listSessions(limit: Int): List<SessionSummary> {
        val result = call(current(), RpcMethods.SESSION_LIST, encode(SessionListParams.serializer(), SessionListParams(limit)), SessionListResult.serializer())
        return result.sessions.mapNotNull { s ->
            val id = s.id ?: s.sessionId ?: return@mapNotNull null
            SessionSummary(id, s.title, epochMs(s.updatedAt), s.preview ?: s.lastMessage)
        }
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
        return readSessionTranscript(client, base, GatewayRoutes.DASHBOARD_SESSION_MESSAGES, token, sessionId)
    }

    override suspend fun createSession(title: String?): String {
        val result = call(current(), RpcMethods.SESSION_CREATE, encode(SessionCreateParams.serializer(), SessionCreateParams(title)), SessionCreateResult.serializer())
        return result.sessionId ?: result.id ?: throw GatewayException("session.create returned no session_id")
    }

    override suspend fun submitPrompt(sessionId: String, text: String, model: String?): String {
        val turn = InFlightTurn(sessionId)
        synchronized(emitLock) { inFlight = turn }
        val result = call(
            current(), RpcMethods.PROMPT_SUBMIT,
            encode(PromptSubmitParams.serializer(), PromptSubmitParams(sessionId, text, model)),
            PromptSubmitResult.serializer(),
        )
        val turnId = result.turnId ?: throw GatewayException("prompt.submit returned no turn_id")
        synchronized(emitLock) { turn.turnId = turnId }
        return turnId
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
            SessionEventsSinceParams(sessionId, cursor?.seq, epoch)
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

    private suspend fun resume(turn: InFlightTurn, checkpoint: SessionEventsSinceParams? = null): Boolean {
        val sessionId = turn.sessionId
        val c = current()
        val params = checkpoint ?: synchronized(emitLock) {
            val cursor = replayCursors.get(sessionId)
            SessionEventsSinceParams(sessionId, cursor?.seq, cursor?.epoch ?: gatewayReplayEpoch)
        }
        // Replayed events are applied inside the frame processor, before any later live frame.
        var replayed = false
        rawCall(
            c, RpcMethods.SESSION_EVENTS_SINCE,
            encode(SessionEventsSinceParams.serializer(), params),
        ) { result ->
            val replay = result?.let { decodeOrNull(SessionEventsSinceResult.serializer(), it) }
            if (replay == null) {
                if (checkpoint == null) synchronized(emitLock) { failReplay(turn, "replay result was invalid") }
                return@rawCall
            }
            val resultEpoch = replay.replayEpoch ?: replay.epoch
            val epochMismatch = params.replayEpoch != null && resultEpoch != null && params.replayEpoch != resultEpoch
            val cursorAhead = params.lastSeen != null && replay.latestSeq != null && params.lastSeen > replay.latestSeq
            synchronized(emitLock) {
                val changed = replay.replayEpoch?.let { adoptSessionReplayEpoch(sessionId, it, forceReset = epochMismatch) }
                    ?: replay.epoch?.let(::adoptGatewayReplayEpoch)
                    ?: false
                if (changed || epochMismatch || cursorAhead) {
                    if (!changed) {
                        if (epochMismatch) {
                            adoptSessionReplayEpoch(sessionId, resultEpoch, forceReset = true)
                        } else {
                            replayCursors.remove(sessionId)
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
            replay.events.forEach { event ->
                val expectedSession = event.sessionId == null || event.sessionId == sessionId
                val expectedTurn = checkpoint == null || event.turnId == turn.turnId
                if (expectedSession && expectedTurn) handleTurnEvent(c, event.copy(sessionId = sessionId))
            }
            replayed = true
            replay.openRequests.forEach { req ->
                if (req.method == RpcMethods.APPROVAL || req.method == RpcMethods.APPROVAL_REQUEST) {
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
            replayGeneration++
            listener.onReplayCursorReset(null)
        }
        return changed
    }

    private fun adoptSessionReplayEpoch(sessionId: String, epoch: String, forceReset: Boolean = false): Boolean {
        val cursor = replayCursors.get(sessionId)
        val knownEpoch = cursor?.epoch ?: gatewayReplayEpoch
        val changed = forceReset || (knownEpoch != null && knownEpoch != epoch)
        replayCursors.put(sessionId, ReplayCursor(if (changed) null else cursor?.seq, epoch))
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

    private fun respondToApproval(requestId: String, decision: ApprovalDecision, expected: ApprovalRequest?) {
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
        if (!pendingApprovals.remove(requestId, entry)) throw IllegalArgumentException("Approval $requestId was already answered")
        val frame = JsonRpcCodec.encodeResult(
            entry.rpcId,
            encode(ApprovalResultPayload.serializer(), ApprovalResultPayload(decision.toUpstreamChoice())),
        )
        if (!c.ws.send(frame)) {
            // Restore only while this socket is still live; once expireApprovals ran the entry is stale.
            synchronized(emitLock) {
                if (!c.lost && conn === c) pendingApprovals.putIfAbsent(requestId, entry)
            }
            throw GatewayException("Could not send approval result")
        }
        val request = entry.request
        synchronized(emitLock) {
            listener.onEvent(TurnEvent.ApprovalResolved(request.sessionId, request.turnId, requestId, decision))
        }
    }

    override suspend fun cancelTurn(sessionId: String) {
        rawCall(current(), RpcMethods.TURN_CANCEL, encode(TurnCancelParams.serializer(), TurnCancelParams(sessionId)), null)
    }

    private fun current(): Connection = conn?.takeIf { it.handshakeDone }
        ?: throw GatewayException("Not connected")

    private suspend fun <T> call(c: Connection, method: String, params: JsonElement?, serializer: KSerializer<T>): T {
        val result = rawCall(c, method, params, null)
        return try {
            json.decodeFromJsonElement(serializer, result ?: JsonNull)
        } catch (e: Exception) {
            throw GatewayException("Malformed $method result")
        }
    }

    private suspend fun rawCall(c: Connection, method: String, params: JsonElement?, inline: ((JsonElement?) -> Unit)?): JsonElement? {
        val id = nextId.getAndIncrement()
        val deferred = CompletableDeferred<JsonElement?>()
        c.pending[id] = Pending(deferred, inline)
        try {
            if (!c.ws.send(JsonRpcCodec.encodeRequest(id, method, params))) {
                throw GatewayException("Could not send $method: socket closed")
            }
            val outcome = withTimeoutOrNull(timings.requestTimeoutMs) {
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

    private fun ApprovalDecision.toUpstreamChoice(): String = when (this) {
        ApprovalDecision.ALLOW_ONCE -> "once"
        ApprovalDecision.ALWAYS_ALLOW_SESSION -> "session"
        ApprovalDecision.DECLINE -> "deny"
    }

    private fun <T> encode(serializer: KSerializer<T>, value: T): JsonElement = json.encodeToJsonElement(serializer, value)

    private fun <T> decodeOrNull(serializer: KSerializer<T>, element: JsonElement): T? =
        runCatching { json.decodeFromJsonElement(serializer, element) }.getOrNull()

    private fun redact(text: String): String = Redaction.redact(text, config.token, lastToken)

    private fun modelId(element: JsonElement): String? = when (element) {
        is JsonPrimitive -> element.contentOrNull
        is kotlinx.serialization.json.JsonObject -> (element["id"] as? JsonPrimitive)?.contentOrNull
        else -> null
    }

    private fun epochMs(element: JsonElement?): Long? {
        val p = element as? JsonPrimitive ?: return null
        val n = p.contentOrNull?.toDoubleOrNull() ?: return null
        // Values below 10^11 are seconds.
        return if (n < 1e11) (n * 1000).toLong() else n.toLong()
    }

    /** Test hook: whether [requestId] can still be answered. */
    internal fun hasPendingApproval(requestId: String): Boolean = pendingApprovals.containsKey(requestId)

    companion object {
        const val APPROVAL_EXPIRED = "Approval expired after reconnect"
        private const val CLOSE_TOO_BIG = 1009
        private const val CLOSE_POLICY = 1008

        /** Upgrade responses that suggest the WebSocket endpoint does not exist on this server. */
        val FALLBACK_CODES = setOf(400, 404, 405, 426, 501)

        /** Responses that mean the gateway rejected the credentials. Never fallback-eligible. */
        val AUTH_CODES = setOf(401, 403)
        private val JSON_MEDIA = "application/json".toMediaType()
    }
}
