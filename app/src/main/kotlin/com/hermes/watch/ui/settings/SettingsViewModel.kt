package com.hermes.watch.ui.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.hermes.watch.config.ConfigIntentParser
import com.hermes.watch.config.UrlPolicy
import com.hermes.watch.data.AppSettings
import com.hermes.watch.data.GatewayConnection
import com.hermes.watch.data.SettingsRepository
import com.hermes.watch.data.SpeechRate
import com.hermes.watch.data.TokenStore
import com.hermes.watch.data.current
import com.hermes.watch.protocol.ConnectionState
import com.hermes.watch.protocol.HealthResult
import com.hermes.watch.voice.SpeechOutput
import com.hermes.watch.voice.VoiceOption
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class SettingsUiState(
    val settings: AppSettings = AppSettings(),
    val hasToken: Boolean = false,
    val models: List<String> = emptyList(),
    val modelsLoading: Boolean = false,
    val voices: List<VoiceOption> = emptyList(),
    val health: HealthResult? = null,
    val testing: Boolean = false,
    val message: String? = null,
)

private data class Transient(
    val models: List<String> = emptyList(),
    val modelsLoading: Boolean = false,
    val voices: List<VoiceOption> = emptyList(),
    val health: HealthResult? = null,
    val testing: Boolean = false,
    val message: String? = null,
)

class SettingsViewModel(
    private val settings: SettingsRepository,
    private val tokens: TokenStore,
    private val connection: GatewayConnection,
    private val speechOutput: SpeechOutput,
) : ViewModel() {
    private val transient = MutableStateFlow(Transient())

    val state: StateFlow<SettingsUiState> = combine(settings.settings, tokens.hasToken, transient) { s, hasToken, t ->
        SettingsUiState(
            settings = s,
            hasToken = hasToken,
            models = t.models,
            modelsLoading = t.modelsLoading,
            voices = t.voices,
            health = t.health,
            testing = t.testing,
            message = t.message,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), SettingsUiState())

    fun setGatewayUrl(raw: String) {
        when (val result = UrlPolicy.validateBaseUrl(raw)) {
            is UrlPolicy.Result.Invalid -> showMessage(result.reason)
            is UrlPolicy.Result.Valid -> viewModelScope.launch {
                settings.update {
                    // An absolute ticket endpoint on the old origin must not receive the token for the new one.
                    val keepTicket = ConfigIntentParser.validateTicketEndpoint(it.ticketEndpoint, result.normalized) == null
                    val keepProfile = UrlPolicy.origin(it.gatewayUrl) == UrlPolicy.origin(result.normalized)
                    it.copy(
                        gatewayUrl = result.normalized,
                        ticketEndpoint = it.ticketEndpoint.takeIf { keepTicket },
                        profileId = it.profileId.takeIf { keepProfile },
                    )
                }
                showMessage("Gateway saved")
                connection.reconnect()
            }
        }
    }

    fun setToken(raw: String) {
        val token = raw.trim()
        if (token.isEmpty()) {
            viewModelScope.launch { tokens.write(null); showMessage("Token removed") }
            return
        }
        ConfigIntentParser.validateToken(token)?.let { showMessage(it); return }
        viewModelScope.launch {
            tokens.write(token)
            showMessage("Token saved")
            connection.reconnect()
        }
    }

    fun setTicketEndpoint(raw: String) {
        val value = raw.trim().takeIf { it.isNotEmpty() }
        viewModelScope.launch {
            val baseUrl = settings.current().gatewayUrl
            ConfigIntentParser.validateTicketEndpoint(value, baseUrl)?.let { showMessage(it); return@launch }
            settings.update { it.copy(ticketEndpoint = value) }
        }
    }

    fun setModel(model: String?) {
        viewModelScope.launch { settings.update { it.copy(modelOverride = model) } }
    }

    fun setVoice(name: String?) {
        viewModelScope.launch { settings.update { it.copy(ttsVoice = name) } }
    }

    fun changeSpeed(delta: Int) {
        viewModelScope.launch { settings.update { it.copy(ttsSpeed = SpeechRate.step(it.ttsSpeed, delta)) } }
    }

    fun setAutoListen(enabled: Boolean) {
        viewModelScope.launch { settings.update { it.copy(autoListen = enabled) } }
    }

    fun setDemoMode(enabled: Boolean) {
        viewModelScope.launch {
            settings.update { it.copy(demoMode = enabled) }
            showMessage("Restart the app to apply demo mode")
        }
    }

    fun runHealthCheck() {
        transient.update { it.copy(testing = true, health = null) }
        viewModelScope.launch {
            val result = try {
                val config = connection.buildConfig()
                if (config == null) {
                    HealthResult(false, null, null, null, "Set the gateway URL first")
                } else {
                    connection.client.healthCheck(config)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                HealthResult(false, null, null, null, e.message ?: "Health check failed")
            }
            transient.update { it.copy(testing = false, health = result) }
        }
    }

    fun loadModels() {
        transient.update { it.copy(modelsLoading = true) }
        viewModelScope.launch {
            val models = try {
                connection.ensureConnected().getOrThrow()
                connection.client.describeRuntime().models
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                (connection.state.value as? ConnectionState.Connected)?.runtime?.models.orEmpty()
            }
            transient.update {
                it.copy(models = models, modelsLoading = false, message = if (models.isEmpty()) "No models reported" else it.message)
            }
        }
    }

    fun loadVoices() {
        viewModelScope.launch {
            val voices = runCatching { speechOutput.voices() }.getOrDefault(emptyList())
            transient.update { it.copy(voices = voices) }
        }
    }

    fun clearMessage() = transient.update { it.copy(message = null) }

    private fun showMessage(text: String) = transient.update { it.copy(message = text) }
}
