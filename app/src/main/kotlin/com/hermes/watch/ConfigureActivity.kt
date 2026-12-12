package com.hermes.watch

import android.os.Bundle
import android.util.Log
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.lifecycle.lifecycleScope
import androidx.wear.compose.material3.AppScaffold
import com.hermes.watch.config.ConfigIntentParser
import com.hermes.watch.config.ConfigParseResult
import com.hermes.watch.config.ConfigRequest
import com.hermes.watch.config.ParsedConfig
import com.hermes.watch.data.current
import com.hermes.watch.ui.configure.ConfirmConfigScreen
import com.hermes.watch.ui.theme.HermesTheme
import kotlinx.coroutines.launch

/**
 * Exported entry point that writes gateway credentials.
 *
 * Two ways in:
 * - `adb shell am start -a com.hermes.watch.CONFIGURE -e url https://… -e token …`
 *   (optional `-e ticket_endpoint …`, `-e model …`).
 * - `hermes-watch://configure?url=…&token=…`, for example from a QR code.
 *
 * Risk: Android cannot limit an exported activity to the adb shell, so any installed app can send
 * these intents. A malicious app could point the watch at its own gateway and read later prompts.
 * Mitigations: deep links always show a confirmation screen with the target host; the explicit
 * action saves silently only on first setup or when the host does not change, and otherwise asks
 * too. The token is never logged or shown.
 */
class ConfigureActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val request = ConfigRequest(
            action = intent?.action,
            extras = listOf(
                ConfigIntentParser.EXTRA_URL,
                ConfigIntentParser.EXTRA_TOKEN,
                ConfigIntentParser.EXTRA_TICKET_ENDPOINT,
                ConfigIntentParser.EXTRA_MODEL,
            ).associateWith { key -> runCatching { intent?.getStringExtra(key) }.getOrNull() },
            dataUri = intent?.dataString,
        )
        when (val result = ConfigIntentParser.parse(request)) {
            is ConfigParseResult.Invalid -> {
                Log.w(TAG, "Rejected configure intent: ${result.reason}")
                toast("Hermes config rejected: ${result.reason}")
                finish()
            }
            is ConfigParseResult.Valid -> lifecycleScope.launch {
                val existing = appContainer.settings.current().gatewayUrl
                if (ConfigIntentParser.requiresConfirmation(result.source, existing, result.config.host)) {
                    showConfirmation(result.config)
                } else {
                    save(result.config)
                }
            }
        }
    }

    private fun showConfirmation(config: ParsedConfig) {
        setContent {
            HermesTheme {
                AppScaffold {
                    ConfirmConfigScreen(
                        host = config.host,
                        hasToken = config.token != null,
                        onConfirm = { lifecycleScope.launch { save(config) } },
                        onCancel = { finish() },
                    )
                }
            }
        }
    }

    private suspend fun save(config: ParsedConfig) {
        val container = appContainer
        container.settings.update {
            it.copy(
                gatewayUrl = config.url,
                ticketEndpoint = config.ticketEndpoint ?: it.ticketEndpoint,
                modelOverride = config.model ?: it.modelOverride,
            )
        }
        if (config.token != null) container.tokens.write(config.token)
        Log.i(TAG, "Gateway configured for host ${config.host}")
        toast("Hermes configured: ${config.host}")
        container.appScope.launch { container.connection.reconnect() }
        finish()
    }

    private fun toast(text: String) = Toast.makeText(applicationContext, text, Toast.LENGTH_LONG).show()

    private companion object {
        const val TAG = "HermesConfigure"
    }
}
