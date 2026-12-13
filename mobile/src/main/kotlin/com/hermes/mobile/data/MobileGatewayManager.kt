package com.hermes.mobile.data

import com.hermes.watch.protocol.ApprovalDecision
import com.hermes.watch.protocol.ConnectionState
import com.hermes.watch.protocol.GatewayConfig
import com.hermes.watch.protocol.HealthResult
import com.hermes.watch.protocol.HermesGatewayClient
import com.hermes.watch.protocol.RuntimeInfo
import com.hermes.watch.protocol.SessionSummary
import com.hermes.watch.protocol.SessionTranscript
import com.hermes.watch.protocol.TurnCursor
import com.hermes.watch.protocol.TurnEvent
import com.hermes.watch.protocol.TurnEventDelivery
import com.hermes.watch.protocol.TurnSnapshot
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.buffer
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
    suspend fun resumeTurn(sessionId: String, turnId: String, cursor: TurnCursor?): Boolean = false
    suspend fun respondToApproval(requestId: String, decision: ApprovalDecision)
    suspend fun cancelTurn(sessionId: String)
}

@OptIn(ExperimentalCoroutinesApi::class)
class MobileGatewayManager(
    private val configStore: MobileConfigRepository,
    private val realClient: HermesGatewayClient,
    private val newRealClient: () -> HermesGatewayClient,
    private val demoClient: HermesGatewayClient,
    scope: CoroutineScope,
) : MobileGateway {
    private data class ProfileClient(
        val profile: GatewayProfileScope,
        val client: HermesGatewayClient,
        val baselineOrdinal: Long = client.currentEventOrdinal,
    )

    private val activeClient = MutableStateFlow<ProfileClient?>(null)
    private val connectMutex = Mutex()
    private var connectedConfig: GatewayConfig? = null

    override val isDemoMode: StateFlow<Boolean> =
        configStore.settings.map { it.demoMode }.stateIn(scope, SharingStarted.Eagerly, false)

    override val connectionState: StateFlow<ConnectionState> =
        activeClient.flatMapLatest { it?.client?.connectionState ?: flowOf(ConnectionState.Disconnected) }
            .stateIn(scope, SharingStarted.Eagerly, ConnectionState.Disconnected)

    override val events: SharedFlow<TurnEvent> =
        activeClient.flatMapLatest { it?.client?.events ?: emptyFlow() }
            .buffer(0).shareIn(scope, SharingStarted.Eagerly, replay = 0)

    override val activeTurn: StateFlow<TurnSnapshot?> =
        activeClient.flatMapLatest { it?.client?.activeTurn ?: flowOf(null) }
            .stateIn(scope, SharingStarted.Eagerly, null)

    init {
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
        connectionResult { connect() }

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

    private suspend fun connect(reconnect: Boolean = false): Pair<HermesGatewayClient, ConnectionState.Connected> {
        val expected = currentCoroutineContext()[GatewayProfileScope]
        val client = connectMutex.withLock {
            val settings = configStore.settings.first()
            val profile = settings.gatewayScope()
            check(expected == null || expected == profile) { "The gateway profile changed" }
            val config = if (profile.demo) {
                GatewayConfig(baseUrl = "https://demo.hermes.local")
            } else {
                val url = profile.gatewayUrl?.takeIf { it.isNotBlank() }
                    ?: error("Configure a gateway URL in the Watch tab first")
                GatewayConfig(
                    baseUrl = url,
                    token = configStore.readToken(profile.profileId),
                    ticketEndpoint = profile.ticketEndpoint,
                    model = settings.activeProfile?.modelOverride,
                )
            }
            check(configStore.settings.first().gatewayScope() == profile) { "The gateway profile changed" }

            if (activeClient.value?.profile != profile) disconnect()
            val bound = activeClient.value ?: ProfileClient(
                profile, if (profile.demo) demoClient else newRealClient(),
            ).also { activeClient.value = it }
            val state = bound.client.connectionState.value
            if (reconnect || config != connectedConfig || state is ConnectionState.Disconnected || state is ConnectionState.Failed) {
                connectedConfig = null
                if (reconnect) bound.client.disconnect()
                val connected = bound.client.connect(config).getOrThrow()
                connectedConfig = config
                return bound.client to connected
            }
            bound
        }
        // An open WebSocket handles its own reconnect and replay. Wait outside the connection lock.
        val connected = client.client.connectionState.first {
            it is ConnectionState.Connected || it is ConnectionState.Failed || it is ConnectionState.Disconnected
        }
        check(connected is ConnectionState.Connected) { "The gateway is disconnected" }
        check(activeClient.value === client) { "The gateway profile changed" }
        return client.client to connected
    }

    private suspend fun disconnect() {
        val old = activeClient.value
        activeClient.value = null
        connectedConfig = null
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

    override suspend fun respondToApproval(requestId: String, decision: ApprovalDecision) {
        currentClient().respondToApproval(requestId, decision)
    }

    override suspend fun cancelTurn(sessionId: String) {
        currentClient().cancelTurn(sessionId)
    }

    private suspend fun currentClient(): HermesGatewayClient {
        val bound = activeClient.value ?: error("The gateway is disconnected")
        val expected = currentCoroutineContext()[GatewayProfileScope] ?: configStore.settings.first().gatewayScope()
        check(bound.profile == expected) { "The gateway profile changed" }
        return bound.client
    }
}

internal suspend fun <T> GatewayProfileScope?.runForProfile(block: suspend () -> T): T =
    if (this == null) block() else withContext(this) { block() }
