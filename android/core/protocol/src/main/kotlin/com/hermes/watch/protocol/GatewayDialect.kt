package com.hermes.watch.protocol

import com.hermes.watch.protocol.transport.ClientIdentity
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

/**
 * The wire shapes of one WebSocket JSON-RPC dialect: method names, request params, result and
 * notification decoding. The transport owns the socket, tickets, replay cursors and reconnects, and
 * asks the dialect only how a message looks on the wire.
 *
 * Implementations live in `gateway.*` packages and are internal to this module, so `mobile` and `app`
 * cannot import one. [GatewayDialects] picks one from the version gate's result. A gateway version
 * that changes the wire gets a new dialect, not new callers.
 */
internal interface GatewayDialect {
    /** The `Sec-WebSocket-Protocol` the client asks for. */
    val subprotocol: String

    /** The notification that starts the handshake, named in the timeout error. */
    val readyNotification: String

    /** The capability exchange sent after the ready notification. */
    fun handshake(identity: ClientIdentity): DialectHandshake

    fun describe(): RpcCall

    /** Throws [GatewayException] when [result] is malformed. */
    fun decodeRuntime(result: JsonElement?): RuntimeDescription

    fun listSessions(limit: Int): RpcCall

    /** Throws [GatewayException] when [result] is malformed. */
    fun decodeSessions(result: JsonElement?): List<SessionSummary>

    fun createSession(title: String?): RpcCall

    /** The new session's id. Throws [GatewayException] when [result] is malformed or has none. */
    fun decodeCreatedSession(result: JsonElement?): String

    fun listProjects(): RpcCall
    fun decodeProjects(result: JsonElement?): List<GatewayProject>
    fun projectSessions(projectId: String): RpcCall
    fun decodeProjectSessions(result: JsonElement?): List<ProjectSession>
    fun createScopedSession(projectId: String, cwd: String, cwdExplicit: Boolean): RpcCall
    fun decodeScopedSession(result: JsonElement?): String
    fun mutateSession(sessionId: String, operation: String, payload: JsonObject, expectedRevision: Long, requestId: String): RpcCall
    fun decodeMutation(result: JsonElement?, sessionId: String, operation: String, payload: JsonObject): SessionMutationReceipt

    /** `cron.manage` list, including paused jobs. */
    fun listRoutines(): RpcCall

    /** Throws [GatewayException] when [result] is malformed or reports a failure. */
    fun decodeRoutines(result: JsonElement?): List<GatewayRoutine>

    fun setRoutinePaused(jobId: String, paused: Boolean): RpcCall

    /** The updated job. Throws [GatewayException] unless it is [jobId] in the requested state. */
    fun decodeRoutineToggle(result: JsonElement?, jobId: String, paused: Boolean): GatewayRoutine

    fun removeRoutine(jobId: String): RpcCall

    /** Throws [GatewayException] unless [result] confirms that [jobId] was removed. */
    fun decodeRoutineRemoval(result: JsonElement?, jobId: String)

    /** `skills.manage` with `action=list`. */
    fun listSkills(): RpcCall

    /** Throws [GatewayException] when [result] is malformed. */
    fun decodeSkills(result: JsonElement?): List<GatewaySkill>

    /** `connectors.list` for the session that owns the chat. */
    fun listConnectors(sessionId: String): RpcCall

    /** Throws [GatewayException] when [result] is malformed. */
    fun decodeConnectors(result: JsonElement?): SessionConnectorStatus

    /** `file.attach` with the bytes inline. A phone path means nothing to the gateway, so none is sent. */
    fun attachDocument(sessionId: String, name: String, mimeType: String, bytes: ByteArray): RpcCall

    /** Throws [GatewayException] unless [result] acknowledges the file with an `@file:` reference. */
    fun decodeDocumentAttachment(result: JsonElement?, sessionId: String): StagedDocument

    fun attachImage(sessionId: String, name: String, bytes: ByteArray): RpcCall

    /** Throws [GatewayException] unless [result] acknowledges the image with its path and type. */
    fun decodeImageAttachment(result: JsonElement?, sessionId: String, name: String): StagedImage

    /**
     * [submissionId] is set only on a gateway with a session authority, which requires one per prompt
     * as its idempotency key. An older dispatcher refuses the key.
     */
    fun submitPrompt(
        sessionId: String,
        text: String,
        model: String?,
        submissionId: String? = null,
        images: List<StagedImage> = emptyList(),
    ): RpcCall

    /**
     * The new turn's id, or null when the result has none and the id arrives in the first turn event
     * instead. Throws [GatewayException.PromptCancelled] for a cancellation before the turn starts,
     * or [GatewayException] for malformed results.
     */
    fun decodeTurnId(result: JsonElement?): String?

    /**
     * Interrupts the running turn in [sessionId]. A session authority requires the session's
     * [executionGeneration], from the last [executionGeneration] read.
     */
    fun cancel(sessionId: String, executionGeneration: Long? = null): RpcCall

    /**
     * Subscribes this connection to [sessionId] on a gateway with a session authority, which accepts a
     * prompt and sends live events only for sessions this connection created or resumed. Null when the
     * dialect needs no subscription.
     */
    fun subscribe(sessionId: String): RpcCall? = null

    /** The session's `execution_generation` in a create, resume or prompt result, when it has one. */
    fun executionGeneration(result: JsonElement?): Long? = null

    fun eventsSince(checkpoint: ReplayCheckpoint): RpcCall

    /** Null when [result] is malformed. */
    fun decodeReplay(result: JsonElement?): ReplayPage?

    /**
     * A server notification in dialect-neutral form, or null when it is unknown or malformed. Turn
     * events stay [WireTurnEvent]s until the transport has de-duplicated them by `seq`; [toTurnEvent]
     * then maps them.
     */
    fun decodeNotification(method: String, params: JsonElement?): GatewayNotification?

    /** Maps a de-duplicated turn event, or null when its type is unknown or it carries no content. */
    fun toTurnEvent(event: WireTurnEvent, approvalsActionable: Boolean, replayEpoch: String?): TurnEvent?

    /** Whether a server request (or an open request in a replay) with [method] asks for an approval. */
    fun isApprovalRequest(method: String): Boolean

    /** Never fails: missing fields get the same defaults the UI has always shown. */
    fun decodeApprovalRequest(rpcId: JsonElement, params: JsonElement?): WireApproval

    /** The JSON-RPC result that answers an approval request. An allow keeps every job in [jobs]. */
    fun approvalResult(decision: ApprovalDecision, jobs: List<ApprovalJob>): JsonElement

    /** The approval prompt [event] opens or settles, or null when it is another event or malformed. */
    fun approvalPrompt(event: WireTurnEvent): ApprovalPromptEvent?

    /** The approval prompts still open in a [subscribe] result. */
    fun openApprovalPrompts(result: JsonElement?): List<ApprovalPromptEvent.Opened>

    /** The request that answers an approval prompt. An allow keeps every job in [jobs]. */
    fun answerPrompt(sessionId: String, prompt: PromptRef, decision: ApprovalDecision, jobs: List<ApprovalJob>): RpcCall

    /**
     * True when the gateway took this answer, false when the prompt was already settled. Throws
     * [GatewayException.Malformed] for anything else, so an unreadable reply never counts as an answer.
     */
    fun decodePromptAnswer(result: JsonElement?): Boolean
}

/** How a session authority names an open prompt: the answer must repeat both values. */
internal data class PromptRef(val promptId: String, val executionGeneration: Long)

/** A session authority announces approvals as session events, not as server requests. */
internal sealed interface ApprovalPromptEvent {
    data class Opened(val prompt: PromptRef, val approval: WireApproval) : ApprovalPromptEvent

    data class Settled(val promptId: String) : ApprovalPromptEvent
}

internal data class RpcCall(val method: String, val params: JsonElement?)

/** The capability request and how to read approval support from its result (null when malformed). */
internal class DialectHandshake(
    val capabilities: RpcCall,
    val approvalsNegotiated: (JsonElement?) -> Boolean?,
)

/** What the ready notification says about the server. */
internal data class GatewayHello(
    val protocol: String? = null,
    val serverVersion: String? = null,
    val replayEpoch: String? = null,
    /** The socket's requests go to a session authority, which speaks the canonical method shapes. */
    val sessionAuthority: Boolean = false,
)

internal data class RuntimeDescription(
    val version: String?,
    val models: List<String>,
    val defaultModel: String?,
    /** `capabilities` names; empty when the result lists none. */
    val capabilities: Set<String> = emptySet(),
)

/** A turn event as the wire carries it, before de-duplication and mapping. */
internal data class WireTurnEvent(
    val sessionId: String?,
    val turnId: String?,
    val seq: Long?,
    val replayEpoch: String?,
    val type: String,
    val data: JsonObject?,
    /** The epoch [seq] counts in, when the gateway numbers each session's stream on its own. */
    val streamEpoch: String? = null,
)

internal sealed interface GatewayNotification {
    data class Ready(val hello: GatewayHello) : GatewayNotification

    data class Turn(val event: WireTurnEvent) : GatewayNotification

    data class ApprovalCancelled(val sessionId: String?, val requestIds: List<String>) : GatewayNotification

    /** The server withdrew its own request with JSON-RPC id [rpcId], such as an approval nobody answered. */
    data class RequestCancelled(val sessionId: String?, val rpcId: String) : GatewayNotification
}

/** Where a replay starts: the last `seq` seen and the epoch it belongs to. */
internal data class ReplayCheckpoint(val sessionId: String, val lastSeen: Long?, val replayEpoch: String?)

internal data class OpenRequest(val id: String, val method: String, val params: JsonElement)

internal data class ReplayPage(
    val events: List<WireTurnEvent>,
    val latestSeq: Long?,
    val truncated: Boolean,
    val epoch: String?,
    val replayEpoch: String?,
    val openRequests: List<OpenRequest>,
    /** See [WireTurnEvent.streamEpoch]. The next replay must name it. */
    val streamEpoch: String? = null,
)

/**
 * An approval request's fields. [sessionId] and [toolName] are null when the wire omits them; the transport
 * fills them in.
 */
internal data class WireApproval(
    val requestId: String,
    val sessionId: String?,
    val turnId: String?,
    val toolName: String?,
    val summary: String,
    val argumentsJson: String,
    val decisions: Set<ApprovalDecision>,
    val jobs: List<ApprovalJob>,
)
