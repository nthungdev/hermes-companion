package com.hermes.mobile.auth

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import com.google.crypto.tink.Aead
import com.hermes.watch.protocol.auth.NativeTokens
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

/** Where a profile stands with native sign-in. Holds no token. */
sealed interface NativeSignInStatus {
    /** No grant stored. The static-token form, if any, is what connects. */
    data object SignedOut : NativeSignInStatus

    /** A grant is stored for the profile. */
    data object SignedIn : NativeSignInStatus

    /** The gateway ended the session (`session_expired`, or a refused refreshed token). Sign in again. */
    data object SignInRequired : NativeSignInStatus
}

/** A stored grant and the gateway it was issued by. [toString] never prints a token. */
data class StoredGrant(val gatewayUrl: String, val tokens: NativeTokens) {
    override fun toString(): String = "StoredGrant(gatewayUrl=$gatewayUrl, tokens=$tokens)"
}

/** One native grant per profile, encrypted at rest. */
interface NativeGrantRepository {
    /** Status of every profile that has a grant or needs to sign in again. Profiles not listed are signed out. */
    val statuses: Flow<Map<String, NativeSignInStatus>>

    suspend fun read(profileId: String): StoredGrant?

    /** Stores [tokens] for the profile and clears its sign-in-required mark. */
    suspend fun save(profileId: String, gatewayUrl: String, tokens: NativeTokens)

    /** Drops the profile's grant and marks it as needing a new sign-in. */
    suspend fun markSignInRequired(profileId: String)

    /** Drops the profile's grant and any mark on sign-out. The grant history stays. */
    suspend fun clear(profileId: String)

    /** Drops everything about a deleted profile, its grant history included, so a reused id starts clean. */
    suspend fun delete(profileId: String)

    /**
     * Whether the profile ever signed in with a native grant, even if the grant is gone now. [save]
     * records it and only [delete] removes it, so it outlives a sign-out and a gateway that ended the session.
     */
    suspend fun hasGrantHistory(profileId: String): Boolean
}

fun Map<String, NativeSignInStatus>.statusFor(profileId: String?): NativeSignInStatus =
    profileId?.let { this[it] } ?: NativeSignInStatus.SignedOut

/**
 * [NativeGrantRepository] on the app's DataStore. Each grant is a JSON record encrypted with Tink AEAD
 * (the same Keystore-wrapped keyset as the API token, see `MobileTinkAead`). The associated data names
 * the profile, so a ciphertext copied to another profile's slot does not decrypt. A record that does
 * not decrypt reads as no grant. Nothing here logs.
 */
class DataStoreNativeGrantStore(
    private val store: DataStore<Preferences>,
    aeadProvider: () -> Aead,
) : NativeGrantRepository {
    private val aead by lazy(aeadProvider)
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    override val statuses: Flow<Map<String, NativeSignInStatus>> = store.data.map { prefs ->
        buildMap {
            required(prefs).forEach { put(it, NativeSignInStatus.SignInRequired) }
            grants(prefs).keys.forEach { put(it, NativeSignInStatus.SignedIn) }
        }
    }.distinctUntilChanged()

    override suspend fun read(profileId: String): StoredGrant? {
        val encoded = grants(store.data.first())[profileId] ?: return null
        return withContext(Dispatchers.Default) {
            try {
                val plain = aead.decrypt(Base64.getDecoder().decode(encoded), associatedData(profileId))
                val record = json.decodeFromString(Record.serializer(), String(plain, Charsets.UTF_8))
                record.toStoredGrant()
            } catch (_: GeneralSecurityException) {
                null
            } catch (_: IllegalArgumentException) {
                null
            }
        }
    }

    override suspend fun save(profileId: String, gatewayUrl: String, tokens: NativeTokens) {
        val record = Record(
            gatewayUrl = gatewayUrl,
            accessToken = tokens.accessToken,
            refreshToken = tokens.refreshToken,
            expiresAtEpochMs = tokens.expiresAtEpochMs,
            tokenType = tokens.tokenType,
            provider = tokens.provider,
            userId = tokens.userId,
        )
        val ciphertext = withContext(Dispatchers.Default) {
            Base64.getEncoder().encodeToString(
                aead.encrypt(json.encodeToString(Record.serializer(), record).toByteArray(Charsets.UTF_8), associatedData(profileId)),
            )
        }
        store.edit { prefs ->
            writeGrants(prefs, grants(prefs) + (profileId to ciphertext))
            writeRequired(prefs, required(prefs) - profileId)
            writeHistory(prefs, history(prefs) + profileId)
        }
    }

    override suspend fun markSignInRequired(profileId: String) {
        store.edit { prefs ->
            writeGrants(prefs, grants(prefs) - profileId)
            writeRequired(prefs, required(prefs) + profileId)
        }
    }

    override suspend fun clear(profileId: String) {
        store.edit { prefs ->
            writeGrants(prefs, grants(prefs) - profileId)
            writeRequired(prefs, required(prefs) - profileId)
        }
    }

    override suspend fun delete(profileId: String) {
        store.edit { prefs ->
            writeGrants(prefs, grants(prefs) - profileId)
            writeRequired(prefs, required(prefs) - profileId)
            writeHistory(prefs, history(prefs) - profileId)
        }
    }

    // Grants and sign-in-required marks written before the history key existed count as history too.
    override suspend fun hasGrantHistory(profileId: String): Boolean {
        val prefs = store.data.first()
        return profileId in history(prefs) || profileId in required(prefs) || profileId in grants(prefs)
    }

    private fun history(prefs: Preferences): Set<String> =
        prefs[GRANT_HISTORY]?.let { raw ->
            runCatching { json.decodeFromString(ListSerializer(String.serializer()), raw).toSet() }.getOrNull()
        }.orEmpty()

    private fun writeHistory(prefs: androidx.datastore.preferences.core.MutablePreferences, ids: Set<String>) {
        if (ids.isEmpty()) {
            prefs.remove(GRANT_HISTORY)
        } else {
            prefs[GRANT_HISTORY] = json.encodeToString(ListSerializer(String.serializer()), ids.sorted())
        }
    }

    private fun grants(prefs: Preferences): Map<String, String> =
        prefs[GRANTS]?.let { raw ->
            runCatching { json.decodeFromString(MapSerializer(String.serializer(), String.serializer()), raw) }.getOrNull()
        }.orEmpty()

    private fun required(prefs: Preferences): Set<String> =
        prefs[SIGN_IN_REQUIRED]?.let { raw ->
            runCatching { json.decodeFromString(ListSerializer(String.serializer()), raw).toSet() }.getOrNull()
        }.orEmpty()

    private fun writeGrants(prefs: androidx.datastore.preferences.core.MutablePreferences, map: Map<String, String>) {
        if (map.isEmpty()) {
            prefs.remove(GRANTS)
        } else {
            prefs[GRANTS] = json.encodeToString(MapSerializer(String.serializer(), String.serializer()), map)
        }
    }

    private fun writeRequired(prefs: androidx.datastore.preferences.core.MutablePreferences, ids: Set<String>) {
        if (ids.isEmpty()) {
            prefs.remove(SIGN_IN_REQUIRED)
        } else {
            prefs[SIGN_IN_REQUIRED] = json.encodeToString(ListSerializer(String.serializer()), ids.sorted())
        }
    }

    @Serializable
    private data class Record(
        val gatewayUrl: String,
        val accessToken: String,
        val refreshToken: String,
        val expiresAtEpochMs: Long,
        val tokenType: String = "Bearer",
        val provider: String? = null,
        val userId: String? = null,
    ) {
        fun toStoredGrant(): StoredGrant? {
            if (gatewayUrl.isBlank() || accessToken.isEmpty() || refreshToken.isEmpty()) return null
            return StoredGrant(
                gatewayUrl,
                NativeTokens(accessToken, refreshToken, expiresAtEpochMs, tokenType, provider, userId),
            )
        }

        override fun toString(): String = "Record(gatewayUrl=$gatewayUrl)"
    }

    private companion object {
        val GRANTS = stringPreferencesKey("mobile_native_grants_v1")
        val SIGN_IN_REQUIRED = stringPreferencesKey("mobile_native_sign_in_required_v1")

        /** Profile ids that ever saved a grant. Kept on sign-out; holds no token. */
        val GRANT_HISTORY = stringPreferencesKey("mobile_native_grant_history_v1")

        fun associatedData(profileId: String): ByteArray =
            "hermes-mobile/native-grant/v1/$profileId".toByteArray(Charsets.UTF_8)
    }
}
