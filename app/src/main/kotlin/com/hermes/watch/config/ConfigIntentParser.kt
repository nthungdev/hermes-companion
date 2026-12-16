package com.hermes.watch.config

import com.hermes.watch.protocol.GatewayUrls
import java.net.URI
import java.net.URISyntaxException
import java.net.URLDecoder

/**
 * Plain description of an incoming configure intent, so parsing stays free of Android types.
 *
 * [extras] holds the string extras `url`, `token`, `ticket_endpoint` and `model`.
 * [dataUri] holds the deep link, for example `hermes-watch://configure?url=...&token=...`.
 */
data class ConfigRequest(
    val action: String?,
    val extras: Map<String, String?> = emptyMap(),
    val dataUri: String? = null,
)

enum class ConfigSource {
    /** Explicit `com.hermes.watch.CONFIGURE` action, normally sent with `adb shell am start`. */
    ADB_ACTION,

    /** `hermes-watch://configure` deep link, normally opened from a QR code. */
    DEEP_LINK,
}

/** Parsed configuration. [toString] masks the token so it never reaches a log line by accident. */
class ParsedConfig(
    val url: String,
    val host: String,
    val token: String?,
    val ticketEndpoint: String?,
    val model: String?,
) {
    /** `scheme://host:port` of [url]. The ticket endpoint always shares it. */
    val origin: String = UrlPolicy.origin(url) ?: url

    override fun toString(): String =
        "ParsedConfig(url=$url, token=${if (token == null) "none" else "<redacted>"}, " +
            "ticketEndpoint=$ticketEndpoint, model=$model)"

    override fun equals(other: Any?): Boolean =
        other is ParsedConfig && url == other.url && token == other.token &&
            ticketEndpoint == other.ticketEndpoint && model == other.model

    override fun hashCode(): Int = listOf(url, token, ticketEndpoint, model).hashCode()
}

sealed interface ConfigParseResult {
    data class Valid(val config: ParsedConfig, val source: ConfigSource) : ConfigParseResult
    data class Invalid(val reason: String) : ConfigParseResult
}

object ConfigIntentParser {
    const val ACTION_CONFIGURE = "com.hermes.watch.CONFIGURE"
    const val DEEP_LINK_SCHEME = "hermes-watch"
    const val DEEP_LINK_HOST = "configure"

    const val EXTRA_URL = "url"
    const val EXTRA_TOKEN = "token"
    const val EXTRA_TICKET_ENDPOINT = "ticket_endpoint"
    const val EXTRA_MODEL = "model"

    const val MAX_TOKEN_LENGTH = 1024
    const val MAX_MODEL_LENGTH = 128
    const val MAX_DEEP_LINK_LENGTH = 6144

    fun parse(request: ConfigRequest): ConfigParseResult {
        val source: ConfigSource
        val values: Map<String, String?>
        when {
            request.action == ACTION_CONFIGURE -> {
                source = ConfigSource.ADB_ACTION
                values = request.extras
            }
            request.dataUri != null -> {
                source = ConfigSource.DEEP_LINK
                values = parseDeepLink(request.dataUri) ?: return ConfigParseResult.Invalid("Not a hermes-watch configure link")
            }
            else -> return ConfigParseResult.Invalid("Unsupported intent")
        }

        val url = when (val result = UrlPolicy.validateBaseUrl(values[EXTRA_URL])) {
            is UrlPolicy.Result.Invalid -> return ConfigParseResult.Invalid(result.reason)
            is UrlPolicy.Result.Valid -> result
        }
        val token = values[EXTRA_TOKEN]?.trim()?.takeIf { it.isNotEmpty() }
        validateToken(token)?.let { return ConfigParseResult.Invalid(it) }

        val ticket = values[EXTRA_TICKET_ENDPOINT]?.trim()?.takeIf { it.isNotEmpty() }
        validateTicketEndpoint(ticket, url.normalized)?.let { return ConfigParseResult.Invalid(it) }

        val model = values[EXTRA_MODEL]?.trim()?.takeIf { it.isNotEmpty() }
        if (model != null && (model.length > MAX_MODEL_LENGTH || model.any { it.isISOControl() })) {
            return ConfigParseResult.Invalid("Model name is invalid")
        }

        return ConfigParseResult.Valid(
            ParsedConfig(url = url.normalized, host = url.host, token = token, ticketEndpoint = ticket, model = model),
            source,
        )
    }

    /** Returns an error message, or null when [token] is acceptable (null means "keep the current token"). */
    fun validateToken(token: String?): String? {
        if (token == null) return null
        if (token.length > MAX_TOKEN_LENGTH) return "Token is too long"
        if (token.any { it.code < 0x21 || it.code > 0x7e }) return "Token has unsupported characters"
        return null
    }

    /**
     * The ticket endpoint receives the bearer token, so it must stay on the gateway: either a
     * base-relative path (`/api/auth/ws-ticket`) or an absolute URL with the same origin (scheme, host
     * and port) as [baseUrl]. Anything else could hand the token to a third party.
     *
     * The final check runs on the URL the transport will actually request
     * ([GatewayUrls.sameOriginUrl]), so string tricks such as `/evil.com?x=://` cannot pass.
     */
    fun validateTicketEndpoint(ticket: String?, baseUrl: String?): String? {
        if (ticket == null) return null
        if (ticket.length > UrlPolicy.MAX_URL_LENGTH) return "Ticket endpoint is too long"
        val relative = !GatewayUrls.isAbsolute(ticket)
        if (relative) {
            val badPath = !ticket.startsWith("/") || ticket.startsWith("//") || ticket.contains('\\') ||
                ticket.any { it.isWhitespace() || it.isISOControl() }
            if (badPath) return "Ticket endpoint path is invalid"
            if (baseUrl.isNullOrBlank()) return null
        } else {
            if (ticket.any { it.isWhitespace() || it.isISOControl() } || UrlPolicy.origin(ticket) == null) {
                return "Ticket endpoint is malformed"
            }
            if (UrlPolicy.origin(baseUrl) == null) return "Set the gateway URL before an absolute ticket endpoint"
        }
        val baseOrigin = UrlPolicy.origin(baseUrl) ?: return "Gateway URL is invalid"
        if (GatewayUrls.sameOriginUrl(baseUrl!!, ticket) == null) {
            return "Ticket endpoint must be on the gateway origin $baseOrigin"
        }
        return null
    }

    /**
     * Ticket endpoint to store after applying [config]: the new one if given, the old one only
     * while the origin is unchanged, otherwise none (a stale endpoint must not follow a new server).
     */
    fun mergedTicketEndpoint(existingUrl: String?, existingTicket: String?, config: ParsedConfig): String? = when {
        config.ticketEndpoint != null -> config.ticketEndpoint
        UrlPolicy.origin(existingUrl) == config.origin -> existingTicket
        else -> null
    }

    /**
     * Whether the user must confirm on the watch before the config is saved.
     *
     * Deep links and intents from other apps always need confirmation, including first-time setup.
     * Only `adb shell am start` ([CallerKind.SHELL]) may save silently, and only on first setup or
     * when nothing security relevant changes: same origin (scheme, host and port, so no https to
     * http downgrade), same ticket endpoint, and same token.
     */
    fun requiresConfirmation(
        source: ConfigSource,
        caller: CallerKind,
        existing: ExistingConfig,
        config: ParsedConfig,
    ): Boolean {
        if (source == ConfigSource.DEEP_LINK) return true
        if (caller != CallerKind.SHELL) return true
        if (existing.url.isNullOrBlank()) return false
        if (UrlPolicy.origin(existing.url) != config.origin) return true
        if (config.ticketEndpoint != null && config.ticketEndpoint != existing.ticketEndpoint) return true
        if (config.token != null && config.token != existing.token) return true
        return false
    }

    private fun parseDeepLink(raw: String): Map<String, String?>? {
        if (raw.length > MAX_DEEP_LINK_LENGTH) return null
        val uri = try {
            URI(raw)
        } catch (_: URISyntaxException) {
            return null
        }
        if (!uri.scheme.equals(DEEP_LINK_SCHEME, ignoreCase = true)) return null
        if (!uri.host.equals(DEEP_LINK_HOST, ignoreCase = true)) return null
        val query = uri.rawQuery ?: return emptyMap()
        val out = mutableMapOf<String, String?>()
        for (pair in query.split('&')) {
            if (pair.isEmpty()) continue
            val idx = pair.indexOf('=')
            val key = decode(if (idx < 0) pair else pair.substring(0, idx)) ?: return null
            val value = if (idx < 0) "" else decode(pair.substring(idx + 1)) ?: return null
            // First value wins so a link cannot smuggle a second url after a visible one.
            if (key !in out) out[key] = value
        }
        return out
    }

    // Tokens never contain spaces, so a literal '+' stays a '+' instead of the form-encoding space.
    private fun decode(value: String): String? = try {
        URLDecoder.decode(value.replace("+", "%2B"), Charsets.UTF_8)
    } catch (_: IllegalArgumentException) {
        null
    }
}

/** Gateway settings already on the watch, compared against an incoming config. */
class ExistingConfig(val url: String?, val ticketEndpoint: String?, val token: String?) {
    override fun toString(): String = "ExistingConfig(url=$url, ticketEndpoint=$ticketEndpoint, token=<redacted>)"
}

/** Who sent a configure intent, as far as Android lets the app tell. */
enum class CallerKind {
    /** `adb shell am start`: the system reports `com.android.shell` as the referrer. */
    SHELL,

    /** Another app, or a sender the system did not identify. Always needs confirmation. */
    OTHER,
}

object CallerClassifier {
    const val SHELL_PACKAGE = "com.android.shell"

    /**
     * [referrerPackage] is the package from `Activity.getReferrer()`. A caller can set that value
     * itself with `Intent.EXTRA_REFERRER` or `EXTRA_REFERRER_NAME`, so any intent carrying those
     * extras ([hasReferrerExtra]) counts as [CallerKind.OTHER]. An unknown referrer does too.
     */
    fun classify(referrerPackage: String?, hasReferrerExtra: Boolean, callingPackage: String?): CallerKind = when {
        hasReferrerExtra -> CallerKind.OTHER
        callingPackage != null && callingPackage != SHELL_PACKAGE -> CallerKind.OTHER
        referrerPackage == SHELL_PACKAGE -> CallerKind.SHELL
        else -> CallerKind.OTHER
    }
}
