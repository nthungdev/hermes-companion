package com.hermes.watch.protocol.auth

import com.hermes.watch.protocol.GatewayUrls
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * A native PKCE grant: an access token that refreshes itself.
 *
 * - [accessToken] refreshes when the token expires within [refreshMarginMs] (10 minutes by default)
 *   or after [invalidate]. One [Mutex] makes the refresh single-flight: concurrent callers wait for
 *   the one refresh in progress and then share its result, because the gateway rotates the refresh
 *   token and a second refresh with the old one would fail.
 * - Only a 401 `session_expired` clears the grant ([NativeAuthException.SessionExpired]). A 503 or IO
 *   error keeps the tokens and is retried after each delay in [retryDelaysMs]. If every attempt fails,
 *   or the refresh gets another unexpected answer, the current access token is still returned while
 *   it has not expired and was not rejected.
 * - [onTokensChanged] runs, inside the lock, with the rotated tokens after each refresh and with null
 *   when the grant is cleared, so the caller can persist them. Its failures are ignored.
 */
class NativeGrant(
    initial: NativeTokens,
    private val refresher: TokenRefresher,
    /** Base URL of the gateway that issued the grant. Tokens go only to its scheme, host and port. */
    private val gatewayBaseUrl: String,
    private val clock: () -> Long = System::currentTimeMillis,
    private val refreshMarginMs: Long = DEFAULT_REFRESH_MARGIN_MS,
    private val retryDelaysMs: List<Long> = DEFAULT_RETRY_DELAYS_MS,
    private val onTokensChanged: suspend (NativeTokens?) -> Unit = {},
) : CredentialSource {
    private val mutex = Mutex()

    @Volatile private var tokens: NativeTokens? = initial

    /** Set by [invalidate]; the next [accessToken] must refresh. Guarded by [mutex]. */
    private var rejected = false

    override val refreshable: Boolean = true

    override fun isFor(baseUrl: String): Boolean =
        runCatching { GatewayUrls.sameOriginUrl(gatewayBaseUrl, GatewayUrls.normalizeBase(baseUrl)) != null }.getOrDefault(false)

    /** The tokens held now, or null once the session expired. */
    val current: NativeTokens? get() = tokens

    override suspend fun accessToken(): String = mutex.withLock {
        val held = tokens ?: throw NativeAuthException.SessionExpired()
        val now = clock()
        if (!rejected && held.expiresAtEpochMs - now >= refreshMarginMs) return held.accessToken
        try {
            refreshLocked(held).accessToken
        } catch (e: NativeAuthException) {
            // SessionExpired already cleared the grant. Offline (Unavailable) or an unexpected answer
            // such as a 401 without session_expired: a token that is still valid is better than none.
            if (e is NativeAuthException.SessionExpired) throw e
            if (!rejected && held.expiresAtEpochMs > clock()) held.accessToken else throw e
        }
    }

    override suspend fun invalidate(rejected: String?) {
        mutex.withLock {
            val held = tokens ?: return
            if (rejected == null || rejected == held.accessToken) this.rejected = true
        }
    }

    /** Clears the grant, for example on sign-out. */
    suspend fun clear() {
        mutex.withLock { clearLocked() }
    }

    private suspend fun refreshLocked(held: NativeTokens): NativeTokens {
        var attempt = 0
        while (true) {
            try {
                val fresh = refresher.refresh(held.refreshToken)
                tokens = fresh
                rejected = false
                notify(fresh)
                return fresh
            } catch (e: NativeAuthException.SessionExpired) {
                clearLocked()
                throw e
            } catch (e: NativeAuthException.Unavailable) {
                if (attempt >= retryDelaysMs.size) throw e
                delay(retryDelaysMs[attempt++])
            }
        }
    }

    private suspend fun clearLocked() {
        if (tokens == null) return
        tokens = null
        rejected = false
        notify(null)
    }

    private suspend fun notify(value: NativeTokens?) {
        try {
            onTokensChanged(value)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // Persisting is best effort; the in-memory grant stays authoritative.
        }
    }

    override fun toString(): String = "NativeGrant(${tokens ?: "cleared"})"

    companion object {
        const val DEFAULT_REFRESH_MARGIN_MS = 10 * 60 * 1000L
        val DEFAULT_RETRY_DELAYS_MS = listOf(1_000L, 4_000L)
    }
}
