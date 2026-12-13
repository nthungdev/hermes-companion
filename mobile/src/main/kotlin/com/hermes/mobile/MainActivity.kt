package com.hermes.mobile

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.hermes.mobile.ui.CompanionScreen
import com.hermes.mobile.ui.CompanionViewModel
import com.hermes.mobile.ui.HermesMobileTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val container = (applicationContext as HermesMobileApp).container
        setContent {
            HermesMobileTheme {
                val vm = viewModel {
                    CompanionViewModel(
                        configStore = container.configStore,
                        gatewayClient = container.gatewayClient,
                        watchSync = container.watchSync,
                    )
                }
                val state by vm.state.collectAsStateWithLifecycle()
                CompanionScreen(
                    state = state,
                    onUrlChange = vm::onUrlChange,
                    onTokenChange = vm::onTokenChange,
                    onModelChange = vm::onModelChange,
                    onTicketEndpointChange = vm::onTicketEndpointChange,
                    onTestConnection = vm::testConnection,
                    onRefreshWatches = vm::refreshWatches,
                    onSyncToWatch = { vm.syncToWatch() },
                )
            }
        }
    }
}
