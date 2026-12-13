package com.hermes.mobile

import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.viewmodel.compose.viewModel
import com.hermes.mobile.config.QrConfigureParser
import com.hermes.mobile.ui.CompanionViewModel
import com.hermes.mobile.ui.HermesMobileRoot
import com.hermes.mobile.ui.HermesMobileTheme
import com.hermes.mobile.ui.chat.ChatViewModel
import com.hermes.mobile.ui.sessions.SessionsViewModel

class MainActivity : ComponentActivity() {
    private var incomingConfigureUri by mutableStateOf<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
        )
        incomingConfigureUri = extractConfigureUri(intent)
        val container = (applicationContext as HermesMobileApp).container
        setContent {
            HermesMobileTheme {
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
                        history = container.history,
                    )
                }
                val sessionsVm = viewModel {
                    SessionsViewModel(
                        gateway = container.gateway,
                        configStore = container.configStore,
                        history = container.history,
                    )
                }
                HermesMobileRoot(
                    companionViewModel = companionVm,
                    chatViewModel = chatVm,
                    sessionsViewModel = sessionsVm,
                    incomingConfigureUri = incomingConfigureUri,
                    onIncomingConfigureHandled = { incomingConfigureUri = null },
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        extractConfigureUri(intent)?.let { incomingConfigureUri = it }
    }

    private fun extractConfigureUri(intent: Intent?): String? {
        val data = intent?.data ?: return null
        if (!data.scheme.equals(QrConfigureParser.DEEP_LINK_SCHEME, ignoreCase = true)) return null
        if (!data.host.equals(QrConfigureParser.DEEP_LINK_HOST, ignoreCase = true)) return null
        return data.toString()
    }
}
