package com.hermes.watch.data

import com.hermes.watch.config.ConfigIntentParser
import com.hermes.watch.protocol.ConnectionState
import com.hermes.watch.protocol.GatewayConfig
import com.hermes.watch.protocol.GatewayUrls
import com.hermes.watch.protocol.HermesGatewayClient
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

class NotConfiguredException : IllegalStateException("Set the gateway URL in Settings")

/**
 * Owns the connection lifecycle around a [HermesGatewayClient].
 *
 * Screens call [acquire] when they become visible and [release] when they stop. The connection
 * stays open while at least one screen holds it and closes [graceMs] after the last release, so
 * the WebSocket stays up while the conversation screen is visible without a background service.
 */
class GatewayConnection(
    val client: HermesGatewayClient,
    private val settings: SettingsRepository,
    private val tokens: TokenStore,
    private val scope: CoroutineScope,
    private val graceMs: Long = 15_000L,
    onLinkStatus: suspend (LinkStatus) -> Unit = {},
) {
    val state: StateFlow<ConnectionState> get() = client.connectionState

    private val connectMutex = Mutex()
    private var holders = 0
    private var disconnectJob: Job? = null

    init {
        scope.launch {
            client.connectionState
                .map { if (it is ConnectionState.Connected) LinkStatus.CONNECTED else LinkStatus.OFFLINE }
                .distinctUntilChanged()
                .collect { onLinkStatus(it) }
        }
    }

    /** Config built from settings and the decrypted token, or null when nothing is configured. */
    suspend fun buildConfig(): GatewayConfig? {
        val s = settings.current()
        val baseUrl = when {
            s.isConfigured -> s.gatewayUrl
            s.demoMode -> DEMO_BASE_URL
            else -> return null
        }
        return GatewayConfig(
            baseUrl = baseUrl,
            token = tokens.read(),
            // Defense in depth: never send the token to a ticket endpoint off the gateway origin.
            ticketEndpoint = s.ticketEndpoint?.takeIf {
                ConfigIntentParser.validateTicketEndpoint(it, baseUrl) == null &&
                    GatewayUrls.sameOriginUrl(baseUrl, it) != null
            },
            model = s.modelOverride,
        )
    }

    suspend fun ensureConnected(): Result<ConnectionState.Connected> = connectMutex.withLock {
        (client.connectionState.value as? ConnectionState.Connected)?.let { return@withLock Result.success(it) }
        val config = buildConfig() ?: return@withLock Result.failure(NotConfiguredException())
        try {
            client.connect(config)
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            Result.failure(e)
        }
    }

    /** Drops the current connection and connects again, for example after the URL or token changed. */
    suspend fun reconnect(): Result<ConnectionState.Connected> {
        runCatching { client.disconnect() }
        return ensureConnected()
    }

    fun acquire() {
        holders++
        disconnectJob?.cancel()
        disconnectJob = null
        scope.launch { ensureConnected() }
    }

    fun release() {
        holders = (holders - 1).coerceAtLeast(0)
        if (holders == 0) {
            disconnectJob?.cancel()
            disconnectJob = scope.launch {
                delay(graceMs)
                if (holders == 0) runCatching { client.disconnect() }
            }
        }
    }

    companion object {
        const val DEMO_BASE_URL = "https://demo.hermes.invalid"
    }
}
