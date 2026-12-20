package com.hermes.watch.data

import com.hermes.watch.protocol.SessionSummary
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first

/** Non-secret settings. The auth token lives in [TokenStore], never here. */
data class AppSettings(
    val gatewayUrl: String = "",
    val ticketEndpoint: String? = null,
    val modelOverride: String? = null,
    val profileId: String? = null,
    val ttsVoice: String? = null,
    val ttsSpeed: Float = SpeechRate.DEFAULT,
    val autoListen: Boolean = true,
    val demoMode: Boolean = false,
) {
    val isConfigured: Boolean get() = gatewayUrl.isNotBlank()
}

/** Last known link state, written by the app and read by the complication. */
enum class LinkStatus { CONNECTED, OFFLINE }

interface SettingsRepository {
    val settings: Flow<AppSettings>
    val linkStatus: Flow<LinkStatus>
    suspend fun update(transform: (AppSettings) -> AppSettings)
    suspend fun setLinkStatus(status: LinkStatus)
}

suspend fun SettingsRepository.current(): AppSettings = settings.first()

/** Stores the gateway bearer token. Implementations keep ciphertext only. */
interface TokenStore {
    val hasToken: Flow<Boolean>
    suspend fun read(): String?

    /** Saves [token], or deletes the stored token when null. */
    suspend fun write(token: String?)
}

/** Local copy of recent sessions, used when `listSessions` fails or the server has no list endpoint. */
interface SessionCache {
    suspend fun load(): List<SessionSummary>
    suspend fun save(sessions: List<SessionSummary>)
    suspend fun upsert(session: SessionSummary)
}

interface QuickPromptsRepository {
    val prompts: Flow<List<String>>
    suspend fun setPrompts(prompts: List<String>)

    companion object {
        val DEFAULTS = listOf("Status check", "Summarize inbox", "Check homelab")
        const val MAX_PROMPTS = 12
        const val MAX_PROMPT_LENGTH = 200
    }
}

/** TTS speed steps offered in settings: 0.8x to 1.5x in 0.1 steps. */
object SpeechRate {
    const val DEFAULT = 1.0f
    val STEPS: List<Float> = listOf(0.8f, 0.9f, 1.0f, 1.1f, 1.2f, 1.3f, 1.4f, 1.5f)

    fun clamp(value: Float): Float = STEPS.minBy { kotlin.math.abs(it - value) }

    fun step(current: Float, delta: Int): Float {
        val index = STEPS.indexOf(clamp(current))
        return STEPS[(index + delta).coerceIn(0, STEPS.lastIndex)]
    }

    fun label(value: Float): String = "%.1fx".format(java.util.Locale.US, clamp(value))
}
