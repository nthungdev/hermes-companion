package com.hermes.watch.protocol.auth

import com.hermes.watch.protocol.FakeGateway
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.RecordedRequest
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/**
 * The native PKCE routes of a Hermes gateway with the `basic` provider, modelled on
 * `hermes_cli/dashboard_auth/routes.py` (v1.0.3), registered on a [FakeGateway]. Every token is an
 * obvious fake. Each refresh token works once; refreshing rotates both tokens.
 */
class FakeNativeAuthGateway(val gateway: FakeGateway, private val expiresAtSeconds: () -> Long) {
    private val json = Json { ignoreUnknownKeys = true }
    private val generation = AtomicInteger(0)
    private val tickets = AtomicInteger(0)

    private class Pending(val challenge: String, val redirectUri: String, val state: String)

    private val pendingByHandle = ConcurrentHashMap<String, Pending>()
    private val codes = ConcurrentHashMap<String, Pending>()
    val validAccess: MutableSet<String> = ConcurrentHashMap.newKeySet()
    @Volatile var validRefresh: String? = null

    /** When set, `/auth/native/refresh` answers with this status instead of rotating. */
    @Volatile var refreshStatus: Int? = null

    /** The next this many ticket calls answer 401 whatever the token. */
    val ticketRejections = AtomicInteger(0)

    val refreshCalls = AtomicInteger(0)
    val ticketCalls = AtomicInteger(0)
    val issuedTickets: MutableList<String> = java.util.Collections.synchronizedList(mutableListOf())

    init {
        gateway.routes["GET /api/status"] = {
            MockResponse().setBody("""{"version":"1.0.3","auth_required":true,"auth_flows":["password","native_pkce"]}""")
        }
        gateway.routes["GET /auth/native/authorize"] = ::authorize
        gateway.routes["POST /auth/password-login"] = ::passwordLogin
        gateway.routes["POST /auth/native/token"] = ::token
        gateway.routes["POST /auth/native/refresh"] = ::refresh
        gateway.routes["POST /api/auth/ws-ticket"] = ::wsTicket
    }

    /** Mints a pair directly, as if the user had signed in earlier. */
    fun mint(): NativeTokens {
        val n = generation.incrementAndGet()
        val access = "fake-access-$n"
        val refresh = "fake-refresh-$n"
        validAccess += access
        validRefresh = refresh
        return NativeTokens(access, refresh, expiresAtSeconds() * 1000)
    }

    private fun authorize(request: RecordedRequest): MockResponse {
        val url = request.requestUrl!!
        val redirect = url.queryParameter("redirect_uri").orEmpty()
        val host = runCatching { redirect.toHttpUrl() }.getOrNull()
        if (url.queryParameter("code_challenge_method") != "S256" || host == null || host.scheme != "http" ||
            (host.host != "127.0.0.1" && host.host != "::1")
        ) {
            return error(400, "redirect_uri must be http:// on the loopback interface")
        }
        val handle = "fake-pkce-handle-${pendingByHandle.size + 1}"
        pendingByHandle[handle] = Pending(url.queryParameter("code_challenge")!!, redirect, url.queryParameter("state")!!)
        return MockResponse().setResponseCode(302)
            .setHeader("Location", "/login")
            .addHeader("Set-Cookie", "hermes_session_pkce=$handle; HttpOnly; Path=/; SameSite=Lax")
    }

    private fun passwordLogin(request: RecordedRequest): MockResponse {
        val handle = request.getHeader("Cookie").orEmpty().substringAfter("hermes_session_pkce=", "").substringBefore(';')
        val pending = pendingByHandle.remove(handle) ?: return error(400, "No pending sign-in")
        val code = "fake-code-${codes.size + 1}"
        codes[code] = pending
        val next = pending.redirectUri.toHttpUrl().newBuilder()
            .addQueryParameter("code", code)
            .addQueryParameter("state", pending.state)
            .build()
        return MockResponse().setBody("""{"ok":true,"next":"$next"}""")
    }

    private fun token(request: RecordedRequest): MockResponse {
        val body = parse(request) ?: return error(400, "Invalid JSON")
        val code = body["code"]?.jsonPrimitive?.content
        val verifier = body["code_verifier"]?.jsonPrimitive?.content
        // Single use: a wrong verifier burns the code too.
        val pending = code?.let { codes.remove(it) }
        if (pending == null || verifier == null || NativeAuthClient.challengeFor(verifier) != pending.challenge) {
            return error(400, "Invalid or expired authorization code.")
        }
        return tokenResponse(mint())
    }

    private fun refresh(request: RecordedRequest): MockResponse {
        refreshCalls.incrementAndGet()
        refreshStatus?.let { return error(it, "identity provider unreachable") }
        val rt = parse(request)?.get("refresh_token")?.jsonPrimitive?.content
        if (rt == null || rt != validRefresh) return error(401, "session_expired")
        return tokenResponse(mint())
    }

    private fun wsTicket(request: RecordedRequest): MockResponse {
        ticketCalls.incrementAndGet()
        val bearer = request.getHeader("Authorization")?.removePrefix("Bearer ")
        if (ticketRejections.getAndUpdate { if (it > 0) it - 1 else 0 } > 0 || bearer == null || bearer !in validAccess) {
            return error(401, "session_expired")
        }
        val ticket = "fake-ticket-${tickets.incrementAndGet()}"
        issuedTickets += ticket
        return MockResponse().setBody("""{"ticket":"$ticket","ttl_seconds":30}""")
    }

    private fun tokenResponse(t: NativeTokens) = MockResponse().setBody(
        """{"access_token":"${t.accessToken}","refresh_token":"${t.refreshToken}","token_type":"Bearer",""" +
            """"expires_at":${t.expiresAtEpochMs / 1000},"provider":"basic","user_id":"fake-user"}""",
    )

    private fun parse(request: RecordedRequest): JsonObject? =
        runCatching { json.parseToJsonElement(request.body.readUtf8()) as? JsonObject }.getOrNull()

    private fun error(code: Int, message: String) =
        MockResponse().setResponseCode(code).setBody("""{"error":"$message"}""")
}
