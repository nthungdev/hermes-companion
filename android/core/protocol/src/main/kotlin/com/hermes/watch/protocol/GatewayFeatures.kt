package com.hermes.watch.protocol

/** Something the app can use only when the gateway offers it. */
enum class GatewayFeature {
    /** Native sign-in with PKCE: `native_pkce` in `/api/status.auth_flows`. */
    NATIVE_PKCE,

    /** Tool approvals answered from the device: the WebSocket handshake negotiated server requests. */
    APPROVALS,

    /** `session.events.since` replay: `event-replay-v1` in `runtime.describe.capabilities`. */
    EVENT_REPLAY,

    /** Session transcripts over RPC: `session-transcript-v1` in `runtime.describe.capabilities`. */
    SESSION_TRANSCRIPT,
}

/**
 * What the connected gateway offers. UI code asks [has] and never compares version strings, so a
 * gateway that adds or drops a feature changes this object and no caller.
 *
 * Built from `/api/status.auth_flows`, the approval negotiation and `runtime.describe.capabilities`.
 * Empty sets mean the gateway did not say.
 */
data class GatewayFeatures(
    val authFlows: Set<String> = emptySet(),
    val capabilities: Set<String> = emptySet(),
    val approvals: Boolean = false,
) {
    fun has(feature: GatewayFeature): Boolean = when (feature) {
        GatewayFeature.NATIVE_PKCE -> AUTH_FLOW_NATIVE_PKCE in authFlows
        GatewayFeature.APPROVALS -> approvals
        GatewayFeature.EVENT_REPLAY -> CAPABILITY_EVENT_REPLAY in capabilities
        GatewayFeature.SESSION_TRANSCRIPT -> CAPABILITY_SESSION_TRANSCRIPT in capabilities
    }

    companion object {
        val NONE = GatewayFeatures()

        internal const val AUTH_FLOW_NATIVE_PKCE = "native_pkce"
        internal const val CAPABILITY_EVENT_REPLAY = "event-replay-v1"
        internal const val CAPABILITY_SESSION_TRANSCRIPT = "session-transcript-v1"
    }
}
