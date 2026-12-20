package com.hermes.watch.data

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import com.hermes.watch.protocol.SessionSummary
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put

internal object Keys {
    val GATEWAY_URL = stringPreferencesKey("gateway_url")
    val TICKET_ENDPOINT = stringPreferencesKey("ticket_endpoint")
    val MODEL = stringPreferencesKey("model_override")
    val PROFILE_ID = stringPreferencesKey("profile_id")
    val TTS_VOICE = stringPreferencesKey("tts_voice")
    val TTS_SPEED = floatPreferencesKey("tts_speed")
    val AUTO_LISTEN = booleanPreferencesKey("auto_listen")
    val DEMO_MODE = booleanPreferencesKey("demo_mode")
    val LINK_STATUS = stringPreferencesKey("link_status")
    val SESSION_CACHE = stringPreferencesKey("session_cache_v1")
    val QUICK_PROMPTS = stringPreferencesKey("quick_prompts_v1")
    val TOKEN_CIPHERTEXT = stringPreferencesKey("token_ciphertext_v1")
}

class DataStoreSettingsRepository(private val store: DataStore<Preferences>) : SettingsRepository {
    override val settings: Flow<AppSettings> = store.data.map { p ->
        AppSettings(
            gatewayUrl = p[Keys.GATEWAY_URL].orEmpty(),
            ticketEndpoint = p[Keys.TICKET_ENDPOINT],
            modelOverride = p[Keys.MODEL],
            profileId = p[Keys.PROFILE_ID],
            ttsVoice = p[Keys.TTS_VOICE],
            ttsSpeed = SpeechRate.clamp(p[Keys.TTS_SPEED] ?: SpeechRate.DEFAULT),
            autoListen = p[Keys.AUTO_LISTEN] ?: true,
            demoMode = p[Keys.DEMO_MODE] ?: false,
        )
    }.distinctUntilChanged()

    override val linkStatus: Flow<LinkStatus> = store.data.map { p ->
        p[Keys.LINK_STATUS]?.let { runCatching { LinkStatus.valueOf(it) }.getOrNull() } ?: LinkStatus.OFFLINE
    }.distinctUntilChanged()

    override suspend fun update(transform: (AppSettings) -> AppSettings) {
        val next = transform(settings.first())
        store.edit { p ->
            p[Keys.GATEWAY_URL] = next.gatewayUrl
            p.setOrRemove(Keys.TICKET_ENDPOINT, next.ticketEndpoint)
            p.setOrRemove(Keys.MODEL, next.modelOverride)
            p.setOrRemove(Keys.PROFILE_ID, next.profileId)
            p.setOrRemove(Keys.TTS_VOICE, next.ttsVoice)
            p[Keys.TTS_SPEED] = SpeechRate.clamp(next.ttsSpeed)
            p[Keys.AUTO_LISTEN] = next.autoListen
            p[Keys.DEMO_MODE] = next.demoMode
        }
    }

    override suspend fun setLinkStatus(status: LinkStatus) {
        store.edit { it[Keys.LINK_STATUS] = status.name }
    }
}

class DataStoreSessionCache(
    private val store: DataStore<Preferences>,
    private val maxEntries: Int = 30,
) : SessionCache {
    override suspend fun load(): List<SessionSummary> =
        store.data.first()[Keys.SESSION_CACHE]?.let(::decode).orEmpty()

    override suspend fun save(sessions: List<SessionSummary>) {
        store.edit { it[Keys.SESSION_CACHE] = encode(sessions.distinctBy { s -> s.id }.take(maxEntries)) }
    }

    override suspend fun upsert(session: SessionSummary) {
        store.edit { p ->
            val existing = p[Keys.SESSION_CACHE]?.let(::decode).orEmpty()
            val previous = existing.firstOrNull { it.id == session.id }
            val merged = session.copy(title = session.title ?: previous?.title)
            p[Keys.SESSION_CACHE] = encode((listOf(merged) + existing.filter { it.id != session.id }).take(maxEntries))
        }
    }

    internal companion object {
        fun encode(sessions: List<SessionSummary>): String = buildJsonArray {
            for (s in sessions) {
                add(
                    buildJsonObject {
                        put("id", s.id)
                        put("title", s.title)
                        put("updated", s.updatedAtEpochMs)
                        put("preview", s.preview)
                    },
                )
            }
        }.toString()

        fun decode(raw: String): List<SessionSummary> = runCatching {
            (Json.parseToJsonElement(raw) as JsonArray).mapNotNull { element ->
                val obj = element as? JsonObject ?: return@mapNotNull null
                val id = obj["id"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
                SessionSummary(
                    id = id,
                    title = obj["title"]?.jsonPrimitive?.contentOrNull,
                    updatedAtEpochMs = obj["updated"]?.jsonPrimitive?.longOrNull,
                    preview = obj["preview"]?.jsonPrimitive?.contentOrNull,
                )
            }
        }.getOrDefault(emptyList())
    }
}

class DataStoreQuickPromptsRepository(private val store: DataStore<Preferences>) : QuickPromptsRepository {
    override val prompts: Flow<List<String>> = store.data.map { p ->
        p[Keys.QUICK_PROMPTS]?.let(::decode) ?: QuickPromptsRepository.DEFAULTS
    }.distinctUntilChanged()

    override suspend fun setPrompts(prompts: List<String>) {
        val cleaned = prompts.map { it.trim().take(QuickPromptsRepository.MAX_PROMPT_LENGTH) }
            .filter { it.isNotEmpty() }
            .distinct()
            .take(QuickPromptsRepository.MAX_PROMPTS)
        store.edit { p ->
            p[Keys.QUICK_PROMPTS] = JsonArray(cleaned.map { JsonPrimitive(it) }).toString()
        }
    }

    private fun decode(raw: String): List<String>? = runCatching {
        (Json.parseToJsonElement(raw) as JsonArray).mapNotNull { it.jsonPrimitive.contentOrNull }
    }.getOrNull()
}

private fun <T> androidx.datastore.preferences.core.MutablePreferences.setOrRemove(key: Preferences.Key<T>, value: T?) {
    if (value == null) remove(key) else set(key, value)
}
