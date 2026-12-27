package com.hermes.mobile.data

import com.hermes.mobile.auth.GatewayCredentialProvider
import com.hermes.watch.protocol.ApprovalDecision
import com.hermes.watch.protocol.ApprovalRequest
import com.hermes.watch.protocol.AuthRequiredException
import com.hermes.watch.protocol.ConnectionState
import com.hermes.watch.protocol.GatewayConfig
import com.hermes.watch.protocol.GatewayException
import com.hermes.watch.protocol.HealthResult
import com.hermes.watch.protocol.GatewayMutationResult
import com.hermes.watch.protocol.GatewayOpResult
import com.hermes.watch.protocol.GatewayProject
import com.hermes.watch.protocol.GatewayRoutine
import com.hermes.watch.protocol.GatewaySkill
import com.hermes.watch.protocol.HermesGatewayClient
import com.hermes.watch.protocol.ProjectOperations
import com.hermes.watch.protocol.ProjectSession
import com.hermes.watch.protocol.SessionConnectorStatus
import com.hermes.watch.protocol.Redaction
import com.hermes.watch.protocol.RuntimeInfo
import com.hermes.watch.protocol.SessionSummary
import com.hermes.watch.protocol.SessionTranscript
import com.hermes.watch.protocol.StagedDocument
import com.hermes.watch.protocol.StagedImage
import com.hermes.watch.protocol.TurnCursor
import com.hermes.watch.protocol.TurnEvent
import com.hermes.watch.protocol.TurnEventDelivery
import com.hermes.watch.protocol.TurnSnapshot
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.buffer
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.shareIn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

data class GatewayProfileScope(
    val demo: Boolean,
    val profileId: String?,
    val gatewayUrl: String?,
    val ticketEndpoint: String?,
) : AbstractCoroutineContextElement(Key) {
    val cacheId: String? get() = if (demo) null else profileId

    companion object Key : CoroutineContext.Key<GatewayProfileScope>
}

fun MobileSettingsState.gatewayScope(): GatewayProfileScope {
    val profile = activeProfile.takeUnless { demoMode }
    return GatewayProfileScope(demoMode, profile?.id, profile?.gatewayUrl, profile?.ticketEndpoint)
}

interface MobileGateway {
    val connectionState: StateFlow<ConnectionState>
    val events: SharedFlow<TurnEvent>
    val activeTurn: StateFlow<TurnSnapshot?>
    val isDemoMode: StateFlow<Boolean>

    fun eventsFor(profile: GatewayProfileScope): Flow<TurnEventDelivery> = events.map { TurnEventDelivery(it) }

    suspend fun ensureConnected(): Result<ConnectionState.Connected>
    suspend fun reconnectActiveProfile(): Result<ConnectionState.Connected>
    suspend fun healthCheck(config: GatewayConfig): HealthResult
    suspend fun describeRuntime(): RuntimeInfo
    suspend fun listSessions(limit: Int = 20): List<SessionSummary>
    suspend fun getTranscript(sessionId: String): SessionTranscript
    suspend fun createSession(title: String? = null): String
    suspend fun submitPrompt(sessionId: String, text: String, model: String? = null): String
    suspend fun resumeSession(sessionId: String)
    suspend fun resumeTurn(sessionId: String, turnId: String, cursor: TurnCursor?): Boolean = false
    suspend fun respondToApproval(requestId: String, decision: ApprovalDecision)
    suspend fun respondToApproval(request: ApprovalRequest, decision: ApprovalDecision) =
        respondToApproval(request.requestId, decision)
    suspend fun cancelTurn(sessionId: String)
    fun turnCanceller(): suspend (String) -> Unit = ::cancelTurn
    fun isConnected(): Boolean = connectionState.value is ConnectionState.Connected
    fun notificationRedactor(): (String) -> String = { Redaction.redact(it) }
}

@OptIn(ExperimentalCoroutinesApi::class)
class MobileGatewayManager(
    private val configStore: MobileConfigRepository,
    private val realClient: HermesGatewayClient,
    private val newRealClient: () -> HermesGatewayClient,
    private val demoClient: HermesGatewayClient,
    private val scope: CoroutineScope,
    /** Native sign-in grants. A profile with a grant connects with it instead of its static token. */
    private val credentials: GatewayCredentialProvider = GatewayCredentialProvider.NONE,
    private val isTurnActive: () -> Boolean = { false },
    private val idleDisconnectGraceMs: Long = DEFAULT_IDLE_DISCONNECT_GRACE_MS,
) : MobileGateway, ProjectOperations, MobileRoutines, MobileAttachments, MobileSkills, MobileConnectors {
    constructor(
        configStore: MobileConfigRepository,
        realClient: HermesGatewayClient,
        demoClient: HermesGatewayClient,
        scope: CoroutineScope,
    ) : this(configStore, realClient, { realClient }, demoClient, scope)

    private data class ProfileClient(
        val profile: GatewayProfileScope,
        val client: HermesGatewayClient,
        val baselineOrdinal: Long = client.currentEventOrdinal,
        val generation: Long = 0L,
    )

    private val activeClient = MutableStateFlow<ProfileClient?>(null)
    private val connectMutex = Mutex()
    private var connectedConfig: GatewayConfig? = null
    @Volatile private var connectedToken: String? = null
    @Volatile private var connectionGeneration = 0L
    private val lifecycleLock = Any()
    @Volatile private var inForeground = true
    @Volatile private var disconnectedForIdle = false
    private var idleDisconnectJob: Job? = null

    /** True while the app is visible or a turn is running in the foreground service. */
    val shouldAutoReconnectOnNetwork: Boolean
        get() = inForeground || isTurnActive()

    /**
     * Tracks foreground visibility so an idle background WebSocket does not keep OkHttp's
     * periodic ping waking the radio indefinitely. Active turns stay connected.
     */
    fun setForeground(foreground: Boolean) {
        if (foreground) {
            val shouldCheckReconnect = synchronized(lifecycleLock) {
                inForeground = true
                val hadPendingJob = idleDisconnectJob != null
                idleDisconnectJob?.cancel()
                idleDisconnectJob = null
                hadPendingJob || disconnectedForIdle
            }
            if (shouldCheckReconnect) {
                scope.launch {
                    val needsReconnect = connectMutex.withLock {
                        if (!inForeground || !disconnectedForIdle) {
                            false
                        } else {
                            disconnectedForIdle = false
                            true
                        }
                    }
                    if (needsReconnect) {
                        val settings = configStore.settings.first()
                        if (inForeground && !settings.demoMode && !settings.activeProfile?.gatewayUrl.isNullOrBlank()) {
                            ensureConnected()
                        }
                    }
                }
            }
        } else {
            synchronized(lifecycleLock) {
                inForeground = false
                idleDisconnectJob?.cancel()
                idleDisconnectJob = scope.launch {
                    delay(idleDisconnectGraceMs)
                    if (inForeground || isTurnActive()) return@launch
                    connectMutex.withLock {
                        if (inForeground || isTurnActive()) return@withLock
                        if (activeClient.value != null) {
                            disconnectedForIdle = true
                            withContext(NonCancellable) { disconnect() }
                        }
                    }
                }
            }
        }
    }

    /** The connection generation whose connect the gateway refused after it ended the profile's sign-in. */
    private val sessionEndedGeneration = MutableStateFlow<Long?>(null)

    override val isDemoMode: StateFlow<Boolean> =
        configStore.settings.map { it.demoMode }.stateIn(scope, SharingStarted.Eagerly, false)

    override val connectionState: StateFlow<ConnectionState> =
        activeClient.flatMapLatest { bound ->
            bound?.client?.connectionState?.combine(sessionEndedGeneration) { state, ended ->
                if (state is ConnectionState.Failed && (state.authRequired || ended == bound.generation)) SESSION_ENDED else state
            } ?: flowOf(ConnectionState.Disconnected)
        }.stateIn(scope, SharingStarted.Eagerly, ConnectionState.Disconnected)

    override val events: SharedFlow<TurnEvent> =
        activeClient.flatMapLatest { it?.client?.events ?: emptyFlow() }
            .buffer(0).shareIn(scope, SharingStarted.Eagerly, replay = 0)

    override val activeTurn: StateFlow<TurnSnapshot?> =
        activeClient.flatMapLatest { it?.client?.activeTurn ?: flowOf(null) }
            .stateIn(scope, SharingStarted.Eagerly, null)

    override val routineAccess: Flow<RoutineAccess?> =
        combine(
            configStore.settings.map { it.gatewayScope() }.distinctUntilChanged(),
            activeClient.flatMapLatest { bound ->
                bound?.client?.connectionState?.map { routineAccessFor(bound.profile, bound.generation, it) }
                    ?: flowOf(null)
            },
            // The old client is closed a moment after the settings change, so compare the two.
        ) { selected, access -> access?.takeIf { it.profile == selected } }.distinctUntilChanged()

    override val attachmentAccess: Flow<AttachmentAccess?> =
        combine(
            configStore.settings.map { it.gatewayScope() }.distinctUntilChanged(),
            activeClient.flatMapLatest { bound ->
                bound?.client?.connectionState?.map { attachmentAccessFor(bound.profile, bound.generation, it) }
                    ?: flowOf(null)
            },
        ) { selected, access -> access?.takeIf { it.profile == selected } }.distinctUntilChanged()

    override val skillAccess: Flow<SkillAccess?> =
        combine(
            configStore.settings.map { it.gatewayScope() }.distinctUntilChanged(),
            activeClient.flatMapLatest { bound ->
                bound?.client?.connectionState?.map { skillAccessFor(bound.profile, bound.generation, it) }
                    ?: flowOf(null)
            },
        ) { selected, access -> access?.takeIf { it.profile == selected } }.distinctUntilChanged()

    override val connectorAccess: Flow<ConnectorAccess?> =
        combine(
            configStore.settings.map { it.gatewayScope() }.distinctUntilChanged(),
            activeClient.flatMapLatest { bound ->
                bound?.client?.connectionState?.map { connectorAccessFor(bound.profile, bound.generation, it) }
                    ?: flowOf(null)
            },
        ) { selected, access -> access?.takeIf { it.profile == selected } }.distinctUntilChanged()

    init {
        scope.launch {
            // A refused grant (AuthRequired) means the profile must sign in again.
            activeClient.flatMapLatest { bound ->
                bound?.client?.connectionState?.map { bound to it } ?: emptyFlow()
            }.collect { (bound, state) ->
                // Once the refused client connects again, its later failures are its own.
                if (state is ConnectionState.Connected) sessionEndedGeneration.compareAndSet(bound.generation, null)
                val profile = bound.profile
                val profileId = profile.profileId
                if (!profile.demo && profileId != null && state is ConnectionState.Failed && state.authRequired) {
                    credentials.onAuthRequired(profileId)
                }
            }
        }
        scope.launch {
            configStore.settings.map { it.gatewayScope() }.distinctUntilChanged().collect {
                connectMutex.withLock {
                    // Recheck after acquiring the lock. A network call may have switched profiles first.
                    if (activeClient.value?.profile != configStore.settings.first().gatewayScope()) {
                        disconnect()
                    }
                }
            }
        }
    }

    override fun eventsFor(profile: GatewayProfileScope): Flow<TurnEventDelivery> {
        val initialClient = activeClient.value?.takeIf { it.profile == profile }
        val initialOrdinal = initialClient?.client?.currentEventOrdinal ?: 0L
        return activeClient.flatMapLatest { bound ->
            if (bound?.profile != profile) {
                emptyFlow()
            } else {
                val after = if (bound === initialClient) initialOrdinal else bound.baselineOrdinal
                bound.client.eventDeliveriesFrom(after)
            }
        }.buffer(0)
    }

    override suspend fun ensureConnected(): Result<ConnectionState.Connected> =
        connectionResult { connect(wakeReconnect = true) }

    override suspend fun reconnectActiveProfile(): Result<ConnectionState.Connected> =
        connectionResult { connect(reconnect = true) }

    private suspend fun connectionResult(
        open: suspend () -> Pair<HermesGatewayClient, ConnectionState.Connected>,
    ): Result<ConnectionState.Connected> = try {
        Result.success(open().second)
    } catch (e: kotlinx.coroutines.CancellationException) {
        throw e
    } catch (e: Exception) {
        Result.failure(e)
    }

    private suspend fun connect(
        reconnect: Boolean = false,
        wakeReconnect: Boolean = false,
    ): Pair<HermesGatewayClient, ConnectionState.Connected> {
        val expected = currentCoroutineContext()[GatewayProfileScope]
        val client = connectMutex.withLock {
            val settings = configStore.settings.first()
            val profile = settings.gatewayScope()
            check(expected == null || expected == profile) { "The gateway profile changed" }
            val config = if (profile.demo) {
                GatewayConfig(baseUrl = "https://demo.hermes.local")
            } else {
                val url = profile.gatewayUrl?.takeIf { it.isNotBlank() }
                    ?: error("Configure a gateway URL in Settings first")
                val grant = credentials.credentialsFor(profile.profileId, url)
                GatewayConfig(
                    baseUrl = url,
                    // Kept with a grant too: the HTTP/SSE API server only takes a static API key.
                    token = configStore.readToken(profile.profileId),
                    ticketEndpoint = profile.ticketEndpoint,
                    model = settings.activeProfile?.modelOverride,
                    credentials = grant,
                    // Once a native sign-in ended, the client holds the static key back from /api/ws. Decided from
                    // the grant resolved above plus the history, so the two cannot disagree.
                    nativeSignInEnded = grant == null && profile.profileId?.let { credentials.hasNativeGrantHistory(it) } == true,
                )
            }
            check(configStore.settings.first().gatewayScope() == profile) { "The gateway profile changed" }

            if (activeClient.value?.profile != profile) disconnect()
            val bound = activeClient.value ?: ProfileClient(
                profile = profile,
                client = if (profile.demo) demoClient else newRealClient(),
                generation = ++connectionGeneration,
            ).also { activeClient.value = it }
            val state = bound.client.connectionState.value
            if (reconnect || config != connectedConfig || state is ConnectionState.Disconnected || state is ConnectionState.Failed) {
                connectedConfig = null
                connectedToken = null
                val updated = bound.copy(generation = ++connectionGeneration)
                activeClient.value = updated
                if (reconnect) updated.client.disconnect()
                // Asked before the connect, so a refusal is relabelled as soon as connect returns.
                val signInEnded = !profile.demo &&
                    (config.nativeSignInEnded || profile.profileId?.let { credentials.signInRequired(it) } == true)
                val connected = updated.client.connect(config).getOrElse { throw sessionEndedOr(updated, it, signInEnded) }
                connectedConfig = config
                connectedToken = config.token
                disconnectedForIdle = false
                return updated.client to connected
            }
            if (wakeReconnect && state is ConnectionState.Reconnecting) bound.client.wakeReconnect()
            bound
        }
        // An open WebSocket handles its own reconnect and replay. Wait outside the connection lock.
        val connected = client.client.connectionState.first {
            it is ConnectionState.Connected || it is ConnectionState.Failed || it is ConnectionState.Disconnected
        }
        check(activeClient.value?.client === client.client) { "The gateway profile changed" }
        if (connected is ConnectionState.Failed && connected.authRequired) throw AuthRequiredException(SESSION_ENDED.reason)
        check(connected is ConnectionState.Connected) { "The gateway is disconnected" }
        return client.client to connected
    }

    /** The first refresh can end the session even if it was valid when connect started. */
    private fun sessionEndedOr(bound: ProfileClient, error: Throwable, signInEnded: Boolean): Throwable {
        if (error !is GatewayException || !error.authFailed) return error
        if (!signInEnded && error !is AuthRequiredException) return error
        sessionEndedGeneration.value = bound.generation
        return AuthRequiredException(SESSION_ENDED.reason)
    }

    /** Caller must hold [connectMutex]. */
    private suspend fun disconnect() {
        val old = activeClient.value
        activeClient.value = null
        connectedConfig = null
        connectedToken = null
        connectionGeneration++
        old?.client?.disconnect()
    }

    override suspend fun healthCheck(config: GatewayConfig): HealthResult =
        if (isDemoMode.value) demoClient.healthCheck(config) else realClient.healthCheck(config)

    override suspend fun describeRuntime(): RuntimeInfo = connect().first.describeRuntime()

    override suspend fun listSessions(limit: Int): List<SessionSummary> = connect().first.listSessions(limit)

    override suspend fun getTranscript(sessionId: String): SessionTranscript = connect().first.getTranscript(sessionId)

    override suspend fun createSession(title: String?): String = connect().first.createSession(title)

    override suspend fun submitPrompt(sessionId: String, text: String, model: String?): String =
        connect().first.submitPrompt(sessionId, text, model)

    override suspend fun resumeTurn(sessionId: String, turnId: String, cursor: TurnCursor?): Boolean =
        connect().first.resumeTurn(sessionId, turnId, cursor)

    override suspend fun resumeSession(sessionId: String) =
        connect().first.resumeSession(sessionId)

    override suspend fun respondToApproval(requestId: String, decision: ApprovalDecision) {
        currentClient().respondToApproval(requestId, decision)
    }

    override suspend fun respondToApproval(request: ApprovalRequest, decision: ApprovalDecision) {
        currentClient().respondToApproval(request, decision)
    }

    override fun turnCanceller(): suspend (String) -> Unit {
        val bound = activeClient.value ?: return {}
        val generation = bound.generation
        return { sessionId ->
            if (activeClient.value?.let { it.client === bound.client && it.generation == generation } == true) {
                bound.client.cancelTurn(sessionId)
            }
        }
    }

    override fun isConnected(): Boolean = activeClient.value?.client?.connectionState?.value is ConnectionState.Connected

    override fun notificationRedactor(): (String) -> String {
        val token = connectedToken?.takeIf { it.isNotEmpty() }
        return { text -> Redaction.redact(token?.let { text.replace(it, Redaction.MASK) } ?: text) }
    }

    override suspend fun cancelTurn(sessionId: String) {
        currentClient().cancelTurn(sessionId)
    }

    override suspend fun listProjects(): GatewayOpResult<List<GatewayProject>> =
        connect().first.listProjects()

    override suspend fun projectSessions(projectId: String): GatewayOpResult<List<ProjectSession>> =
        connect().first.projectSessions(projectId)

    override suspend fun createScopedSession(
        projectId: String,
        cwd: String,
        cwdExplicit: Boolean,
    ): GatewayOpResult<String> =
        connect().first.createScopedSession(projectId, cwd, cwdExplicit)

    override suspend fun rename(
        sessionId: String,
        title: String,
        expectedRevision: Long,
        requestId: String,
    ): GatewayMutationResult = projectMutation {
        it.rename(sessionId, title, expectedRevision, requestId)
    }

    override suspend fun setArchived(
        sessionId: String,
        archived: Boolean,
        expectedRevision: Long,
        requestId: String,
    ): GatewayMutationResult = projectMutation {
        it.setArchived(sessionId, archived, expectedRevision, requestId)
    }

    override suspend fun listRoutines(): GatewayOpResult<List<GatewayRoutine>> = optionalOperation { it.listRoutines() }

    override suspend fun pauseRoutine(jobId: String): GatewayOpResult<GatewayRoutine> =
        optionalOperation { it.pauseRoutine(jobId) }

    override suspend fun resumeRoutine(jobId: String): GatewayOpResult<GatewayRoutine> =
        optionalOperation { it.resumeRoutine(jobId) }

    override suspend fun removeRoutine(jobId: String): GatewayOpResult<Unit> = optionalOperation { it.removeRoutine(jobId) }

    override suspend fun attachDocument(
        sessionId: String,
        name: String,
        mimeType: String?,
        bytes: ByteArray,
    ): GatewayOpResult<StagedDocument> = optionalOperation { it.attachDocument(sessionId, name, mimeType, bytes) }

    override suspend fun attachImage(sessionId: String, name: String, bytes: ByteArray): GatewayOpResult<StagedImage> =
        optionalOperation { it.attachImage(sessionId, name, bytes) }

    override suspend fun listSkills(): GatewayOpResult<List<GatewaySkill>> = optionalOperation { it.listSkills() }

    override suspend fun listConnectors(sessionId: String): GatewayOpResult<SessionConnectorStatus> =
        optionalOperation { it.listConnectors(sessionId) }

    override suspend fun submitPromptWithImages(sessionId: String, text: String, images: List<StagedImage>): String =
        connect().first.submitPromptWithImages(sessionId, text, images)

    private suspend fun <T> optionalOperation(
        invoke: suspend (HermesGatewayClient) -> GatewayOpResult<T>,
    ): GatewayOpResult<T> {
        val client = try {
            currentClient()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return GatewayOpResult.Failed(e.message ?: "Not connected")
        }
        return invoke(client)
    }

    private suspend fun projectMutation(
        invoke: suspend (HermesGatewayClient) -> GatewayMutationResult,
    ): GatewayMutationResult {
        val client = try {
            currentClient()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return GatewayMutationResult.Failed(e.message ?: "Not connected")
        }
        return invoke(client)
    }

    private suspend fun currentClient(): HermesGatewayClient {
        val bound = activeClient.value ?: error("The gateway is disconnected")
        val expected = currentCoroutineContext()[GatewayProfileScope] ?: configStore.settings.first().gatewayScope()
        check(bound.profile == expected) { "The gateway profile changed" }
        return bound.client
    }

    companion object {
        /** Grace window before closing an idle background WebSocket to save battery. */
        const val DEFAULT_IDLE_DISCONNECT_GRACE_MS = 15_000L

        /** What chat shows when the gateway refuses a profile whose sign-in it ended. */
        val SESSION_ENDED = ConnectionState.Failed("Session ended. Sign in again in Settings.", authRequired = true)
    }
}

internal suspend fun <T> GatewayProfileScope?.runForProfile(block: suspend () -> T): T =
    if (this == null) block() else withContext(this) { block() }
