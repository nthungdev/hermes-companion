package com.hermes.mobile.auth

import com.hermes.mobile.data.MobileConfigRepository
import com.hermes.watch.protocol.GatewayUrls
import com.hermes.watch.protocol.Redaction
import com.hermes.watch.protocol.auth.CredentialSource
import com.hermes.watch.protocol.auth.NativeAuthClient
import com.hermes.watch.protocol.auth.NativeAuthException
import com.hermes.watch.protocol.auth.NativeTokens
import com.hermes.watch.protocol.auth.PkcePair
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient
import java.io.IOException

/** The gateway calls a sign-in needs. [NativeAuthClient] provides them; tests fake them. */
interface NativeAuthApi {
    fun pkcePair(): PkcePair
    fun newState(): String
    fun authorizeUrl(challenge: String, redirectUri: String, state: String): String
    suspend fun exchange(code: String, verifier: String): NativeTokens
}

class OkHttpNativeAuthApi(baseUrl: String, client: OkHttpClient) : NativeAuthApi {
    private val delegate = NativeAuthClient(baseUrl, client)
    override fun pkcePair(): PkcePair = delegate.pkcePair()
    override fun newState(): String = delegate.newState()
    override fun authorizeUrl(challenge: String, redirectUri: String, state: String): String =
        delegate.authorizeUrl(challenge, redirectUri, state).toString()
    override suspend fun exchange(code: String, verifier: String): NativeTokens = delegate.exchange(code, verifier)
}

/** One sign-in attempt, as the sign-in screen sees it. */
sealed interface SignInProgress {
    data object Idle : SignInProgress

    /** The browser is open on the authorize URL; the loopback listener waits. */
    data class WaitingForBrowser(val profileId: String) : SignInProgress

    /** The redirect arrived; the code is being redeemed. */
    data class Exchanging(val profileId: String) : SignInProgress

    data class SignedIn(val profileId: String) : SignInProgress

    data class Failed(val profileId: String?, val message: String) : SignInProgress

    data class Cancelled(val profileId: String) : SignInProgress
}

/** What the profile screen needs from native sign-in. */
interface NativeAuthController {
    val statuses: Flow<Map<String, NativeSignInStatus>>
    suspend fun authFlows(baseUrl: String): Set<String>
    suspend fun credentialsFor(profileId: String?, gatewayUrl: String): CredentialSource?
    suspend fun signOut(profileId: String)
}

/**
 * Runs the native PKCE sign-in for one profile at a time, in the app process so it outlives the
 * sign-in screen. [begin] binds the loopback listener and returns the URL to open; the listener's
 * result is redeemed here (codes live 120 s), and the grant goes to [credentials]. If the process
 * dies while the browser is open, the verifier is gone and the user starts again.
 *
 * Android 15 and later block network access for an app in the background, and the app is in the
 * background while the browser is in front. The loopback redirect still arrives, because loopback
 * traffic is not blocked, but a token exchange sent then fails to resolve the gateway. So the code
 * is redeemed only once the sign-in screen is back on top ([onScreenResumed]), or after
 * [foregroundWaitMs] at the latest.
 */
class NativeSignInManager(
    private val configStore: MobileConfigRepository,
    private val store: NativeGrantRepository,
    private val credentials: NativeCredentials,
    private val authFlowsProbe: GatewayAuthFlows,
    private val apiFor: (gatewayUrl: String) -> NativeAuthApi,
    private val scope: CoroutineScope,
    private val onSignedIn: suspend (profileId: String) -> Unit = {},
    private val onSignedOut: suspend (profileId: String) -> Unit = {},
    private val receiverFactory: (state: String) -> LoopbackRedirectReceiver = { LoopbackRedirectReceiver(it) },
    private val logout: GatewayLogout = GatewayLogout.NONE,
    private val logoutTimeoutMs: Long = DEFAULT_LOGOUT_TIMEOUT_MS,
    private val foregroundWaitMs: Long = DEFAULT_FOREGROUND_WAIT_MS,
    private val exchangeRetryDelayMs: Long = DEFAULT_EXCHANGE_RETRY_DELAY_MS,
) : NativeAuthController {
    /** Whether the sign-in screen is resumed, which means the app may use the network. */
    private val screenResumed = MutableStateFlow(false)

    private val _progress = MutableStateFlow<SignInProgress>(SignInProgress.Idle)
    val progress: StateFlow<SignInProgress> = _progress.asStateFlow()

    private var attempt: Job? = null
    private var receiver: LoopbackRedirectReceiver? = null
    private val lock = Any()

    /** Bumped by every [begin] and [cancel]. An attempt writes [progress] only while it is current. */
    private var generation = 0L

    override val statuses: Flow<Map<String, NativeSignInStatus>> get() = store.statuses

    override suspend fun authFlows(baseUrl: String): Set<String> = authFlowsProbe.authFlows(baseUrl)

    override suspend fun credentialsFor(profileId: String?, gatewayUrl: String): CredentialSource? =
        credentials.credentialsFor(profileId, gatewayUrl)

    /**
     * Clears the profile's grant on this phone first, then asks the gateway to revoke it in [scope],
     * so leaving the screen does not cancel the request. The revoke is best effort and gives up after
     * [logoutTimeoutMs]; the local grant is gone whatever it returns.
     */
    override suspend fun signOut(profileId: String) {
        val held = credentials.forget(profileId)
        if (held != null) {
            scope.launch {
                try {
                    withTimeoutOrNull(logoutTimeoutMs) { logout.logout(held.gatewayUrl, held.tokens) }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    // Best effort: the grant is already gone from this phone.
                }
            }
        }
        onSignedOut(profileId)
    }

    /**
     * Starts a sign-in for [profileId] and returns the authorize URL to open in the browser, or null
     * after setting [progress] to [SignInProgress.Failed]. Any earlier attempt is cancelled.
     */
    suspend fun begin(profileId: String): String? {
        cancel()
        _progress.value = SignInProgress.Idle
        val profile = configStore.settings.first().profiles.firstOrNull { it.id == profileId }
        val base = profile?.gatewayUrl?.takeIf { it.isNotBlank() }?.let { runCatching { GatewayUrls.normalizeBase(it) }.getOrNull() }
        if (base == null) {
            _progress.value = SignInProgress.Failed(profileId, "Save a gateway URL for this profile first")
            return null
        }
        val api = apiFor(base)
        val pkce = api.pkcePair()
        val state = api.newState()
        val listener = try {
            receiverFactory(state)
        } catch (e: IOException) {
            _progress.value = SignInProgress.Failed(profileId, "Could not open the sign-in listener")
            return null
        }
        val url = api.authorizeUrl(pkce.challenge, listener.redirectUri, state)
        synchronized(lock) {
            val current = ++generation
            receiver = listener
            _progress.value = SignInProgress.WaitingForBrowser(profileId)
            attempt = scope.launch { run(current, profileId, base, api, pkce.verifier, listener) }
        }
        return url
    }

    /** The sign-in screen is on top again: the app is in the foreground and may use the network. */
    fun onScreenResumed() {
        screenResumed.value = true
    }

    /** The sign-in screen left the top, for example for the browser. */
    fun onScreenPaused() {
        screenResumed.value = false
    }

    /** The user left the browser without finishing. Only a sign-in still waiting for the browser stops. */
    fun cancelIfWaiting() {
        val current = _progress.value
        if (current is SignInProgress.WaitingForBrowser) {
            cancel()
            _progress.value = SignInProgress.Cancelled(current.profileId)
        }
    }

    /** Stops any attempt and closes the listener. */
    fun cancel() {
        synchronized(lock) {
            generation++
            attempt?.cancel()
            attempt = null
            receiver?.close()
            receiver = null
        }
    }

    /** Back to [SignInProgress.Idle] once the screen has shown a finished attempt. */
    fun acknowledge() {
        val current = _progress.value
        if (current !is SignInProgress.WaitingForBrowser && current !is SignInProgress.Exchanging) {
            _progress.value = SignInProgress.Idle
        }
    }

    /** Sets [progress] only if attempt [id] is still current. Returns whether it was. */
    private fun publish(id: Long, value: SignInProgress): Boolean = synchronized(lock) {
        if (id != generation) return false
        _progress.value = value
        true
    }

    private suspend fun run(
        id: Long,
        profileId: String,
        base: String,
        api: NativeAuthApi,
        verifier: String,
        listener: LoopbackRedirectReceiver,
    ) {
        val result = listener.await()
        val code = when (result) {
            is LoopbackResult.Code -> result.code
            LoopbackResult.Closed -> return
            LoopbackResult.TimedOut -> {
                publish(id, SignInProgress.Failed(profileId, "Sign-in timed out. Try again."))
                return
            }
            is LoopbackResult.Rejected -> {
                publish(id, SignInProgress.Failed(profileId, "Sign-in was refused (${result.reason}). Try again."))
                return
            }
        }
        // Exchanging brings the sign-in screen forward. Wait for it, so the request is not sent while
        // Android still blocks the app's network.
        if (!publish(id, SignInProgress.Exchanging(profileId))) return
        withTimeoutOrNull(foregroundWaitMs) { screenResumed.first { it } }
        try {
            val tokens = exchange(api, code, verifier)
            // The profile may have changed gateway while the browser was open.
            val profile = configStore.settings.first().profiles.firstOrNull { it.id == profileId }
            val stillSame = profile != null && runCatching { GatewayUrls.normalizeBase(profile.gatewayUrl) }.getOrNull() == base
            if (!stillSame) {
                publish(id, SignInProgress.Failed(profileId, "The profile changed during sign-in. Try again."))
                return
            }
            // A cancelled or replaced attempt must not store its grant.
            if (synchronized(lock) { id != generation }) return
            credentials.signedIn(profileId, base, tokens)
            if (!publish(id, SignInProgress.SignedIn(profileId))) return
            try {
                onSignedIn(profileId)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // Reconnecting is best effort; the grant is stored.
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: NativeAuthException) {
            val message = when (e) {
                is NativeAuthException.InvalidCode -> "The sign-in code was refused. Try again."
                is NativeAuthException.Unavailable -> "The gateway could not be reached. Try again."
                else -> "Sign-in failed: ${Redaction.redact(e.message ?: "unexpected response", code, verifier)}"
            }
            publish(id, SignInProgress.Failed(profileId, message))
        } catch (e: Exception) {
            publish(id, SignInProgress.Failed(profileId, "Sign-in failed: ${e.javaClass.simpleName}"))
        } finally {
            synchronized(lock) { if (receiver === listener) receiver = null }
        }
    }

    /**
     * Redeems [code], once more after [exchangeRetryDelayMs] when the first request failed before
     * getting an HTTP answer. A request that never reached the gateway did not use the code up; one
     * that did makes the retry fail with [NativeAuthException.InvalidCode].
     */
    private suspend fun exchange(api: NativeAuthApi, code: String, verifier: String): NativeTokens = try {
        api.exchange(code, verifier)
    } catch (e: NativeAuthException.Unavailable) {
        if (e.httpCode != null) throw e
        delay(exchangeRetryDelayMs)
        api.exchange(code, verifier)
    }

    companion object {
        /** How long a redeem waits for the sign-in screen to come back on top. */
        const val DEFAULT_FOREGROUND_WAIT_MS = 5_000L
        const val DEFAULT_EXCHANGE_RETRY_DELAY_MS = 1_000L

        /** How long sign-out waits for the gateway's logout before giving up. */
        const val DEFAULT_LOGOUT_TIMEOUT_MS = 10_000L
    }
}
