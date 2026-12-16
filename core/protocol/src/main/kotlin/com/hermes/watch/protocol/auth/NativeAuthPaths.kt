package com.hermes.watch.protocol.auth

/** The gateway's native PKCE routes (`hermes_cli/dashboard_auth/routes.py`), relative to the gateway base URL. */
object NativeAuthPaths {
    /** `GET`, opened in a browser: starts the sign-in and redirects to the loopback `redirect_uri`. */
    const val AUTHORIZE = "/auth/native/authorize"

    /** `POST` JSON `{code, code_verifier}`: redeems the code for a token pair. */
    const val TOKEN = "/auth/native/token"

    /** `POST` JSON `{refresh_token}`: rotates both tokens. The only place the refresh token is sent. */
    const val REFRESH = "/auth/native/refresh"
}
