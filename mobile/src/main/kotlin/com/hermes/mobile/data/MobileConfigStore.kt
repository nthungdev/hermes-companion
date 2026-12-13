package com.hermes.mobile.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import com.google.crypto.tink.Aead
import com.google.crypto.tink.KeyTemplates
import com.google.crypto.tink.RegistryConfiguration
import com.google.crypto.tink.aead.AeadConfig
import com.google.crypto.tink.integration.android.AndroidKeysetManager
import com.hermes.watch.protocol.WatchSyncContract
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import java.security.GeneralSecurityException
import java.util.Base64
import java.util.UUID

data class MobileConfig(
    val gatewayUrl: String = "",
    val ticketEndpoint: String? = null,
    val modelOverride: String? = null,
)

@Serializable
data class GatewayProfile(
    val id: String,
    val name: String,
    val gatewayUrl: String = "",
    val ticketEndpoint: String? = null,
    val modelOverride: String? = null,
)

data class MobileSettingsState(
    val profiles: List<GatewayProfile> = emptyList(),
    val activeProfileId: String? = null,
    val demoMode: Boolean = false,
    val quickPrompts: List<String> = DEFAULT_QUICK_PROMPTS,
    val autoReadReplies: Boolean = false,
) {
    val activeProfile: GatewayProfile?
        get() = profiles.firstOrNull { it.id == activeProfileId } ?: profiles.firstOrNull()

    companion object {
        val DEFAULT_QUICK_PROMPTS = listOf("Status check", "Summarize inbox", "Check homelab")
        const val DEFAULT_PROFILE_ID = "default"
    }
}

interface MobileConfigRepository {
    val settings: Flow<MobileSettingsState>
    val config: Flow<MobileConfig>
    val hasToken: Flow<Boolean>
    suspend fun readToken(profileId: String? = null): String?
    suspend fun hasTokenFor(profileId: String): Boolean
    suspend fun save(config: MobileConfig, token: String?)
    suspend fun saveProfile(profile: GatewayProfile, token: String?, activate: Boolean = true): GatewayProfile
    suspend fun selectProfile(profileId: String)
    suspend fun deleteProfile(profileId: String)
    suspend fun setDemoMode(enabled: Boolean)
    suspend fun setQuickPrompts(prompts: List<String>)
    suspend fun setAutoReadReplies(enabled: Boolean) {}
}

class DataStoreMobileConfigRepository(
    private val store: DataStore<Preferences>,
    private val onProfileRemoved: suspend (String) -> Unit = {},
    aeadProvider: () -> Aead,
) : MobileConfigRepository {
    private val aead by lazy(aeadProvider)
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    override val settings: Flow<MobileSettingsState> = store.data.map { prefs ->
        parseSettings(prefs)
    }.distinctUntilChanged()

    override val config: Flow<MobileConfig> = settings.map { state ->
        val active = state.activeProfile
        if (active == null) {
            MobileConfig()
        } else {
            MobileConfig(
                gatewayUrl = active.gatewayUrl,
                ticketEndpoint = active.ticketEndpoint,
                modelOverride = active.modelOverride,
            )
        }
    }.distinctUntilChanged()

    override val hasToken: Flow<Boolean> = store.data.map { prefs ->
        tokenFor(prefs, parseSettings(prefs).activeProfile?.id) != null
    }.distinctUntilChanged()

    override suspend fun hasTokenFor(profileId: String): Boolean =
        tokenFor(store.data.first(), profileId) != null

    override suspend fun readToken(profileId: String?): String? = withContext(Dispatchers.Default) {
        val prefs = store.data.first()
        val targetId = profileId ?: parseSettings(prefs).activeProfile?.id
        val encoded = tokenFor(prefs, targetId) ?: return@withContext null

        try {
            String(aead.decrypt(Base64.getDecoder().decode(encoded), ASSOCIATED_DATA), Charsets.UTF_8)
        } catch (_: GeneralSecurityException) {
            null
        } catch (_: IllegalArgumentException) {
            null
        }
    }

    override suspend fun save(config: MobileConfig, token: String?) {
        val current = settings.first()
        val existing = current.activeProfile
        val profile = GatewayProfile(
            id = existing?.id.orEmpty(),
            name = existing?.name?.takeIf { it.isNotBlank() } ?: defaultProfileName(config.gatewayUrl),
            gatewayUrl = config.gatewayUrl,
            ticketEndpoint = config.ticketEndpoint,
            modelOverride = config.modelOverride,
        )
        saveProfile(profile, token, activate = true)
    }

    override suspend fun saveProfile(
        profile: GatewayProfile,
        token: String?,
        activate: Boolean,
    ): GatewayProfile {
        val assignedId = profile.id.ifBlank { UUID.randomUUID().toString() }
        val normalized = profile.copy(
            id = assignedId,
            name = profile.name.trim().ifBlank { defaultProfileName(profile.gatewayUrl) },
        )
        val ciphertext = if (!token.isNullOrEmpty()) {
            withContext(Dispatchers.Default) {
                Base64.getEncoder().encodeToString(
                    aead.encrypt(token.toByteArray(Charsets.UTF_8), ASSOCIATED_DATA),
                )
            }
        } else {
            null
        }

        var saved = normalized
        store.edit { prefs ->
            val state = parseSettings(prefs)
            val updatedProfiles = state.profiles.toMutableList()
            val idx = updatedProfiles.indexOfFirst { it.id == assignedId }
            // Changing the gateway URL creates a new history and credential boundary.
            val replacingGateway = idx >= 0 && updatedProfiles[idx].gatewayUrl != normalized.gatewayUrl
            saved = if (replacingGateway) normalized.copy(id = UUID.randomUUID().toString()) else normalized
            if (idx >= 0) updatedProfiles[idx] = saved else updatedProfiles += saved

            val tokenMap = profileTokens(prefs).toMutableMap()
            if (replacingGateway) tokenMap.remove(assignedId)
            if (ciphertext != null) tokenMap[saved.id] = ciphertext

            prefs[Keys.PROFILES_JSON] = json.encodeToString(ListSerializer(GatewayProfile.serializer()), updatedProfiles)
            prefs[Keys.PROFILE_TOKENS] = json.encodeToString(
                MapSerializer(String.serializer(), String.serializer()),
                tokenMap,
            )
            prefs.remove(Keys.TOKEN_CIPHERTEXT)
            if (activate || state.activeProfile == null || state.activeProfile?.id == assignedId && replacingGateway) {
                prefs[Keys.ACTIVE_PROFILE_ID] = saved.id
                prefs[Keys.GATEWAY_URL] = normalized.gatewayUrl
                if (normalized.ticketEndpoint == null) {
                    prefs.remove(Keys.TICKET_ENDPOINT)
                } else {
                    prefs[Keys.TICKET_ENDPOINT] = normalized.ticketEndpoint
                }
                if (normalized.modelOverride == null) {
                    prefs.remove(Keys.MODEL)
                } else {
                    prefs[Keys.MODEL] = normalized.modelOverride
                }
            }
        }
        if (saved.id != assignedId) onProfileRemoved(assignedId)
        return saved
    }

    override suspend fun selectProfile(profileId: String) {
        store.edit { prefs ->
            val state = parseSettings(prefs)
            val target = state.profiles.firstOrNull { it.id == profileId } ?: return@edit
            prefs[Keys.ACTIVE_PROFILE_ID] = target.id
            prefs[Keys.GATEWAY_URL] = target.gatewayUrl
            if (target.ticketEndpoint == null) prefs.remove(Keys.TICKET_ENDPOINT) else prefs[Keys.TICKET_ENDPOINT] = target.ticketEndpoint
            if (target.modelOverride == null) prefs.remove(Keys.MODEL) else prefs[Keys.MODEL] = target.modelOverride
        }
    }

    override suspend fun deleteProfile(profileId: String) {
        store.edit { prefs ->
            val state = parseSettings(prefs)
            val remaining = state.profiles.filterNot { it.id == profileId }
            val tokenMap = profileTokens(prefs).toMutableMap()
            tokenMap.remove(profileId)
            prefs[Keys.PROFILES_JSON] = json.encodeToString(ListSerializer(GatewayProfile.serializer()), remaining)
            prefs[Keys.PROFILE_TOKENS] = json.encodeToString(
                MapSerializer(String.serializer(), String.serializer()),
                tokenMap,
            )
            prefs.remove(Keys.TOKEN_CIPHERTEXT)
            val nextActive = if (state.activeProfile?.id == profileId) remaining.firstOrNull() else state.activeProfile
            if (nextActive == null) {
                prefs.remove(Keys.ACTIVE_PROFILE_ID)
                prefs.remove(Keys.GATEWAY_URL)
                prefs.remove(Keys.TICKET_ENDPOINT)
                prefs.remove(Keys.MODEL)
            } else {
                prefs[Keys.ACTIVE_PROFILE_ID] = nextActive.id
                prefs[Keys.GATEWAY_URL] = nextActive.gatewayUrl
                if (nextActive.ticketEndpoint == null) prefs.remove(Keys.TICKET_ENDPOINT) else prefs[Keys.TICKET_ENDPOINT] = nextActive.ticketEndpoint
                if (nextActive.modelOverride == null) prefs.remove(Keys.MODEL) else prefs[Keys.MODEL] = nextActive.modelOverride
            }
        }
        onProfileRemoved(profileId)
    }

    override suspend fun setDemoMode(enabled: Boolean) {
        store.edit { prefs ->
            prefs[Keys.DEMO_MODE] = enabled
        }
    }

    override suspend fun setQuickPrompts(prompts: List<String>) {
        val cleaned = normalizeQuickPrompts(prompts)
        store.edit { prefs ->
            prefs[Keys.QUICK_PROMPTS] = json.encodeToString(ListSerializer(String.serializer()), cleaned)
        }
    }

    override suspend fun setAutoReadReplies(enabled: Boolean) {
        store.edit { prefs ->
            prefs[Keys.AUTO_READ_REPLIES] = enabled
        }
    }

    private fun parseSettings(prefs: Preferences): MobileSettingsState {
        val rawProfiles = prefs[Keys.PROFILES_JSON]
        val parsedProfiles = if (rawProfiles != null) {
            runCatching {
                json.decodeFromString(ListSerializer(GatewayProfile.serializer()), rawProfiles)
            }.getOrDefault(emptyList())
        } else {
            val legacyUrl = prefs[Keys.GATEWAY_URL].orEmpty()
            if (legacyUrl.isNotBlank() || prefs[Keys.TOKEN_CIPHERTEXT] != null) {
                listOf(
                    GatewayProfile(
                        id = MobileSettingsState.DEFAULT_PROFILE_ID,
                        name = defaultProfileName(legacyUrl),
                        gatewayUrl = legacyUrl,
                        ticketEndpoint = prefs[Keys.TICKET_ENDPOINT],
                        modelOverride = prefs[Keys.MODEL],
                    ),
                )
            } else {
                emptyList()
            }
        }

        val activeId = prefs[Keys.ACTIVE_PROFILE_ID] ?: parsedProfiles.firstOrNull()?.id
        val quickPrompts = prefs[Keys.QUICK_PROMPTS]?.let { raw ->
            runCatching { json.decodeFromString(ListSerializer(String.serializer()), raw) }.getOrNull()
        } ?: MobileSettingsState.DEFAULT_QUICK_PROMPTS

        return MobileSettingsState(
            profiles = parsedProfiles,
            activeProfileId = activeId,
            demoMode = prefs[Keys.DEMO_MODE] ?: false,
            quickPrompts = quickPrompts,
            autoReadReplies = prefs[Keys.AUTO_READ_REPLIES] ?: false,
        )
    }

    private fun tokenFor(prefs: Preferences, profileId: String?): String? =
        profileTokens(prefs)[profileId]

    private fun profileTokens(prefs: Preferences): Map<String, String> {
        if (prefs[Keys.PROFILES_JSON] == null) {
            // Phase 1 stored one token, which belongs to the synthesized default profile.
            return prefs[Keys.TOKEN_CIPHERTEXT]?.let {
                mapOf(MobileSettingsState.DEFAULT_PROFILE_ID to it)
            }.orEmpty()
        }
        return decodeTokenMap(prefs[Keys.PROFILE_TOKENS])
    }

    private fun decodeTokenMap(raw: String?): Map<String, String> {
        if (raw.isNullOrBlank()) return emptyMap()
        return runCatching {
            json.decodeFromString(MapSerializer(String.serializer(), String.serializer()), raw)
        }.getOrDefault(emptyMap())
    }

    private object Keys {
        val GATEWAY_URL = stringPreferencesKey("mobile_gateway_url")
        val TICKET_ENDPOINT = stringPreferencesKey("mobile_ticket_endpoint")
        val MODEL = stringPreferencesKey("mobile_model_override")
        val TOKEN_CIPHERTEXT = stringPreferencesKey("mobile_token_ciphertext_v1")
        val PROFILES_JSON = stringPreferencesKey("mobile_profiles_v2")
        val ACTIVE_PROFILE_ID = stringPreferencesKey("mobile_active_profile_id_v2")
        val PROFILE_TOKENS = stringPreferencesKey("mobile_profile_tokens_v2")
        val DEMO_MODE = booleanPreferencesKey("mobile_demo_mode_v2")
        val QUICK_PROMPTS = stringPreferencesKey("mobile_quick_prompts_v2")
        val AUTO_READ_REPLIES = booleanPreferencesKey("mobile_auto_read_replies_v1")
    }

    private companion object {
        val ASSOCIATED_DATA = "hermes-mobile/gateway-token/v1".toByteArray(Charsets.UTF_8)
    }
}

fun normalizeQuickPrompts(prompts: List<String>): List<String> =
    prompts.map { it.trim().take(WatchSyncContract.MAX_QUICK_PROMPT_LENGTH) }
        .filter { it.isNotEmpty() && it.none(Char::isISOControl) }
        .distinct()
        .take(WatchSyncContract.MAX_QUICK_PROMPTS)

fun defaultProfileName(url: String): String {
    val host = runCatching { java.net.URI(url.trim()).host }.getOrNull()
    return host?.takeIf { it.isNotBlank() } ?: "Primary gateway"
}

object MobileTinkAead {
    private const val KEYSET_NAME = "hermes_mobile_token_keyset"
    private const val PREFS_NAME = "hermes_mobile_tink_keysets"
    private const val MASTER_KEY_URI = "android-keystore://hermes_mobile_token_master_key"

    fun create(context: Context): Aead {
        AeadConfig.register()
        val handle = AndroidKeysetManager.Builder()
            .withSharedPref(context.applicationContext, KEYSET_NAME, PREFS_NAME)
            .withKeyTemplate(KeyTemplates.get("AES256_GCM"))
            .withMasterKeyUri(MASTER_KEY_URI)
            .build()
            .keysetHandle
        return handle.getPrimitive(RegistryConfiguration.get(), Aead::class.java)
    }
}
