package com.hermes.mobile.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.hermes.mobile.auth.GatewayAuthFlows
import com.hermes.mobile.auth.NativeAuthController
import com.hermes.mobile.auth.NativeSignInStatus
import com.hermes.mobile.auth.statusFor
import com.hermes.mobile.config.MobileConfigValidator
import com.hermes.mobile.config.QrConfigureParseResult
import com.hermes.mobile.config.QrConfigureParser
import com.hermes.mobile.data.AppearanceRepository
import com.hermes.mobile.data.DevicePreferenceBindings
import com.hermes.mobile.data.DevicePreferences
import com.hermes.mobile.data.GatewayProfile
import com.hermes.mobile.data.MobileConfig
import com.hermes.mobile.data.MobileConfigRepository
import com.hermes.mobile.data.MobileGateway
import com.hermes.mobile.data.MobileSettingsState
import com.hermes.mobile.data.defaultProfileName
import com.hermes.mobile.data.normalizeQuickPrompts
import com.hermes.mobile.sync.WatchDestinationResolution
import com.hermes.mobile.sync.WatchNode
import com.hermes.mobile.sync.WatchSyncGateway
import com.hermes.mobile.sync.WatchSyncOutcome
import com.hermes.mobile.sync.resolveDestinationWatch
import com.hermes.mobile.ui.chat.BriefArtwork
import com.hermes.watch.protocol.GatewayConfig
import com.hermes.watch.protocol.GatewayUrls
import com.hermes.watch.protocol.HealthResult
import com.hermes.watch.protocol.HermesGatewayClient
import com.hermes.watch.protocol.WatchSyncContract
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import okhttp3.HttpUrl.Companion.toHttpUrl
import java.util.UUID

data class CompanionUiState(
    val profiles: List<GatewayProfile> = emptyList(),
    val activeProfileId: String? = null,
    val editingProfileId: String? = null,
    val profileName: String = "",
    val url: String = "",
    val token: String = "",
    val hasSavedToken: Boolean = false,
    val model: String = "",
    val ticketEndpoint: String = "",
    val demoMode: Boolean = false,
    val autoReadReplies: Boolean = false,
    val availableModels: List<String> = emptyList(),
    val loadingModels: Boolean = false,
    val modelError: String? = null,
    val quickPrompts: List<String> = MobileSettingsState.DEFAULT_QUICK_PROMPTS,
    val newQuickPrompt: String = "",
    val syncingPrompts: Boolean = false,
    val promptsSyncStatus: String? = null,
    val testing: Boolean = false,
    val health: HealthResult? = null,
    val watches: List<WatchNode> = emptyList(),
    val selectedWatchId: String? = null,
    val loadingWatches: Boolean = false,
    val syncing: Boolean = false,
    val syncStatus: String? = null,
    val syncOutcome: WatchSyncOutcome = WatchSyncOutcome.Idle,
    val promptsSyncOutcome: WatchSyncOutcome = WatchSyncOutcome.Idle,
    val devicePreferences: DevicePreferences = DevicePreferences(),
    val validationError: String? = null,
    val qrError: String? = null,
    val qrPrefilledBanner: String? = null,
    /** The edited profile's gateway lists `native_pkce` in `/api/status.auth_flows`. */
    val nativeSignInAvailable: Boolean = false,
    /** Native sign-in status of the edited profile. */
    val nativeSignIn: NativeSignInStatus = NativeSignInStatus.SignedOut,
    val nativeSignInMessage: String? = null,
) {
    /** Show the "Sign in with Hermes" block when the gateway offers it or the profile already has a grant. */
    val showNativeSignIn: Boolean
        get() = nativeSignInAvailable || nativeSignIn != NativeSignInStatus.SignedOut

    /** Explicitly selected watch, or the sole connected watch when only one exists. */
    val selectedWatch: WatchNode?
        get() = watches.firstOrNull { selectedWatchId != null && it.id == selectedWatchId }
            ?: watches.singleOrNull()

    /** True when the edited profile has a typed or stored static API token. */
    val hasStaticTokenConfigured: Boolean
        get() = token.isNotBlank() || hasSavedToken

    /**
     * True when the edited profile relies on a phone browser sign-in grant with no static API token.
     * The watch cannot accept native sign-in grants.
     */
    val isWatchSyncBlockedByNativeGrant: Boolean
        get() = nativeSignIn != NativeSignInStatus.SignedOut && !hasStaticTokenConfigured

    /** Host extracted from the edited gateway URL for clear confirmation UI. */
    val editedHost: String?
        get() = runCatching {
            val trimmed = url.trim()
            if (GatewayUrls.isAbsolute(trimmed)) GatewayUrls.normalizeBase(trimmed).toHttpUrl().host else null
        }.getOrNull()

    /** Human-readable authentication summary for the edited profile (never reveals secrets). */
    val editingAuthSummary: String
        get() = when {
            nativeSignIn == NativeSignInStatus.SignInRequired -> "Session ended"
            nativeSignIn == NativeSignInStatus.SignedIn && hasStaticTokenConfigured -> "Browser sign-in + API token"
            nativeSignIn == NativeSignInStatus.SignedIn -> "Browser sign-in"
            token.isNotBlank() -> "API token (unsaved)"
            hasSavedToken -> "API token saved"
            else -> "No credentials saved"
        }
}

class CompanionViewModel(
    private val configStore: MobileConfigRepository,
    private val gatewayClient: HermesGatewayClient,
    private val watchSync: WatchSyncGateway,
    private val gateway: MobileGateway? = null,
    private val nativeAuth: NativeAuthController? = null,
    private val appearanceStore: AppearanceRepository? = null,
    private val deferSettingsProbes: Boolean = false,
) : ViewModel() {
    private val _state = MutableStateFlow(CompanionUiState())
    val state: StateFlow<CompanionUiState> = _state.asStateFlow()

    private var nativeStatuses: Map<String, NativeSignInStatus> = emptyMap()
    private var settingsProbesActivated = !deferSettingsProbes
    private var authFlowsJob: Job? = null
    private var modelsJob: Job? = null
    private var healthJob: Job? = null
    private var syncJob: Job? = null
    private var promptsSyncJob: Job? = null
    private var profileGeneration: Long = 0L

    init {
        if (appearanceStore != null) {
            viewModelScope.launch {
                appearanceStore.devicePreferences.collect { prefs ->
                    _state.update { it.copy(devicePreferences = prefs) }
                }
            }
        }
        if (nativeAuth != null) {
            viewModelScope.launch {
                nativeAuth.statuses.collect { statuses ->
                    nativeStatuses = statuses
                    _state.update { current ->
                        val nextStatus = statuses.statusFor(current.editingProfileId)
                        current.copy(
                            nativeSignIn = nextStatus,
                            health = if (nextStatus == NativeSignInStatus.SignInRequired && current.health?.ok == true) {
                                null
                            } else {
                                current.health
                            },
                        )
                    }
                }
            }
            viewModelScope.launch {
                // Probe the edited profile's saved gateway whenever it changes. Save, Test and profile
                // selection probe again while it is not offered, so a failed probe is retried.
                state.map { current -> savedUrl(current) }.distinctUntilChanged().collect { url ->
                    if (settingsProbesActivated) refreshAuthFlows(url)
                }
            }
        }
        viewModelScope.launch {
            configStore.settings.collect { settings ->
                val active = settings.activeProfile
                val hasToken = active?.let { configStore.hasTokenFor(it.id) } ?: false
                _state.update { current ->
                    if (current.editingProfileId == null && active != null) {
                        current.copy(
                            profiles = settings.profiles,
                            activeProfileId = settings.activeProfileId,
                            editingProfileId = active.id,
                            profileName = active.name,
                            url = active.gatewayUrl,
                            model = active.modelOverride.orEmpty(),
                            ticketEndpoint = active.ticketEndpoint.orEmpty(),
                            hasSavedToken = hasToken,
                            nativeSignIn = nativeStatuses.statusFor(active.id),
                            demoMode = settings.demoMode,
                            autoReadReplies = settings.autoReadReplies,
                            quickPrompts = settings.quickPrompts,
                        )
                    } else {
                        current.copy(
                            profiles = settings.profiles,
                            activeProfileId = settings.activeProfileId,
                            demoMode = settings.demoMode,
                            autoReadReplies = settings.autoReadReplies,
                            quickPrompts = settings.quickPrompts,
                        )
                    }
                }
            }
        }
        viewModelScope.launch {
            watchSync.acks.collect { ack ->
                if (ack.accepted) {
                    val host = ack.host ?: "gateway"
                    val message = "Saved on watch ($host)"
                    _state.update {
                        it.copy(
                            syncing = false,
                            syncStatus = message,
                            syncOutcome = WatchSyncOutcome.Accepted(message),
                        )
                    }
                } else {
                    val reason = ack.reason?.takeIf { it.isNotBlank() } ?: "Watch rejected configuration"
                    _state.update {
                        it.copy(
                            syncing = false,
                            syncStatus = reason,
                            syncOutcome = WatchSyncOutcome.Rejected(reason),
                        )
                    }
                }
            }
        }
        viewModelScope.launch {
            watchSync.quickPromptsAcks.collect { ack ->
                if (ack.accepted) {
                    val message = "Synced ${ack.count} quick prompts to watch"
                    _state.update {
                        it.copy(
                            syncingPrompts = false,
                            promptsSyncStatus = message,
                            promptsSyncOutcome = WatchSyncOutcome.Accepted(message),
                        )
                    }
                } else {
                    val reason = ack.reason?.takeIf { it.isNotBlank() } ?: "Watch rejected quick prompts"
                    _state.update {
                        it.copy(
                            syncingPrompts = false,
                            promptsSyncStatus = reason,
                            promptsSyncOutcome = WatchSyncOutcome.Rejected(reason),
                        )
                    }
                }
            }
        }
        if (!deferSettingsProbes) {
            refreshWatches()
        }
    }

    /**
     * Activates Settings-only probes (Play Services watch discovery and `/api/status` auth-flow
     * lookup) on first Settings open so cold start into Chat avoids duplicate network and IPC work.
     */
    fun onSettingsOpened() {
        if (settingsProbesActivated) return
        settingsProbesActivated = true
        refreshWatches()
        refreshAuthFlows(savedUrl(_state.value))
    }

    /** Immutable preference bindings exposed for Assignment K to wire E and G cleanly. */
    fun devicePreferenceBindings(): DevicePreferenceBindings = DevicePreferenceBindings(
        preferences = _state.value.devicePreferences,
        onBriefArtworkChange = ::setBriefArtwork,
        onReduceMotionChange = ::setReduceMotion,
        onInAppAlertsEnabledChange = ::setInAppAlertsEnabled,
    )

    fun setBriefArtwork(artwork: BriefArtwork) {
        _state.update { it.copy(devicePreferences = it.devicePreferences.copy(briefArtwork = artwork)) }
        val store = appearanceStore ?: return
        viewModelScope.launch { store.setBriefArtwork(artwork) }
    }

    fun setReduceMotion(enabled: Boolean) {
        _state.update { it.copy(devicePreferences = it.devicePreferences.copy(reduceMotion = enabled)) }
        val store = appearanceStore ?: return
        viewModelScope.launch { store.setReduceMotion(enabled) }
    }

    fun setInAppAlertsEnabled(enabled: Boolean) {
        _state.update { it.copy(devicePreferences = it.devicePreferences.copy(inAppAlertsEnabled = enabled)) }
        val store = appearanceStore ?: return
        viewModelScope.launch { store.setInAppAlertsEnabled(enabled) }
    }

    fun selectWatch(nodeId: String) {
        _state.update { current ->
            val match = current.watches.firstOrNull { it.id == nodeId } ?: return@update current
            current.copy(
                selectedWatchId = match.id,
                syncOutcome = if (current.syncOutcome is WatchSyncOutcome.SelectionRequired) {
                    WatchSyncOutcome.Idle
                } else {
                    current.syncOutcome
                },
                syncStatus = if (current.syncOutcome is WatchSyncOutcome.SelectionRequired) {
                    null
                } else {
                    current.syncStatus
                },
                promptsSyncOutcome = if (current.promptsSyncOutcome is WatchSyncOutcome.SelectionRequired) {
                    WatchSyncOutcome.Idle
                } else {
                    current.promptsSyncOutcome
                },
                promptsSyncStatus = if (current.promptsSyncOutcome is WatchSyncOutcome.SelectionRequired) {
                    null
                } else {
                    current.promptsSyncStatus
                },
            )
        }
    }

    fun onProfileNameChange(value: String) =
        _state.update { it.copy(profileName = value, validationError = null) }

    /** Asks the gateway at [url] whether it offers native sign-in. */
    private fun savedUrl(current: CompanionUiState): String? =
        current.profiles.firstOrNull { it.id == current.editingProfileId }?.gatewayUrl

    /** Probes the saved gateway again if it does not offer native sign-in yet, for example after a failed probe. */
    private fun retryAuthFlowsIfUnavailable() {
        val current = _state.value
        if (!current.nativeSignInAvailable) refreshAuthFlows(savedUrl(current))
    }

    private fun refreshAuthFlows(url: String?) {
        authFlowsJob?.cancel()
        val controller = nativeAuth ?: return
        if (url.isNullOrBlank()) {
            _state.update { it.copy(nativeSignInAvailable = false) }
            return
        }
        authFlowsJob = viewModelScope.launch {
            val flows = try {
                controller.authFlows(url)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                emptySet()
            }
            _state.update { current ->
                val saved = current.profiles.firstOrNull { it.id == current.editingProfileId }?.gatewayUrl
                if (saved == url) current.copy(nativeSignInAvailable = GatewayAuthFlows.NATIVE_PKCE in flows) else current
            }
        }
    }

    /**
     * Saves the edited profile, then hands its id to [launch], which opens the sign-in screen.
     * The status updates from the grant store when the sign-in finishes; never marks signed-in early.
     */
    fun signInWithHermes(launch: (profileId: String) -> Unit) {
        viewModelScope.launch {
            val validated = validateInputs() ?: return@launch
            val saved = saveValidatedProfile(validated)
            _state.update { it.copy(nativeSignInMessage = null, health = null) }
            launch(saved.id)
        }
    }

    /** Forgets the edited profile's grant on this phone. The static token, if any, stays. */
    fun signOutOfHermes() {
        val controller = nativeAuth ?: return
        val profileId = _state.value.editingProfileId ?: return
        healthJob?.cancel()
        viewModelScope.launch {
            controller.signOut(profileId)
            _state.update {
                it.copy(
                    testing = false,
                    nativeSignInMessage = "Signed out on this phone",
                    health = null,
                )
            }
        }
    }

    fun onUrlChange(value: String) {
        var originChanged = false
        _state.update { current ->
            val oldOrigin = originOf(current.url)
            val newOrigin = originOf(value)
            originChanged = oldOrigin != null && oldOrigin != newOrigin
            if (originChanged) {
                cancelProfileScopedJobs()
                current.copy(
                    url = value,
                    token = "",
                    hasSavedToken = false,
                    availableModels = emptyList(),
                    loadingModels = false,
                    modelError = null,
                    testing = false,
                    health = null,
                    syncing = false,
                    syncStatus = null,
                    syncOutcome = WatchSyncOutcome.Idle,
                    nativeSignInAvailable = false,
                    nativeSignInMessage = null,
                    validationError = null,
                    qrPrefilledBanner = null,
                )
            } else {
                current.copy(
                    url = value,
                    validationError = null,
                    qrPrefilledBanner = null,
                )
            }
        }
        if (originChanged) profileGeneration++
    }

    fun onTokenChange(value: String) =
        _state.update { it.copy(token = value, validationError = null, qrPrefilledBanner = null) }

    fun onModelChange(value: String) =
        _state.update { it.copy(model = value, validationError = null) }

    fun onTicketEndpointChange(value: String) =
        _state.update { it.copy(ticketEndpoint = value, validationError = null) }

    fun onNewQuickPromptChange(value: String) =
        _state.update { it.copy(newQuickPrompt = value, promptsSyncStatus = null) }

    fun setDemoMode(enabled: Boolean) {
        viewModelScope.launch {
            configStore.setDemoMode(enabled)
            _state.update { it.copy(demoMode = enabled, health = null, modelError = null) }
            if (enabled) {
                loadRuntimeModels()
            }
        }
    }

    fun setAutoReadReplies(enabled: Boolean) {
        viewModelScope.launch {
            configStore.setAutoReadReplies(enabled)
        }
    }

    private fun cancelProfileScopedJobs() {
        authFlowsJob?.cancel()
        modelsJob?.cancel()
        healthJob?.cancel()
        syncJob?.cancel()
        promptsSyncJob?.cancel()
    }

    fun selectProfile(profileId: String) {
        val generation = ++profileGeneration
        cancelProfileScopedJobs()
        viewModelScope.launch {
            val target = _state.value.profiles.firstOrNull { it.id == profileId } ?: return@launch
            configStore.selectProfile(profileId)
            val hasToken = configStore.hasTokenFor(profileId)
            if (generation != profileGeneration) return@launch
            _state.update {
                it.copy(
                    activeProfileId = profileId,
                    editingProfileId = profileId,
                    profileName = target.name,
                    url = target.gatewayUrl,
                    token = "",
                    hasSavedToken = hasToken,
                    nativeSignIn = nativeStatuses.statusFor(profileId),
                    nativeSignInMessage = null,
                    nativeSignInAvailable = false,
                    model = target.modelOverride.orEmpty(),
                    ticketEndpoint = target.ticketEndpoint.orEmpty(),
                    availableModels = emptyList(),
                    loadingModels = false,
                    modelError = null,
                    testing = false,
                    health = null,
                    syncing = false,
                    syncStatus = null,
                    syncOutcome = WatchSyncOutcome.Idle,
                    syncingPrompts = false,
                    promptsSyncStatus = null,
                    promptsSyncOutcome = WatchSyncOutcome.Idle,
                    validationError = null,
                    qrError = null,
                    qrPrefilledBanner = null,
                )
            }
            retryAuthFlowsIfUnavailable()
            gateway?.reconnectActiveProfile()
        }
    }

    fun startNewProfile() {
        profileGeneration++
        cancelProfileScopedJobs()
        _state.update {
            it.copy(
                editingProfileId = UUID.randomUUID().toString(),
                profileName = "",
                url = "",
                token = "",
                hasSavedToken = false,
                nativeSignIn = NativeSignInStatus.SignedOut,
                nativeSignInMessage = null,
                nativeSignInAvailable = false,
                model = "",
                ticketEndpoint = "",
                availableModels = emptyList(),
                loadingModels = false,
                modelError = null,
                testing = false,
                health = null,
                syncing = false,
                syncStatus = null,
                syncOutcome = WatchSyncOutcome.Idle,
                validationError = null,
                qrError = null,
                qrPrefilledBanner = null,
            )
        }
    }

    fun saveProfileOnly() {
        viewModelScope.launch {
            val validated = validateInputs() ?: return@launch
            saveValidatedProfile(validated)
            _state.update {
                it.copy(
                    syncStatus = "Saved profile \"${validated.profileName}\"",
                    syncOutcome = WatchSyncOutcome.Idle,
                )
            }
        }
    }

    fun deleteProfile(profileId: String) {
        val generation = ++profileGeneration
        cancelProfileScopedJobs()
        viewModelScope.launch {
            configStore.deleteProfile(profileId)
            val settings = configStore.settings.first()
            val next = settings.activeProfile
            val hasToken = next?.let { configStore.hasTokenFor(it.id) } ?: false
            if (generation != profileGeneration) return@launch
            _state.update {
                it.copy(
                    profiles = settings.profiles,
                    activeProfileId = settings.activeProfileId,
                    editingProfileId = next?.id,
                    profileName = next?.name.orEmpty(),
                    url = next?.gatewayUrl.orEmpty(),
                    token = "",
                    hasSavedToken = hasToken,
                    nativeSignIn = nativeStatuses.statusFor(next?.id),
                    nativeSignInMessage = null,
                    nativeSignInAvailable = false,
                    model = next?.modelOverride.orEmpty(),
                    ticketEndpoint = next?.ticketEndpoint.orEmpty(),
                    availableModels = emptyList(),
                    loadingModels = false,
                    modelError = null,
                    testing = false,
                    health = null,
                    syncing = false,
                    syncStatus = null,
                    syncOutcome = WatchSyncOutcome.Idle,
                    validationError = null,
                    qrError = null,
                    qrPrefilledBanner = null,
                )
            }
            retryAuthFlowsIfUnavailable()
        }
    }

    fun loadRuntimeModels() {
        val generation = profileGeneration
        modelsJob?.cancel()
        _state.update { it.copy(loadingModels = true, modelError = null) }
        modelsJob = viewModelScope.launch {
            try {
                val runtime = if (gateway != null) {
                    if (!state.value.demoMode) {
                        val validated = validateInputs()
                        if (validated != null) {
                            saveValidatedProfile(validated)
                            if (generation != profileGeneration) return@launch
                            if (_state.value.editingProfileId != _state.value.activeProfileId) {
                                _state.update {
                                    it.copy(loadingModels = false, modelError = "Select this gateway to fetch its models")
                                }
                                return@launch
                            }
                        }
                    }
                    gateway.describeRuntime()
                } else {
                    gatewayClient.describeRuntime()
                }
                if (generation != profileGeneration) return@launch
                _state.update {
                    it.copy(
                        loadingModels = false,
                        availableModels = runtime.models,
                        modelError = if (runtime.models.isEmpty()) "Server reported no model list" else null,
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (generation != profileGeneration) return@launch
                _state.update {
                    it.copy(
                        loadingModels = false,
                        modelError = e.message ?: "Could not fetch models from gateway",
                    )
                }
            }
        }
    }

    fun addQuickPrompt() {
        val candidate = _state.value.newQuickPrompt.trim()
        if (candidate.isEmpty()) return
        if (candidate.length > WatchSyncContract.MAX_QUICK_PROMPT_LENGTH) {
            _state.update {
                it.copy(promptsSyncStatus = "Prompt must be at most ${WatchSyncContract.MAX_QUICK_PROMPT_LENGTH} characters")
            }
            return
        }
        if (candidate.any(Char::isISOControl)) {
            _state.update { it.copy(promptsSyncStatus = "Prompt contains invalid characters") }
            return
        }
        val current = _state.value.quickPrompts
        if (current.size >= WatchSyncContract.MAX_QUICK_PROMPTS) {
            _state.update {
                it.copy(promptsSyncStatus = "Maximum ${WatchSyncContract.MAX_QUICK_PROMPTS} quick prompts allowed")
            }
            return
        }
        val updated = normalizeQuickPrompts(current + candidate)
        viewModelScope.launch {
            configStore.setQuickPrompts(updated)
            _state.update {
                it.copy(quickPrompts = updated, newQuickPrompt = "", promptsSyncStatus = null)
            }
        }
    }

    fun removeQuickPrompt(prompt: String) {
        val updated = _state.value.quickPrompts.filterNot { it == prompt }
        viewModelScope.launch {
            configStore.setQuickPrompts(updated)
            _state.update { it.copy(quickPrompts = updated, promptsSyncStatus = null) }
        }
    }

    fun resetQuickPrompts() {
        val defaults = MobileSettingsState.DEFAULT_QUICK_PROMPTS
        viewModelScope.launch {
            configStore.setQuickPrompts(defaults)
            _state.update { it.copy(quickPrompts = defaults, promptsSyncStatus = null) }
        }
    }

    fun syncQuickPromptsToWatch(nodeId: String? = null) {
        promptsSyncJob?.cancel()
        val generation = profileGeneration
        promptsSyncJob = viewModelScope.launch {
            val cleaned = normalizeQuickPrompts(_state.value.quickPrompts)
            configStore.setQuickPrompts(cleaned)
            val payload = WatchSyncContract.QuickPromptsSyncPayload(cleaned)
            val bytes = try {
                WatchSyncContract.encodeQuickPrompts(payload)
            } catch (_: IllegalArgumentException) {
                val message = "Quick prompts exceed ${WatchSyncContract.MAX_PAYLOAD_BYTES} byte limit"
                _state.update {
                    it.copy(
                        promptsSyncStatus = message,
                        promptsSyncOutcome = WatchSyncOutcome.Rejected(message),
                    )
                }
                return@launch
            }
            if (bytes.size > WatchSyncContract.MAX_PAYLOAD_BYTES) {
                val message = "Quick prompts exceed ${WatchSyncContract.MAX_PAYLOAD_BYTES} byte limit"
                _state.update {
                    it.copy(
                        promptsSyncStatus = message,
                        promptsSyncOutcome = WatchSyncOutcome.Rejected(message),
                    )
                }
                return@launch
            }

            _state.update {
                it.copy(
                    syncingPrompts = true,
                    promptsSyncStatus = null,
                    promptsSyncOutcome = WatchSyncOutcome.Sending("watch"),
                )
            }
            val resolution = resolveWatchDestination(nodeId ?: _state.value.selectedWatchId)
            if (generation != profileGeneration) return@launch
            val target = when (resolution) {
                is WatchDestinationResolution.Selected -> resolution.node
                WatchDestinationResolution.NoWatchConnected -> {
                    val message = "No connected watch found"
                    _state.update {
                        it.copy(
                            syncingPrompts = false,
                            promptsSyncStatus = message,
                            promptsSyncOutcome = WatchSyncOutcome.Disconnected(message),
                        )
                    }
                    return@launch
                }
                is WatchDestinationResolution.SelectionRequired -> {
                    val message = "Select a destination watch before syncing"
                    _state.update {
                        it.copy(
                            syncingPrompts = false,
                            promptsSyncStatus = message,
                            promptsSyncOutcome = WatchSyncOutcome.SelectionRequired(message),
                        )
                    }
                    return@launch
                }
            }
            try {
                watchSync.sendQuickPrompts(target.id, payload)
                if (generation != profileGeneration) return@launch
                _state.update {
                    it.copy(
                        syncingPrompts = false,
                        promptsSyncStatus = "Sent ${cleaned.size} prompts to ${target.displayName}",
                        promptsSyncOutcome = WatchSyncOutcome.SentAwaitingConfirmation(target.displayName),
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (generation != profileGeneration) return@launch
                val message = "Sync failed: ${e.message ?: e::class.simpleName}"
                _state.update {
                    it.copy(
                        syncingPrompts = false,
                        promptsSyncStatus = message,
                        promptsSyncOutcome = WatchSyncOutcome.Failed(message),
                    )
                }
            }
        }
    }

    fun importQrLink(raw: String): Boolean {
        return when (val result = QrConfigureParser.parse(raw)) {
            is QrConfigureParseResult.Invalid -> {
                _state.update { it.copy(qrError = result.reason) }
                false
            }
            is QrConfigureParseResult.Valid -> {
                val cfg = result.config
                val existing = _state.value.profiles.firstOrNull { it.gatewayUrl == cfg.url }
                val editingId = existing?.id ?: UUID.randomUUID().toString()
                val sameEditing = existing != null && existing.id == _state.value.editingProfileId
                if (!sameEditing) {
                    profileGeneration++
                    cancelProfileScopedJobs()
                }
                _state.update {
                    it.copy(
                        editingProfileId = editingId,
                        profileName = existing?.name ?: defaultProfileName(cfg.url),
                        url = cfg.url,
                        token = cfg.token.orEmpty(),
                        hasSavedToken = false,
                        nativeSignIn = nativeStatuses.statusFor(editingId),
                        nativeSignInAvailable = if (sameEditing) it.nativeSignInAvailable else false,
                        nativeSignInMessage = null,
                        model = (cfg.model ?: existing?.modelOverride).orEmpty(),
                        ticketEndpoint = (cfg.ticketEndpoint ?: existing?.ticketEndpoint).orEmpty(),
                        availableModels = if (sameEditing) it.availableModels else emptyList(),
                        loadingModels = false,
                        modelError = null,
                        testing = false,
                        health = null,
                        syncing = false,
                        syncStatus = null,
                        syncOutcome = WatchSyncOutcome.Idle,
                        validationError = null,
                        qrError = null,
                        qrPrefilledBanner = "Imported ${cfg.host}. Tap Sync to Watch to push without typing.",
                    )
                }
                if (existing != null) {
                    viewModelScope.launch {
                        val hasToken = configStore.hasTokenFor(editingId)
                        _state.update {
                            if (it.editingProfileId == editingId) it.copy(hasSavedToken = hasToken) else it
                        }
                    }
                }
                true
            }
        }
    }

    fun clearQrError() {
        _state.update { it.copy(qrError = null) }
    }

    fun refreshWatches() {
        _state.update { it.copy(loadingWatches = true) }
        viewModelScope.launch {
            val nodes = try {
                watchSync.connectedWatches()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                emptyList()
            }
            _state.update { current ->
                val nextSelected = when {
                    nodes.isEmpty() -> null
                    nodes.size == 1 -> nodes.single().id
                    current.selectedWatchId != null && nodes.any { it.id == current.selectedWatchId } -> current.selectedWatchId
                    else -> null
                }
                val emptyMessage = if (nodes.isEmpty() && current.syncStatus == null) {
                    "No connected watch found"
                } else {
                    current.syncStatus
                }
                val nextOutcome = if (nodes.isEmpty() && current.syncOutcome is WatchSyncOutcome.Idle) {
                    WatchSyncOutcome.Disconnected("No connected watch found")
                } else if (nodes.isNotEmpty() && current.syncOutcome is WatchSyncOutcome.Disconnected) {
                    WatchSyncOutcome.Idle
                } else {
                    current.syncOutcome
                }
                current.copy(
                    watches = nodes,
                    selectedWatchId = nextSelected,
                    loadingWatches = false,
                    syncStatus = emptyMessage,
                    syncOutcome = nextOutcome,
                )
            }
        }
    }

    fun testConnection() {
        val generation = profileGeneration
        healthJob?.cancel()
        healthJob = viewModelScope.launch {
            val validated = validateInputs() ?: return@launch
            val saved = saveValidatedProfile(validated)
            if (generation != profileGeneration) return@launch

            val signInStatus = nativeStatuses.statusFor(saved.id)
            if (signInStatus == NativeSignInStatus.SignInRequired) {
                // Never fall back to a static API key when browser sign-in has expired.
                _state.update {
                    it.copy(
                        testing = false,
                        health = HealthResult(
                            ok = false,
                            mode = null,
                            latencyMs = null,
                            serverVersion = null,
                            message = "Session ended. Sign in again to reconnect.",
                        ),
                        nativeSignInMessage = "Session ended. Sign in again before testing this connection.",
                        validationError = null,
                    )
                }
                return@launch
            }

            _state.update { it.copy(testing = true, health = null, validationError = null) }
            val config = GatewayConfig(
                baseUrl = validated.url,
                token = validated.token,
                ticketEndpoint = validated.ticketEndpoint,
                model = validated.model,
                credentials = nativeAuth?.credentialsFor(saved.id, validated.url),
            )
            val result = try {
                if (gateway != null) gateway.healthCheck(config) else gatewayClient.healthCheck(config)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                HealthResult(false, null, null, null, e.message ?: "Health check failed")
            }
            if (generation != profileGeneration) return@launch
            _state.update { it.copy(testing = false, health = result) }
        }
    }

    fun syncToWatch(nodeId: String? = null) {
        val generation = profileGeneration
        syncJob?.cancel()
        syncJob = viewModelScope.launch {
            val validated = validateInputs() ?: return@launch
            val savedProfile = saveValidatedProfile(validated)
            if (generation != profileGeneration) return@launch

            val signInStatus = nativeStatuses.statusFor(savedProfile.id)
            if (signInStatus != NativeSignInStatus.SignedOut && validated.token.isNullOrBlank()) {
                val reason = "Watch cannot accept the phone's browser sign-in. Choose a token profile or add an API token."
                _state.update {
                    it.copy(
                        syncing = false,
                        syncStatus = reason,
                        syncOutcome = WatchSyncOutcome.Rejected(reason),
                    )
                }
                return@launch
            }

            _state.update {
                it.copy(
                    syncing = true,
                    syncStatus = null,
                    syncOutcome = WatchSyncOutcome.Sending("watch"),
                    validationError = null,
                )
            }
            val nodes = try {
                watchSync.connectedWatches()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (generation != profileGeneration) return@launch
                val message = e.message ?: "Could not query connected watches"
                _state.update {
                    it.copy(
                        syncing = false,
                        syncStatus = message,
                        syncOutcome = WatchSyncOutcome.Disconnected(message),
                    )
                }
                return@launch
            }
            if (generation != profileGeneration) return@launch
            val requestedId = nodeId ?: _state.value.selectedWatchId
            val nextSelected = when {
                nodes.isEmpty() -> null
                nodes.size == 1 -> nodes.single().id
                requestedId != null && nodes.any { it.id == requestedId } -> requestedId
                else -> null
            }
            _state.update { it.copy(watches = nodes, selectedWatchId = nextSelected) }

            val target = when (val resolution = resolveDestinationWatch(nodes, requestedId)) {
                is WatchDestinationResolution.Selected -> resolution.node
                WatchDestinationResolution.NoWatchConnected -> {
                    val message = "No connected watch found"
                    _state.update {
                        it.copy(
                            syncing = false,
                            syncStatus = message,
                            syncOutcome = WatchSyncOutcome.Disconnected(message),
                        )
                    }
                    return@launch
                }
                is WatchDestinationResolution.SelectionRequired -> {
                    val message = "Select a destination watch before syncing"
                    _state.update {
                        it.copy(
                            syncing = false,
                            syncStatus = message,
                            syncOutcome = WatchSyncOutcome.SelectionRequired(message),
                        )
                    }
                    return@launch
                }
            }

            // Never send native sign-in grant fields (authKind=native, refreshToken, expiresAt) to the watch.
            val payload = WatchSyncContract.ConfigSyncPayload(
                url = validated.url,
                token = validated.token,
                ticketEndpoint = validated.ticketEndpoint,
                model = validated.model,
                profileId = savedProfile.id,
            )
            try {
                watchSync.sendConfig(target.id, payload)
                if (generation != profileGeneration) return@launch
                _state.update {
                    it.copy(
                        syncing = false,
                        qrPrefilledBanner = null,
                        syncStatus = "Sent to ${target.displayName}. Tap Save on watch.",
                        syncOutcome = WatchSyncOutcome.SentAwaitingConfirmation(target.displayName),
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (generation != profileGeneration) return@launch
                val message = "Sync failed: ${e.message ?: e::class.simpleName}"
                _state.update {
                    it.copy(
                        syncing = false,
                        syncStatus = message,
                        syncOutcome = WatchSyncOutcome.Failed(message),
                    )
                }
            }
        }
    }

    private suspend fun resolveWatchDestination(nodeId: String?): WatchDestinationResolution {
        val nodes = try {
            watchSync.connectedWatches()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            return WatchDestinationResolution.NoWatchConnected
        }
        val nextSelected = when {
            nodes.isEmpty() -> null
            nodes.size == 1 -> nodes.single().id
            nodeId != null && nodes.any { it.id == nodeId } -> nodeId
            else -> null
        }
        _state.update { it.copy(watches = nodes, selectedWatchId = nextSelected) }
        return resolveDestinationWatch(nodes, nodeId)
    }

    private suspend fun saveValidatedProfile(validated: ValidatedInput): GatewayProfile {
        val settings = configStore.settings.first()
        val active = settings.activeProfile
        val targetId = validated.profileId ?: active?.id ?: MobileSettingsState.DEFAULT_PROFILE_ID
        val existing = settings.profiles.firstOrNull { it.id == targetId }
        val profile = GatewayProfile(
            id = targetId,
            name = validated.profileName,
            gatewayUrl = validated.url,
            ticketEndpoint = validated.ticketEndpoint,
            modelOverride = validated.model,
        )
        val activate = existing == null || active?.id == targetId
        val previousToken = if (activate) configStore.readToken(active?.id) else null
        val saved = if (settings.profiles.isEmpty() && validated.profileId == null) {
            configStore.save(MobileConfig(validated.url, validated.ticketEndpoint, validated.model), validated.token)
            configStore.settings.first().activeProfile ?: profile
        } else {
            configStore.saveProfile(profile, validated.token, activate)
        }
        val updated = configStore.settings.first()
        val hasToken = configStore.hasTokenFor(saved.id)
        _state.update {
            val refreshed = it.copy(profiles = updated.profiles, activeProfileId = updated.activeProfileId)
            if (it.editingProfileId == validated.profileId || it.editingProfileId == saved.id) {
                refreshed.copy(
                    editingProfileId = saved.id,
                    profileName = saved.name,
                    nativeSignIn = nativeStatuses.statusFor(saved.id),
                    token = if (validated.token == null || it.token.trim() == validated.token) "" else it.token,
                    hasSavedToken = hasToken,
                )
            } else {
                refreshed
            }
        }
        if (activate && !updated.demoMode && (
                active?.id != saved.id || active.gatewayUrl != saved.gatewayUrl ||
                    active.ticketEndpoint != saved.ticketEndpoint || previousToken != validated.token
                )
        ) {
            gateway?.reconnectActiveProfile()
        }
        retryAuthFlowsIfUnavailable()
        return saved
    }

    private suspend fun validateInputs(): ValidatedInput? {
        val current = _state.value
        val url = MobileConfigValidator.validateBaseUrl(current.url)
        if (url is MobileConfigValidator.UrlValidation.Invalid) {
            _state.update { it.copy(validationError = url.reason) }
            return null
        }
        val normalizedUrl = (url as MobileConfigValidator.UrlValidation.Valid).normalized

        val typedToken = current.token.trim().takeIf { it.isNotEmpty() }
        if (typedToken != null) {
            val tokenError = MobileConfigValidator.validateToken(typedToken)
            if (tokenError != null) {
                _state.update { it.copy(validationError = tokenError) }
                return null
            }
        }
        val lookupId = current.editingProfileId ?: current.activeProfileId
        val savedProfile = configStore.settings.first().profiles.firstOrNull { it.id == lookupId }
        val effectiveToken = typedToken ?: savedProfile
            ?.takeIf { it.gatewayUrl == normalizedUrl }
            ?.let { configStore.readToken(it.id) }

        val ticket = current.ticketEndpoint.trim().takeIf { it.isNotEmpty() }
        MobileConfigValidator.validateTicketEndpoint(ticket, normalizedUrl)?.let { err ->
            _state.update { it.copy(validationError = err) }
            return null
        }

        val model = current.model.trim().takeIf { it.isNotEmpty() }
        MobileConfigValidator.validateModel(model)?.let { err ->
            _state.update { it.copy(validationError = err) }
            return null
        }

        val profileName = current.profileName.trim().ifBlank { defaultProfileName(normalizedUrl) }
        return ValidatedInput(
            profileId = current.editingProfileId,
            profileName = profileName,
            url = normalizedUrl,
            token = effectiveToken,
            ticketEndpoint = ticket,
            model = model,
        )
    }

    private fun originOf(raw: String): String? {
        val trimmed = raw.trim()
        if (!GatewayUrls.isAbsolute(trimmed)) return null
        val parsed = runCatching { GatewayUrls.normalizeBase(trimmed).toHttpUrl() }.getOrNull() ?: return null
        return "${parsed.scheme}://${parsed.host}:${parsed.port}"
    }

    private data class ValidatedInput(
        val profileId: String?,
        val profileName: String,
        val url: String,
        val token: String?,
        val ticketEndpoint: String?,
        val model: String?,
    )
}
