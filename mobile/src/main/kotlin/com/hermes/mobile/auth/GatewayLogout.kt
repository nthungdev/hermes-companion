package com.hermes.mobile.auth

import com.hermes.watch.protocol.GatewayHost
import com.hermes.watch.protocol.GatewayRoute
import com.hermes.watch.protocol.GatewayUrls
import com.hermes.watch.protocol.RouteAuth
import com.hermes.watch.protocol.auth.NativeTokens
import kotlinx.coroutines.CancellationException
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException

/** Asks the gateway to revoke a native grant. Best effort: failures are swallowed. */
fun interface GatewayLogout {
    /** Returns whether the gateway answered the logout (any 2xx or 3xx). Never throws, except for cancellation. */
    suspend fun logout(gatewayUrl: String, tokens: NativeTokens): Boolean

    companion object {
        /**
         * `POST /auth/logout` (`hermes_cli/dashboard_auth/routes.py`). It is public and revokes the
         * tokens it reads from the session cookies; the gateway has no bearer-based revoke route.
         * `GatewayRoutes` in core has no logout entry yet, so the route is declared here.
         */
        val ROUTE = GatewayRoute("POST", "/auth/logout", GatewayHost.DASHBOARD, RouteAuth.PUBLIC)

        val NONE = GatewayLogout { _, _ -> false }
    }
}

/**
 * Sends the grant's tokens as the gateway's session cookies to [GatewayLogout.ROUTE]. The gateway
 * reads only the cookie name it would set for the request (`__Host-` over HTTPS, `__Secure-` behind a
 * path prefix, the bare name over plain HTTP), so all three are sent. On the gateway's Webapp
 * surface the names carry a per-gateway suffix the app cannot know, so there it revokes nothing.
 *
 * The request goes only to [gatewayUrl], the gateway that issued the grant, and never follows a
 * redirect (the gateway answers 302 to its login page). A token holding a character a cookie value
 * cannot carry is not sent. Nothing here logs.
 */
class OkHttpGatewayLogout(client: OkHttpClient) : GatewayLogout {
    private val http = client.newBuilder().followRedirects(false).followSslRedirects(false).build()

    override suspend fun logout(gatewayUrl: String, tokens: NativeTokens): Boolean {
        val cookie = cookieHeader(tokens) ?: return false
        val request = try {
            Request.Builder()
                .url(GatewayUrls.httpUrl(GatewayUrls.normalizeBase(gatewayUrl), GatewayLogout.ROUTE.path))
                .header("Cookie", cookie)
                .header("Accept", "application/json")
                .post(ByteArray(0).toRequestBody())
                .build()
        } catch (_: IllegalArgumentException) {
            return false
        }
        return try {
            http.newCall(request).awaitResponse().use { it.code in 200..399 }
        } catch (e: CancellationException) {
            throw e
        } catch (_: IOException) {
            false
        }
    }

    companion object {
        private const val ACCESS_COOKIE = "hermes_session_at"
        private const val REFRESH_COOKIE = "hermes_session_rt"
        private val NAME_PREFIXES = listOf("__Host-", "__Secure-", "")

        /** RFC 6265 cookie-octet: printable ASCII except space, `"`, `,`, `;` and `\`. */
        private val COOKIE_VALUE = Regex("[\\x21\\x23-\\x2B\\x2D-\\x3A\\x3C-\\x5B\\x5D-\\x7E]+")

        /** The `Cookie` header value, or null when neither token can be sent as a cookie. */
        internal fun cookieHeader(tokens: NativeTokens): String? {
            val pairs = listOf(ACCESS_COOKIE to tokens.accessToken, REFRESH_COOKIE to tokens.refreshToken)
                .filter { (_, value) -> COOKIE_VALUE.matches(value) }
            if (pairs.isEmpty()) return null
            return NAME_PREFIXES.flatMap { prefix -> pairs.map { (name, value) -> "$prefix$name=$value" } }
                .joinToString("; ")
        }
    }
}
