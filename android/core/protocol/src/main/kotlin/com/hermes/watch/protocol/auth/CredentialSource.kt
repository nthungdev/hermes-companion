package com.hermes.watch.protocol.auth

import com.hermes.watch.protocol.Redaction

/**
 * Where a transport gets the bearer token it sends to the gateway's ticket endpoint.
 *
 * - [StaticToken]: a token the user typed or scanned (an API key or dashboard session token). It
 *   never changes, and a rejection is final.
 * - [NativeGrant]: an access token from the gateway's native PKCE sign-in. It refreshes itself before
 *   it expires and once more when the gateway rejects it.
 */
interface CredentialSource {
    /** True when [invalidate] can lead to a different token from [accessToken]. */
    val refreshable: Boolean

    /**
     * The token to send now, or null for an ungated gateway. A [NativeGrant] throws
     * [NativeAuthException.SessionExpired] once the user must sign in again, and
     * [NativeAuthException.Unavailable] when it needed a refresh and the gateway could not be reached.
     */
    suspend fun accessToken(): String?

    /**
     * The gateway rejected [rejected]. The next [accessToken] call returns a fresh token when one can
     * be obtained. A token that was already replaced is ignored, so a late call cannot force a second
     * refresh.
     */
    suspend fun invalidate(rejected: String?)

    /**
     * Whether this credential may be sent to the gateway at [baseUrl]. A [NativeGrant] is valid only
     * on the gateway that issued it, never on the API server host, whose only credential is
     * `API_SERVER_KEY`.
     */
    fun isFor(baseUrl: String): Boolean = true
}

/** Today's path: one fixed token, or none. */
class StaticToken(private val token: String?) : CredentialSource {
    override val refreshable: Boolean = false

    override suspend fun accessToken(): String? = token?.takeIf { it.isNotEmpty() }

    override suspend fun invalidate(rejected: String?) = Unit

    override fun toString(): String = "StaticToken(${if (token.isNullOrEmpty()) "none" else Redaction.MASK})"
}
