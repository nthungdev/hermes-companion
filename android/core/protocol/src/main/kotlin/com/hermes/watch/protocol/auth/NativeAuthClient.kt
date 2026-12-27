package com.hermes.watch.protocol.auth

import com.hermes.watch.protocol.GatewayRoutes
import com.hermes.watch.protocol.GatewayUrls
import com.hermes.watch.protocol.Redaction
import com.hermes.watch.protocol.transport.await
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.longOrNull
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.security.MessageDigest
import java.security.SecureRandom
import java.time.Instant
import java.util.Base64

/** Exchanges a refresh token for a new token pair. [NativeAuthClient] implements it; tests fake it. */
fun interface TokenRefresher {
    suspend fun refresh(refreshToken: String): NativeTokens
}

/**
 * A token pair from the gateway's native sign-in. [expiresAtEpochMs] is when the access token
 * expires. [toString] never prints a token.
 */
data class NativeTokens(
    val accessToken: String,
    val refreshToken: String,
    val expiresAtEpochMs: Long,
    val tokenType: String = "Bearer",
    val provider: String? = null,
    val userId: String? = null,
) {
    override fun toString(): String =
        "NativeTokens(accessToken=${Redaction.MASK}, refreshToken=${Redaction.MASK}, " +
            "expiresAtEpochMs=$expiresAtEpochMs, tokenType=$tokenType, provider=$provider, userId=$userId)"
}

/** A PKCE code verifier and its S256 challenge (RFC 7636). [toString] hides the verifier. */
data class PkcePair(val verifier: String, val challenge: String) {
    override fun toString(): String = "PkcePair(verifier=${Redaction.MASK}, challenge=$challenge)"
}

/**
 * Client for the Hermes gateway's native PKCE routes (`hermes_cli/dashboard_auth/routes.py`):
 * - `GET /auth/native/authorize`, opened in a browser by the app ([authorizeUrl]).
 * - `POST /auth/native/token` with JSON `{code, code_verifier}` ([exchange]).
 * - `POST /auth/native/refresh` with JSON `{refresh_token}`, which rotates both tokens ([refresh]).
 *
 * Requests go only to [baseUrl]'s origin and never follow redirects, so the code, verifier and
 * refresh token cannot be forwarded elsewhere.
 */
class NativeAuthClient(
    baseUrl: String,
    client: OkHttpClient,
    private val random: SecureRandom = SecureRandom(),
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) : TokenRefresher {
    private val base: String = GatewayUrls.normalizeBase(baseUrl).also { it.toHttpUrl() }
    private val http = client.newBuilder().followRedirects(false).followSslRedirects(false).build()

    /** 64 random bytes, base64url without padding (86 characters), and its S256 challenge. */
    fun pkcePair(): PkcePair {
        val verifier = randomUrlSafe(VERIFIER_BYTES)
        return PkcePair(verifier, challengeFor(verifier))
    }

    /** A fresh random `state` value (32 bytes, base64url). */
    fun newState(): String = randomUrlSafe(STATE_BYTES)

    /**
     * The URL to open in a Custom Tab. [redirectUri] must be `http://127.0.0.1:<port>/...` or
     * `http://[::1]:<port>/...`; the gateway refuses anything else. A null [provider] lets the
     * gateway pick its only interactive provider.
     */
    fun authorizeUrl(challenge: String, redirectUri: String, state: String, provider: String? = null): HttpUrl =
        GatewayUrls.httpUrl(base, GatewayRoutes.NATIVE_AUTHORIZE.path).newBuilder()
            .addQueryParameter("code_challenge", challenge)
            .addQueryParameter("code_challenge_method", "S256")
            .addQueryParameter("redirect_uri", redirectUri)
            .addQueryParameter("state", state)
            .apply { if (!provider.isNullOrEmpty()) addQueryParameter("provider", provider) }
            .build()

    /** Redeems the code from the loopback redirect. A 400 is [NativeAuthException.InvalidCode]. */
    suspend fun exchange(code: String, verifier: String): NativeTokens {
        val body = JSON.encodeToString(ExchangeRequest.serializer(), ExchangeRequest(code, verifier))
        return post(GatewayRoutes.NATIVE_TOKEN.path, body, isExchange = true, code, verifier)
    }

    /** Rotates both tokens. A 401 `session_expired` is [NativeAuthException.SessionExpired]. */
    override suspend fun refresh(refreshToken: String): NativeTokens {
        val body = JSON.encodeToString(RefreshRequest.serializer(), RefreshRequest(refreshToken))
        return post(GatewayRoutes.NATIVE_REFRESH.path, body, isExchange = false, refreshToken)
    }

    private suspend fun post(path: String, body: String, isExchange: Boolean, vararg secrets: String): NativeTokens =
        withContext(ioDispatcher) {
            val request = Request.Builder()
                .url(GatewayUrls.httpUrl(base, path))
                .header("Accept", "application/json")
                .post(body.toRequestBody(JSON_MEDIA))
                .build()
            val what = if (isExchange) "Token exchange" else "Token refresh"
            val response = try {
                http.newCall(request).await()
            } catch (e: CancellationException) {
                throw e
            } catch (e: IOException) {
                throw NativeAuthException.Unavailable("$what failed: " + Redaction.redact(e.message ?: e.javaClass.simpleName, *secrets))
            }
            response.use {
                val text = try {
                    response.peekBody(MAX_BODY_BYTES).string()
                } catch (e: IOException) {
                    throw NativeAuthException.Unavailable("$what failed: " + Redaction.redact(e.message ?: e.javaClass.simpleName, *secrets))
                }
                if (response.isSuccessful) {
                    return@withContext parseTokens(text)
                        ?: throw NativeAuthException.UnexpectedResponse("$what returned a malformed body", response.code)
                }
                val error = errorString(text)?.let { Redaction.redact(it, *secrets).take(MAX_ERROR_CHARS) }
                val detail = "$what failed with HTTP ${response.code}" + (error?.let { ": $it" } ?: "")
                throw when {
                    response.code == 401 && error == SESSION_EXPIRED -> NativeAuthException.SessionExpired()
                    response.code == 503 || response.code == 429 || response.code >= 500 ->
                        NativeAuthException.Unavailable(detail, response.code)
                    isExchange && response.code == 400 -> NativeAuthException.InvalidCode(detail)
                    else -> NativeAuthException.UnexpectedResponse(detail, response.code)
                }
            }
        }

    private fun randomUrlSafe(bytes: Int): String {
        val buf = ByteArray(bytes)
        random.nextBytes(buf)
        return URL_ENCODER.encodeToString(buf)
    }

    @Serializable
    private data class ExchangeRequest(val code: String, @SerialName("code_verifier") val codeVerifier: String)

    @Serializable
    private data class RefreshRequest(@SerialName("refresh_token") val refreshToken: String)

    companion object {
        const val SESSION_EXPIRED = "session_expired"
        private const val VERIFIER_BYTES = 64
        private const val STATE_BYTES = 32
        private const val MAX_BODY_BYTES = 64L * 1024
        private const val MAX_ERROR_CHARS = 200
        private val JSON_MEDIA = "application/json".toMediaType()
        private val JSON = Json { ignoreUnknownKeys = true }
        private val URL_ENCODER = Base64.getUrlEncoder().withoutPadding()

        /** The S256 challenge for [verifier]: base64url(SHA-256(ASCII(verifier))) without padding. */
        fun challengeFor(verifier: String): String =
            URL_ENCODER.encodeToString(MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray(Charsets.US_ASCII)))

        /** Constant-time check of the `state` returned on the loopback redirect. */
        fun stateMatches(expected: String, actual: String?): Boolean =
            actual != null && expected.isNotEmpty() &&
                MessageDigest.isEqual(expected.toByteArray(Charsets.UTF_8), actual.toByteArray(Charsets.UTF_8))

        /**
         * Parses `{access_token, refresh_token, token_type, expires_at, provider, user_id}`.
         * `expires_at` may be epoch seconds, epoch milliseconds or an ISO-8601 instant. Returns null
         * when a token or the expiry is missing.
         */
        fun parseTokens(body: String): NativeTokens? {
            val obj = runCatching { JSON.parseToJsonElement(body) as? JsonObject }.getOrNull() ?: return null
            val access = obj.string("access_token")?.takeIf { it.isNotEmpty() } ?: return null
            val refresh = obj.string("refresh_token")?.takeIf { it.isNotEmpty() } ?: return null
            val expires = epochMs(obj["expires_at"]) ?: return null
            return NativeTokens(
                accessToken = access,
                refreshToken = refresh,
                expiresAtEpochMs = expires,
                tokenType = obj.string("token_type") ?: "Bearer",
                provider = obj.string("provider"),
                userId = obj.string("user_id"),
            )
        }

        private fun errorString(body: String): String? {
            val obj = runCatching { JSON.parseToJsonElement(body) as? JsonObject }.getOrNull() ?: return null
            return obj.string("error") ?: obj.string("detail")
        }

        private fun JsonObject.string(key: String): String? = (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull

        private fun epochMs(element: JsonElement?): Long? {
            val p = element as? JsonPrimitive ?: return null
            if (p.isString) {
                val text = p.content
                text.toDoubleOrNull()?.let { return numericEpochMs(it) }
                return runCatching { Instant.parse(text).toEpochMilli() }.getOrNull()
            }
            val n = p.longOrNull?.toDouble() ?: p.doubleOrNull ?: return null
            return numericEpochMs(n)
        }

        /** Values below 10^11 are seconds. */
        private fun numericEpochMs(n: Double): Long? {
            if (n.isNaN() || n <= 0) return null
            return if (n < 1e11) (n * 1000).toLong() else n.toLong()
        }
    }
}
