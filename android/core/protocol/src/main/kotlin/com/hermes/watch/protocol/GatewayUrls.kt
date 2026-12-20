package com.hermes.watch.protocol

import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl

/** URL helpers shared by both transports. */
object GatewayUrls {
    /** [GatewayRoutes.WEBSOCKET]'s path. */
    val WEBSOCKET_PATH: String get() = GatewayRoutes.WEBSOCKET.path

    /** [GatewayRoutes.WS_TICKET]'s path: where the dashboard mints single-use `/api/ws` tickets. */
    val DEFAULT_TICKET_PATH: String get() = GatewayRoutes.WS_TICKET.path

    /**
     * The app's earlier default ticket path, still held by old profiles. No Hermes release serves it and it is not a
     * route: [ticketPath] only rewrites it to [DEFAULT_TICKET_PATH].
     */
    private const val RETIRED_TICKET_PATH = "/api/ws/ticket"

    /**
     * The ticket endpoint to call for a stored [endpoint]. [RETIRED_TICKET_PATH] becomes
     * [DEFAULT_TICKET_PATH], so profiles saved with the old placeholder keep working. A relative path
     * maps to the relative default. An absolute URL keeps its scheme, host and port and only has its
     * path replaced, so the same-origin check still holds. Anything else is returned unchanged.
     */
    fun ticketPath(endpoint: String): String {
        val trimmed = endpoint.trim()
        if (!isAbsolute(trimmed)) {
            return if ("/" + trimmed.trimStart('/').trimEnd('/') == RETIRED_TICKET_PATH) DEFAULT_TICKET_PATH else endpoint
        }
        val url = runCatching { normalizeBase(trimmed).toHttpUrl() }.getOrNull() ?: return endpoint
        val legacy = url.encodedPath.trimEnd('/') == RETIRED_TICKET_PATH && url.encodedQuery == null && url.encodedFragment == null
        return if (legacy) url.newBuilder().encodedPath(DEFAULT_TICKET_PATH).build().toString() else endpoint
    }

    /**
     * Trims whitespace and trailing slashes, adds `https://` when the scheme is missing, and maps
     * `ws` to `http` and `wss` to `https` so the result is always an HTTP base URL.
     */
    fun normalizeBase(raw: String): String {
        var url = raw.trim()
        require(url.isNotEmpty()) { "Base URL is empty" }
        url = when {
            url.startsWith("ws://", ignoreCase = true) -> "http://" + url.substring(5)
            url.startsWith("wss://", ignoreCase = true) -> "https://" + url.substring(6)
            url.startsWith("http://", ignoreCase = true) || url.startsWith("https://", ignoreCase = true) -> url
            else -> "https://$url"
        }
        return url.trimEnd('/')
    }

    /** Converts an HTTP(S) base URL to the WebSocket URL: `http` becomes `ws`, `https` becomes `wss`. */
    fun toWebSocketUrl(base: String, path: String = GatewayRoutes.WEBSOCKET.path): String {
        val http = resolve(base, path)
        return when {
            http.startsWith("https://", ignoreCase = true) -> "wss://" + http.substring(8)
            http.startsWith("http://", ignoreCase = true) -> "ws://" + http.substring(7)
            else -> http
        }
    }

    private val absoluteUrl = Regex("^(https?|wss?)://", RegexOption.IGNORE_CASE)

    /** Whether [value] is an absolute `http`, `https`, `ws` or `wss` URL. Anything else is a path. */
    fun isAbsolute(value: String): Boolean = absoluteUrl.containsMatchIn(value.trim())

    /**
     * Resolves [pathOrUrl] against [base]. Only a value starting with `http://`, `https://`,
     * `ws://` or `wss://` counts as absolute and is returned normalized. Everything else, including
     * `//host`, `https:host` or `/x?y=://`, is joined onto the base as a path, so it cannot change
     * the host.
     */
    fun resolve(base: String, pathOrUrl: String): String {
        val trimmed = pathOrUrl.trim()
        if (isAbsolute(trimmed)) return normalizeBase(trimmed)
        val root = normalizeBase(base)
        return if (trimmed.isEmpty()) root else root + "/" + trimmed.trimStart('/', '\\')
    }

    /** Parsed form of [resolve]. Throws [IllegalArgumentException] when the result is not a valid URL. */
    fun httpUrl(base: String, pathOrUrl: String): HttpUrl = resolve(base, pathOrUrl).toHttpUrl()

    /**
     * The URL a request to [pathOrUrl] would actually go to, or null when it is malformed or leaves
     * the gateway origin (scheme, host and port of [base]). Use it before sending the bearer token.
     */
    fun sameOriginUrl(base: String, pathOrUrl: String): HttpUrl? {
        val target = runCatching { httpUrl(base, pathOrUrl) }.getOrNull() ?: return null
        val origin = runCatching { normalizeBase(base).toHttpUrl() }.getOrNull() ?: return null
        val same = target.scheme == origin.scheme && target.host == origin.host && target.port == origin.port
        return if (same) target else null
    }
}
