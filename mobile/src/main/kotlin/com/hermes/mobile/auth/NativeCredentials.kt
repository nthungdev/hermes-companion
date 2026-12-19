package com.hermes.mobile.auth

import com.hermes.watch.protocol.AuthRequiredException
import com.hermes.watch.protocol.GatewayUrls
import com.hermes.watch.protocol.auth.CredentialSource
import com.hermes.watch.protocol.auth.NativeAuthException
import com.hermes.watch.protocol.auth.NativeGrant
import com.hermes.watch.protocol.auth.NativeTokens
import com.hermes.watch.protocol.auth.TokenRefresher
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** What one background keep-alive run did for one profile. */
enum class KeepAliveResult {
    /** The profile has no grant (signed out, or never signed in). */
    NoGrant,

    /** The access token was still well within its lifetime: nothing to do. */
    StillValid,

    /** The pair was rotated and stored. */
    Refreshed,

    /** The gateway ended the session. The profile is marked as needing a new sign-in. */
    SignInRequired,

    /** The gateway could not be reached (503, 5xx, 429 or an IO error). Tokens are kept. */
    Retry,

    /** Another unexpected answer. Tokens are kept. */
    Failed,
}

/** What the gateway connection asks for each profile. The default has no native grants. */
interface GatewayCredentialProvider {
    /** A credential for the profile when one beats its static token, or null to use the static token. */
    suspend fun credentialsFor(profileId: String?, gatewayUrl: String): CredentialSource? = null

    /** The gateway refused the profile's credentials for good (`AuthRequired`). */
    suspend fun onAuthRequired(profileId: String) = Unit

    /** Whether the gateway ended the profile's native sign-in, so it must sign in again. */
    suspend fun signInRequired(profileId: String): Boolean = false

    /**
     * Whether the profile ever signed in with a native grant. With no grant now, the gateway ended it or the
     * user signed out, and the profile sends no static API key to `/api/ws` on a gateway with native sign-in.
     */
    suspend fun hasNativeGrantHistory(profileId: String): Boolean = false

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

    override suspend fun signInRequired(profileId: String): Boolean =
        store.statuses.first()[profileId] == NativeSignInStatus.SignInRequired

    override suspend fun hasNativeGrantHistory(profileId: String): Boolean = store.hasGrantHistory(profileId)

    /** Stores a new grant from a finished sign-in. The next connect uses it. */
    suspend fun signedIn(profileId: String, gatewayUrl: String, tokens: NativeTokens) {
        mutex.withLock {
            cache.remove(profileId)
            store.save(profileId, normalize(gatewayUrl) ?: gatewayUrl, tokens)
        }
    }

    /**
     * Forgets the profile's grant locally: sign-out, or the profile was deleted ([keepHistory] false, which
     * also drops its grant history so a reused profile id starts clean). Returns the grant it
     * held, the in-memory tokens first because they may be newer than [store], so the caller can ask
     * the gateway to revoke it. Null when the profile had no grant.
     *
     * A refresh in flight (a connect or the keep-alive job) may rotate the pair after this returns.
     * The rotated pair is never stored: the grant's write-back checks that it is still the cached
     * grant. The caller may then revoke the pre-rotation pair, which is enough: the gateway's
     * renewed tokens share their login's `sid`, and logout revokes the whole chain.
     */
    suspend fun forget(profileId: String, keepHistory: Boolean = true): StoredGrant? = mutex.withLock {
        val cached = cache.remove(profileId)
        val stored = store.read(profileId)
        if (keepHistory) store.clear(profileId) else store.delete(profileId)
        val held = cached?.grant?.current
        when {
            cached != null && held != null -> StoredGrant(cached.gatewayUrl, held)
            else -> stored
        }
    }

    /**
     * Keeps the profile's grant alive for the background job. Asks the grant for its access token,
     * which refreshes it through the same single-flight lock as every connect when the token is
     * within the grant's refresh margin. The basic provider's access token lasts 12 h and its refresh
     * token 30 d, so a daily run finds an expired access token and rotates the pair, which restarts
     * the 30 d window. Never throws, except for cancellation.
     */
    suspend fun keepAlive(profileId: String): KeepAliveResult {
        val stored = store.read(profileId) ?: return KeepAliveResult.NoGrant
        val grant = credentialsFor(profileId, stored.gatewayUrl) as? NativeGrant ?: return KeepAliveResult.NoGrant
        val before = grant.current ?: return KeepAliveResult.SignInRequired
        return try {
            grant.accessToken()
            if (grant.current?.refreshToken != before.refreshToken) KeepAliveResult.Refreshed else KeepAliveResult.StillValid
        } catch (_: NativeAuthException.SessionExpired) {
            // The grant cleared itself and marked the profile through onTokensChanged, unless a new
            // sign-in replaced it meanwhile: that newer grant is left alone.
            KeepAliveResult.SignInRequired
        } catch (_: AuthRequiredException) {
            markSignInRequiredIfCurrent(profileId, grant)
            KeepAliveResult.SignInRequired
        } catch (_: NativeAuthException.Unavailable) {
            KeepAliveResult.Retry
        } catch (_: NativeAuthException) {
            // An unexpected answer: the tokens are kept, as on a connect, and not retried now.
            KeepAliveResult.Failed
        }
    }

    /** Marks the profile only while [grant] is still its grant, so a newer sign-in is never undone. */
    private suspend fun markSignInRequiredIfCurrent(profileId: String, grant: NativeGrant) {
        mutex.withLock {
            if (cache[profileId]?.grant !== grant) return@withLock
            cache.remove(profileId)
            store.markSignInRequired(profileId)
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
