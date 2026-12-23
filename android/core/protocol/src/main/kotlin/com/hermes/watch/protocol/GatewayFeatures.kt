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
    /** Independently negotiated `cron.manage` listing. */
    ROUTINES_LIST,
    /** Independently negotiated `cron.manage` pause. */
    ROUTINE_PAUSE,
    /** Independently negotiated `cron.manage` resume. */
    ROUTINE_RESUME,
    /** Independently negotiated `cron.manage` removal. */
    ROUTINE_REMOVE,
    /** Independently negotiated `file.attach` document staging. */
    FILE_ATTACH,
    /**
     * Independently negotiated `image.attach_bytes` staging. Also needs a session authority, where a
     * prompt names the images it carries, so a removed one is never sent.
     */
    IMAGE_ATTACH,
    /** Independently negotiated `skills.manage` listing. No other `skills.manage` action is used. */
    SKILLS_LIST,
    /** Independently negotiated `connectors.list` for one session. No other connector method is used. */
    CONNECTORS_LIST,
}

/**
 * What the connected gateway offers. UI code asks [has] and never compares version strings, so a
 * gateway that adds or drops a feature changes this object and no caller.
 *
 * Built from `/api/status.auth_flows`, the approval negotiation, `gateway.ready.session_authority` and
 * `runtime.describe.capabilities`.
 * Empty sets mean the gateway did not say.
 */
data class GatewayFeatures(
    val authFlows: Set<String> = emptySet(),
    val capabilities: Set<String> = emptySet(),
    val approvals: Boolean = false,
    val sessionAuthority: Boolean = false,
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
        GatewayFeature.ROUTINES_LIST -> CAPABILITY_ROUTINES_LIST in capabilities
        GatewayFeature.ROUTINE_PAUSE -> CAPABILITY_ROUTINE_PAUSE in capabilities
        GatewayFeature.ROUTINE_RESUME -> CAPABILITY_ROUTINE_RESUME in capabilities
        GatewayFeature.ROUTINE_REMOVE -> CAPABILITY_ROUTINE_REMOVE in capabilities
        GatewayFeature.FILE_ATTACH -> CAPABILITY_FILE_ATTACH in capabilities
        GatewayFeature.IMAGE_ATTACH -> sessionAuthority && CAPABILITY_IMAGE_ATTACH in capabilities
        GatewayFeature.SKILLS_LIST -> CAPABILITY_SKILLS_LIST in capabilities
        GatewayFeature.CONNECTORS_LIST -> CAPABILITY_CONNECTORS_LIST in capabilities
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
        internal const val CAPABILITY_ROUTINES_LIST = "cron.manage.list"
        internal const val CAPABILITY_ROUTINE_PAUSE = "cron.manage.pause"
        internal const val CAPABILITY_ROUTINE_RESUME = "cron.manage.resume"
        internal const val CAPABILITY_ROUTINE_REMOVE = "cron.manage.remove"
        internal const val CAPABILITY_FILE_ATTACH = "file.attach"
        internal const val CAPABILITY_IMAGE_ATTACH = "image.attach_bytes"
        internal const val CAPABILITY_SKILLS_LIST = "skills.manage.list"
        internal const val CAPABILITY_CONNECTORS_LIST = "connectors.list"
    }
}
