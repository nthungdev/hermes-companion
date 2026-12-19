package com.hermes.mobile.testing

import com.hermes.mobile.auth.NativeAuthApi
import com.hermes.mobile.auth.NativeGrantRepository
import com.hermes.mobile.auth.NativeSignInStatus
import com.hermes.mobile.auth.StoredGrant
import com.hermes.watch.protocol.auth.NativeAuthClient
import com.hermes.watch.protocol.auth.NativeTokens
import com.hermes.watch.protocol.auth.PkcePair
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import java.net.Socket
import java.net.URLEncoder

/** Obvious fake tokens. Never real credentials. */
fun fakeTokens(suffix: String = "1", expiresAtEpochMs: Long = 4_000_000_000_000L) = NativeTokens(
    accessToken = "fake-access-$suffix",
    refreshToken = "fake-refresh-$suffix",
    expiresAtEpochMs = expiresAtEpochMs,
    provider = "basic",
    userId = "fake-user",
)

class InMemoryNativeGrantStore : NativeGrantRepository {
    val grants = MutableStateFlow<Map<String, StoredGrant>>(emptyMap())
    val required = MutableStateFlow<Set<String>>(emptySet())
    val history = MutableStateFlow<Set<String>>(emptySet())
    private val combined = MutableStateFlow(0)

    override val statuses: Flow<Map<String, NativeSignInStatus>> = combined.map { snapshot() }

    fun snapshot(): Map<String, NativeSignInStatus> = buildMap {
        required.value.forEach { put(it, NativeSignInStatus.SignInRequired) }
        grants.value.keys.forEach { put(it, NativeSignInStatus.SignedIn) }
    }

    override suspend fun read(profileId: String): StoredGrant? = grants.value[profileId]

    override suspend fun save(profileId: String, gatewayUrl: String, tokens: NativeTokens) {
        grants.value = grants.value + (profileId to StoredGrant(gatewayUrl, tokens))
        required.value = required.value - profileId
        history.value = history.value + profileId
        combined.value++
    }

    override suspend fun markSignInRequired(profileId: String) {
        grants.value = grants.value - profileId
        required.value = required.value + profileId
        combined.value++
    }

    override suspend fun clear(profileId: String) {
        grants.value = grants.value - profileId
        required.value = required.value - profileId
        combined.value++
    }

    override suspend fun delete(profileId: String) {
        grants.value = grants.value - profileId
        required.value = required.value - profileId
        history.value = history.value - profileId
        combined.value++
    }

    override suspend fun hasGrantHistory(profileId: String): Boolean =
        profileId in history.value || profileId in required.value || profileId in grants.value
}

/** Real PKCE and authorize URL from core; the exchange is scripted. */
class FakeNativeAuthApi(
    baseUrl: String,
    var exchangeResult: (code: String, verifier: String) -> NativeTokens = { _, _ -> fakeTokens() },
) : NativeAuthApi {
    private val real = NativeAuthClient(baseUrl, OkHttpClient())
    val exchanges = mutableListOf<Pair<String, String>>()
    var lastPkce: PkcePair? = null

    override fun pkcePair(): PkcePair = real.pkcePair().also { lastPkce = it }
    override fun newState(): String = real.newState()
    override fun authorizeUrl(challenge: String, redirectUri: String, state: String): String =
        real.authorizeUrl(challenge, redirectUri, state).toString()

    override suspend fun exchange(code: String, verifier: String): NativeTokens {
        exchanges += code to verifier
        return exchangeResult(code, verifier)
    }
}

/** A minimal browser: sends one raw HTTP request to the loopback listener and returns the response. */
object FakeBrowser {
    data class Reply(val status: Int, val body: String)

    fun get(port: Int, target: String, extraHeaders: String = ""): Reply =
        raw(port, "GET $target HTTP/1.1\r\nHost: 127.0.0.1:$port\r\n$extraHeaders\r\n")

    fun raw(port: Int, request: String): Reply =
        Socket("127.0.0.1", port).use { socket ->
            socket.soTimeout = 5_000
            socket.getOutputStream().apply {
                write(request.toByteArray(Charsets.ISO_8859_1))
                flush()
            }
            val text = socket.getInputStream().readBytes().toString(Charsets.UTF_8)
            val status = text.substringAfter(' ').substringBefore(' ').toIntOrNull() ?: -1
            Reply(status, text.substringAfter("\r\n\r\n", ""))
        }

    /** Does what the gateway login page does: navigates to `redirect_uri?code=..&state=..`. */
    fun completeSignIn(authorizeUrl: String, code: String = "fake-code", state: String? = null): Reply {
        val url = authorizeUrl.toHttpUrl()
        val redirect = url.queryParameter("redirect_uri")!!.toHttpUrl()
        val sentState = state ?: url.queryParameter("state")!!
        val target = "${redirect.encodedPath}?code=${enc(code)}&state=${enc(sentState)}"
        return get(redirect.port, target)
    }

    private fun enc(value: String) = URLEncoder.encode(value, Charsets.UTF_8.name())
}
