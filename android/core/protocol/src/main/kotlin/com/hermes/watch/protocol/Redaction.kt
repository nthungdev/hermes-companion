package com.hermes.watch.protocol

/**
 * Removes secrets from text before it reaches logs, exceptions or [ConnectionState] messages.
 *
 * It masks the configured token wherever it appears, any `Bearer <value>` pair, and the value of
 * `ticket=` and `token=` query parameters.
 */
object Redaction {
    const val MASK = "***"

    private val bearer = Regex("""(?i)(bearer\s+)[^\s"',;]+""")
    private val queryParam = Regex("""(?i)([?&](?:ticket|token|access_token|api_key)=)[^&#\s"']+""")

    fun redact(text: String?, vararg secrets: String?): String {
        if (text == null) return ""
        var out: String = text
        for (secret in secrets) {
            if (!secret.isNullOrEmpty() && secret.length >= 4) out = out.replace(secret, MASK)
        }
        out = bearer.replace(out) { it.groupValues[1] + MASK }
        out = queryParam.replace(out) { it.groupValues[1] + MASK }
        return out
    }
}

/**
 * Transport failure. The message has been passed through [Redaction]; the cause is dropped when its
 * message could carry a secret, so neither the message nor the stack trace leaks the token.
 *
 * [fallbackEligible] tells [DefaultHermesGatewayClient] that the WebSocket endpoint looks absent
 * (for example 404 or 426 on the upgrade) and HTTP/SSE is worth trying. [authFailed] marks a 401 or
 * 403 from the gateway: the credentials were rejected, and the caller must not fall back.
 */
open class GatewayException(
    message: String,
    val httpCode: Int? = null,
    fallbackEligible: Boolean = false,
    val authFailed: Boolean = false,
) : Exception(message) {
    /** Always false when [authFailed] is set. */
    val fallbackEligible: Boolean = fallbackEligible && !authFailed

    /**
     * The gateway is outside [SupportedGateway]: an unknown protocol, an older version or a new major
     * version. Never a reason to fall back to HTTP/SSE or to retry with other credentials.
     */
    /**
     * The gateway answered the request with a JSON-RPC error ([rpcCode]): it received the request and
     * did not act on it. The connection is fine, and a prompt it refused was not admitted.
     */
    class Refused(
        val rpcCode: Int,
        message: String,
        val reason: String? = null,
        val currentRevision: Long? = null,
    ) : GatewayException(message)

    /**
     * The gateway answered `prompt.submit` with `status = "cancelled"` before starting a turn. The
     * connection is fine, no turn started, and the caller must not mark the session offline or send
     * `session.interrupt`.
     */
    class PromptCancelled(message: String) : GatewayException(message)

    class Malformed(message: String) : GatewayException(message)

    /** The client refused the request itself. Nothing reached the gateway. */
    class NotSent(message: String) : GatewayException(message)

    /** The gateway ran the request and answered that it failed, in a result and not as a JSON-RPC error. */
    class Rejected(message: String) : GatewayException(message)

    class Unsupported(val compatibility: GatewayCompatibility.Unsupported) : GatewayException(compatibility.message) {
        val serverVersion: String? get() = compatibility.serverVersion
        val protocol: String? get() = compatibility.protocol

        /** The supported range in words. */
        val supported: String get() = SupportedGateway.RANGE
    }
}

/**
 * The gateway no longer accepts this device's credentials and the user must sign in again: the
 * native grant's refresh token expired, or the ticket endpoint refused a freshly refreshed token.
 * Never a reason to fall back to HTTP/SSE.
 */
class AuthRequiredException(message: String) : GatewayException(message, httpCode = 401, authFailed = true)
