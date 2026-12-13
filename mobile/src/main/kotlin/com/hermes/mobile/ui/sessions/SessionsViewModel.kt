package com.hermes.mobile.ui.sessions

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.hermes.mobile.data.MobileGateway
import com.hermes.watch.protocol.SessionSummary
import com.hermes.watch.protocol.SessionTranscript
import com.hermes.watch.protocol.TranscriptMessage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

sealed interface TranscriptViewerState {
    data object Loading : TranscriptViewerState
    data class Loaded(
        val messages: List<TranscriptMessage>,
        val hasOlderMessages: Boolean,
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
)

class SessionsViewModel(
    private val gateway: MobileGateway,
) : ViewModel() {
    private val _state = MutableStateFlow(SessionsUiState(loading = true))
    val state: StateFlow<SessionsUiState> = _state.asStateFlow()

    init {
        refresh()
    }

    fun refresh() {
        _state.update { it.copy(loading = true, errorMessage = null) }
        viewModelScope.launch {
            try {
                val list = gateway.listSessions(LIMIT)
                _state.update { it.copy(loading = false, sessions = list, errorMessage = null) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.update {
                    it.copy(
                        loading = false,
                        errorMessage = e.message ?: "Could not load sessions",
                    )
                }
            }
        }
    }

    fun openTranscript(session: SessionSummary) {
        _state.update {
            it.copy(
                selectedSession = session,
                transcriptState = TranscriptViewerState.Loading,
            )
        }
        viewModelScope.launch {
            try {
                val result = gateway.getTranscript(session.id)
                val viewerState = when (result) {
                    is SessionTranscript.Available -> TranscriptViewerState.Loaded(
                        messages = result.messages,
                        hasOlderMessages = result.hasOlderMessages,
                    )
                    SessionTranscript.Unavailable -> TranscriptViewerState.Unavailable
                }
                _state.update { it.copy(transcriptState = viewerState) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.update {
                    it.copy(
                        transcriptState = TranscriptViewerState.Error(
                            e.message ?: "Failed to load transcript",
                        ),
                    )
                }
            }
        }
    }

    fun reloadSelectedTranscript() {
        val selected = _state.value.selectedSession ?: return
        openTranscript(selected)
    }

    fun closeTranscript() {
        _state.update { it.copy(selectedSession = null, transcriptState = null) }
    }

    private companion object {
        const val LIMIT = 20
    }
}
