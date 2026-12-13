package com.hermes.mobile

import android.content.Intent
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.hermes.mobile.config.QrConfigureParser
import com.hermes.mobile.ui.CompanionViewModel
import com.hermes.mobile.ui.HermesMobileRoot
import com.hermes.mobile.ui.HermesMobileTheme
import com.hermes.mobile.ui.chat.ChatViewModel
import com.hermes.mobile.ui.sessions.SessionsViewModel

class MainActivity : ComponentActivity() {
    private var incomingConfigureUri by mutableStateOf<String?>(null)
    private var incomingHandoffRequested by mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.decorView.filterTouchesWhenObscured = true
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            window.setHideOverlayWindows(true)
        }
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
        )
        incomingConfigureUri = extractConfigureUri(intent)
        incomingHandoffRequested = isHandoffUri(intent)
        val container = (applicationContext as HermesMobileApp).container
        setContent {
            HermesMobileTheme {
                val pendingHandoff by container.handoffCoordinator.pending.collectAsStateWithLifecycle()
                val companionVm = viewModel {
                    CompanionViewModel(
                        configStore = container.configStore,
                        gatewayClient = container.gatewayClient,
                        watchSync = container.watchSync,
                        gateway = container.gateway,
                    )
                }
                val chatVm = viewModel {
                    ChatViewModel(
                        gateway = container.gateway,
                        configStore = container.configStore,
                        watchSync = container.watchSync,
                    )
                }
                val sessionsVm = viewModel {
                    SessionsViewModel(
                        gateway = container.gateway,
                    )
                }
                HermesMobileRoot(
                    companionViewModel = companionVm,
                    chatViewModel = chatVm,
                    sessionsViewModel = sessionsVm,
                    incomingConfigureUri = incomingConfigureUri,
                    onIncomingConfigureHandled = { incomingConfigureUri = null },
                    incomingHandoffRequested = incomingHandoffRequested,
                    onIncomingHandoffRequestedHandled = { incomingHandoffRequested = false },
                    pendingHandoff = pendingHandoff,
                    onPendingHandoffHandled = container.handoffCoordinator::markHandled,
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        extractConfigureUri(intent)?.let { incomingConfigureUri = it }
        if (isHandoffUri(intent)) incomingHandoffRequested = true
    }

    private fun extractConfigureUri(intent: Intent?): String? {
        val data = intent?.data ?: return null
        if (!data.scheme.equals(QrConfigureParser.DEEP_LINK_SCHEME, ignoreCase = true)) return null
        if (!data.host.equals(QrConfigureParser.DEEP_LINK_HOST, ignoreCase = true)) return null
        return data.toString()
    }

    private fun isHandoffUri(intent: Intent?): Boolean {
        val data = intent?.data ?: return false
        return data.scheme.equals(QrConfigureParser.DEEP_LINK_SCHEME, ignoreCase = true) &&
            data.host.equals(HANDOFF_DEEP_LINK_HOST, ignoreCase = true)
    }

    private companion object {
        const val HANDOFF_DEEP_LINK_HOST = "handoff"
    }
}
