package com.hermes.watch.protocol.gateway.v1

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

/** Names and wire shapes of the Hermes 1.0.x gateway contract (`gateway-contract.openrpc.json`, info.version "1"). */
internal object V1Names {
    const val SUBPROTOCOL = "hermes-gateway-v1"

    /** Every notification is `method: "event"` with the event name in `params.type`. */
    const val EVENT = "event"

    const val CLIENT_CAPABILITIES = "client.capabilities"
    const val RUNTIME_DESCRIBE = "runtime.describe"
    const val SESSION_LIST = "session.list"
    const val SESSION_CREATE = "session.create"
    const val SESSION_EVENTS_SINCE = "session.events.since"
    const val SESSION_INTERRUPT = "session.interrupt"
    const val SESSION_RESUME = "session.resume"
    const val PROMPT_SUBMIT = "prompt.submit"
    const val PROJECTS_LIST = "projects.list"
    const val PROJECT_SESSIONS = "projects.project_sessions"
    const val SESSION_MUTATE = "session.mutate"
    const val CRON_MANAGE = "cron.manage"
    const val SKILLS_MANAGE = "skills.manage"
    const val CONNECTORS_LIST = "connectors.list"
    const val FILE_ATTACH = "file.attach"
    const val IMAGE_ATTACH_BYTES = "image.attach_bytes"

    /** The server request that asks for a tool approval. */
    const val APPROVAL = "approval"

    /** A session authority announces, settles and answers approvals with these instead. */
    const val APPROVAL_REQUEST = "approval.request"
    const val APPROVAL_SETTLED = "approval.settled"
    const val APPROVAL_RESPOND = "approval.respond"

    const val GATEWAY_READY = "gateway.ready"
    const val APPROVAL_CANCELLED = "approval.cancelled"
    const val REQUEST_CANCEL = "request.cancel"

    const val MESSAGE_START = "message.start"
    const val MESSAGE_INTERIM = "message.interim"
    const val MESSAGE_DELTA = "message.delta"
    const val MESSAGE_COMPLETE = "message.complete"
    const val STATUS_UPDATE = "status.update"
    const val TOOL_START = "tool.start"
    const val TOOL_COMPLETE = "tool.complete"
    const val ERROR = "error"
}

/** `params` of an `event` notification, and one entry of `session.events.since.events`. */
@Serializable
internal data class EventEnvelope(
    val type: String,
    @SerialName("session_id") val sessionId: String? = null,
    val seq: Long? = null,
    val payload: JsonObject? = null,
    /** Only a session authority sends it, with one epoch per session. */
    @SerialName("replay_epoch") val replayEpoch: String? = null,
)

@Serializable
internal data class ClientInfo(val name: String, val version: String? = null, val kind: String? = null)

@Serializable
internal data class ClientCapabilitiesParams(
    @SerialName("server_requests") val serverRequests: Boolean,
    val client: ClientInfo,
)

@Serializable
internal data class ClientCapabilitiesResult(
    @SerialName("server_requests") val serverRequests: List<String>,
)

/** 1.0.3 reports no version and no models here; [capabilities] is a list of names. */
@Serializable
internal data class RuntimeDescribeResult(val capabilities: JsonElement? = null)

@Serializable
internal data class SessionListParams(val limit: Int)

@Serializable
internal data class SessionListItem(
    val id: String,
    val preview: String? = null,
    /** Epoch seconds. 1.0.3 lists no title and no last-activity time. */
    @SerialName("started_at") val startedAt: Double? = null,
)

@Serializable
internal data class SessionListResult(val sessions: List<SessionListItem>)

@Serializable
internal data class SessionCreateResult(@SerialName("session_id") val sessionId: String)

/**
 * 1.0.3 takes no per-prompt model. A session authority requires [submissionId] and the older
 * dispatcher refuses it, so it is sent only to an authority (null is left out).
 */
@Serializable
internal data class PromptSubmitParams(
    @SerialName("session_id") val sessionId: String,
    val text: String,
    @SerialName("submission_id") val submissionId: String? = null,
    /** Only a session authority takes these, in its canonical `prompt.submit` shape. */
    val attachments: List<PromptAttachment>? = null,
)

@Serializable
internal data class PromptAttachment(val path: String, val mime: String)

/** No turn id: it arrives in `message.start`. */
@Serializable
internal data class PromptSubmitResult(val status: String? = null)

/** A session authority requires [executionGeneration]; the older dispatcher has no such key. */
@Serializable
internal data class SessionInterruptParams(
    @SerialName("session_id") val sessionId: String,
    @SerialName("execution_generation") val executionGeneration: Long? = null,
)

/** Subscribes the connection to a session on a session authority, without its transcript. */
@Serializable
internal data class SessionResumeParams(
    @SerialName("session_id") val sessionId: String,
    @SerialName("omit_messages") val omitMessages: Boolean = true,
)

/** `execution_generation` in an authority's create, resume and prompt results. */
@Serializable
internal data class ExecutionGeneration(@SerialName("execution_generation") val executionGeneration: Long? = null)

@Serializable
internal data class SessionEventsSinceParams(
    @SerialName("session_id") val sessionId: String,
    @SerialName("last_seen") val lastSeen: Long? = null,
    @SerialName("replay_epoch") val replayEpoch: String? = null,
)

@Serializable
internal data class OpenRequestEntry(val id: String, val method: String, val params: JsonObject = JsonObject(emptyMap()))

@Serializable
internal data class SessionEventsSinceResult(
    val events: List<EventEnvelope> = emptyList(),
    @SerialName("latest_seq") val latestSeq: Long? = null,
    val truncated: Boolean = false,
    val epoch: String? = null,
    /** Only a session authority sends it. It is the session's epoch, and so is its [epoch]. */
    @SerialName("replay_epoch") val replayEpoch: String? = null,
    @SerialName("open_requests") val openRequests: List<OpenRequestEntry> = emptyList(),
)

@Serializable
internal data class ReadyPayload(
    @SerialName("replay_epoch") val replayEpoch: String? = null,
    @SerialName("session_authority") val sessionAuthority: Boolean? = null,
)

@Serializable
internal data class ApprovalCancelledPayload(
    @SerialName("session_id") val sessionId: String? = null,
    @SerialName("request_ids") val requestIds: List<String> = emptyList(),
)

@Serializable
internal data class RequestCancelPayload(val id: String, val method: String? = null)

/** `approval` server request params. Only `session_id` and `request_id` are required. */
@Serializable
internal data class ApprovalParams(
    @SerialName("request_id") val requestId: String? = null,
    @SerialName("session_id") val sessionId: String? = null,
    @SerialName("tool_name") val toolName: String? = null,
    val command: String? = null,
    val description: String? = null,
    val kind: String? = null,
    val path: String? = null,
    val access: String? = null,
    val host: String? = null,
    val label: String? = null,
    val choices: List<String>? = null,
    @SerialName("allow_session") val allowSession: Boolean? = null,
    @SerialName("smart_denied") val smartDenied: Boolean? = null,
    /** Since 1.1.0. Read by hand, so a row this app cannot read blocks an allow instead of hiding the request. */
    val jobs: JsonElement? = null,
    /** Since 1.1.0: what a connector call will do. */
    val effect: JsonElement? = null,
)

@Serializable
internal data class ApprovalJobRow(val index: Int, val name: String = "", val summary: String = "")

@Serializable
internal data class ApprovalEffect(
    val action: String,
    val recipients: List<String> = emptyList(),
    val account: String? = null,
    val reversible: Boolean? = null,
    val unreadable: List<String> = emptyList(),
)

/**
 * The JSON-RPC result that answers `approval`: `once`, `session`, `always` or `deny`. [include] numbers the
 * jobs to keep. 1.0.3 has no such key, and sends no jobs.
 */
@Serializable
internal data class ApprovalResult(val choice: String, val include: List<Int>? = null)

/**
 * `approval.request` payload, and one entry of `prompts` in a `session.resume` result. [approvalKind] is
 * absent for a command. The other fields are those of [ApprovalParams].
 */
@Serializable
internal data class ApprovalPromptPayload(
    val kind: String,
    @SerialName("prompt_id") val promptId: String,
    @SerialName("execution_generation") val executionGeneration: Long,
    @SerialName("approval_kind") val approvalKind: String? = null,
)

@Serializable
internal data class ApprovalSettledPayload(@SerialName("prompt_id") val promptId: String)

@Serializable
internal data class SessionResumePrompts(val prompts: List<JsonObject> = emptyList())

/** A session authority's `approval.respond`. It refuses an allow without [include] when the prompt lists jobs. */
@Serializable
internal data class PromptApprovalParams(
    @SerialName("session_id") val sessionId: String,
    @SerialName("execution_generation") val executionGeneration: Long,
    @SerialName("prompt_id") val promptId: String,
    val choice: String,
    val include: List<Int>? = null,
)

@Serializable
internal data class PromptApprovalResult(val status: String)
