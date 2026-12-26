package com.hermes.watch.ui.sessions

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.hermes.watch.data.GatewayConnection
import com.hermes.watch.data.SessionCache
import com.hermes.watch.protocol.SessionSummary
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

data class SessionsUiState(
    val loading: Boolean = true,
    val sessions: List<SessionSummary> = emptyList(),
    /** True when the list came from the local cache because the gateway call failed. */
    val fromCache: Boolean = false,
    val message: String? = null,
)

class SessionsViewModel(
    private val connection: GatewayConnection,
    private val cache: SessionCache,
) : ViewModel() {
    private val _state = MutableStateFlow(SessionsUiState())
    val state: StateFlow<SessionsUiState> = _state.asStateFlow()

    init {
        refresh()
    }

    fun refresh() {
        _state.value = _state.value.copy(loading = true)
        viewModelScope.launch {
            val cached = cache.load()
            if (cached.isNotEmpty() && _state.value.sessions.isEmpty()) {
                _state.value = SessionsUiState(loading = true, sessions = cached, fromCache = true)
            }
            try {
                connection.ensureConnected().getOrThrow()
                val remote = connection.client.listSessions(LIMIT)
                // Keep sessions started on this watch that the server list does not return.
                val merged = (remote + cached.filter { c -> remote.none { it.id == c.id } })
                    .sortedByDescending { it.updatedAtEpochMs ?: 0L }
                    .take(LIMIT)
                cache.save(merged)
                _state.value = SessionsUiState(loading = false, sessions = merged)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.value = SessionsUiState(
                    loading = false,
                    sessions = cached,
                    fromCache = true,
                    message = if (cached.isEmpty()) "No sessions yet" else "Offline: showing saved list",
                )
            }
        }
    }

    private companion object {
        const val LIMIT = 20
    }
}
