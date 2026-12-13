package com.hermes.mobile.data

import com.hermes.watch.protocol.ApprovalDecision
import com.hermes.watch.protocol.ApprovalRequest
import com.hermes.watch.protocol.ConnectionState
import com.hermes.watch.protocol.GatewayConfig
import com.hermes.watch.protocol.HealthResult
import com.hermes.watch.protocol.HermesGatewayClient
import com.hermes.watch.protocol.Redaction
import com.hermes.watch.protocol.RuntimeInfo
import com.hermes.watch.protocol.SessionSummary
import com.hermes.watch.protocol.SessionTranscript
import com.hermes.watch.protocol.TurnEvent
import com.hermes.watch.protocol.TurnSnapshot
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.shareIn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

interface MobileGateway {
    val connectionState: StateFlow<ConnectionState>
    val events: SharedFlow<TurnEvent>
    val activeTurn: StateFlow<TurnSnapshot?>
    val isDemoMode: StateFlow<Boolean>

    suspend fun ensureConnected(): Result<ConnectionState.Connected>
    suspend fun reconnectActiveProfile(): Result<ConnectionState.Connected>
    suspend fun healthCheck(config: GatewayConfig): HealthResult
    suspend fun describeRuntime(): RuntimeInfo
    suspend fun listSessions(limit: Int = 20): List<SessionSummary>
    suspend fun getTranscript(sessionId: String): SessionTranscript
    suspend fun createSession(title: String? = null): String
    suspend fun submitPrompt(sessionId: String, text: String, model: String? = null): String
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
    private val demoClient: HermesGatewayClient,
    private val scope: CoroutineScope,
) : MobileGateway {
    private val demoModeFlow = MutableStateFlow(false)
    override val isDemoMode: StateFlow<Boolean> = demoModeFlow

    private val activeClient = MutableStateFlow(realClient)
    private val connectMutex = Mutex()
    @Volatile private var connectedSignature: String? = null
    @Volatile private var connectedToken: String? = null
    @Volatile private var connectionGeneration = 0L

    override val connectionState: StateFlow<ConnectionState> =
        activeClient.flatMapLatest { it.connectionState }
            .stateIn(scope, SharingStarted.Eagerly, ConnectionState.Disconnected)

    override val events: SharedFlow<TurnEvent> =
        activeClient.flatMapLatest { it.events }
            .shareIn(scope, SharingStarted.Eagerly, replay = 0)

    override val activeTurn: StateFlow<TurnSnapshot?> =
        activeClient.flatMapLatest { it.activeTurn }
            .stateIn(scope, SharingStarted.Eagerly, null)

    init {
        scope.launch {
            configStore.settings.collect { settings ->
                connectMutex.withLock {
                    val changedMode = demoModeFlow.value != settings.demoMode
                    demoModeFlow.value = settings.demoMode
                    val targetClient = if (settings.demoMode) demoClient else realClient
                    if (activeClient.value !== targetClient) {
                        activeClient.value.disconnect()
                        connectedSignature = null
                        connectedToken = null
                        connectionGeneration++
                        activeClient.value = targetClient
                    } else if (changedMode) {
                        connectedSignature = null
                        connectedToken = null
                        connectionGeneration++
                    }
                }
            }
        }
    }

    override suspend fun ensureConnected(): Result<ConnectionState.Connected> = connectMutex.withLock {
        val settings = configStore.settings.first()
        val client = if (settings.demoMode) demoClient else realClient
        if (activeClient.value !== client) {
            activeClient.value.disconnect()
            connectedSignature = null
            connectedToken = null
            connectionGeneration++
            activeClient.value = client
        }

        if (settings.demoMode) {
            connectedToken = null
            val current = client.connectionState.value
            if (current is ConnectionState.Connected) return@withLock Result.success(current)
            connectionGeneration++
            return@withLock client.connect(GatewayConfig(baseUrl = "https://demo.hermes.local"))
        }

        val profile = settings.activeProfile
            ?: return@withLock Result.failure(IllegalStateException("Configure a gateway in the Watch tab first"))
        if (profile.gatewayUrl.isBlank()) {
            return@withLock Result.failure(IllegalStateException("Configure a gateway URL in the Watch tab first"))
        }
        val token = configStore.readToken(profile.id)
        val signature = "${profile.id}|${profile.gatewayUrl}|${profile.ticketEndpoint}|${token.orEmpty()}"
        val current = client.connectionState.value
        if (current is ConnectionState.Connected && connectedSignature == signature) {
            return@withLock Result.success(current)
        }
        connectionGeneration++
        val config = GatewayConfig(
            baseUrl = profile.gatewayUrl,
            token = token,
            ticketEndpoint = profile.ticketEndpoint,
            model = profile.modelOverride,
        )
        return@withLock client.connect(config).onSuccess {
            connectedSignature = signature
            connectedToken = token
        }
    }

    override suspend fun reconnectActiveProfile(): Result<ConnectionState.Connected> = connectMutex.withLock {
        connectedSignature = null
        connectedToken = null
        connectionGeneration++
        activeClient.value.disconnect()
        val settings = configStore.settings.first()
        val client = if (settings.demoMode) demoClient else realClient
        activeClient.value = client
        if (settings.demoMode) {
            return@withLock client.connect(GatewayConfig(baseUrl = "https://demo.hermes.local"))
        }
        val profile = settings.activeProfile
            ?: return@withLock Result.failure(IllegalStateException("No gateway profile configured"))
        if (profile.gatewayUrl.isBlank()) {
            return@withLock Result.failure(IllegalStateException("Gateway URL is empty"))
        }
        val token = configStore.readToken(profile.id)
        val signature = "${profile.id}|${profile.gatewayUrl}|${profile.ticketEndpoint}|${token.orEmpty()}"
        return@withLock client.connect(
            GatewayConfig(
                baseUrl = profile.gatewayUrl,
                token = token,
                ticketEndpoint = profile.ticketEndpoint,
                model = profile.modelOverride,
            ),
        ).onSuccess {
            connectedSignature = signature
            connectedToken = token
        }
    }

    override suspend fun healthCheck(config: GatewayConfig): HealthResult =
        if (demoModeFlow.value) demoClient.healthCheck(config) else realClient.healthCheck(config)

    override suspend fun describeRuntime(): RuntimeInfo {
        ensureConnected().getOrThrow()
        return activeClient.value.describeRuntime()
    }

    override suspend fun listSessions(limit: Int): List<SessionSummary> {
        ensureConnected().getOrThrow()
        return activeClient.value.listSessions(limit)
    }

    override suspend fun getTranscript(sessionId: String): SessionTranscript {
        ensureConnected().getOrThrow()
        return activeClient.value.getTranscript(sessionId)
    }

    override suspend fun createSession(title: String?): String {
        ensureConnected().getOrThrow()
        return activeClient.value.createSession(title)
    }

    override suspend fun submitPrompt(sessionId: String, text: String, model: String?): String {
        ensureConnected().getOrThrow()
        val effectiveModel = model ?: configStore.settings.first().activeProfile?.modelOverride
        return activeClient.value.submitPrompt(sessionId, text, effectiveModel)
    }

    override suspend fun respondToApproval(requestId: String, decision: ApprovalDecision) {
        activeClient.value.respondToApproval(requestId, decision)
    }

    override suspend fun respondToApproval(request: ApprovalRequest, decision: ApprovalDecision) {
        activeClient.value.respondToApproval(request, decision)
    }

    override fun turnCanceller(): suspend (String) -> Unit {
        val client = activeClient.value
        val generation = connectionGeneration
        return { sessionId ->
            if (client === activeClient.value && connectionGeneration == generation) {
                client.cancelTurn(sessionId)
            }
        }
    }

    override fun isConnected(): Boolean = activeClient.value.connectionState.value is ConnectionState.Connected

    override fun notificationRedactor(): (String) -> String {
        val token = connectedToken?.takeIf { it.isNotEmpty() }
        return { text -> Redaction.redact(token?.let { text.replace(it, Redaction.MASK) } ?: text) }
    }

    override suspend fun cancelTurn(sessionId: String) {
        activeClient.value.cancelTurn(sessionId)
    }
}
