package com.hermes.watch

import android.content.Intent
import android.os.Bundle
import android.util.Log
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.lifecycle.lifecycleScope
import androidx.wear.compose.material3.AppScaffold
import com.google.android.gms.wearable.Wearable
import com.hermes.watch.config.CallerClassifier
import com.hermes.watch.config.ConfigIntentParser
import com.hermes.watch.config.ConfigParseResult
import com.hermes.watch.config.ConfigRequest
import com.hermes.watch.config.ExistingConfig
import com.hermes.watch.config.ParsedConfig
import com.hermes.watch.data.current
import com.hermes.watch.protocol.WatchSyncContract
import com.hermes.watch.ui.configure.ConfirmConfigScreen
import com.hermes.watch.ui.theme.HermesTheme
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await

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
        handleIntent(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIntent(intent)
    }

    private fun handleIntent(intent: Intent?) {
        val fromCompanion = intent?.getBooleanExtra(EXTRA_FROM_COMPANION, false) == true
        val sourceNodeId = intent?.getStringExtra(EXTRA_SOURCE_NODE_ID)?.takeIf { it.isNotBlank() }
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
                if (fromCompanion && sourceNodeId != null) {
                    lifecycleScope.launch {
                        sendAck(sourceNodeId, WatchSyncContract.ConfigAckPayload(accepted = false, reason = result.reason))
                        toast("Hermes config rejected: ${result.reason}")
                        finish()
                    }
                } else {
                    toast("Hermes config rejected: ${result.reason}")
                    finish()
                }
            }
            is ConfigParseResult.Valid -> lifecycleScope.launch {
                val settings = appContainer.settings.current()
                val existing = ExistingConfig(
                    url = settings.gatewayUrl,
                    ticketEndpoint = settings.ticketEndpoint,
                    token = if (result.config.token != null) appContainer.tokens.read() else null,
                )
                val needsConfirmation = fromCompanion ||
                    ConfigIntentParser.requiresConfirmation(result.source, caller, existing, result.config)
                if (needsConfirmation) {
                    showConfirmation(result.config, fromCompanion = fromCompanion, sourceNodeId = sourceNodeId)
                } else {
                    save(result.config, fromCompanion = false, sourceNodeId = null)
                }
            }
        }
    }

    private fun showConfirmation(
        config: ParsedConfig,
        fromCompanion: Boolean,
        sourceNodeId: String?,
    ) {
        setContent {
            HermesTheme {
                AppScaffold {
                    ConfirmConfigScreen(
                        origin = config.origin,
                        ticketEndpoint = config.ticketEndpoint,
                        hasToken = config.token != null,
                        onConfirm = {
                            lifecycleScope.launch {
                                save(config, fromCompanion = fromCompanion, sourceNodeId = sourceNodeId)
                            }
                        },
                        onCancel = {
                            if (fromCompanion && sourceNodeId != null) {
                                lifecycleScope.launch {
                                    sendAck(
                                        sourceNodeId,
                                        WatchSyncContract.ConfigAckPayload(accepted = false, reason = "Cancelled on watch"),
                                    )
                                    finish()
                                }
                            } else {
                                finish()
                            }
                        },
                    )
                }
            }
        }
    }

    private suspend fun save(
        config: ParsedConfig,
        fromCompanion: Boolean,
        sourceNodeId: String?,
    ) {
        val container = appContainer
        var wasDemoMode = false
        container.settings.update {
            wasDemoMode = it.demoMode
            it.copy(
                gatewayUrl = config.url,
                ticketEndpoint = ConfigIntentParser.mergedTicketEndpoint(it.gatewayUrl, it.ticketEndpoint, config),
                modelOverride = config.model ?: it.modelOverride,
                demoMode = if (fromCompanion) false else it.demoMode,
            )
        }
        if (config.token != null) container.tokens.write(config.token)
        Log.i(TAG, "Gateway configured for host ${config.host}")
        if (fromCompanion && sourceNodeId != null) {
            sendAck(sourceNodeId, WatchSyncContract.ConfigAckPayload(accepted = true, host = config.host))
        }
        val notice = when {
            fromCompanion && wasDemoMode -> "Hermes linked: ${config.host}. Restart app to leave demo mode"
            fromCompanion -> "Hermes linked: ${config.host}"
            else -> "Hermes configured: ${config.host}"
        }
        toast(notice)
        container.appScope.launch { container.connection.reconnect() }
        finish()
    }

    private suspend fun sendAck(nodeId: String, ack: WatchSyncContract.ConfigAckPayload) {
        runCatching {
            Wearable.getMessageClient(this)
                .sendMessage(nodeId, WatchSyncContract.CONFIG_ACK_PATH, WatchSyncContract.encodeAck(ack))
                .await()
        }
    }

    private fun toast(text: String) = Toast.makeText(applicationContext, text, Toast.LENGTH_LONG).show()

    companion object {
        const val EXTRA_FROM_COMPANION = "com.hermes.watch.extra.FROM_COMPANION"
        const val EXTRA_SOURCE_NODE_ID = "com.hermes.watch.extra.SOURCE_NODE_ID"
        private const val TAG = "HermesConfigure"
    }
}
