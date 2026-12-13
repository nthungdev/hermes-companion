package com.hermes.mobile.config

import com.hermes.watch.protocol.GatewayUrls
import java.net.URI
import java.net.URISyntaxException
import java.net.URLDecoder

object MobileConfigValidator {
    const val MAX_URL_LENGTH = 2048
    const val MAX_TOKEN_LENGTH = 1024
    const val MAX_MODEL_LENGTH = 128

    sealed interface UrlValidation {
        data class Valid(val normalized: String, val host: String) : UrlValidation
        data class Invalid(val reason: String) : UrlValidation
    }

    fun validateBaseUrl(raw: String?): UrlValidation {
        val trimmed = raw?.trim().orEmpty()
        if (trimmed.isEmpty()) return UrlValidation.Invalid("Enter your Hermes gateway URL")
        if (trimmed.length > MAX_URL_LENGTH) return UrlValidation.Invalid("URL is too long")
        if (trimmed.any { it.isWhitespace() || it.isISOControl() }) return UrlValidation.Invalid("URL contains spaces")
        val uri = try {
            URI(trimmed)
        } catch (_: URISyntaxException) {
            return UrlValidation.Invalid("URL is malformed")
        }
        val scheme = uri.scheme?.lowercase() ?: return UrlValidation.Invalid("URL needs http:// or https://")
        if (scheme != "http" && scheme != "https") return UrlValidation.Invalid("Only http and https are supported")
        val host = uri.host?.lowercase()?.trimEnd('.')
        if (host.isNullOrEmpty()) return UrlValidation.Invalid("URL has no host")
        if (uri.rawUserInfo != null) return UrlValidation.Invalid("Put the token in the token field, not in the URL")
        if (uri.rawQuery != null || uri.rawFragment != null) {
            return UrlValidation.Invalid("Base URL must not have a query or fragment")
        }
        if (scheme == "http" && !isPrivateHost(host)) {
            return UrlValidation.Invalid("Use https for public hosts (http is allowed only on LAN or Tailscale)")
        }
        return UrlValidation.Valid(GatewayUrls.normalizeBase(trimmed), host)
    }

    fun validateToken(token: String?): String? {
        if (token == null) return null
        if (token.length > MAX_TOKEN_LENGTH) return "Token is too long"
        if (token.any { it.code < 0x21 || it.code > 0x7e }) return "Token has unsupported characters"
        return null
    }

    fun validateTicketEndpoint(ticket: String?, baseUrl: String): String? {
        if (ticket == null) return null
        if (ticket.length > MAX_URL_LENGTH) return "Ticket endpoint is too long"
        val relative = !GatewayUrls.isAbsolute(ticket)
        if (relative) {
            val badPath = !ticket.startsWith("/") || ticket.startsWith("//") || ticket.contains('\\') ||
                ticket.any { it.isWhitespace() || it.isISOControl() }
            if (badPath) return "Ticket endpoint must stay on the gateway origin"
        } else if (ticket.any { it.isWhitespace() || it.isISOControl() }) {
            return "Ticket endpoint must stay on the gateway origin"
        }
        if (GatewayUrls.sameOriginUrl(baseUrl, ticket) == null) {
            return "Ticket endpoint must stay on the gateway origin"
        }
        return null
    }

    fun validateModel(model: String?): String? {
        if (model == null) return null
        if (model.length > MAX_MODEL_LENGTH || model.any { it.isISOControl() }) return "Model name is invalid"
        return null
    }

    fun isPrivateHost(rawHost: String): Boolean {
        val host = rawHost.lowercase().removePrefix("[").removeSuffix("]").trimEnd('.')
        if (host == "localhost" || host.endsWith(".localhost") || host == "::1") return true
        if (host == "ts.net" || host.endsWith(".ts.net")) return true
        val parts = host.split('.')
        if (parts.size != 4) return false
        val octets = IntArray(4)
        for ((i, part) in parts.withIndex()) {
            if (part.isEmpty() || part.length > 3 || part.any { !it.isDigit() }) return false
            val value = part.toInt()
            if (value > 255) return false
            octets[i] = value
        }
        val (a, b) = octets[0] to octets[1]
        return a == 127 || a == 10 || (a == 172 && b in 16..31) || (a == 192 && b == 168) || (a == 100 && b in 64..127)
    }
}

class ParsedQrConfig(
    val url: String,
    val host: String,
    val token: String?,
    val ticketEndpoint: String?,
    val model: String?,
) {
    override fun toString(): String =
        "ParsedQrConfig(url=$url, host=$host, token=${if (token == null) "none" else "<redacted>"}, " +
            "ticketEndpoint=$ticketEndpoint, model=$model)"

    override fun equals(other: Any?): Boolean =
        other is ParsedQrConfig && url == other.url && host == other.host &&
            token == other.token && ticketEndpoint == other.ticketEndpoint && model == other.model

    override fun hashCode(): Int = listOf(url, host, token, ticketEndpoint, model).hashCode()
}

sealed interface QrConfigureParseResult {
    data class Valid(val config: ParsedQrConfig) : QrConfigureParseResult
    data class Invalid(val reason: String) : QrConfigureParseResult
}

object QrConfigureParser {
    const val DEEP_LINK_SCHEME = "hermes-watch"
    const val DEEP_LINK_HOST = "configure"
    const val MAX_DEEP_LINK_LENGTH = 6144

    fun parse(raw: String): QrConfigureParseResult {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return QrConfigureParseResult.Invalid("Paste or scan a hermes-watch://configure link")
        if (trimmed.length > MAX_DEEP_LINK_LENGTH) return QrConfigureParseResult.Invalid("Configure link is too long")
        val uri = try {
            URI(trimmed)
        } catch (_: URISyntaxException) {
            return QrConfigureParseResult.Invalid("Not a valid hermes-watch://configure link")
        }
        if (!uri.scheme.equals(DEEP_LINK_SCHEME, ignoreCase = true) ||
            !uri.host.equals(DEEP_LINK_HOST, ignoreCase = true)
        ) {
            return QrConfigureParseResult.Invalid("Not a hermes-watch://configure link")
        }
        val params = parseQuery(uri.rawQuery) ?: return QrConfigureParseResult.Invalid("Malformed configure query")
        val url = when (val result = MobileConfigValidator.validateBaseUrl(params["url"])) {
            is MobileConfigValidator.UrlValidation.Invalid -> return QrConfigureParseResult.Invalid(result.reason)
            is MobileConfigValidator.UrlValidation.Valid -> result
        }
        val token = params["token"]?.trim()?.takeIf { it.isNotEmpty() }
        MobileConfigValidator.validateToken(token)?.let { return QrConfigureParseResult.Invalid(it) }

        val ticket = params["ticket_endpoint"]?.trim()?.takeIf { it.isNotEmpty() }
        MobileConfigValidator.validateTicketEndpoint(ticket, url.normalized)?.let {
            return QrConfigureParseResult.Invalid(it)
        }

        val model = params["model"]?.trim()?.takeIf { it.isNotEmpty() }
        MobileConfigValidator.validateModel(model)?.let { return QrConfigureParseResult.Invalid(it) }

        return QrConfigureParseResult.Valid(
            ParsedQrConfig(
                url = url.normalized,
                host = url.host,
                token = token,
                ticketEndpoint = ticket,
                model = model,
            ),
        )
    }

    private fun parseQuery(rawQuery: String?): Map<String, String?>? {
        if (rawQuery.isNullOrEmpty()) return emptyMap()
        val out = mutableMapOf<String, String?>()
        for (pair in rawQuery.split('&')) {
            if (pair.isEmpty()) continue
            val idx = pair.indexOf('=')
            val key = decode(if (idx < 0) pair else pair.substring(0, idx)) ?: return null
            val value = if (idx < 0) "" else decode(pair.substring(idx + 1)) ?: return null
            if (key !in out) out[key] = value
        }
        return out
    }

    private fun decode(value: String): String? = try {
        URLDecoder.decode(value.replace("+", "%2B"), "UTF-8")
    } catch (_: IllegalArgumentException) {
        null
    }
}
