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
import com.hermes.mobile.data.GatewayProfile
import com.hermes.mobile.data.MobileConfig
import com.hermes.mobile.data.MobileConfigRepository
import com.hermes.mobile.data.MobileGateway
import com.hermes.mobile.data.MobileSettingsState
import com.hermes.mobile.data.defaultProfileName
import com.hermes.mobile.data.normalizeQuickPrompts
import com.hermes.mobile.sync.WatchNode
import com.hermes.mobile.sync.WatchSyncGateway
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
    val loadingWatches: Boolean = false,
    val syncing: Boolean = false,
    val syncStatus: String? = null,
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
}

class CompanionViewModel(
    private val configStore: MobileConfigRepository,
    private val gatewayClient: HermesGatewayClient,
    private val watchSync: WatchSyncGateway,
    private val gateway: MobileGateway? = null,
    private val nativeAuth: NativeAuthController? = null,
) : ViewModel() {
    private val _state = MutableStateFlow(CompanionUiState())
    val state: StateFlow<CompanionUiState> = _state.asStateFlow()

    private var nativeStatuses: Map<String, NativeSignInStatus> = emptyMap()
    private var authFlowsJob: Job? = null

    init {
        if (nativeAuth != null) {
            viewModelScope.launch {
                nativeAuth.statuses.collect { statuses ->
                    nativeStatuses = statuses
                    _state.update { it.copy(nativeSignIn = statuses.statusFor(it.editingProfileId)) }
                }
            }
            viewModelScope.launch {
                // Probe the edited profile's saved gateway whenever it changes. Save, Test and profile
                // selection probe again while it is not offered, so a failed probe is retried.
                state.map { current -> savedUrl(current) }.distinctUntilChanged().collect(::refreshAuthFlows)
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
                val message = if (ack.accepted) {
                    val host = ack.host ?: "gateway"
                    "Saved on watch ($host)"
                } else {
                    ack.reason ?: "Cancelled on watch"
                }
                _state.update { it.copy(syncing = false, syncStatus = message) }
            }
        }
        viewModelScope.launch {
            watchSync.quickPromptsAcks.collect { ack ->
                val message = if (ack.accepted) {
                    "Synced ${ack.count} quick prompts to watch"
                } else {
                    ack.reason ?: "Watch rejected quick prompts"
                }
                _state.update { it.copy(syncingPrompts = false, promptsSyncStatus = message) }
            }
        }
        refreshWatches()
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
     * The status updates from the grant store when the sign-in finishes.
     */
    fun signInWithHermes(launch: (profileId: String) -> Unit) {
        viewModelScope.launch {
            val validated = validateInputs() ?: return@launch
            val saved = saveValidatedProfile(validated)
            _state.update { it.copy(nativeSignInMessage = null) }
            launch(saved.id)
        }
    }

    /** Forgets the edited profile's grant on this phone. The static token, if any, stays. */
    fun signOutOfHermes() {
        val controller = nativeAuth ?: return
        val profileId = _state.value.editingProfileId ?: return
        viewModelScope.launch {
            controller.signOut(profileId)
            _state.update { it.copy(nativeSignInMessage = "Signed out on this phone", health = null) }
        }
    }

    fun onUrlChange(value: String) {
        _state.update { current ->
            val oldOrigin = originOf(current.url)
            val newOrigin = originOf(value)
            val originChanged = oldOrigin != null && oldOrigin != newOrigin
            current.copy(
                url = value,
                token = if (originChanged) "" else current.token,
                hasSavedToken = if (originChanged) false else current.hasSavedToken,
                validationError = null,
                qrPrefilledBanner = null,
            )
        }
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

    fun selectProfile(profileId: String) {
        viewModelScope.launch {
            val target = _state.value.profiles.firstOrNull { it.id == profileId } ?: return@launch
            configStore.selectProfile(profileId)
            val hasToken = configStore.hasTokenFor(profileId)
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
                    health = null,
                    validationError = null,
                    qrPrefilledBanner = null,
                )
            }
            retryAuthFlowsIfUnavailable()
            gateway?.reconnectActiveProfile()
        }
    }

    fun startNewProfile() {
        _state.update {
            it.copy(
                editingProfileId = UUID.randomUUID().toString(),
                profileName = "",
                url = "",
                token = "",
                hasSavedToken = false,
                nativeSignIn = NativeSignInStatus.SignedOut,
                nativeSignInMessage = null,
                model = "",
                ticketEndpoint = "",
                health = null,
                validationError = null,
                qrPrefilledBanner = null,
            )
        }
    }

    fun saveProfileOnly() {
        viewModelScope.launch {
            val validated = validateInputs() ?: return@launch
            saveValidatedProfile(validated)
            _state.update { it.copy(syncStatus = "Saved profile \"${validated.profileName}\"") }
        }
    }

    fun deleteProfile(profileId: String) {
        viewModelScope.launch {
            configStore.deleteProfile(profileId)
            val settings = configStore.settings.first()
            val next = settings.activeProfile
            val hasToken = next?.let { configStore.hasTokenFor(it.id) } ?: false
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
                    model = next?.modelOverride.orEmpty(),
                    ticketEndpoint = next?.ticketEndpoint.orEmpty(),
                    health = null,
                    validationError = null,
                )
            }
        }
    }

    fun loadRuntimeModels() {
        _state.update { it.copy(loadingModels = true, modelError = null) }
        viewModelScope.launch {
            try {
                val runtime = if (gateway != null) {
                    if (!state.value.demoMode) {
                        val validated = validateInputs()
                        if (validated != null) {
                            saveValidatedProfile(validated)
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
        viewModelScope.launch {
            val cleaned = normalizeQuickPrompts(_state.value.quickPrompts)
            configStore.setQuickPrompts(cleaned)
            val payload = WatchSyncContract.QuickPromptsSyncPayload(cleaned)
            val bytes = try {
                WatchSyncContract.encodeQuickPrompts(payload)
            } catch (_: IllegalArgumentException) {
                _state.update { it.copy(promptsSyncStatus = "Quick prompts exceed ${WatchSyncContract.MAX_PAYLOAD_BYTES} byte limit") }
                return@launch
            }
            if (bytes.size > WatchSyncContract.MAX_PAYLOAD_BYTES) {
                _state.update { it.copy(promptsSyncStatus = "Quick prompts exceed ${WatchSyncContract.MAX_PAYLOAD_BYTES} byte limit") }
                return@launch
            }

            _state.update { it.copy(syncingPrompts = true, promptsSyncStatus = null) }
            val target = resolveWatchNode(nodeId) ?: run {
                _state.update { it.copy(syncingPrompts = false, promptsSyncStatus = "No connected watch found") }
                return@launch
            }
            try {
                watchSync.sendQuickPrompts(target.id, payload)
                _state.update {
                    it.copy(
                        syncingPrompts = false,
                        promptsSyncStatus = "Sent ${cleaned.size} prompts to ${target.displayName}",
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.update {
                    it.copy(
                        syncingPrompts = false,
                        promptsSyncStatus = "Sync failed: ${e.message ?: e::class.simpleName}",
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
                _state.update {
                    it.copy(
                        editingProfileId = editingId,
                        profileName = existing?.name ?: defaultProfileName(cfg.url),
                        url = cfg.url,
                        token = cfg.token.orEmpty(),
                        hasSavedToken = false,
                        nativeSignIn = nativeStatuses.statusFor(editingId),
                        model = (cfg.model ?: existing?.modelOverride).orEmpty(),
                        ticketEndpoint = (cfg.ticketEndpoint ?: existing?.ticketEndpoint).orEmpty(),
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
                current.copy(
                    watches = nodes,
                    loadingWatches = false,
                    syncStatus = if (nodes.isEmpty() && current.syncStatus == null) {
                        "No connected watch found"
                    } else {
                        current.syncStatus
                    },
                )
            }
        }
    }

    fun testConnection() {
        viewModelScope.launch {
            val validated = validateInputs() ?: return@launch
            val saved = saveValidatedProfile(validated)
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
            _state.update { it.copy(testing = false, health = result) }
        }
    }

    fun syncToWatch(nodeId: String? = null) {
        viewModelScope.launch {
            val validated = validateInputs() ?: return@launch
            val savedProfile = saveValidatedProfile(validated)

            _state.update { it.copy(syncing = true, syncStatus = null, validationError = null) }
            val nodes = try {
                watchSync.connectedWatches()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.update {
                    it.copy(
                        syncing = false,
                        syncStatus = e.message ?: "Could not query connected watches",
                    )
                }
                return@launch
            }
            _state.update { it.copy(watches = nodes) }

            val target = nodes.firstOrNull { nodeId != null && it.id == nodeId }
                ?: nodes.firstOrNull { it.isNearby }
                ?: nodes.firstOrNull()
            if (target == null) {
                _state.update { it.copy(syncing = false, syncStatus = "No connected watch found") }
                return@launch
            }

            val payload = WatchSyncContract.ConfigSyncPayload(
                url = validated.url,
                token = validated.token,
                ticketEndpoint = validated.ticketEndpoint,
                model = validated.model,
                profileId = savedProfile.id,
            )
            try {
                watchSync.sendConfig(target.id, payload)
                _state.update {
                    it.copy(
                        syncing = false,
                        qrPrefilledBanner = null,
                        syncStatus = "Sent to ${target.displayName}. Tap Save on watch.",
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.update {
                    it.copy(
                        syncing = false,
                        syncStatus = "Sync failed: ${e.message ?: e::class.simpleName}",
                    )
                }
            }
        }
    }

    private suspend fun resolveWatchNode(nodeId: String?): WatchNode? {
        val nodes = try {
            watchSync.connectedWatches()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            return null
        }
        _state.update { it.copy(watches = nodes) }
        return nodes.firstOrNull { nodeId != null && it.id == nodeId }
            ?: nodes.firstOrNull { it.isNearby }
            ?: nodes.firstOrNull()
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
