package com.hermes.watch.protocol

import com.hermes.watch.protocol.dto.HealthResponse
import com.hermes.watch.protocol.rpc.JsonRpcCodec
import com.hermes.watch.protocol.transport.ClientIdentity
import com.hermes.watch.protocol.transport.GatewayTransport
import com.hermes.watch.protocol.transport.HttpSseTransport
import com.hermes.watch.protocol.transport.TransportLimits
import com.hermes.watch.protocol.transport.TransportListener
import com.hermes.watch.protocol.transport.TransportTimings
import com.hermes.watch.protocol.transport.WebSocketRpcTransport
import com.hermes.watch.protocol.transport.await
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.UUID
import java.util.concurrent.TimeUnit

/**
 * Default [HermesGatewayClient]. Tries the WebSocket transport first and falls back to HTTP/SSE when
 * the upgrade looks unsupported (HTTP 400, 404, 405, 426 or 501, or no `gateway.ready`). The
 * WebSocket dialect comes from [GatewayDialects], chosen by the version `/api/status` reports.
 *
 * A version gate runs around every connect. Before it, the client reads the public `/api/status` and
 * refuses a version outside [SupportedGateway]. After it, the client refuses a WebSocket protocol other
 * than [SupportedGateway.PROTOCOL], and checks the version the transport reported when `/api/status`
 * gave none. A refusal is a [GatewayException.Unsupported] and never falls back to HTTP/SSE.
 *
 * Every dependency that affects timing is injectable so tests are deterministic.
 */
class DefaultHermesGatewayClient(
    private val httpClient: OkHttpClient = defaultHttpClient(),
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val clock: () -> Long = System::currentTimeMillis,
    private val timings: TransportTimings = TransportTimings(),
    private val identity: ClientIdentity = ClientIdentity(),
    private val idGenerator: () -> String = { UUID.randomUUID().toString() },
    private val limits: TransportLimits = TransportLimits(),
) : HermesGatewayClient {

    private val _state = MutableStateFlow<ConnectionState>(ConnectionState.Disconnected)
    override val connectionState: StateFlow<ConnectionState> = _state.asStateFlow()

    private val _events = MutableSharedFlow<TurnEvent>(extraBufferCapacity = 512, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    override val events: SharedFlow<TurnEvent> = _events.asSharedFlow()

    private val _eventDeliveries = MutableSharedFlow<TurnEventDelivery>(
        replay = 512,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )
    private var eventOrdinal = 0L

    override val currentEventOrdinal: Long
        get() = synchronized(eventLock) { eventOrdinal }

    override val eventDeliveries: Flow<TurnEventDelivery> = flow {
        val after = synchronized(eventLock) { eventOrdinal }
        emitAll(eventDeliveriesFrom(after))
    }

    override fun eventDeliveriesFrom(afterOrdinal: Long): Flow<TurnEventDelivery> = flow {
        var expectedNext = afterOrdinal + 1
        _eventDeliveries.collect { delivery ->
            val ord = delivery.ordinal
            if (ord != null && ord <= afterOrdinal) return@collect
            val gapped = delivery.gapBefore || (ord != null && ord > expectedNext)
            if (ord != null) expectedNext = ord + 1
            emit(if (gapped && !delivery.gapBefore) delivery.copy(gapBefore = true) else delivery)
        }
    }

    private val _activeTurn = MutableStateFlow<TurnSnapshot?>(null)
    override val activeTurn: StateFlow<TurnSnapshot?> = _activeTurn.asStateFlow()

    private val connectMutex = Mutex()
    private val eventLock = Any()
    private val finishedTurns = LinkedHashSet<String>()

    @Volatile private var transport: GatewayTransport? = null
    @Volatile private var config: GatewayConfig? = null

    private val statusProbe = GatewayStatusProbe(httpClient, timings.handshakeTimeoutMs, ioDispatcher)

    /** The current connection's gate result, applied again to the Connected states of reconnects. */
    @Volatile private var gate: Gate? = null

    private class Gate(val compatibility: GatewayCompatibility, val authFlows: Set<String>)

    override fun wakeReconnect() {
        transport?.wakeReconnect()
    }

    override suspend fun connect(config: GatewayConfig): Result<ConnectionState.Connected> = connectMutex.withLock {
        closeTransport()
        this.config = config
        _state.value = ConnectionState.Connecting
        try {
            val connected = gatedOpen(config) { transport -> this.transport = transport }
            _state.value = connected
            Result.success(connected)
        } catch (e: CancellationException) {
            _state.value = ConnectionState.Disconnected
            throw e
        } catch (e: Exception) {
            transport = null
            val reason = Redaction.redact(e.message ?: e.javaClass.simpleName, config.token)
            _state.value = ConnectionState.Failed(
                reason,
                authRequired = e is AuthRequiredException,
                unsupportedGateway = e is GatewayException.Unsupported,
            )
            Result.failure(if (e is GatewayException) e else GatewayException(reason))
        }
    }

    /**
     * Runs the version gate around [openTransport] and returns the Connected state with the gate's
     * result and the gateway's features. Throws [GatewayException.Unsupported] before opening a
     * transport, or after closing the one it opened.
     */
    private suspend fun gatedOpen(
        config: GatewayConfig,
        listener: TransportListener? = null,
        install: (GatewayTransport) -> Unit,
    ): ConnectionState.Connected {
        val status = statusProbe.fetch(config.baseUrl)
        val announced = status?.version?.let(SupportedGateway::checkVersion)
        (announced as? GatewayCompatibility.Unsupported)?.let { throw it.toException() }
        val dialect = GatewayDialects.select(announced)
        var opened: GatewayTransport? = null
        val connected = openTransport(config, dialect, status?.authFlows.orEmpty(), listener) { transport ->
            opened = transport
            install(transport)
        }
        val compatibility = try {
            verify(connected, status)
        } catch (e: GatewayException.Unsupported) {
            opened?.close()
            throw e
        }
        val gate = Gate(compatibility, status?.authFlows.orEmpty())
        if (listener == null) this.gate = gate
        return withGate(connected, gate)
    }

    /** The post-connect half of the gate. Throws [GatewayException.Unsupported]. */
    private fun verify(connected: ConnectionState.Connected, status: GatewayStatus?): GatewayCompatibility {
        val reportedVersion = status?.version ?: connected.runtime.serverVersion
        if (connected.mode == TransportMode.WEBSOCKET_RPC) {
            SupportedGateway.checkProtocol(connected.runtime.protocol, reportedVersion)?.let { throw it.toException() }
        }
        val compatibility = SupportedGateway.checkVersion(reportedVersion)
        if (compatibility is GatewayCompatibility.Unsupported) throw compatibility.toException()
        return compatibility
    }

    private fun withGate(connected: ConnectionState.Connected, gate: Gate?): ConnectionState.Connected {
        if (gate == null) return connected
        val features = GatewayFeatures(
            authFlows = gate.authFlows,
            capabilities = connected.runtime.capabilities,
            approvals = connected.approvalsSupported,
            sessionAuthority = connected.features.sessionAuthority,
        )
        return connected.copy(compatibility = gate.compatibility, features = features)
    }

    /** Opens WebSocket in [dialect] first, then HTTP/SSE when allowed. [install] runs before the transport connects. */
    private suspend fun openTransport(
        config: GatewayConfig,
        dialect: GatewayDialect,
        authFlows: Set<String>,
        listener: TransportListener? = null,
        install: (GatewayTransport) -> Unit,
    ): ConnectionState.Connected {
        if (config.forceMode != TransportMode.HTTP_SSE) {
            // A gateway with native sign-in refuses the static token on /api/ws, so it is not sent once the
            // profile's native sign-in has ended; the user is asked to sign in again instead.
            if (config.nativeSignInEnded && config.credentials == null && GatewayFeatures.AUTH_FLOW_NATIVE_PKCE in authFlows) {
                throw AuthRequiredException(NATIVE_SIGN_IN_ENDED)
            }
            val wsListener = listener ?: BoundListener()
            val ws = WebSocketRpcTransport(config, httpClient, scope, wsListener, timings, identity, limits, dialect, ioDispatcher)
            (wsListener as? BoundListener)?.bound = ws
            install(ws)
            try {
                return ws.connect()
            } catch (e: GatewayException) {
                ws.close()
                // Rejected credentials are never a reason to try HTTP/SSE.
                if (config.forceMode == TransportMode.WEBSOCKET_RPC || e.authFailed || !e.fallbackEligible) throw e
            }
        }
        val httpListener = listener ?: BoundListener()
        val http = HttpSseTransport(config, httpClient, scope, httpListener, ioDispatcher, idGenerator, limits)
        (httpListener as? BoundListener)?.bound = http
        install(http)
        return http.connect()
    }

    /** Forwards callbacks only while [bound] is the client's current transport, so a stale socket cannot leak events. */
    private inner class BoundListener : TransportListener {
        @Volatile var bound: GatewayTransport? = null

        override fun onEvent(event: TurnEvent) {
            if (bound != null && transport === bound) dispatchEvent(event)
        }

        override fun onReplayCursorReset(sessionId: String?) {
            synchronized(eventLock) {
                if (bound == null || transport !== bound) return
                val turn = _activeTurn.value ?: return
                if (sessionId == null || sessionId == turn.sessionId) {
                    _activeTurn.value = turn.copy(lastSeq = null)
                }
            }
        }

        override fun onStateChanged(state: ConnectionState) {
            if (bound != null && transport === bound) {
                _state.value = if (state is ConnectionState.Connected) withGate(state, gate) else state
            }
        }
    }

    private fun dispatchEvent(event: TurnEvent) {
        synchronized(eventLock) {
            val turnKey = event.turnId
            if (turnKey != null && turnKey in finishedTurns) return
            if (turnKey != null && (event is TurnEvent.TurnCompleted ||
                    event is TurnEvent.TurnFailed && !event.replayUnavailable)
            ) {
                finishedTurns += turnKey
                if (finishedTurns.size > 64) finishedTurns.remove(finishedTurns.first())
            }
            _events.tryEmit(event)
            _eventDeliveries.tryEmit(TurnEventDelivery(event, ++eventOrdinal))
            _activeTurn.value = TurnAssembler.reduce(_activeTurn.value, event)
        }
    }

    override suspend fun disconnect() {
        connectMutex.withLock {
            closeTransport()
            _state.value = ConnectionState.Disconnected
        }
    }

    private suspend fun closeTransport() {
        val t = transport
        transport = null
        gate = null
        t?.close()
    }

    override suspend fun healthCheck(config: GatewayConfig): HealthResult {
        val started = clock()
        val health = try {
            val request = Request.Builder().url(GatewayUrls.httpUrl(config.baseUrl, "/health")).get().build()
            withContext(ioDispatcher) {
                httpClient.newCall(request).await().use { response ->
                    if (!response.isSuccessful) {
                        return@withContext null to HealthResult(false, null, null, null, "Health check failed with HTTP ${response.code}")
                    }
                    val parsed = runCatching {
                        JsonRpcCodec.json.decodeFromString(HealthResponse.serializer(), response.body.string())
                    }.getOrDefault(HealthResponse())
                    parsed to null
                }
            }.let { (parsed, failure) ->
                if (failure != null) return failure
                parsed!!
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return HealthResult(false, null, null, null, Redaction.redact(e.message ?: "Unreachable", config.token))
        }
        val latency = clock() - started
        val noop = object : TransportListener {
            override fun onEvent(event: TurnEvent) = Unit
            override fun onStateChanged(state: ConnectionState) = Unit
        }
        var probe: GatewayTransport? = null
        return try {
            val connected = gatedOpen(config, noop) { probe = it }
            HealthResult(
                ok = true,
                mode = connected.mode,
                latencyMs = latency,
                serverVersion = connected.compatibility?.serverVersion ?: connected.runtime.serverVersion ?: health.version,
                message = "OK",
                warning = connected.warning,
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: GatewayException.Unsupported) {
            HealthResult(false, null, latency, e.serverVersion ?: health.version, e.message ?: "Unsupported gateway")
        } catch (e: Exception) {
            HealthResult(
                ok = false,
                mode = null,
                latencyMs = latency,
                serverVersion = health.version,
                message = Redaction.redact(e.message ?: "Handshake failed", config.token),
            )
        } finally {
            probe?.close()
        }
    }

    override suspend fun describeRuntime(): RuntimeInfo = requireTransport().describeRuntime()

    override suspend fun listSessions(limit: Int): List<SessionSummary> = requireTransport().listSessions(limit)

    override suspend fun getTranscript(sessionId: String): SessionTranscript =
        requireTransport().getTranscript(sessionId)

    override suspend fun createSession(title: String?): String = requireTransport().createSession(title)

    override suspend fun submitPrompt(sessionId: String, text: String, model: String?): String =
        requireTransport().submitPrompt(sessionId, text, model ?: config?.model)

    override suspend fun submitPromptWithImages(
        sessionId: String,
        text: String,
        images: List<StagedImage>,
        model: String?,
    ): String = requireTransport().submitPromptWithImages(sessionId, text, images, model)

    override suspend fun resumeSession(sessionId: String) = requireTransport().resumeSession(sessionId)

    override suspend fun resumeTurn(sessionId: String, turnId: String, cursor: TurnCursor?): Boolean {
        synchronized(eventLock) { finishedTurns.remove(turnId) }
        return requireTransport().resumeTurn(sessionId, turnId, cursor)
    }

    override suspend fun respondToApproval(requestId: String, decision: ApprovalDecision) =
        requireTransport().respondToApproval(requestId, decision)

    override suspend fun respondToApproval(request: ApprovalRequest, decision: ApprovalDecision) =
        requireTransport().respondToApproval(request, decision)

    override suspend fun cancelTurn(sessionId: String) = requireTransport().cancelTurn(sessionId)

    override suspend fun listProjects(): GatewayOpResult<List<GatewayProject>> = projectOperation { it.listProjects() }

    override suspend fun projectSessions(projectId: String): GatewayOpResult<List<ProjectSession>> =
        projectOperation { it.projectSessions(projectId) }

    override suspend fun createScopedSession(projectId: String, cwd: String, cwdExplicit: Boolean): GatewayOpResult<String> =
        projectOperation { it.createScopedSession(projectId, cwd, cwdExplicit) }

    override suspend fun rename(sessionId: String, title: String, expectedRevision: Long, requestId: String): GatewayMutationResult =
        transport?.rename(sessionId, title, expectedRevision, requestId) ?: GatewayMutationResult.Failed("Not connected")

    override suspend fun setArchived(sessionId: String, archived: Boolean, expectedRevision: Long, requestId: String): GatewayMutationResult =
        transport?.setArchived(sessionId, archived, expectedRevision, requestId) ?: GatewayMutationResult.Failed("Not connected")

    override suspend fun listRoutines(): GatewayOpResult<List<GatewayRoutine>> = projectOperation { it.listRoutines() }

    override suspend fun pauseRoutine(jobId: String): GatewayOpResult<GatewayRoutine> = projectOperation { it.pauseRoutine(jobId) }

    override suspend fun resumeRoutine(jobId: String): GatewayOpResult<GatewayRoutine> = projectOperation { it.resumeRoutine(jobId) }

    override suspend fun removeRoutine(jobId: String): GatewayOpResult<Unit> = projectOperation { it.removeRoutine(jobId) }

    override suspend fun attachDocument(
        sessionId: String,
        name: String,
        mimeType: String?,
        bytes: ByteArray,
    ): GatewayOpResult<StagedDocument> = projectOperation { it.attachDocument(sessionId, name, mimeType, bytes) }

    override suspend fun attachImage(sessionId: String, name: String, bytes: ByteArray): GatewayOpResult<StagedImage> =
        projectOperation { it.attachImage(sessionId, name, bytes) }

    override suspend fun listSkills(): GatewayOpResult<List<GatewaySkill>> = projectOperation { it.listSkills() }

    override suspend fun listConnectors(sessionId: String): GatewayOpResult<SessionConnectorStatus> =
        projectOperation { it.listConnectors(sessionId) }

    private suspend fun <T> projectOperation(
        invoke: suspend (GatewayTransport) -> GatewayOpResult<T>,
    ): GatewayOpResult<T> = transport?.let { invoke(it) } ?: GatewayOpResult.Failed("Not connected")

    private fun requireTransport(): GatewayTransport = transport ?: throw IllegalStateException("Not connected")

    companion object {
        /** The connect error when the static token is held back after the profile's native sign-in ended. */
        const val NATIVE_SIGN_IN_ENDED = "Session ended. Sign in again."

        fun defaultHttpClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .pingInterval(20, TimeUnit.SECONDS)
            .build()
    }
}
