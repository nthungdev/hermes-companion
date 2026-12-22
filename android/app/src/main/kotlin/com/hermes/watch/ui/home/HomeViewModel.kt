package com.hermes.watch.ui.home

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.hermes.watch.data.GatewayConnection
import com.hermes.watch.data.SettingsRepository
import com.hermes.watch.protocol.ConnectionState
import com.hermes.watch.protocol.TransportMode
import com.hermes.watch.ui.approval.ApprovalOutcome
import com.hermes.watch.ui.common.ConnectionBadge
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** Request or recent decision surfaced on watch home (`view=wrist`). */
@Immutable
sealed interface HomeRequestSummary {
    val sessionId: String?

    data class Pending(
        override val sessionId: String?,
        val toolName: String,
        val summary: String,
        val actionable: Boolean,
    ) : HomeRequestSummary

    data class Resolved(
        override val sessionId: String?,
        val outcome: ApprovalOutcome,
    ) : HomeRequestSummary
}

data class HomeUiState(
    val badge: ConnectionBadge = ConnectionBadge.Connecting,
    val configured: Boolean = true,
    val requestSummary: HomeRequestSummary? = null,
)

class HomeViewModel(
    private val connection: GatewayConnection,
    settings: SettingsRepository,
    lastResolved: StateFlow<HomeRequestSummary.Resolved?> = MutableStateFlow(null),
) : ViewModel() {
    val state: StateFlow<HomeUiState> = combine(
        connection.state,
        settings.settings,
        connection.client.activeTurn,
        lastResolved,
    ) { connectionState, s, activeTurn, resolved ->
        val configured = s.isConfigured || s.demoMode
        val badge = ConnectionBadge.from(connectionState, configured)
        val canApprove = connectionState is ConnectionState.Connected &&
            connectionState.mode == TransportMode.WEBSOCKET_RPC &&
            connectionState.approvalsSupported
        val pending = activeTurn?.pendingApproval
        val summary = when {
            pending != null -> HomeRequestSummary.Pending(
                sessionId = pending.sessionId ?: activeTurn.sessionId,
                toolName = pending.toolName,
                summary = pending.summary,
                actionable = pending.actionable && canApprove,
            )
            resolved != null -> resolved
            else -> null
        }
        HomeUiState(
            badge = badge,
            configured = configured,
            requestSummary = summary,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), HomeUiState())

    fun retry() {
        viewModelScope.launch { connection.reconnect() }
    }
}
