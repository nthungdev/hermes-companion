package com.hermes.mobile.auth

import com.hermes.watch.protocol.GatewayUrls
import com.hermes.watch.protocol.auth.CredentialSource
import com.hermes.watch.protocol.auth.NativeGrant
import com.hermes.watch.protocol.auth.NativeTokens
import com.hermes.watch.protocol.auth.TokenRefresher
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** What the gateway connection asks for each profile. The default has no native grants. */
interface GatewayCredentialProvider {
    /** A credential for the profile when one beats its static token, or null to use the static token. */
    suspend fun credentialsFor(profileId: String?, gatewayUrl: String): CredentialSource? = null

    /** The gateway refused the profile's credentials for good (`AuthRequired`). */
    suspend fun onAuthRequired(profileId: String) = Unit

    companion object {
        val NONE: GatewayCredentialProvider = object : GatewayCredentialProvider {}
    }
}

/**
 * Keeps one [NativeGrant] per profile, loaded from [store], so every connect of a profile shares one
 * single-flight refresh. Rotated tokens are written back to [store]. When the grant hits
 * `session_expired`, or the gateway refuses it for good, the profile is marked as needing a new
 * sign-in. A grant that was signed out or replaced can no longer write to [store].
 */
class NativeCredentials(
    private val store: NativeGrantRepository,
    private val refresherFor: (gatewayUrl: String) -> TokenRefresher,
    private val clock: () -> Long = System::currentTimeMillis,
) : GatewayCredentialProvider {
    private class Entry(val gatewayUrl: String, val grant: NativeGrant)

    private val mutex = Mutex()
    private val cache = HashMap<String, Entry>()

    override suspend fun credentialsFor(profileId: String?, gatewayUrl: String): CredentialSource? {
        if (profileId == null || gatewayUrl.isBlank()) return null
        val base = normalize(gatewayUrl) ?: return null
        return mutex.withLock {
            cache[profileId]?.takeIf { it.gatewayUrl == base && it.grant.current != null }?.let { return@withLock it.grant }
            cache.remove(profileId)
            val stored = store.read(profileId)?.takeIf { normalize(it.gatewayUrl) == base } ?: return@withLock null
            newGrant(profileId, base, stored.tokens).also { cache[profileId] = Entry(base, it) }
        }
    }

    override suspend fun onAuthRequired(profileId: String) {
        mutex.withLock {
            val held = cache.remove(profileId) != null
            if (held || store.read(profileId) != null) store.markSignInRequired(profileId)
        }
    }

    /** Stores a new grant from a finished sign-in. The next connect uses it. */
    suspend fun signedIn(profileId: String, gatewayUrl: String, tokens: NativeTokens) {
        mutex.withLock {
            cache.remove(profileId)
            store.save(profileId, normalize(gatewayUrl) ?: gatewayUrl, tokens)
        }
    }

    /** Forgets the profile's grant locally: sign-out, or the profile was deleted. */
    suspend fun forget(profileId: String) {
        mutex.withLock {
            cache.remove(profileId)
            store.clear(profileId)
        }
    }

    private fun newGrant(profileId: String, base: String, tokens: NativeTokens): NativeGrant {
        lateinit var grant: NativeGrant
        grant = NativeGrant(
            initial = tokens,
            refresher = refresherFor(base),
            gatewayBaseUrl = base,
            clock = clock,
            onTokensChanged = { fresh ->
                // Runs inside the grant's lock. Never call into a grant while holding [mutex].
                mutex.withLock {
                    if (cache[profileId]?.grant !== grant) return@withLock
                    if (fresh != null) {
                        store.save(profileId, base, fresh)
                    } else {
                        cache.remove(profileId)
                        store.markSignInRequired(profileId)
                    }
                }
            },
        )
        return grant
    }

    private fun normalize(url: String): String? = runCatching { GatewayUrls.normalizeBase(url) }.getOrNull()
}
