package com.hermes.watch.protocol

import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl

/** URL helpers shared by both transports. */
object GatewayUrls {
    const val WEBSOCKET_PATH = "/api/ws"
    const val DEFAULT_TICKET_PATH = "/api/ws/ticket"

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
    fun toWebSocketUrl(base: String, path: String = WEBSOCKET_PATH): String {
        val http = resolve(base, path)
        return when {
            http.startsWith("https://", ignoreCase = true) -> "wss://" + http.substring(8)
            http.startsWith("http://", ignoreCase = true) -> "ws://" + http.substring(7)
            else -> http
        }
    }

    /** Resolves [pathOrUrl] against [base]. Absolute URLs are returned normalized. */
    fun resolve(base: String, pathOrUrl: String): String {
        val trimmed = pathOrUrl.trim()
        if (trimmed.contains("://")) return normalizeBase(trimmed)
        val root = normalizeBase(base)
        return if (trimmed.isEmpty()) root else root + "/" + trimmed.trimStart('/')
    }

    internal fun httpUrl(base: String, pathOrUrl: String): HttpUrl = resolve(base, pathOrUrl).toHttpUrl()
}
