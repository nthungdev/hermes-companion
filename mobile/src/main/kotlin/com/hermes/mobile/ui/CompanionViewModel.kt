package com.hermes.mobile.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.hermes.mobile.data.MobileConfig
import com.hermes.mobile.data.MobileConfigRepository
import com.hermes.mobile.sync.WatchNode
import com.hermes.mobile.sync.WatchSyncGateway
import com.hermes.watch.protocol.GatewayConfig
import com.hermes.watch.protocol.GatewayUrls
import com.hermes.watch.protocol.HealthResult
import com.hermes.watch.protocol.HermesGatewayClient
import com.hermes.watch.protocol.WatchSyncContract
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.net.URI
import java.net.URISyntaxException

data class CompanionUiState(
    val url: String = "",
    val token: String = "",
    val hasSavedToken: Boolean = false,
    val model: String = "",
    val ticketEndpoint: String = "",
    val testing: Boolean = false,
    val health: HealthResult? = null,
    val watches: List<WatchNode> = emptyList(),
    val loadingWatches: Boolean = false,
    val syncing: Boolean = false,
    val syncStatus: String? = null,
    val validationError: String? = null,
)

class CompanionViewModel(
    private val configStore: MobileConfigRepository,
    private val gatewayClient: HermesGatewayClient,
    private val watchSync: WatchSyncGateway,
) : ViewModel() {
    private val _state = MutableStateFlow(CompanionUiState())
    val state: StateFlow<CompanionUiState> = _state.asStateFlow()

    init {
        viewModelScope.launch {
            val saved = configStore.config.first()
            val hasToken = configStore.hasToken.first()
            _state.update { current ->
                current.copy(
                    url = current.url.ifBlank { saved.gatewayUrl },
                    model = current.model.ifBlank { saved.modelOverride.orEmpty() },
                    ticketEndpoint = current.ticketEndpoint.ifBlank { saved.ticketEndpoint.orEmpty() },
                    hasSavedToken = hasToken,
                )
            }
        }
        viewModelScope.launch {
            configStore.hasToken.collect { hasToken ->
                _state.update { it.copy(hasSavedToken = hasToken) }
            }
        }
        viewModelScope.launch {
            watchSync.acks.collect { ack ->
                val message = if (ack.accepted) {
                    val host = ack.host ?: "gateway"
                    "Saved on watch ($host)"
                } else {
                    ack.reason ?: "Cancelled on watch"
                }
                _state.update { it.copy(syncing = false, syncStatus = message) }
            }
        }
        refreshWatches()
    }

    fun onUrlChange(value: String) = _state.update { it.copy(url = value, validationError = null) }

    fun onTokenChange(value: String) = _state.update { it.copy(token = value, validationError = null) }

    fun onModelChange(value: String) = _state.update { it.copy(model = value, validationError = null) }

    fun onTicketEndpointChange(value: String) =
        _state.update { it.copy(ticketEndpoint = value, validationError = null) }

    fun refreshWatches() {
        _state.update { it.copy(loadingWatches = true) }
        viewModelScope.launch {
            val nodes = try {
                watchSync.connectedWatches()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                emptyList()
            }
            _state.update { current ->
                current.copy(
                    watches = nodes,
                    loadingWatches = false,
                    syncStatus = if (nodes.isEmpty() && current.syncStatus == null) {
                        "No connected watch found"
                    } else {
                        current.syncStatus
                    },
                )
            }
        }
    }

    fun testConnection() {
        viewModelScope.launch {
            val validated = validateInputs() ?: return@launch
            configStore.save(
                MobileConfig(validated.url, validated.ticketEndpoint, validated.model),
                validated.token,
            )
            _state.update { it.copy(testing = true, health = null, validationError = null) }
            val result = try {
                gatewayClient.healthCheck(
                    GatewayConfig(
                        baseUrl = validated.url,
                        token = validated.token,
                        ticketEndpoint = validated.ticketEndpoint,
                        model = validated.model,
                    ),
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                HealthResult(false, null, null, null, e.message ?: "Health check failed")
            }
            _state.update { it.copy(testing = false, health = result) }
        }
    }

    fun syncToWatch(nodeId: String? = null) {
        viewModelScope.launch {
            val validated = validateInputs() ?: return@launch
            configStore.save(
                MobileConfig(validated.url, validated.ticketEndpoint, validated.model),
                validated.token,
            )

            _state.update { it.copy(syncing = true, syncStatus = null, validationError = null) }
            val nodes = try {
                watchSync.connectedWatches()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.update {
                    it.copy(
                        syncing = false,
                        syncStatus = e.message ?: "Could not query connected watches",
                    )
                }
                return@launch
            }
            _state.update { it.copy(watches = nodes) }

            val target = nodes.firstOrNull { nodeId != null && it.id == nodeId }
                ?: nodes.firstOrNull { it.isNearby }
                ?: nodes.firstOrNull()
            if (target == null) {
                _state.update { it.copy(syncing = false, syncStatus = "No connected watch found") }
                return@launch
            }

            val payload = WatchSyncContract.ConfigSyncPayload(
                url = validated.url,
                token = validated.token,
                ticketEndpoint = validated.ticketEndpoint,
                model = validated.model,
            )
            try {
                watchSync.sendConfig(target.id, payload)
                _state.update {
                    it.copy(
                        syncing = false,
                        syncStatus = "Sent to ${target.displayName}. Tap Save on watch.",
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.update {
                    it.copy(
                        syncing = false,
                        syncStatus = "Sync failed: ${e.message ?: e::class.simpleName}",
                    )
                }
            }
        }
    }

    private suspend fun validateInputs(): ValidatedInput? {
        val current = _state.value
        val url = validateUrl(current.url)
        if (url is UrlValidation.Invalid) {
            _state.update { it.copy(validationError = url.reason) }
            return null
        }
        val normalizedUrl = (url as UrlValidation.Valid).normalized

        val typedToken = current.token.trim().takeIf { it.isNotEmpty() }
        if (typedToken != null) {
            val tokenError = validateToken(typedToken)
            if (tokenError != null) {
                _state.update { it.copy(validationError = tokenError) }
                return null
            }
        }
        val effectiveToken = typedToken ?: configStore.readToken()

        val ticket = current.ticketEndpoint.trim().takeIf { it.isNotEmpty() }
        if (ticket != null) {
            val badPath = !GatewayUrls.isAbsolute(ticket) &&
                (!ticket.startsWith("/") || ticket.startsWith("//") || ticket.contains('\\'))
            if (badPath || ticket.any { it.isWhitespace() || it.isISOControl() } ||
                GatewayUrls.sameOriginUrl(normalizedUrl, ticket) == null
            ) {
                _state.update { it.copy(validationError = "Ticket endpoint must stay on the gateway origin") }
                return null
            }
        }

        val model = current.model.trim().takeIf { it.isNotEmpty() }
        if (model != null && (model.length > MAX_MODEL_LENGTH || model.any { it.isISOControl() })) {
            _state.update { it.copy(validationError = "Model name is invalid") }
            return null
        }

        return ValidatedInput(
            url = normalizedUrl,
            token = effectiveToken,
            ticketEndpoint = ticket,
            model = model,
        )
    }

    private data class ValidatedInput(
        val url: String,
        val token: String?,
        val ticketEndpoint: String?,
        val model: String?,
    )

    private sealed interface UrlValidation {
        data class Valid(val normalized: String) : UrlValidation
        data class Invalid(val reason: String) : UrlValidation
    }

    private fun validateUrl(raw: String): UrlValidation {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return UrlValidation.Invalid("Enter your Hermes gateway URL")
        if (trimmed.length > MAX_URL_LENGTH) return UrlValidation.Invalid("URL is too long")
        if (trimmed.any { it.isWhitespace() || it.isISOControl() }) return UrlValidation.Invalid("URL contains spaces")
        val uri = try {
            URI(trimmed)
        } catch (_: URISyntaxException) {
            return UrlValidation.Invalid("URL is malformed")
        }
        val scheme = uri.scheme?.lowercase() ?: return UrlValidation.Invalid("URL needs http:// or https://")
        if (scheme != "http" && scheme != "https") return UrlValidation.Invalid("Only http and https are supported")
        val host = uri.host?.lowercase()?.trimEnd('.')
        if (host.isNullOrEmpty()) return UrlValidation.Invalid("URL has no host")
        if (uri.rawUserInfo != null) return UrlValidation.Invalid("Put the token in the token field, not in the URL")
        if (uri.rawQuery != null || uri.rawFragment != null) {
            return UrlValidation.Invalid("Base URL must not have a query or fragment")
        }
        if (scheme == "http" && !isPrivateHost(host)) {
            return UrlValidation.Invalid("Use https for public hosts (http is allowed only on LAN or Tailscale)")
        }
        return UrlValidation.Valid(GatewayUrls.normalizeBase(trimmed))
    }

    private fun validateToken(token: String): String? {
        if (token.length > MAX_TOKEN_LENGTH) return "Token is too long"
        if (token.any { it.code < 0x21 || it.code > 0x7e }) return "Token has unsupported characters"
        return null
    }

    private fun isPrivateHost(rawHost: String): Boolean {
        val host = rawHost.lowercase().removePrefix("[").removeSuffix("]").trimEnd('.')
        if (host == "localhost" || host.endsWith(".localhost") || host == "::1") return true
        if (host == "ts.net" || host.endsWith(".ts.net")) return true
        val parts = host.split('.')
        if (parts.size != 4) return false
        val octets = IntArray(4)
        for ((i, part) in parts.withIndex()) {
            if (part.isEmpty() || part.length > 3 || part.any { !it.isDigit() }) return false
            val value = part.toInt()
            if (value > 255) return false
            octets[i] = value
        }
        val (a, b) = octets[0] to octets[1]
        return a == 127 || a == 10 || (a == 172 && b in 16..31) || (a == 192 && b == 168) || (a == 100 && b in 64..127)
    }

    companion object {
        private const val MAX_URL_LENGTH = 2048
        private const val MAX_TOKEN_LENGTH = 1024
        private const val MAX_MODEL_LENGTH = 128
    }
}
