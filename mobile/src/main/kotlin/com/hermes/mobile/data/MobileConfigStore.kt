package com.hermes.mobile.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import com.google.crypto.tink.Aead
import com.google.crypto.tink.KeyTemplates
import com.google.crypto.tink.RegistryConfiguration
import com.google.crypto.tink.aead.AeadConfig
import com.google.crypto.tink.integration.android.AndroidKeysetManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import java.security.GeneralSecurityException
import java.util.Base64

data class MobileConfig(
    val gatewayUrl: String = "",
    val ticketEndpoint: String? = null,
    val modelOverride: String? = null,
)

interface MobileConfigRepository {
    val config: Flow<MobileConfig>
    val hasToken: Flow<Boolean>
    suspend fun readToken(): String?
    suspend fun save(config: MobileConfig, token: String?)
}

class DataStoreMobileConfigRepository(
    private val store: DataStore<Preferences>,
    aeadProvider: () -> Aead,
) : MobileConfigRepository {
    private val aead by lazy(aeadProvider)

    override val config: Flow<MobileConfig> = store.data.map { prefs ->
        MobileConfig(
            gatewayUrl = prefs[Keys.GATEWAY_URL].orEmpty(),
            ticketEndpoint = prefs[Keys.TICKET_ENDPOINT],
            modelOverride = prefs[Keys.MODEL],
        )
    }.distinctUntilChanged()

    override val hasToken: Flow<Boolean> =
        store.data.map { it[Keys.TOKEN_CIPHERTEXT] != null }.distinctUntilChanged()

    override suspend fun readToken(): String? = withContext(Dispatchers.Default) {
        val encoded = store.data.first()[Keys.TOKEN_CIPHERTEXT] ?: return@withContext null
        try {
            String(aead.decrypt(Base64.getDecoder().decode(encoded), ASSOCIATED_DATA), Charsets.UTF_8)
        } catch (_: GeneralSecurityException) {
            null
        } catch (_: IllegalArgumentException) {
            null
        }
    }

    override suspend fun save(config: MobileConfig, token: String?) {
        val ciphertext = if (!token.isNullOrEmpty()) {
            withContext(Dispatchers.Default) {
                Base64.getEncoder().encodeToString(aead.encrypt(token.toByteArray(Charsets.UTF_8), ASSOCIATED_DATA))
            }
        } else {
            null
        }
        store.edit { prefs ->
            prefs[Keys.GATEWAY_URL] = config.gatewayUrl
            if (config.ticketEndpoint == null) prefs.remove(Keys.TICKET_ENDPOINT) else prefs[Keys.TICKET_ENDPOINT] = config.ticketEndpoint
            if (config.modelOverride == null) prefs.remove(Keys.MODEL) else prefs[Keys.MODEL] = config.modelOverride
            if (ciphertext != null) prefs[Keys.TOKEN_CIPHERTEXT] = ciphertext
        }
    }

    private object Keys {
        val GATEWAY_URL = stringPreferencesKey("mobile_gateway_url")
        val TICKET_ENDPOINT = stringPreferencesKey("mobile_ticket_endpoint")
        val MODEL = stringPreferencesKey("mobile_model_override")
        val TOKEN_CIPHERTEXT = stringPreferencesKey("mobile_token_ciphertext_v1")
    }

    private companion object {
        val ASSOCIATED_DATA = "hermes-mobile/gateway-token/v1".toByteArray(Charsets.UTF_8)
    }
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
