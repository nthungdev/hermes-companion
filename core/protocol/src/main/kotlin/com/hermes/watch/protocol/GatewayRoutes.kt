package com.hermes.watch.protocol

/** The Hermes server a route is served by. */
enum class GatewayHost {
    /** The dashboard and web API, port 8642 behind its tunnel. Serves `/api/ws` and native sign-in. */
    DASHBOARD,

    /** The OpenAI-compatible API server, port 8643. Its only credential is `API_SERVER_KEY`. */
    API_SERVER,
}

/**
 * The credential a route accepts, recorded so each credential's host is written down in one place.
 * Nothing checks it at request time yet: the transports pick credentials themselves and guard the
 * token with a same-origin check. `GatewayRoutesTest` checks that no route lists a credential on the
 * wrong host.
 */
enum class RouteAuth {
    /** No credential. */
    PUBLIC,

    /** A one-time PKCE code and its verifier, in the request body. */
    PKCE_CODE,

    /** A native refresh token, in the request body. The only route that sees the refresh token. */
    REFRESH_TOKEN,

    /** `Authorization: Bearer` with a dashboard session or native access token. */
    SESSION_BEARER,

    /** `?ticket=` from [GatewayRoutes.WS_TICKET]. */
    TICKET,

    /** `Authorization: Bearer` with the API server's `API_SERVER_KEY`. */
    API_SERVER_KEY,
}

/**
 * One HTTP or WebSocket endpoint the app calls. [path] is relative to the host's base URL and may hold
 * `{name}` placeholders, filled in order by [expand].
 */
data class GatewayRoute(
    val method: String,
    val path: String,
    val host: GatewayHost,
    val auth: RouteAuth,
) {
    /** [path] with each `{placeholder}` replaced, in order, by an already URL-encoded [segments] value. */
    fun expand(vararg segments: String): String {
        var index = 0
        val expanded = PLACEHOLDER.replace(path) {
            require(index < segments.size) { "Missing segment for $path" }
            segments[index++]
        }
        require(index == segments.size) { "Too many segments for $path" }
        return expanded
    }

    /** Whether a request with [method] to [requestPath] (query string allowed) is this route. */
    fun matches(method: String, requestPath: String): Boolean {
        if (!method.equals(this.method, ignoreCase = true)) return false
        val actual = requestPath.substringBefore('?').trimEnd('/').split('/')
        val expected = path.split('/')
        if (actual.size != expected.size) return false
        return expected.indices.all { i ->
            PLACEHOLDER.matches(expected[i]) && actual[i].isNotEmpty() || expected[i] == actual[i]
        }
    }

    private companion object {
        val PLACEHOLDER = Regex("\\{[a-z_]+\\}")
    }
}

/**
 * Every endpoint the app calls, with its host and credential. Transports read paths only from here,
 * so a gateway version that moves a path changes this table and no caller. Paths carry no version:
 * upstream versions the WebSocket by subprotocol, not by path. RPC method names live in the dialect.
 */
object GatewayRoutes {
    /** The `hermes-gateway-v1` JSON-RPC socket. A gated gateway reads only the ticket. */
    val WEBSOCKET = GatewayRoute("GET", "/api/ws", GatewayHost.DASHBOARD, RouteAuth.TICKET)

    /** Mints a single-use `/api/ws` ticket with a 30 s TTL. */
    val WS_TICKET = GatewayRoute("POST", "/api/auth/ws-ticket", GatewayHost.DASHBOARD, RouteAuth.SESSION_BEARER)

    /** Opened in a browser: starts the sign-in and redirects to the loopback `redirect_uri`. */
    val NATIVE_AUTHORIZE = GatewayRoute("GET", "/auth/native/authorize", GatewayHost.DASHBOARD, RouteAuth.PUBLIC)

    /** JSON `{code, code_verifier}`: redeems the code for a token pair. */
    val NATIVE_TOKEN = GatewayRoute("POST", "/auth/native/token", GatewayHost.DASHBOARD, RouteAuth.PKCE_CODE)

    /** JSON `{refresh_token}`: rotates both tokens. */
    val NATIVE_REFRESH = GatewayRoute("POST", "/auth/native/refresh", GatewayHost.DASHBOARD, RouteAuth.REFRESH_TOKEN)

    /** Public server version and `auth_flows`, read by the version gate before connecting. */
    val STATUS = GatewayRoute("GET", "/api/status", GatewayHost.DASHBOARD, RouteAuth.PUBLIC)

    /** The signed-in user, to check a grant. */
    val AUTH_ME = GatewayRoute("GET", "/api/auth/me", GatewayHost.DASHBOARD, RouteAuth.SESSION_BEARER)

    /** A session's transcript, read by the WebSocket transport from the dashboard. */
    val DASHBOARD_SESSION_MESSAGES =
        GatewayRoute("GET", "/api/sessions/{session_id}/messages", GatewayHost.DASHBOARD, RouteAuth.SESSION_BEARER)

    /** Liveness and server version. Has no `/v1` form except the `/v1/health` alias. */
    val HEALTH = GatewayRoute("GET", "/health", GatewayHost.API_SERVER, RouteAuth.PUBLIC)

    val MODELS = GatewayRoute("GET", "/v1/models", GatewayHost.API_SERVER, RouteAuth.API_SERVER_KEY)

    val SESSIONS_LIST = GatewayRoute("GET", "/api/sessions", GatewayHost.API_SERVER, RouteAuth.API_SERVER_KEY)

    /** 201 and 409 both mean the session exists. 404 means the server has no session API. */
    val SESSIONS_CREATE = GatewayRoute("POST", "/api/sessions", GatewayHost.API_SERVER, RouteAuth.API_SERVER_KEY)

    /** A session's transcript, read by the HTTP transport from the API server. */
    val SESSION_MESSAGES =
        GatewayRoute("GET", "/api/sessions/{session_id}/messages", GatewayHost.API_SERVER, RouteAuth.API_SERVER_KEY)

    /** One turn as an SSE stream. */
    val SESSION_CHAT_STREAM =
        GatewayRoute("POST", "/api/sessions/{session_id}/chat/stream", GatewayHost.API_SERVER, RouteAuth.API_SERVER_KEY)

    /** The fallback turn stream when the server has no session API. */
    val CHAT_COMPLETIONS = GatewayRoute("POST", "/v1/chat/completions", GatewayHost.API_SERVER, RouteAuth.API_SERVER_KEY)

    val all: List<GatewayRoute> = listOf(
        WEBSOCKET,
        WS_TICKET,
        NATIVE_AUTHORIZE,
        NATIVE_TOKEN,
        NATIVE_REFRESH,
        STATUS,
        AUTH_ME,
        DASHBOARD_SESSION_MESSAGES,
        HEALTH,
        MODELS,
        SESSIONS_LIST,
        SESSIONS_CREATE,
        SESSION_MESSAGES,
        SESSION_CHAT_STREAM,
        CHAT_COMPLETIONS,
    )

    /** The routes on [host]. */
    fun on(host: GatewayHost): List<GatewayRoute> = all.filter { it.host == host }

    /** The route a request with [method] to [path] is, or null when the app does not call it. */
    fun find(method: String, path: String, host: GatewayHost? = null): GatewayRoute? =
        all.firstOrNull { (host == null || it.host == host) && it.matches(method, path) }
}
