package com.hermes.watch

import android.os.Bundle
import android.util.Log
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.lifecycle.lifecycleScope
import androidx.wear.compose.material3.AppScaffold
import android.content.Intent
import com.hermes.watch.config.CallerClassifier
import com.hermes.watch.config.ConfigIntentParser
import com.hermes.watch.config.ExistingConfig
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
 * these intents. A malicious app could point the watch at its own gateway, or at a ticket endpoint
 * that collects the bearer token. Mitigations:
 * - The ticket endpoint must be a path or share the gateway origin (see [ConfigIntentParser]).
 * - Deep links and intents from other apps always show a confirmation screen with the origin and
 *   the ticket endpoint, even on first setup.
 * - Only `adb shell am start` saves silently, and only on first setup or when the origin, ticket
 *   endpoint and token stay the same.
 * - Touches are filtered while another window covers this one (tapjacking).
 * The token is never logged or shown.
 */
class ConfigureActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.decorView.filterTouchesWhenObscured = true
        val caller = CallerClassifier.classify(
            referrerPackage = referrer?.takeIf { it.scheme == "android-app" }?.host,
            hasReferrerExtra = intent?.hasExtra(Intent.EXTRA_REFERRER) == true ||
                intent?.hasExtra(Intent.EXTRA_REFERRER_NAME) == true,
            callingPackage = callingPackage,
        )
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
                val settings = appContainer.settings.current()
                val existing = ExistingConfig(
                    url = settings.gatewayUrl,
                    ticketEndpoint = settings.ticketEndpoint,
                    token = if (result.config.token != null) appContainer.tokens.read() else null,
                )
                if (ConfigIntentParser.requiresConfirmation(result.source, caller, existing, result.config)) {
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
                        origin = config.origin,
                        ticketEndpoint = config.ticketEndpoint,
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
                ticketEndpoint = ConfigIntentParser.mergedTicketEndpoint(it.gatewayUrl, it.ticketEndpoint, config),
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
