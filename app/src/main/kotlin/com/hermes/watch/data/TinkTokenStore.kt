package com.hermes.watch.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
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

/**
 * Keeps the bearer token as AES-256-GCM ciphertext in DataStore.
 *
 * The AEAD keyset is itself encrypted by a key in the Android Keystore (see [TinkAead]), so the
 * DataStore file and backups never contain the plaintext token. Decryption failures (for example
 * after the Keystore key was wiped) read as "no token".
 */
class TinkTokenStore(
    private val store: DataStore<Preferences>,
    aeadProvider: () -> Aead,
) : TokenStore {
    private val aead by lazy(aeadProvider)

    override val hasToken: Flow<Boolean> =
        store.data.map { it[Keys.TOKEN_CIPHERTEXT] != null }.distinctUntilChanged()

    override suspend fun read(): String? = withContext(Dispatchers.Default) {
        val encoded = store.data.first()[Keys.TOKEN_CIPHERTEXT] ?: return@withContext null
        try {
            String(aead.decrypt(Base64.getDecoder().decode(encoded), ASSOCIATED_DATA), Charsets.UTF_8)
        } catch (_: GeneralSecurityException) {
            null
        } catch (_: IllegalArgumentException) {
            null
        }
    }

    override suspend fun write(token: String?) {
        if (token.isNullOrEmpty()) {
            store.edit { it.remove(Keys.TOKEN_CIPHERTEXT) }
            return
        }
        val ciphertext = withContext(Dispatchers.Default) {
            Base64.getEncoder().encodeToString(aead.encrypt(token.toByteArray(Charsets.UTF_8), ASSOCIATED_DATA))
        }
        store.edit { it[Keys.TOKEN_CIPHERTEXT] = ciphertext }
    }

    companion object {
        private val ASSOCIATED_DATA = "hermes-watch/gateway-token/v1".toByteArray(Charsets.UTF_8)
    }
}

/** Builds the Keystore-backed Tink AEAD used by [TinkTokenStore]. */
object TinkAead {
    private const val KEYSET_NAME = "hermes_token_keyset"
    private const val PREFS_NAME = "hermes_tink_keysets"
    private const val MASTER_KEY_URI = "android-keystore://hermes_token_master_key"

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
