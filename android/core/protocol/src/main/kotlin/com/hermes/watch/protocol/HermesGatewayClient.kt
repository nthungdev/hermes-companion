package com.hermes.watch.protocol

import com.hermes.watch.protocol.auth.CredentialSource
import com.hermes.watch.protocol.auth.StaticToken
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.serialization.Serializable

/**
 * Public contract between the watch app and a Hermes gateway.
 *
 * Two transports implement it:
 * - [TransportMode.WEBSOCKET_RPC]: `hermes-gateway-v1` JSON-RPC over `/api/ws`, with server-to-client
 *   tool approval requests.
 * - [TransportMode.HTTP_SSE]: the Hermes API server session endpoints (`/api/sessions/{id}/chat/stream`)
 *   or OpenAI-compatible `/v1/chat/completions`. Interactive approvals are unavailable in this mode.
 */
interface HermesGatewayClient : ProjectOperations, RoutineOperations, AttachmentOperations, SkillOperations,
    ConnectorOperations {
    /** Current connection state. */
    val connectionState: StateFlow<ConnectionState>

    /** Raw turn events in arrival order, already de-duplicated by sequence number. */
    val events: SharedFlow<TurnEvent>

    /** Ordinals let consumers catch up if their bounded event buffer overflows. */
    val eventDeliveries: Flow<TurnEventDelivery>
        get() = events.map { TurnEventDelivery(it) }

    /** Current delivery ordinal at the time a consumer starts observing. */
    val currentEventOrdinal: Long
        get() = 0L

    /** Delivers events after [afterOrdinal], flagging any lost prefix or buffer overflow. */
    fun eventDeliveriesFrom(afterOrdinal: Long): Flow<TurnEventDelivery> = eventDeliveries

    /** The in-flight (or last finished) turn, assembled from [events]. Null before the first turn. */
    val activeTurn: StateFlow<TurnSnapshot?>

    /**
     * Connects with [config]. Tries the WebSocket transport first unless [GatewayConfig.forceMode]
     * says otherwise, and falls back to HTTP/SSE when `/api/ws` is unavailable. Before either, it reads
     * `/api/status` and fails with [GatewayException.Unsupported] when the gateway is outside
     * [SupportedGateway]; that failure never falls back.
     */
    suspend fun connect(config: GatewayConfig): Result<ConnectionState.Connected>

    /** Ends only the current reconnect delay. A pending handshake or replay continues unchanged. */
    fun wakeReconnect() = Unit

    suspend fun disconnect()

    /**
     * Probes `/health`, the version gate and the WebSocket handshake when possible, without changing
     * [connectionState]. An unsupported gateway gives `ok = false` with the reason in the message.
     */
    suspend fun healthCheck(config: GatewayConfig): HealthResult

    suspend fun describeRuntime(): RuntimeInfo

    suspend fun listSessions(limit: Int = 20): List<SessionSummary>

    /** Reads display history in chronological order without replaying turn events. */
    suspend fun getTranscript(sessionId: String): SessionTranscript = SessionTranscript.Unavailable

    /** Creates a session and returns its id. */
    suspend fun createSession(title: String? = null): String

    /** Submits [text] to [sessionId] and returns the turn id. Progress arrives on [events]. */
    suspend fun submitPrompt(sessionId: String, text: String, model: String? = null): String

    /**
     * [submitPrompt] with images staged in [sessionId]. Throws [GatewayException.NotSent] without
     * sending anything when an image belongs to another session or the connection cannot carry it.
     */
    suspend fun submitPromptWithImages(
        sessionId: String,
        text: String,
        images: List<StagedImage>,
        model: String? = null,
    ): String {
        if (images.isNotEmpty()) throw GatewayException.NotSent("This connection cannot send images")
        return submitPrompt(sessionId, text, model)
    }

    /** Re-attaches to [sessionId] after a reconnect or process restart and replays missed events. */
    suspend fun resumeSession(sessionId: String)

    /** Replays a known turn from a durable checkpoint. False means the caller must reload history. */
    suspend fun resumeTurn(sessionId: String, turnId: String, cursor: TurnCursor?): Boolean = false

    /** Answers a pending [ApprovalRequest]. Throws [UnsupportedOperationException] in HTTP/SSE mode. */
    suspend fun respondToApproval(requestId: String, decision: ApprovalDecision)

    /** Answers only this delivered request instance, even if its ID is reused. */
    suspend fun respondToApproval(request: ApprovalRequest, decision: ApprovalDecision) {
        throw UnsupportedOperationException("Approvals bound to a request are unavailable")
    }

    suspend fun cancelTurn(sessionId: String)
}

data class GatewayConfig(
    /** Base URL, for example `https://hermes.example.ts.net`. */
    val baseUrl: String,
    /**
     * Bearer token or null. Which credential depends on the host: the dashboard gateway (`/api/ws`,
     * port 8642) needs a token its ticket endpoint accepts, such as a dashboard session token. The
     * HTTP/SSE API server (port 8643, no `/api/ws`) takes `API_SERVER_KEY`.
     */
    val token: String? = null,
    /**
     * Optional absolute or base-relative URL that exchanges the bearer token for a single-use
     * WebSocket ticket, normally [GatewayUrls.DEFAULT_TICKET_PATH]. A gated gateway needs it, because
     * `/api/ws` ignores the `Authorization` header.
     */
    val ticketEndpoint: String? = null,
    /** Optional model override sent with each prompt. */
    val model: String? = null,
    /** Force a transport instead of auto-detecting. */
    val forceMode: TransportMode? = null,
    /**
     * Where the WebSocket transport gets its bearer token. Null means [StaticToken] of [token]. A
     * [com.hermes.watch.protocol.auth.NativeGrant] always goes through a ticket endpoint,
     * [GatewayUrls.DEFAULT_TICKET_PATH] when [ticketEndpoint] is blank.
     */
    val credentials: CredentialSource? = null,
    /**
     * The profile signed in with a native grant before and has none now: the gateway ended it, or the
     * user signed out. When the gateway lists `native_pkce`, the static [token] is never sent to `/api/ws`
     * or its ticket endpoint then, because a gated gateway refuses it: the connect fails with
     * [AuthRequiredException] at once. HTTP/SSE ([TransportMode.HTTP_SSE]) keeps using [token].
     */
    val nativeSignInEnded: Boolean = false,
) {
    /** The source the transports use: [credentials], or [token] as a [StaticToken]. */
    fun credentialSource(): CredentialSource = credentials ?: StaticToken(token)

    /** Never prints the token, so configs are safe to log. */
    override fun toString(): String =
        "GatewayConfig(baseUrl=$baseUrl, token=${if (token.isNullOrEmpty()) "null" else Redaction.MASK}, " +
            "ticketEndpoint=$ticketEndpoint, model=$model, forceMode=$forceMode, " +
            "credentials=${credentials?.javaClass?.simpleName ?: "none"}, nativeSignInEnded=$nativeSignInEnded)"
}

enum class TransportMode { WEBSOCKET_RPC, HTTP_SSE }

sealed interface ConnectionState {
    data object Disconnected : ConnectionState
    data object Connecting : ConnectionState
    data class Connected(
        val mode: TransportMode,
        val runtime: RuntimeInfo,
        /** True only when the server accepted `server_requests` (WebSocket mode). */
        val approvalsSupported: Boolean,
        val replayEpoch: String? = null,
        val replayReset: Boolean = false,
        val replayGeneration: Long = 0L,
        /** The version gate's result, or null when the client does not run it (demo and test clients). */
        val compatibility: GatewayCompatibility? = null,
        val features: GatewayFeatures = GatewayFeatures.NONE,
    ) : ConnectionState {
        /** A note to show next to the connection, such as an untested gateway version. */
        val warning: String? get() = compatibility?.warning
    }
    data class Reconnecting(val attempt: Int, val lastError: String?) : ConnectionState
    /**
     * [authRequired] means the credentials are no longer accepted and the user must sign in again.
     * [unsupportedGateway] means the version gate refused the gateway: [reason] says what to update,
     * and retrying will not help until the gateway or the app changes.
     */
    data class Failed(
        val reason: String,
        val authRequired: Boolean = false,
        val unsupportedGateway: Boolean = false,
    ) : ConnectionState
}

data class RuntimeInfo(
    val serverVersion: String? = null,
    val protocol: String? = null,
    val models: List<String> = emptyList(),
    val defaultModel: String? = null,
    /** `runtime.describe.capabilities` on WebSocket; empty when the gateway lists none. */
    val capabilities: Set<String> = emptySet(),
)

data class HealthResult(
    val ok: Boolean,
    val mode: TransportMode?,
    val latencyMs: Long?,
    val serverVersion: String?,
    val message: String,
    /** Set when the check passed but the gateway version is untested or could not be read. */
    val warning: String? = null,
)

data class SessionSummary(
    val id: String,
    val title: String?,
    val updatedAtEpochMs: Long?,
    val preview: String?,
)

sealed interface SessionTranscript {
    data class Available(
        val messages: List<TranscriptMessage>,
        val hasOlderMessages: Boolean = false,
    ) : SessionTranscript
    data object Unavailable : SessionTranscript
}

data class TranscriptMessage(val speaker: Speaker, val text: String) {
    enum class Speaker { USER, HERMES }
}

data class ApprovalRequest(
    val requestId: String,
    val sessionId: String?,
    val turnId: String?,
    val toolName: String,
    /** One-line target or command summary for the card. */
    val summary: String,
    /** Full arguments as pretty JSON for the "Show details" view. */
    val argumentsJson: String,
    /** False in HTTP/SSE mode: the card is informational only. */
    val actionable: Boolean,
    /**
     * The answers the gateway offers for this request. The transport refuses any other. A request of a kind or
     * shape this app does not know offers only [ApprovalDecision.DECLINE].
     */
    val decisions: Set<ApprovalDecision> = ApprovalDecision.entries.toSet(),
    /** The jobs of a scheduling request that asks about several at once. [summary] names each of them. */
    val jobs: List<ApprovalJob> = emptyList(),
)

/** One scheduled job in an [ApprovalRequest]. [index] is the gateway's number for it. */
data class ApprovalJob(val index: Int, val name: String, val summary: String)

enum class ApprovalDecision(val wireValue: String) {
    ALLOW_ONCE("allow_once"),
    ALWAYS_ALLOW_SESSION("always_allow"),
    DECLINE("decline"),
}

data class TurnEventDelivery(
    val event: TurnEvent,
    val ordinal: Long? = null,
    val gapBefore: Boolean = false,
)

@Serializable
data class TurnCursor(val seq: Long, val epoch: String?)

/** Incremental turn events. Wire names follow the Hermes SSE event types (`run.started`, `assistant.delta`, ...). */
sealed interface TurnEvent {
    val sessionId: String?
    val turnId: String?

    /** Server sequence number when the transport provides one (WebSocket `event` notifications), else null. */
    val seq: Long?

    /**
     * The first sequence number this event covers. It differs from [seq] only when a replay joined several
     * events into one, as Hermes 1.1.2 does with streamed text. Events were lost when it is not the number
     * after the last event seen.
     */
    val firstSeq: Long? get() = seq
    val replayEpoch: String?

    /**
     * A numbered event of the turn that the app does not show, such as `thinking.delta` or `session.info`.
     * It only moves the replay cursor, so a jump in [firstSeq] still means events were lost.
     */
    data class Progress(
        override val sessionId: String?,
        override val turnId: String?,
        override val seq: Long? = null,
        override val replayEpoch: String? = null,
        override val firstSeq: Long? = seq,
    ) : TurnEvent
    data class TurnStarted(override val sessionId: String?, override val turnId: String?, override val seq: Long? = null, override val replayEpoch: String? = null) : TurnEvent
    data class Commentary(override val sessionId: String?, override val turnId: String?, val text: String, override val seq: Long? = null, override val replayEpoch: String? = null) : TurnEvent
    data class ToolStarted(
        override val sessionId: String?,
        override val turnId: String?,
        val callId: String,
        val toolName: String,
        val summary: String?,
        override val seq: Long? = null,
        override val replayEpoch: String? = null,
    ) : TurnEvent
    data class ToolFinished(
        override val sessionId: String?,
        override val turnId: String?,
        val callId: String,
        val toolName: String?,
        val success: Boolean,
        val summary: String?,
        override val seq: Long? = null,
        override val replayEpoch: String? = null,
    ) : TurnEvent
    data class TextDelta(
        override val sessionId: String?,
        override val turnId: String?,
        val text: String,
        override val seq: Long? = null,
        override val replayEpoch: String? = null,
        override val firstSeq: Long? = seq,
    ) : TurnEvent
    data class ApprovalRequested(override val sessionId: String?, override val turnId: String?, val request: ApprovalRequest, override val seq: Long? = null, override val replayEpoch: String? = null) : TurnEvent
    data class ApprovalResolved(
        override val sessionId: String?,
        override val turnId: String?,
        val requestId: String,
        val decision: ApprovalDecision?,
        override val seq: Long? = null,
        override val replayEpoch: String? = null,
    ) : TurnEvent
    data class TurnCompleted(override val sessionId: String?, override val turnId: String?, val finalText: String?, override val seq: Long? = null, override val replayEpoch: String? = null) : TurnEvent
    data class TurnFailed(
        override val sessionId: String?,
        override val turnId: String?,
        val message: String,
        val cancelled: Boolean = false,
        override val seq: Long? = null,
        override val replayEpoch: String? = null,
        val replayUnavailable: Boolean = false,
    ) : TurnEvent
}

enum class TurnPhase { THINKING, RUNNING_TOOL, AWAITING_APPROVAL, RESPONDING, COMPLETED, FAILED, CANCELLED }

@Serializable
data class ToolStatus(val callId: String, val toolName: String, val summary: String?, val state: State) {
    enum class State { RUNNING, SUCCEEDED, FAILED }
}

data class TurnSnapshot(
    val sessionId: String,
    val turnId: String?,
    val phase: TurnPhase,
    val text: String = "",
    val statusLine: String? = null,
    val tools: List<ToolStatus> = emptyList(),
    val pendingApproval: ApprovalRequest? = null,
    val error: String? = null,
    /** Highest server sequence number folded into this snapshot, used to drop replayed events. */
    val lastSeq: Long? = null,
)
