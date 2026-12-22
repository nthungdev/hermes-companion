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

    /** Independently negotiated project listing. */
    PROJECTS_LIST,
    /** Independently negotiated session history scoped to a project. */
    PROJECT_SESSIONS,
    /** Independently negotiated creation with an explicit project context. */
    SESSION_CREATE_SCOPED,
    /** Independently negotiated authority session rename. */
    SESSION_RENAME,
    /** Independently negotiated authority session archive and restore. */
    SESSION_ARCHIVE,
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
        GatewayFeature.PROJECTS_LIST -> CAPABILITY_PROJECTS_LIST in capabilities
        GatewayFeature.PROJECT_SESSIONS -> CAPABILITY_PROJECT_SESSIONS in capabilities
        GatewayFeature.SESSION_CREATE_SCOPED -> CAPABILITY_SESSION_CREATE_SCOPED in capabilities
        GatewayFeature.SESSION_RENAME -> CAPABILITY_SESSION_RENAME in capabilities
        GatewayFeature.SESSION_ARCHIVE -> CAPABILITY_SESSION_ARCHIVE in capabilities
    }

    companion object {
        val NONE = GatewayFeatures()

        internal const val AUTH_FLOW_NATIVE_PKCE = "native_pkce"
        internal const val CAPABILITY_EVENT_REPLAY = "event-replay-v1"
        internal const val CAPABILITY_SESSION_TRANSCRIPT = "session-transcript-v1"
        internal const val CAPABILITY_PROJECTS_LIST = "projects.list"
        internal const val CAPABILITY_PROJECT_SESSIONS = "projects.project_sessions"
        internal const val CAPABILITY_SESSION_CREATE_SCOPED = "session.create.scoped"
        internal const val CAPABILITY_SESSION_RENAME = "session.mutate.rename"
        internal const val CAPABILITY_SESSION_ARCHIVE = "session.mutate.archive"
    }
}
