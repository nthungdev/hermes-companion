package com.hermes.mobile.ui.sessions

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.hermes.mobile.data.GatewayProfileScope
import com.hermes.mobile.data.MobileConfigRepository
import com.hermes.mobile.data.MobileGateway
import com.hermes.mobile.data.gatewayScope
import com.hermes.mobile.data.history.CachedHistory
import com.hermes.mobile.data.history.CachedMessage
import com.hermes.mobile.data.history.ChatHistoryRepository
import com.hermes.mobile.data.history.RoomChatHistoryRepository
import com.hermes.mobile.data.history.SessionMetadata
import com.hermes.mobile.data.runForProfile
import com.hermes.watch.protocol.ConnectionState
import com.hermes.watch.protocol.GatewayMutationResult
import com.hermes.watch.protocol.GatewayOpResult
import com.hermes.watch.protocol.GatewayProject
import com.hermes.watch.protocol.ProjectOperations
import com.hermes.watch.protocol.ProjectSession
import com.hermes.watch.protocol.SessionMutationReceipt
import com.hermes.watch.protocol.SessionSummary
import com.hermes.watch.protocol.SessionTranscript
import com.hermes.watch.protocol.TranscriptMessage
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

sealed interface TranscriptViewerState {
    data object Loading : TranscriptViewerState
    data class Loaded(
        val messages: List<CachedMessage>,
        val hasOlderMessages: Boolean,
        val offline: Boolean = false,
        val cached: Boolean = false,
    ) : TranscriptViewerState
    data object Unavailable : TranscriptViewerState
    data class Error(val message: String) : TranscriptViewerState
}

data class SessionsUiState(
    val loading: Boolean = false,
    val sessions: List<SessionSummary> = emptyList(),
    val errorMessage: String? = null,
    val selectedSession: SessionSummary? = null,
    val transcriptState: TranscriptViewerState? = null,
    val offline: Boolean = false,
    val profile: GatewayProfileScope? = null,
    val sessionSource: SessionListSource = SessionListSource.CACHED,
    val searchQuery: String = "",
    val searchMatchedInMessages: Set<String> = emptySet(),
    val capabilities: SessionProjectCapabilities = SessionProjectCapabilities.NONE,
    val projects: List<GatewayProject> = emptyList(),
    val projectsLoading: Boolean = false,
    val projectsError: String? = null,
    val selectedProjectId: String? = null,
    val projectFilterLoading: Boolean = false,
    val projectFilterError: String? = null,
    val projectFilterUnavailable: Boolean = false,
    val lostProjectAccess: Boolean = false,
    val preservedScopedDraftProjectId: String? = null,
    val archivedSessions: List<SessionSummary> = emptyList(),
    val archivedOnly: Boolean = false,
    val sessionMetadata: Map<String, SessionMetadata> = emptyMap(),
    val detailsSession: SessionSummary? = null,
    val mutationState: SessionMutationState = SessionMutationState.Idle,
    val displayedSessions: List<SessionSummary> = sessions,
) {
    /** True when a project filter is active but scoped session creation is unavailable. */
    val isProjectFilterHistoryOnly: Boolean
        get() = !selectedProjectId.isNullOrBlank() &&
            capabilities.listProjects &&
            !capabilities.canCreateScopedDraft

    /** Active project selected in the picker, or null for All projects. */
    val selectedProject: GatewayProject?
        get() = selectedProjectId?.let { id -> projects.firstOrNull { it.id == id } }

    /** Clean draft target supplied to E through B when starting a new chat from the current filter. */
    val newDraftTarget: ScopedDraftTarget
        get() = resolveScopedDraftTarget(selectedProjectId, projects, capabilities)

    /** Resolves read-only project and mutation metadata for [sessionId]. */
    fun projectContextFor(sessionId: String): SessionProjectContextInfo {
        val summary = (sessions + archivedSessions).firstOrNull { it.id == sessionId }
            ?: selectedSession?.takeIf { it.id == sessionId }
            ?: detailsSession?.takeIf { it.id == sessionId }
        val meta = sessionMetadata[sessionId]
        val project = meta?.projectId?.let { id -> projects.firstOrNull { it.id == id } }
        return SessionProjectContextInfo(
            sessionId = sessionId,
            projectId = meta?.projectId,
            projectName = project?.name,
            primaryFolder = project?.primaryFolder,
            isGatewayDefault = meta?.projectId.isNullOrBlank(),
            archived = meta?.archived == true,
            revision = meta?.revision,
            updatedAtEpochMs = summary?.updatedAtEpochMs,
        )
    }
}

class SessionsViewModel(
    private val gateway: MobileGateway,
    configStore: MobileConfigRepository? = null,
    private val history: ChatHistoryRepository? = null,
    private val projectOperations: ProjectOperations? = null,
    private val initialCapabilities: SessionProjectCapabilities? = null,
    private val revisionProvider: (sessionId: String) -> Long? = { null },
    private val requestIdGenerator: () -> String = { UUID.randomUUID().toString() },
) : ViewModel() {
    private val _state = MutableStateFlow(
        SessionsUiState(
            loading = true,
            capabilities = resolveCapabilities(gateway.connectionState.value),
        ),
    )
    val state: StateFlow<SessionsUiState> = _state.asStateFlow()

    private var profile: GatewayProfileScope? = null
    private var loadingProfile = configStore != null
    private var sessionRefresh: Job? = null
    private var transcriptRefresh: Job? = null
    private var projectsRefresh: Job? = null
    private var projectSessionsRefresh: Job? = null
    private var mutationJob: Job? = null
    private var offlineConnection = false

    // Active-profile-only local caches cleared on every profile switch.
    private var searchableMessages: Map<String, List<CachedMessage>> = emptyMap()
    private var projectSessionRows: Map<String, List<SessionSummary>> = emptyMap()
    private var localOverrides: Map<String, SessionMetadata> = emptyMap()

    init {
        if (configStore == null) {
            observeConnectionState(refreshOnConnect = false)
            refresh()
            if (capabilities().listProjects) refreshProjects()
        } else {
            viewModelScope.launch {
                configStore.settings.map { it.gatewayScope() }.distinctUntilChanged().collectLatest { scope ->
                    cancelInFlightJobs()
                    clearProfileCaches()
                    profile = scope
                    loadingProfile = false
                    offlineConnection = gateway.connectionState.value.let {
                        it is ConnectionState.Failed || it is ConnectionState.Reconnecting
                    }
                    _state.value = SessionsUiState(
                        loading = true,
                        profile = scope,
                        capabilities = resolveCapabilities(gateway.connectionState.value),
                        sessionSource = if (offlineConnection) SessionListSource.OFFLINE_CACHED else SessionListSource.CACHED,
                    )
                    refresh()
                    if (capabilities().listProjects) refreshProjects()
                    scope.cacheId?.let { id ->
                        loadSearchIndex(id, scope)
                        launch {
                            history?.sessions(id)?.collect { cached ->
                                if (profile != scope) return@collect
                                _state.update { current ->
                                    recomputeFiltered(
                                        current.copy(
                                            sessions = cached,
                                            offline = current.offline && cached.isNotEmpty(),
                                        ),
                                    )
                                }
                            }
                        }
                        launch {
                            history?.archivedSessions(id)?.collect { archived ->
                                if (profile != scope) return@collect
                                _state.update { current ->
                                    val nextArchivedOnly = current.archivedOnly && archived.isNotEmpty()
                                    recomputeFiltered(
                                        current.copy(
                                            archivedSessions = archived,
                                            archivedOnly = nextArchivedOnly,
                                        ),
                                    )
                                }
                            }
                        }
                        launch {
                            history?.sessionMetadata(id)?.collect { meta ->
                                if (profile != scope) return@collect
                                _state.update { current ->
                                    val merged = mergeMetadata(meta, localOverrides)
                                    recomputeFiltered(current.copy(sessionMetadata = merged))
                                }
                            }
                        }
                    }
                }
            }
            observeConnectionState(refreshOnConnect = true)
        }
    }

    private fun observeConnectionState(refreshOnConnect: Boolean) {
        viewModelScope.launch {
            gateway.connectionState.collect { connection ->
                val nextCaps = resolveCapabilities(connection)
                val previousCaps = _state.value.capabilities
                val current = _state.value
                val viewer = current.transcriptState as? TranscriptViewerState.Loaded
                if (connection is ConnectionState.Connected) {
                    offlineConnection = false
                    _state.update { it.copy(capabilities = nextCaps) }
                    val draftProject = current.preservedScopedDraftProjectId ?: current.selectedProjectId
                    if (nextCaps.listProjects && (!previousCaps.listProjects || _state.value.projects.isEmpty())) {
                        refreshProjects()
                    } else if (previousCaps.listProjects && !nextCaps.listProjects && !draftProject.isNullOrBlank()) {
                        _state.update {
                            it.copy(
                                lostProjectAccess = true,
                                preservedScopedDraftProjectId = draftProject,
                            )
                        }
                    }
                    if (refreshOnConnect) {
                        if (current.offline && sessionRefresh?.isActive != true) refresh()
                        if (viewer?.offline == true && transcriptRefresh?.isActive != true) reloadSelectedTranscript()
                    }
                } else if (connection is ConnectionState.Reconnecting ||
                    connection is ConnectionState.Failed || connection is ConnectionState.Disconnected
                ) {
                    offlineConnection = true
                    _state.update {
                        val hasVisible = it.sessions.isNotEmpty() || it.archivedSessions.isNotEmpty()
                        it.copy(
                            capabilities = nextCaps,
                            offline = hasVisible,
                            sessionSource = if (hasVisible) SessionListSource.OFFLINE_CACHED else it.sessionSource,
                            transcriptState = viewer?.copy(offline = true) ?: it.transcriptState,
                        )
                    }
                }
            }
        }
    }

    private fun resolveCapabilities(connection: ConnectionState): SessionProjectCapabilities =
        initialCapabilities ?: when (connection) {
            is ConnectionState.Connected -> SessionProjectCapabilities.from(connection.features)
            else -> SessionProjectCapabilities.NONE
        }

    private fun capabilities(): SessionProjectCapabilities = _state.value.capabilities

    fun refresh() {
        if (loadingProfile || sessionRefresh?.isActive == true) return
        val scope = profile
        val profileId = scope?.cacheId
        _state.update {
            it.copy(
                loading = true,
                errorMessage = null,
                sessionSource = when {
                    offlineConnection && it.sessions.isNotEmpty() -> SessionListSource.OFFLINE_CACHED
                    it.sessions.isNotEmpty() && it.sessionSource == SessionListSource.LIVE -> SessionListSource.LIVE
                    else -> SessionListSource.CACHED
                },
            )
        }
        sessionRefresh = viewModelScope.launch {
            try {
                if (profileId != null && history != null) {
                    val cached = history.sessions(profileId).first()
                    val cachedArchived = history.archivedSessions(profileId).first()
                    ensureActive()
                    if (profile != scope) return@launch
                    _state.update { current ->
                        recomputeFiltered(
                            current.copy(
                                sessions = cached,
                                archivedSessions = cachedArchived,
                                offline = offlineConnection && cached.isNotEmpty(),
                                sessionSource = if (offlineConnection) {
                                    SessionListSource.OFFLINE_CACHED
                                } else {
                                    SessionListSource.CACHED
                                },
                            ),
                        )
                    }
                }
                val list = scope.runForProfile { gateway.listSessions(RoomChatHistoryRepository.SESSION_LIMIT) }
                ensureActive()
                if (profile != scope) return@launch
                offlineConnection = false
                if (profileId != null && history != null) {
                    history.cacheSessions(profileId, list)
                    val cached = history.sessions(profileId).first()
                    val cachedArchived = history.archivedSessions(profileId).first()
                    ensureActive()
                    if (profile != scope) return@launch
                    _state.update { current ->
                        recomputeFiltered(
                            current.copy(
                                loading = false,
                                sessions = cached,
                                archivedSessions = cachedArchived,
                                offline = false,
                                sessionSource = SessionListSource.LIVE,
                            ),
                        )
                    }
                } else {
                    _state.update { current ->
                        val archivedIds = localOverrides.filterValues { it.archived }.keys
                        val activeList = list.filterNot { it.id in archivedIds }
                        val archivedList = list.filter { it.id in archivedIds }
                        recomputeFiltered(
                            current.copy(
                                loading = false,
                                sessions = activeList,
                                archivedSessions = archivedList,
                                offline = false,
                                sessionSource = SessionListSource.LIVE,
                            ),
                        )
                    }
                }
                val selectedProject = _state.value.selectedProjectId
                if (!selectedProject.isNullOrBlank() && capabilities().projectSessions) {
                    loadProjectSessions(selectedProject, scope)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                ensureActive()
                if (profile != scope) return@launch
                offlineConnection = true
                _state.update { current ->
                    val hasCached = current.sessions.isNotEmpty() || current.archivedSessions.isNotEmpty()
                    current.copy(
                        loading = false,
                        offline = hasCached,
                        sessionSource = if (hasCached) SessionListSource.OFFLINE_CACHED else current.sessionSource,
                        errorMessage = e.message ?: "Could not load sessions",
                    )
                }
            }
        }
    }

    /** Refreshes available non-archived projects without ever calling `projects.set_active`. */
    fun refreshProjects() {
        if (loadingProfile) return
        val ops = projectOperations
        if (ops == null || !capabilities().listProjects) {
            _state.update { current ->
                val affected = current.preservedScopedDraftProjectId ?: current.selectedProjectId
                current.copy(
                    projectsLoading = false,
                    projects = emptyList(),
                    lostProjectAccess = current.lostProjectAccess || (!affected.isNullOrBlank() && !capabilities().listProjects),
                )
            }
            return
        }
        projectsRefresh?.cancel()
        val scope = profile
        _state.update { it.copy(projectsLoading = true, projectsError = null) }
        projectsRefresh = viewModelScope.launch {
            try {
                val result = scope.runForProfile { ops.listProjects() }
                ensureActive()
                if (profile != scope) return@launch
                when (result) {
                    is GatewayOpResult.Ok -> {
                        val projects = result.value
                        val ids = projects.map { it.id }.toSet()
                        _state.update { current ->
                            val draftProject = current.preservedScopedDraftProjectId
                            val selectedProject = current.selectedProjectId
                            val draftLost = !draftProject.isNullOrBlank() && draftProject !in ids
                            val selectedLost = !selectedProject.isNullOrBlank() && selectedProject !in ids
                            val lost = draftLost || selectedLost
                            recomputeFiltered(
                                current.copy(
                                    projectsLoading = false,
                                    projects = projects,
                                    projectsError = null,
                                    lostProjectAccess = lost,
                                    preservedScopedDraftProjectId = when {
                                        draftLost -> draftProject
                                        selectedLost -> selectedProject
                                        else -> current.preservedScopedDraftProjectId?.takeIf { it in ids }
                                    },
                                ),
                            )
                        }
                    }
                    GatewayOpResult.Unavailable -> {
                        _state.update { current ->
                            val affected = current.preservedScopedDraftProjectId ?: current.selectedProjectId
                            current.copy(
                                projectsLoading = false,
                                projects = emptyList(),
                                projectsError = "Projects are unavailable on this gateway.",
                                lostProjectAccess = !affected.isNullOrBlank(),
                                preservedScopedDraftProjectId = affected ?: current.preservedScopedDraftProjectId,
                            )
                        }
                    }
                    GatewayOpResult.Denied -> {
                        _state.update { current ->
                            val affected = current.preservedScopedDraftProjectId ?: current.selectedProjectId
                            current.copy(
                                projectsLoading = false,
                                projects = emptyList(),
                                projectsError = "Project access was denied by this gateway.",
                                lostProjectAccess = !affected.isNullOrBlank(),
                                preservedScopedDraftProjectId = affected ?: current.preservedScopedDraftProjectId,
                            )
                        }
                    }
                    GatewayOpResult.Malformed -> {
                        _state.update {
                            it.copy(
                                projectsLoading = false,
                                projectsError = "Gateway returned an invalid project list.",
                            )
                        }
                    }
                    is GatewayOpResult.Conflict -> {
                        _state.update {
                            it.copy(
                                projectsLoading = false,
                                projectsError = "Project list conflicted with gateway state. Refresh to retry.",
                            )
                        }
                    }
                    is GatewayOpResult.Failed -> {
                        _state.update {
                            it.copy(
                                projectsLoading = false,
                                projectsError = result.redactedMessage.ifBlank { "Could not load projects." },
                            )
                        }
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                ensureActive()
                if (profile != scope) return@launch
                _state.update {
                    it.copy(
                        projectsLoading = false,
                        projectsError = e.message ?: "Could not load projects.",
                    )
                }
            }
        }
    }

    /**
     * Changes the history project filter and next-draft target.
     * Leaves the currently open chat ([SessionsUiState.selectedSession] and transcript) intact.
     * Never calls `projects.set_active`.
     */
    fun selectProject(projectId: String?) {
        val normalized = projectId?.trim()?.takeIf { it.isNotEmpty() }
        projectSessionsRefresh?.cancel()
        _state.update { current ->
            recomputeFiltered(
                current.copy(
                    selectedProjectId = normalized,
                    projectFilterError = null,
                    projectFilterUnavailable = false,
                    lostProjectAccess = if (normalized == null) {
                        current.preservedScopedDraftProjectId?.let { id ->
                            current.projects.none { it.id == id }
                        } == true
                    } else {
                        current.lostProjectAccess
                    },
                ),
            )
        }
        if (normalized != null) {
            loadProjectSessions(normalized, profile)
        }
    }

    /** Tracks the active unsent draft's captured project so losing access never silently drops it. */
    fun setActiveScopedDraftProject(projectId: String?) {
        val normalized = projectId?.trim()?.takeIf { it.isNotEmpty() }
        _state.update { current ->
            val lost = !normalized.isNullOrBlank() &&
                current.projects.isNotEmpty() &&
                current.projects.none { it.id == normalized }
            current.copy(
                preservedScopedDraftProjectId = normalized,
                lostProjectAccess = lost,
            )
        }
    }

    /** Clears a preserved draft warning only after the user chooses to start a separate chat or restore access. */
    fun clearPreservedDraftNotice() {
        _state.update { it.copy(lostProjectAccess = false, preservedScopedDraftProjectId = null) }
    }

    private fun loadProjectSessions(projectId: String, scope: GatewayProfileScope?) {
        val ops = projectOperations
        if (ops == null || !capabilities().projectSessions) {
            _state.update {
                recomputeFiltered(
                    it.copy(
                        projectFilterLoading = false,
                        projectFilterUnavailable = true,
                        projectFilterError = "Project session filtering is unavailable on this gateway.",
                    ),
                )
            }
            return
        }
        projectSessionsRefresh?.cancel()
        _state.update {
            it.copy(
                projectFilterLoading = true,
                projectFilterError = null,
                projectFilterUnavailable = false,
            )
        }
        projectSessionsRefresh = viewModelScope.launch {
            try {
                val result = scope.runForProfile { ops.projectSessions(projectId) }
                ensureActive()
                if (profile != scope || _state.value.selectedProjectId != projectId) return@launch
                when (result) {
                    is GatewayOpResult.Ok -> {
                        val summaries = result.value.map { it.toSummary() }
                        projectSessionRows = projectSessionRows + (projectId to summaries)
                        val profileId = scope?.cacheId
                        if (profileId != null && history != null) {
                            history.assignProjectSessions(profileId, projectId, summaries)
                        }
                        val metaUpdates = summaries.associate { summary ->
                            summary.id to (
                                localOverrides[summary.id]?.copy(projectId = projectId)
                                    ?: SessionMetadata(
                                        sessionId = summary.id,
                                        projectId = projectId,
                                        archived = _state.value.sessionMetadata[summary.id]?.archived == true,
                                        revision = _state.value.sessionMetadata[summary.id]?.revision,
                                    )
                                )
                        }
                        localOverrides = localOverrides + metaUpdates
                        _state.update { current ->
                            val mergedMeta = mergeMetadata(current.sessionMetadata, metaUpdates)
                            recomputeFiltered(
                                current.copy(
                                    projectFilterLoading = false,
                                    projectFilterError = null,
                                    projectFilterUnavailable = false,
                                    sessionMetadata = mergedMeta,
                                    lostProjectAccess = if (current.preservedScopedDraftProjectId == projectId) false else current.lostProjectAccess,
                                ),
                            )
                        }
                    }
                    GatewayOpResult.Denied -> {
                        _state.update { current ->
                            current.copy(
                                projectFilterLoading = false,
                                projectFilterError = "Access to this project was denied. Any draft in this project is preserved.",
                                lostProjectAccess = true,
                                preservedScopedDraftProjectId = current.preservedScopedDraftProjectId ?: projectId,
                            )
                        }
                    }
                    GatewayOpResult.Unavailable -> {
                        _state.update { current ->
                            current.copy(
                                projectFilterLoading = false,
                                projectFilterUnavailable = true,
                                projectFilterError = "Project history is unavailable on this gateway.",
                                lostProjectAccess = current.preservedScopedDraftProjectId == projectId,
                            )
                        }
                    }
                    GatewayOpResult.Malformed -> {
                        _state.update {
                            it.copy(
                                projectFilterLoading = false,
                                projectFilterError = "Gateway returned invalid project sessions.",
                            )
                        }
                    }
                    is GatewayOpResult.Conflict -> {
                        _state.update {
                            it.copy(
                                projectFilterLoading = false,
                                projectFilterError = "Project sessions changed on the gateway. Refresh to try again.",
                            )
                        }
                    }
                    is GatewayOpResult.Failed -> {
                        _state.update {
                            it.copy(
                                projectFilterLoading = false,
                                projectFilterError = result.redactedMessage.ifBlank { "Could not load project sessions." },
                            )
                        }
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                ensureActive()
                if (profile != scope) return@launch
                _state.update {
                    it.copy(
                        projectFilterLoading = false,
                        projectFilterError = e.message ?: "Could not load project sessions.",
                    )
                }
            }
        }
    }

    /** Updates the active-profile search query over loaded titles, previews, project names, and message text. */
    fun onSearchQueryChange(query: String) {
        _state.update { current ->
            recomputeFiltered(current.copy(searchQuery = query))
        }
    }

    /** Toggles between active history and chats archived on this device (never a remote archive browser). */
    fun toggleArchivedView() {
        _state.update { current ->
            val next = !current.archivedOnly && current.archivedSessions.isNotEmpty()
            recomputeFiltered(current.copy(archivedOnly = next))
        }
    }

    fun openDetails(session: SessionSummary) {
        _state.update { it.copy(detailsSession = session) }
    }

    fun closeDetails() {
        _state.update { it.copy(detailsSession = null) }
    }

    fun dismissMutationState() {
        _state.update { it.copy(mutationState = SessionMutationState.Idle) }
    }

    /**
     * Renames [sessionId] only after the gateway returns a verified [SessionMutationReceipt].
     * On revision conflict, refreshes history before allowing another decision.
     */
    fun renameSession(
        sessionId: String,
        newTitle: String,
        expectedRevision: Long? = null,
    ) {
        val trimmedTitle = newTitle.trim()
        if (sessionId.isBlank() || trimmedTitle.isEmpty()) {
            _state.update {
                it.copy(mutationState = SessionMutationState.Error(sessionId, "Enter a non-empty title."))
            }
            return
        }
        val ops = projectOperations
        if (ops == null || !capabilities().renameSession) {
            _state.update {
                it.copy(
                    mutationState = SessionMutationState.Error(
                        sessionId,
                        "Renaming chats is unavailable on this gateway.",
                    ),
                )
            }
            return
        }
        val revision = expectedRevision ?: resolveKnownRevision(sessionId)
        if (revision == null || revision < 0L) {
            _state.update {
                it.copy(
                    mutationState = SessionMutationState.Error(
                        sessionId,
                        "Session revision is unavailable. Refresh history and try again.",
                    ),
                )
            }
            return
        }
        val scope = profile
        val requestId = requestIdGenerator()
        mutationJob?.cancel()
        _state.update {
            it.copy(mutationState = SessionMutationState.InProgress(sessionId, "Renaming chat..."))
        }
        mutationJob = viewModelScope.launch {
            try {
                val result = scope.runForProfile { ops.rename(sessionId, trimmedTitle, revision, requestId) }
                ensureActive()
                if (profile != scope) return@launch
                handleMutationResult(
                    scope = scope,
                    sessionId = sessionId,
                    operation = "rename",
                    expectedTitle = trimmedTitle,
                    expectedArchived = null,
                    result = result,
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                ensureActive()
                if (profile != scope) return@launch
                _state.update {
                    it.copy(
                        mutationState = SessionMutationState.Error(
                            sessionId,
                            e.message ?: "Could not rename chat. Local history was not changed.",
                        ),
                    )
                }
            }
        }
    }

    /**
     * Archives or restores [sessionId] only after the gateway returns a verified [SessionMutationReceipt].
     * On revision conflict, refreshes history before allowing another decision.
     */
    fun setSessionArchived(
        sessionId: String,
        archived: Boolean,
        expectedRevision: Long? = null,
        isTurnActive: Boolean = false,
    ) {
        if (sessionId.isBlank()) return
        if (isTurnActive) {
            _state.update {
                it.copy(
                    mutationState = SessionMutationState.Error(
                        sessionId,
                        "Finish the current turn before managing this chat.",
                    ),
                )
            }
            return
        }
        val ops = projectOperations
        if (ops == null || !capabilities().archiveSession) {
            _state.update {
                it.copy(
                    mutationState = SessionMutationState.Error(
                        sessionId,
                        "Archive and restore are unavailable on this gateway.",
                    ),
                )
            }
            return
        }
        val revision = expectedRevision ?: resolveKnownRevision(sessionId)
        if (revision == null || revision < 0L) {
            _state.update {
                it.copy(
                    mutationState = SessionMutationState.Error(
                        sessionId,
                        "Session revision is unavailable. Refresh history and try again.",
                    ),
                )
            }
            return
        }
        val scope = profile
        val requestId = requestIdGenerator()
        mutationJob?.cancel()
        _state.update {
            it.copy(
                mutationState = SessionMutationState.InProgress(
                    sessionId,
                    if (archived) "Archiving chat..." else "Restoring chat...",
                ),
            )
        }
        mutationJob = viewModelScope.launch {
            try {
                val result = scope.runForProfile { ops.setArchived(sessionId, archived, revision, requestId) }
                ensureActive()
                if (profile != scope) return@launch
                handleMutationResult(
                    scope = scope,
                    sessionId = sessionId,
                    operation = "archive",
                    expectedTitle = null,
                    expectedArchived = archived,
                    result = result,
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                ensureActive()
                if (profile != scope) return@launch
                _state.update {
                    it.copy(
                        mutationState = SessionMutationState.Error(
                            sessionId,
                            e.message ?: "Could not update chat. Local history was not changed.",
                        ),
                    )
                }
            }
        }
    }

    private suspend fun handleMutationResult(
        scope: GatewayProfileScope?,
        sessionId: String,
        operation: String,
        expectedTitle: String?,
        expectedArchived: Boolean?,
        result: GatewayMutationResult,
    ) {
        when (result) {
            is GatewayMutationResult.Confirmed -> {
                val receipt = result.receipt
                val receiptValid = receipt.sessionId == sessionId &&
                    receipt.revision >= 0L &&
                    (expectedTitle == null || receipt.title == expectedTitle) &&
                    (expectedArchived == null || receipt.archived == expectedArchived)
                if (!receiptValid) {
                    _state.update {
                        it.copy(
                            mutationState = SessionMutationState.Error(
                                sessionId,
                                "Gateway receipt did not confirm this change. Local history was not changed.",
                            ),
                        )
                    }
                    return
                }
                applyVerifiedReceipt(scope, receipt, expectedArchived)
            }
            is GatewayMutationResult.Conflict -> {
                val profileId = scope?.cacheId
                val currentRevision = result.currentRevision
                if (currentRevision != null && currentRevision >= 0L) {
                    val prev = _state.value.sessionMetadata[sessionId]
                        ?: localOverrides[sessionId]
                        ?: SessionMetadata(sessionId = sessionId)
                    val updatedMeta = prev.copy(revision = currentRevision)
                    localOverrides = localOverrides + (sessionId to updatedMeta)
                    if (profileId != null && history != null) {
                        history.updateKnownRevision(profileId, sessionId, currentRevision)
                    }
                    _state.update { current ->
                        current.copy(
                            sessionMetadata = mergeMetadata(current.sessionMetadata, mapOf(sessionId to updatedMeta)),
                        )
                    }
                }
                // Refresh before allowing another decision.
                refresh()
                if (_state.value.selectedSession?.id == sessionId) {
                    reloadSelectedTranscript()
                }
                _state.update {
                    it.copy(
                        mutationState = SessionMutationState.Conflict(
                            sessionId = sessionId,
                            operation = operation,
                            latestRevision = currentRevision,
                            message = "This chat changed elsewhere. History is refreshing; review before trying again.",
                        ),
                    )
                }
            }
            GatewayMutationResult.Denied -> {
                _state.update {
                    it.copy(
                        mutationState = SessionMutationState.Error(
                            sessionId,
                            "Permission denied. Local history was not changed.",
                        ),
                    )
                }
            }
            GatewayMutationResult.Unavailable -> {
                _state.update {
                    it.copy(
                        mutationState = SessionMutationState.Error(
                            sessionId,
                            "This action is unavailable on the current gateway. Local history was not changed.",
                        ),
                    )
                }
            }
            GatewayMutationResult.Malformed -> {
                _state.update {
                    it.copy(
                        mutationState = SessionMutationState.Error(
                            sessionId,
                            "Gateway did not return a valid receipt. Local history was not changed.",
                        ),
                    )
                }
            }
            is GatewayMutationResult.Failed -> {
                _state.update {
                    it.copy(
                        mutationState = SessionMutationState.Error(
                            sessionId,
                            result.redactedMessage.ifBlank { "Gateway request failed. Local history was not changed." },
                        ),
                    )
                }
            }
        }
    }

    private suspend fun applyVerifiedReceipt(
        scope: GatewayProfileScope?,
        receipt: SessionMutationReceipt,
        expectedArchived: Boolean?,
    ) {
        val profileId = scope?.cacheId
        if (profileId != null && history != null) {
            history.applyMutationReceipt(profileId, receipt)
        }
        val prev = _state.value.sessionMetadata[receipt.sessionId]
            ?: localOverrides[receipt.sessionId]
            ?: SessionMetadata(sessionId = receipt.sessionId)
        val nextMeta = prev.copy(
            archived = receipt.archived ?: prev.archived,
            revision = receipt.revision,
        )
        localOverrides = localOverrides + (receipt.sessionId to nextMeta)
        _state.update { current ->
            val all = (current.sessions + current.archivedSessions).associateBy { it.id }.toMutableMap()
            val existing = all[receipt.sessionId]
            val updatedSummary = existing?.copy(title = receipt.title ?: existing.title)
                ?: SessionSummary(receipt.sessionId, receipt.title, null, null)

            var nextActive = current.sessions.map { if (it.id == receipt.sessionId) updatedSummary else it }
            var nextArchived = current.archivedSessions.map { if (it.id == receipt.sessionId) updatedSummary else it }
            if (receipt.archived == true) {
                nextActive = nextActive.filterNot { it.id == receipt.sessionId }
                if (nextArchived.none { it.id == receipt.sessionId }) {
                    nextArchived = listOf(updatedSummary) + nextArchived
                }
            } else if (receipt.archived == false) {
                nextArchived = nextArchived.filterNot { it.id == receipt.sessionId }
                if (nextActive.none { it.id == receipt.sessionId }) {
                    nextActive = listOf(updatedSummary) + nextActive
                }
            }

            val nextArchivedOnly = when {
                expectedArchived == true -> true
                expectedArchived == false -> false
                else -> current.archivedOnly && nextArchived.isNotEmpty()
            }
            val message = when (expectedArchived) {
                true -> "Chat archived on this device."
                false -> "Chat restored to history."
                null -> "Chat renamed."
            }
            recomputeFiltered(
                current.copy(
                    sessions = nextActive,
                    archivedSessions = nextArchived,
                    archivedOnly = nextArchivedOnly,
                    sessionMetadata = mergeMetadata(current.sessionMetadata, mapOf(receipt.sessionId to nextMeta)),
                    selectedSession = current.selectedSession?.let {
                        if (it.id == receipt.sessionId) updatedSummary else it
                    },
                    detailsSession = current.detailsSession?.let {
                        if (it.id == receipt.sessionId) updatedSummary else it
                    },
                    mutationState = SessionMutationState.Confirmed(receipt.sessionId, message),
                ),
            )
        }
    }

    private fun resolveKnownRevision(sessionId: String): Long? =
        _state.value.sessionMetadata[sessionId]?.revision
            ?: localOverrides[sessionId]?.revision
            ?: revisionProvider(sessionId)

    fun openTranscript(session: SessionSummary, expectedProfile: GatewayProfileScope? = profile) {
        if (loadingProfile || expectedProfile != profile) return
        transcriptRefresh?.cancel()
        val scope = profile
        val profileId = scope?.cacheId
        _state.update {
            it.copy(
                selectedSession = session,
                transcriptState = it.transcriptState.takeIf { _ -> it.selectedSession?.id == session.id }
                    ?: TranscriptViewerState.Loading,
            )
        }
        transcriptRefresh = viewModelScope.launch {
            try {
                if (profileId != null && history != null) {
                    history.history(profileId, session.id)?.let { cached ->
                        ensureActive()
                        if (profile != scope) return@launch
                        searchableMessages = searchableMessages + (session.id to cached.messages)
                        _state.update { current ->
                            recomputeFiltered(
                                current.copy(transcriptState = cached.viewer(offline = offlineConnection, cached = true)),
                            )
                        }
                    }
                }
                val result = scope.runForProfile { gateway.getTranscript(session.id) }
                ensureActive()
                if (profile != scope) return@launch
                val viewerState = when (result) {
                    is SessionTranscript.Available -> {
                        val cached = if (profileId != null && history != null) {
                            history.cacheTranscript(profileId, session, result)
                        } else {
                            CachedHistory(result.messages.map { CachedMessage(it.speaker, it.text) }, result.hasOlderMessages)
                        }
                        searchableMessages = searchableMessages + (session.id to cached.messages)
                        cached.viewer()
                    }
                    SessionTranscript.Unavailable -> {
                        val cached = _state.value.transcriptState as? TranscriptViewerState.Loaded
                        cached?.copy(offline = false) ?: TranscriptViewerState.Unavailable
                    }
                }
                _state.update { current ->
                    recomputeFiltered(current.copy(transcriptState = viewerState))
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                ensureActive()
                if (profile != scope) return@launch
                _state.update {
                    val cached = it.transcriptState as? TranscriptViewerState.Loaded
                    it.copy(
                        transcriptState = cached?.copy(offline = true)
                            ?: TranscriptViewerState.Error(e.message ?: "Failed to load transcript"),
                    )
                }
            }
        }
    }

    fun reloadSelectedTranscript() {
        _state.value.selectedSession?.let { openTranscript(it) }
    }

    fun closeTranscript() {
        transcriptRefresh?.cancel()
        _state.update { it.copy(selectedSession = null, transcriptState = null) }
    }

    private suspend fun loadSearchIndex(profileId: String, scope: GatewayProfileScope) {
        val repo = history ?: return
        val entries = repo.cachedSearchEntries(profileId)
        if (profile != scope) return
        val indexed = entries.mapNotNull { entry ->
            entry.messages.takeIf { it.isNotEmpty() }?.let { entry.session.id to it }
        }.toMap()
        if (indexed.isNotEmpty()) searchableMessages = searchableMessages + indexed
        val metaUpdates = entries.associate {
            it.session.id to SessionMetadata(
                sessionId = it.session.id,
                projectId = it.projectId,
                archived = it.archived,
                revision = it.revision,
            )
        }
        _state.update { current ->
            recomputeFiltered(
                current.copy(sessionMetadata = mergeMetadata(metaUpdates, current.sessionMetadata)),
            )
        }
    }

    private fun recomputeFiltered(state: SessionsUiState): SessionsUiState {
        val baseList = if (state.archivedOnly) state.archivedSessions else state.sessions
        val projectId = state.selectedProjectId
        val projectFiltered = if (projectId.isNullOrBlank() || !state.capabilities.listProjects) {
            baseList
        } else {
            val remoteIds = projectSessionRows[projectId]?.map { it.id }?.toSet().orEmpty()
            val byId = LinkedHashMap<String, SessionSummary>()
            baseList.forEach { session ->
                val matchesMeta = state.sessionMetadata[session.id]?.projectId == projectId
                val matchesRemote = session.id in remoteIds
                if (matchesMeta || matchesRemote) byId[session.id] = session
            }
            if (!state.archivedOnly) {
                val archivedIds = state.archivedSessions.map { it.id }.toSet()
                projectSessionRows[projectId].orEmpty().forEach { remote ->
                    if (remote.id !in archivedIds && remote.id !in byId) {
                        val archivedFlag = state.sessionMetadata[remote.id]?.archived == true
                        if (!archivedFlag) byId[remote.id] = remote
                    }
                }
            }
            byId.values.toList()
        }
        val query = state.searchQuery
        val matchedInMessages = linkedSetOf<String>()
        val filtered = if (query.isBlank()) {
            projectFiltered
        } else {
            projectFiltered.filter { session ->
                val projectName = state.sessionMetadata[session.id]?.projectId?.let { id ->
                    state.projects.firstOrNull { it.id == id }?.name
                }
                val evaluation = evaluateSessionSearch(
                    query = query,
                    session = session,
                    projectName = projectName,
                    loadedMessages = searchableMessages[session.id].orEmpty(),
                )
                if (evaluation.matches && evaluation.matchedInMessages) {
                    matchedInMessages += session.id
                }
                evaluation.matches
            }
        }
        return state.copy(
            displayedSessions = filtered,
            searchMatchedInMessages = matchedInMessages,
        )
    }

    private fun mergeMetadata(
        base: Map<String, SessionMetadata>,
        incoming: Map<String, SessionMetadata>,
    ): Map<String, SessionMetadata> {
        if (incoming.isEmpty()) return base
        val merged = base.toMutableMap()
        incoming.forEach { (id, next) ->
            val prev = merged[id]
            merged[id] = if (prev == null) {
                next
            } else {
                SessionMetadata(
                    sessionId = id,
                    projectId = next.projectId ?: prev.projectId,
                    archived = next.archived,
                    revision = next.revision ?: prev.revision,
                )
            }
        }
        return merged
    }

    private fun cancelInFlightJobs() {
        sessionRefresh?.cancel()
        transcriptRefresh?.cancel()
        projectsRefresh?.cancel()
        projectSessionsRefresh?.cancel()
        mutationJob?.cancel()
    }

    private fun clearProfileCaches() {
        searchableMessages = emptyMap()
        projectSessionRows = emptyMap()
        localOverrides = emptyMap()
    }

    private fun ProjectSession.toSummary() = SessionSummary(id, title, updatedAtEpochMs, preview)

    private fun CachedHistory.viewer(offline: Boolean = false, cached: Boolean = false): TranscriptViewerState.Loaded {
        val interrupted = unfinishedTurn?.takeIf { it.partialText.isNotBlank() || it.tools.isNotEmpty() }?.let {
            CachedMessage(TranscriptMessage.Speaker.HERMES, it.partialText.trim(), it.tools, interrupted = true)
        }
        return TranscriptViewerState.Loaded(messages + listOfNotNull(interrupted), hasOlderMessages, offline, cached)
    }
}
