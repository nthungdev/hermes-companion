package com.hermes.watch.protocol.auth

/**
 * Routes a native grant uses, relative to the base URL. Every one is on the gateway (dashboard) host,
 * port 8642 behind its tunnel, which issued the grant. None is on the API server host (port 8643):
 * native tokens are not valid there, and `API_SERVER_KEY` is its only credential.
 */
object NativeAuthPaths {
    /** Gateway host, no credential. `GET`, opened in a browser: starts the sign-in and redirects to the loopback `redirect_uri`. */
    const val AUTHORIZE = "/auth/native/authorize"

    /** Gateway host, PKCE code and verifier in the body. `POST` JSON `{code, code_verifier}`: redeems the code for a token pair. */
    const val TOKEN = "/auth/native/token"

    /** Gateway host, refresh token in the body. `POST` JSON `{refresh_token}`: rotates both tokens. The only place the refresh token is sent. */
    const val REFRESH = "/auth/native/refresh"

    /** Gateway host, `Authorization: Bearer <access token>`. `GET`: the signed-in user, to check a grant. */
    const val AUTH_ME = "/api/auth/me"
}
