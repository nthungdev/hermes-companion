package com.hermes.watch.ui.home

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.hermes.watch.data.GatewayConnection
import com.hermes.watch.data.SettingsRepository
import com.hermes.watch.ui.common.ConnectionBadge
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class HomeUiState(
    val badge: ConnectionBadge = ConnectionBadge.Connecting,
    val configured: Boolean = true,
)

class HomeViewModel(
    private val connection: GatewayConnection,
    settings: SettingsRepository,
) : ViewModel() {
    val state: StateFlow<HomeUiState> = combine(connection.state, settings.settings) { connectionState, s ->
        val configured = s.isConfigured || s.demoMode
        HomeUiState(badge = ConnectionBadge.from(connectionState, configured), configured = configured)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), HomeUiState())

    fun retry() {
        viewModelScope.launch { connection.reconnect() }
    }
}
