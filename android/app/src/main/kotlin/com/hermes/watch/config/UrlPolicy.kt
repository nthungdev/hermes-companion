package com.hermes.watch.config

import java.net.URI
import java.net.URISyntaxException

/**
 * Validation rules for gateway URLs entered on the watch, over ADB, or through a QR deep link.
 *
 * https is always accepted. Plain http is accepted only for hosts that stay on a private network:
 * `localhost`, loopback, the emulator host alias `10.0.2.2`, RFC 1918 ranges, the Tailscale CGNAT
 * range `100.64.0.0/10`, and MagicDNS names under `.ts.net`.
 */
object UrlPolicy {
    const val MAX_URL_LENGTH = 2048

    sealed interface Result {
        data class Valid(val normalized: String, val host: String) : Result
        data class Invalid(val reason: String) : Result
    }

    fun validateBaseUrl(raw: String?): Result {
        val value = raw?.trim().orEmpty()
        if (value.isEmpty()) return Result.Invalid("URL is empty")
        if (value.length > MAX_URL_LENGTH) return Result.Invalid("URL is too long")
        if (value.any { it.isWhitespace() || it.isISOControl() }) return Result.Invalid("URL contains spaces")
        val uri = try {
            URI(value)
        } catch (_: URISyntaxException) {
            return Result.Invalid("URL is malformed")
        }
        val scheme = uri.scheme?.lowercase() ?: return Result.Invalid("URL needs http:// or https://")
        if (scheme != "http" && scheme != "https") return Result.Invalid("Only http and https are supported")
        val host = uri.host?.lowercase()?.trimEnd('.')
        if (host.isNullOrEmpty()) return Result.Invalid("URL has no host")
        if (uri.rawUserInfo != null) return Result.Invalid("Put the token in the token field, not in the URL")
        if (uri.rawQuery != null || uri.rawFragment != null) return Result.Invalid("Base URL must not have a query or fragment")
        if (scheme == "http" && !isPrivateHost(host)) {
            return Result.Invalid("Use https for public hosts (http is allowed only on LAN or Tailscale)")
        }
        return Result.Valid(normalized = value.trimEnd('/'), host = host)
    }

    /**
     * `scheme://host:port` with the default port filled in, or null when [url] is not an absolute
     * http(s) URL. Two URLs with the same origin talk to the same server over the same scheme.
     */
    fun origin(url: String?): String? {
        val uri = try {
            URI(url?.trim() ?: return null)
        } catch (_: URISyntaxException) {
            return null
        }
        val scheme = uri.scheme?.lowercase() ?: return null
        if (scheme != "http" && scheme != "https") return null
        val host = uri.host?.lowercase()?.trimEnd('.')?.takeIf { it.isNotEmpty() } ?: return null
        val port = if (uri.port >= 0) uri.port else if (scheme == "https") 443 else 80
        return "$scheme://$host:$port"
    }

    /** True for hosts where plain http stays inside the user's own network. */
    fun isPrivateHost(rawHost: String): Boolean {
        val host = rawHost.lowercase().removePrefix("[").removeSuffix("]").trimEnd('.')
        if (host == "localhost" || host.endsWith(".localhost")) return true
        if (host == "::1") return true
        if (host == "ts.net" || host.endsWith(".ts.net")) return true
        val octets = parseIpv4(host) ?: return false
        val (a, b) = octets[0] to octets[1]
        return when {
            a == 127 -> true
            a == 10 -> true
            a == 172 && b in 16..31 -> true
            a == 192 && b == 168 -> true
            a == 100 && b in 64..127 -> true
            else -> false
        }
    }

    private fun parseIpv4(host: String): IntArray? {
        val parts = host.split('.')
        if (parts.size != 4) return null
        val out = IntArray(4)
        for ((i, part) in parts.withIndex()) {
            if (part.isEmpty() || part.length > 3 || part.any { !it.isDigit() }) return null
            val n = part.toInt()
            if (n > 255) return null
            out[i] = n
        }
        return out
    }
}
