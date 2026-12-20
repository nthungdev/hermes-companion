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
import com.hermes.mobile.data.runForProfile
import com.hermes.watch.protocol.ConnectionState
import com.hermes.watch.protocol.SessionSummary
import com.hermes.watch.protocol.SessionTranscript
import com.hermes.watch.protocol.TranscriptMessage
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
)

class SessionsViewModel(
    private val gateway: MobileGateway,
    configStore: MobileConfigRepository? = null,
    private val history: ChatHistoryRepository? = null,
) : ViewModel() {
    private val _state = MutableStateFlow(SessionsUiState(loading = true))
    val state: StateFlow<SessionsUiState> = _state.asStateFlow()

    private var profile: GatewayProfileScope? = null
    private var loadingProfile = configStore != null
    private var sessionRefresh: Job? = null
    private var transcriptRefresh: Job? = null
    private var offlineConnection = false

    init {
        if (configStore == null) {
            refresh()
        } else {
            viewModelScope.launch {
                configStore.settings.map { it.gatewayScope() }.distinctUntilChanged().collectLatest { scope ->
                    sessionRefresh?.cancel()
                    transcriptRefresh?.cancel()
                    profile = scope
                    loadingProfile = false
                    offlineConnection = gateway.connectionState.value.let {
                        it is ConnectionState.Failed || it is ConnectionState.Reconnecting
                    }
                    _state.value = SessionsUiState(loading = true, profile = scope)
                    refresh()
                    scope.cacheId?.let { id ->
                        history?.sessions(id)?.collect { sessions ->
                            _state.update { it.copy(sessions = sessions, offline = it.offline && sessions.isNotEmpty()) }
                        }
                    }
                }
            }
            viewModelScope.launch {
                gateway.connectionState.collect { connection ->
                    val current = _state.value
                    val viewer = current.transcriptState as? TranscriptViewerState.Loaded
                    if (connection is ConnectionState.Connected) {
                        offlineConnection = false
                        if (current.offline && sessionRefresh?.isActive != true) refresh()
                        if (viewer?.offline == true && transcriptRefresh?.isActive != true) reloadSelectedTranscript()
                    } else if (connection is ConnectionState.Reconnecting ||
                        connection is ConnectionState.Failed || connection is ConnectionState.Disconnected
                    ) {
                        offlineConnection = true
                        _state.update {
                            it.copy(
                                offline = it.sessions.isNotEmpty(),
                                transcriptState = viewer?.copy(offline = true) ?: it.transcriptState,
                            )
                        }
                    }
                }
            }
        }
    }

    fun refresh() {
        if (loadingProfile || sessionRefresh?.isActive == true) return
        val scope = profile
        val profileId = scope?.cacheId
        _state.update { it.copy(loading = true, errorMessage = null) }
        sessionRefresh = viewModelScope.launch {
            try {
                if (profileId != null && history != null) {
                    val cached = history.sessions(profileId).first()
                    _state.update { it.copy(sessions = cached, offline = offlineConnection && cached.isNotEmpty()) }
                }
                val list = scope.runForProfile { gateway.listSessions(RoomChatHistoryRepository.SESSION_LIMIT) }
                ensureActive()
                offlineConnection = false
                if (profileId != null && history != null) {
                    history.cacheSessions(profileId, list)
                    val cached = history.sessions(profileId).first()
                    _state.update { it.copy(loading = false, sessions = cached, offline = false) }
                } else {
                    _state.update { it.copy(loading = false, sessions = list, offline = false) }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                ensureActive()
                offlineConnection = true
                _state.update {
                    it.copy(
                        loading = false,
                        offline = it.sessions.isNotEmpty(),
                        errorMessage = e.message ?: "Could not load sessions",
                    )
                }
            }
        }
    }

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
                        _state.update { it.copy(transcriptState = cached.viewer(offline = offlineConnection, cached = true)) }
                    }
                }
                val result = scope.runForProfile { gateway.getTranscript(session.id) }
                ensureActive()
                val viewerState = when (result) {
                    is SessionTranscript.Available -> {
                        val cached = if (profileId != null && history != null) {
                            history.cacheTranscript(profileId, session, result)
                        } else {
                            CachedHistory(result.messages.map { CachedMessage(it.speaker, it.text) }, result.hasOlderMessages)
                        }
                        cached.viewer()
                    }
                    SessionTranscript.Unavailable -> {
                        val cached = _state.value.transcriptState as? TranscriptViewerState.Loaded
                        cached?.copy(offline = false) ?: TranscriptViewerState.Unavailable
                    }
                }
                _state.update { it.copy(transcriptState = viewerState) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                ensureActive()
                _state.update {
                    val cached = it.transcriptState as? TranscriptViewerState.Loaded
                    it.copy(transcriptState = cached?.copy(offline = true)
                        ?: TranscriptViewerState.Error(e.message ?: "Failed to load transcript"))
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

    private fun CachedHistory.viewer(offline: Boolean = false, cached: Boolean = false): TranscriptViewerState.Loaded {
        val interrupted = unfinishedTurn?.takeIf { it.partialText.isNotBlank() || it.tools.isNotEmpty() }?.let {
            CachedMessage(TranscriptMessage.Speaker.HERMES, it.partialText.trim(), it.tools, interrupted = true)
        }
        return TranscriptViewerState.Loaded(messages + listOfNotNull(interrupted), hasOlderMessages, offline, cached)
    }
}
