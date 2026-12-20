package com.hermes.mobile.testing

import com.hermes.mobile.data.GatewayProfile
import com.hermes.mobile.data.MobileConfig
import com.hermes.mobile.data.MobileConfigRepository
import com.hermes.mobile.data.MobileGateway
import com.hermes.mobile.data.MobileSettingsState
import com.hermes.mobile.data.defaultProfileName
import com.hermes.mobile.data.normalizeQuickPrompts
import com.hermes.mobile.sync.WatchNode
import com.hermes.mobile.sync.WatchSyncGateway
import com.hermes.watch.protocol.ApprovalDecision
import com.hermes.watch.protocol.ConnectionState
import com.hermes.watch.protocol.GatewayConfig
import com.hermes.watch.protocol.HealthResult
import com.hermes.watch.protocol.HermesGatewayClient
import com.hermes.watch.protocol.RuntimeInfo
import com.hermes.watch.protocol.SessionSummary
import com.hermes.watch.protocol.SessionTranscript
import com.hermes.watch.protocol.TransportMode
import com.hermes.watch.protocol.TurnEvent
import com.hermes.watch.protocol.TurnSnapshot
import com.hermes.watch.protocol.WatchSyncContract
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import java.io.IOException
import java.util.UUID

class FakeMobileConfigStore(
    initial: MobileConfig = MobileConfig(),
    initialToken: String? = null,
    initialProfiles: List<GatewayProfile>? = null,
    initialDemoMode: Boolean = false,
    initialPrompts: List<String> = MobileSettingsState.DEFAULT_QUICK_PROMPTS,
) : MobileConfigRepository {
    private val initialProfileList = initialProfiles ?: if (initial.gatewayUrl.isNotBlank() || initialToken != null) {
        listOf(
            GatewayProfile(
                id = MobileSettingsState.DEFAULT_PROFILE_ID,
                name = defaultProfileName(initial.gatewayUrl),
                gatewayUrl = initial.gatewayUrl,
                ticketEndpoint = initial.ticketEndpoint,
                modelOverride = initial.modelOverride,
            ),
        )
    } else {
        emptyList()
    }
    private val tokens = mutableMapOf<String, String>().apply {
        if (initialToken != null && initialProfileList.isNotEmpty()) {
            put(initialProfileList.first().id, initialToken)
        }
    }

    private val settingsFlow = MutableStateFlow(
        MobileSettingsState(
            profiles = initialProfileList,
            activeProfileId = initialProfileList.firstOrNull()?.id,
            demoMode = initialDemoMode,
            quickPrompts = initialPrompts,
        ),
    )

    var savedConfig: MobileConfig = initial
    var savedToken: String? = initialToken

    override val settings: Flow<MobileSettingsState> = settingsFlow.asStateFlow()
    override val config: Flow<MobileConfig> = settingsFlow.map { state ->
        val active = state.activeProfile
        if (active == null) MobileConfig()
        else MobileConfig(active.gatewayUrl, active.ticketEndpoint, active.modelOverride)
    }.distinctUntilChanged()

    override val hasToken: Flow<Boolean> = settingsFlow.map { state ->
        val id = state.activeProfile?.id
        id != null && tokens.containsKey(id)
    }.distinctUntilChanged()

    override suspend fun readToken(profileId: String?): String? {
        val target = profileId ?: settingsFlow.value.activeProfile?.id ?: return savedToken
        return tokens[target]
    }

    override suspend fun hasTokenFor(profileId: String): Boolean = tokens.containsKey(profileId)

    override suspend fun save(config: MobileConfig, token: String?) {
        savedConfig = config
        if (!token.isNullOrEmpty()) savedToken = token
        val active = settingsFlow.value.activeProfile
        saveProfile(
            GatewayProfile(
                id = active?.id ?: MobileSettingsState.DEFAULT_PROFILE_ID,
                name = active?.name ?: defaultProfileName(config.gatewayUrl),
                gatewayUrl = config.gatewayUrl,
                ticketEndpoint = config.ticketEndpoint,
                modelOverride = config.modelOverride,
            ),
            token = token,
            activate = true,
        )
    }

    override suspend fun saveProfile(
        profile: GatewayProfile,
        token: String?,
        activate: Boolean,
    ): GatewayProfile {
        val assigned = profile.copy(
            id = profile.id.ifBlank { UUID.randomUUID().toString() },
            name = profile.name.ifBlank { defaultProfileName(profile.gatewayUrl) },
        )
        if (!token.isNullOrEmpty()) {
            tokens[assigned.id] = token
            savedToken = token
        }
        val current = settingsFlow.value
        val list = current.profiles.toMutableList()
        val idx = list.indexOfFirst { it.id == assigned.id }
        if (idx >= 0) list[idx] = assigned else list += assigned
        settingsFlow.value = current.copy(
            profiles = list,
            activeProfileId = if (activate || current.activeProfileId == null) assigned.id else current.activeProfileId,
        )
        if (activate) {
            savedConfig = MobileConfig(assigned.gatewayUrl, assigned.ticketEndpoint, assigned.modelOverride)
        }
        return assigned
    }

    override suspend fun selectProfile(profileId: String) {
        val current = settingsFlow.value
        val target = current.profiles.firstOrNull { it.id == profileId } ?: return
        settingsFlow.value = current.copy(activeProfileId = profileId)
        savedConfig = MobileConfig(target.gatewayUrl, target.ticketEndpoint, target.modelOverride)
    }

    override suspend fun deleteProfile(profileId: String) {
        val current = settingsFlow.value
        tokens.remove(profileId)
        val remaining = current.profiles.filterNot { it.id == profileId }
        val nextId = if (current.activeProfileId == profileId) remaining.firstOrNull()?.id else current.activeProfileId
        settingsFlow.value = current.copy(profiles = remaining, activeProfileId = nextId)
    }

    override suspend fun setDemoMode(enabled: Boolean) {
        settingsFlow.value = settingsFlow.value.copy(demoMode = enabled)
    }

    override suspend fun setQuickPrompts(prompts: List<String>) {
        settingsFlow.value = settingsFlow.value.copy(quickPrompts = normalizeQuickPrompts(prompts))
    }

    override suspend fun setAutoReadReplies(enabled: Boolean) {
        settingsFlow.value = settingsFlow.value.copy(autoReadReplies = enabled)
    }
}

class FakeWatchSync(
    var watches: List<WatchNode> = emptyList(),
) : WatchSyncGateway {
    val sentConfigs = mutableListOf<Pair<String, WatchSyncContract.ConfigSyncPayload>>()
    val sentPrompts = mutableListOf<Pair<String, WatchSyncContract.QuickPromptsSyncPayload>>()
    val sentContinueOnWatch = mutableListOf<Pair<String, WatchSyncContract.ContinueOnWatchPayload>>()
    var failSendContinueOnWatch: Boolean = false
    val acksFlow = MutableSharedFlow<WatchSyncContract.ConfigAckPayload>(extraBufferCapacity = 8)
    val promptsAcksFlow = MutableSharedFlow<WatchSyncContract.QuickPromptsAckPayload>(extraBufferCapacity = 8)

    override val acks: Flow<WatchSyncContract.ConfigAckPayload> = acksFlow.asSharedFlow()
    override val quickPromptsAcks: Flow<WatchSyncContract.QuickPromptsAckPayload> = promptsAcksFlow.asSharedFlow()

    override suspend fun connectedWatches(): List<WatchNode> = watches
    override suspend fun sendConfig(nodeId: String, payload: WatchSyncContract.ConfigSyncPayload) {
        sentConfigs += nodeId to payload
    }

    override suspend fun sendQuickPrompts(nodeId: String, payload: WatchSyncContract.QuickPromptsSyncPayload) {
        sentPrompts += nodeId to payload
    }

    override suspend fun sendContinueOnWatch(nodeId: String, payload: WatchSyncContract.ContinueOnWatchPayload) {
        if (failSendContinueOnWatch) throw IOException("Watch unreachable")
        sentContinueOnWatch += nodeId to payload
    }
}

class FakeRawGatewayClient(
    private val health: HealthResult = HealthResult(true, TransportMode.HTTP_SSE, 10, null, "ok"),
    private val runtimeInfo: RuntimeInfo = RuntimeInfo(models = listOf("hermes-default", "gpt-5-mini")),
) : HermesGatewayClient {
    var lastHealthConfig: GatewayConfig? = null
    override val connectionState: StateFlow<ConnectionState> =
        MutableStateFlow<ConnectionState>(ConnectionState.Disconnected).asStateFlow()
    override val events: SharedFlow<TurnEvent> = MutableSharedFlow<TurnEvent>().asSharedFlow()
    override val activeTurn: StateFlow<TurnSnapshot?> = MutableStateFlow<TurnSnapshot?>(null).asStateFlow()
    override suspend fun connect(config: GatewayConfig) =
        Result.success(ConnectionState.Connected(TransportMode.HTTP_SSE, runtimeInfo, approvalsSupported = false))
    override suspend fun disconnect() = Unit
    override suspend fun healthCheck(config: GatewayConfig): HealthResult {
        lastHealthConfig = config
        return health
    }
    override suspend fun describeRuntime(): RuntimeInfo = runtimeInfo
    override suspend fun listSessions(limit: Int): List<SessionSummary> = emptyList()
    override suspend fun getTranscript(sessionId: String): SessionTranscript = SessionTranscript.Unavailable
    override suspend fun createSession(title: String?): String = "s1"
    override suspend fun submitPrompt(sessionId: String, text: String, model: String?): String = "t1"
    override suspend fun resumeSession(sessionId: String) = Unit
    override suspend fun respondToApproval(requestId: String, decision: ApprovalDecision) = Unit
    override suspend fun cancelTurn(sessionId: String) = Unit
}

class FakeMobileGateway(
    var runtime: RuntimeInfo = RuntimeInfo("0.21.5", "hermes-gateway-v1", listOf("hermes-default", "claude-sonnet-4-5")),
    var sessions: List<SessionSummary> = emptyList(),
    var transcripts: MutableMap<String, SessionTranscript> = mutableMapOf(),
    var failConnect: Boolean = false,
    var failListSessions: Boolean = false,
    var failTranscript: Boolean = false,
    var failSubmitPrompt: Boolean = false,
    /** Thrown by [submitPrompt] when set, for failures other than the plain IO one. */
    var submitFailure: Throwable? = null,
) : MobileGateway {
    val _connectionState = MutableStateFlow<ConnectionState>(
        ConnectionState.Connected(TransportMode.WEBSOCKET_RPC, runtime, approvalsSupported = true),
    )
    override val connectionState: StateFlow<ConnectionState> = _connectionState.asStateFlow()

    val _events = MutableSharedFlow<TurnEvent>(extraBufferCapacity = 32)
    override val events: SharedFlow<TurnEvent> = _events.asSharedFlow()

    private val _activeTurn = MutableStateFlow<TurnSnapshot?>(null)
    override val activeTurn: StateFlow<TurnSnapshot?> = _activeTurn.asStateFlow()

    val _demoMode = MutableStateFlow(false)
    override val isDemoMode: StateFlow<Boolean> = _demoMode.asStateFlow()

    val submittedPrompts = mutableListOf<Triple<String, String, String?>>()
    val approvalDecisions = mutableListOf<Pair<String, ApprovalDecision>>()
    val cancelledSessions = mutableListOf<String>()
    val resumedSessions = mutableListOf<String>()
    var reconnectCount = 0
    var beforeSubmitReturns: suspend () -> Unit = {}
    var onResumeSession: suspend (String) -> Unit = {}
    var beforeTranscriptReturns: suspend () -> Unit = {}

    override suspend fun ensureConnected(): Result<ConnectionState.Connected> {
        if (failConnect) return Result.failure(IOException("Gateway unreachable"))
        val connected = _connectionState.value as? ConnectionState.Connected
            ?: ConnectionState.Connected(TransportMode.WEBSOCKET_RPC, runtime, approvalsSupported = true)
        _connectionState.value = connected
        return Result.success(connected)
    }

    override suspend fun reconnectActiveProfile(): Result<ConnectionState.Connected> {
        reconnectCount++
        return ensureConnected()
    }

    override suspend fun healthCheck(config: GatewayConfig): HealthResult =
        HealthResult(!failConnect, TransportMode.WEBSOCKET_RPC, 20, runtime.serverVersion, if (failConnect) "fail" else "ok")

    override suspend fun describeRuntime(): RuntimeInfo = runtime

    override suspend fun listSessions(limit: Int): List<SessionSummary> {
        if (failListSessions) throw IOException("List sessions failed")
        return sessions.take(limit)
    }

    override suspend fun getTranscript(sessionId: String): SessionTranscript {
        beforeTranscriptReturns()
        if (failTranscript) throw IOException("Transcript fetch failed")
        return transcripts[sessionId] ?: SessionTranscript.Unavailable
    }

    override suspend fun createSession(title: String?): String = "session-1"

    override suspend fun submitPrompt(sessionId: String, text: String, model: String?): String {
        if (failSubmitPrompt) throw IOException("Prompt submit failed")
        submitFailure?.let { throw it }
        submittedPrompts += Triple(sessionId, text, model)
        val turnId = "turn-${submittedPrompts.size}"
        beforeSubmitReturns()
        return turnId
    }

    override suspend fun resumeSession(sessionId: String) {
        resumedSessions += sessionId
        onResumeSession(sessionId)
    }

    override suspend fun respondToApproval(requestId: String, decision: ApprovalDecision) {
        approvalDecisions += requestId to decision
    }

    override suspend fun cancelTurn(sessionId: String) {
        cancelledSessions += sessionId
    }
}
