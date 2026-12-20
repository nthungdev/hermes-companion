package com.hermes.watch.protocol.auth

/**
 * Failures of the gateway's native sign-in routes (`/auth/native/token` and `/auth/native/refresh`).
 * Messages carry status codes and the gateway's error string only, never a token, code or verifier.
 */
sealed class NativeAuthException(message: String, val httpCode: Int?) : Exception(message) {
    /** HTTP 401 `session_expired`: the refresh token is dead. The user must sign in again. */
    class SessionExpired(message: String = "Session expired: sign in again") : NativeAuthException(message, 401)

    /** HTTP 503 (or another 5xx or 429), or an IO error. Keep the tokens and retry later. */
    class Unavailable(message: String, httpCode: Int? = null) : NativeAuthException(message, httpCode)

    /** HTTP 400 on the code exchange: the code is wrong, used or expired. Start the sign-in again. */
    class InvalidCode(message: String = "The sign-in code was refused: sign in again") : NativeAuthException(message, 400)

    /** Any other status, a redirect or a malformed body. Tokens are kept; this is not retried. */
    class UnexpectedResponse(message: String, httpCode: Int? = null) : NativeAuthException(message, httpCode)
}
