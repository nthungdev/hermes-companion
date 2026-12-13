package com.hermes.watch.protocol.dto

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

// WebSocket payloads aligned with the upstream `hermes-gateway-v1` OpenRPC contract where
// applicable (client.capabilities, approval, approval.cancelled, session.events.since). See README.md
// for remaining differences.

@Serializable
data class GatewayReadyParams(
    val protocol: String? = null,
    @SerialName("server_version") val serverVersion: String? = null,
    @SerialName("replay_epoch") val replayEpoch: String? = null,
)

@Serializable
data class ClientInfo(val name: String, val version: String, val kind: String? = null)

@Serializable
data class ClientCapabilitiesParams(
    @SerialName("server_requests") val serverRequests: Boolean,
    val client: ClientInfo,
)

@Serializable
data class ClientCapabilitiesResult(
    @SerialName("server_requests") val serverRequests: List<String> = emptyList(),
)

@Serializable
data class RuntimeDescribeResult(
    val version: String? = null,
    val models: List<JsonElement> = emptyList(),
    @SerialName("default_model") val defaultModel: String? = null,
)

@Serializable
data class SessionListParams(val limit: Int)

@Serializable
data class SessionListResult(val sessions: List<WireSession> = emptyList())

@Serializable
data class WireSession(
    val id: String? = null,
    @SerialName("session_id") val sessionId: String? = null,
    val title: String? = null,
    @SerialName("updated_at") val updatedAt: JsonElement? = null,
    val preview: String? = null,
    @SerialName("last_message") val lastMessage: String? = null,
)

@Serializable
data class SessionCreateParams(val title: String? = null)

@Serializable
data class SessionCreateResult(@SerialName("session_id") val sessionId: String? = null, val id: String? = null)

@Serializable
data class SessionEventsSinceParams(
    @SerialName("session_id") val sessionId: String,
    @SerialName("last_seen") val lastSeen: Long? = null,
    @SerialName("replay_epoch") val replayEpoch: String? = null,
)

@Serializable
data class OpenRequestEntry(
    val id: String,
    val method: String,
    val params: JsonObject = JsonObject(emptyMap()),
)

@Serializable
data class SessionEventsSinceResult(
    val events: List<TurnEventParams> = emptyList(),
    @SerialName("latest_seq") val latestSeq: Long? = null,
    val truncated: Boolean = false,
    val count: Int = 0,
    val epoch: String? = null,
    @SerialName("replay_epoch") val replayEpoch: String? = null,
    @SerialName("open_requests") val openRequests: List<OpenRequestEntry> = emptyList(),
)

@Serializable
data class PromptSubmitParams(
    @SerialName("session_id") val sessionId: String,
    val text: String,
    val model: String? = null,
)

@Serializable
data class PromptSubmitResult(@SerialName("turn_id") val turnId: String? = null)

@Serializable
data class TurnCancelParams(@SerialName("session_id") val sessionId: String)

/** `turn.event` notification params and `session.events.since` replay event params. */
@Serializable
data class TurnEventParams(
    @SerialName("session_id") val sessionId: String? = null,
    @SerialName("turn_id") val turnId: String? = null,
    val seq: Long? = null,
    val type: String,
    val data: JsonObject? = null,
    val payload: JsonObject? = null,
    @SerialName("replay_epoch") val replayEpoch: String? = null,
) {
    fun effectiveData(): JsonObject? = data ?: payload
}

/** Server-to-client `approval` (and legacy `approval.request`) params. */
@Serializable
data class ApprovalRequestParams(
    @SerialName("request_id") val requestId: String? = null,
    @SerialName("session_id") val sessionId: String? = null,
    @SerialName("turn_id") val turnId: String? = null,
    @SerialName("tool_name") val toolName: String? = null,
    val tool: String? = null,
    val command: String? = null,
    val description: String? = null,
    val summary: String? = null,
    val arguments: JsonElement? = null,
    val kind: String? = null,
    val path: String? = null,
    val access: String? = null,
    val host: String? = null,
    val label: String? = null,
    val risk: String? = null,
)

@Serializable
data class ApprovalResultPayload(val choice: String)

@Serializable
data class ApprovalCancelledParams(
    @SerialName("session_id") val sessionId: String? = null,
    val reason: String? = null,
    @SerialName("request_ids") val requestIds: List<String> = emptyList(),
)

@Serializable
data class TicketResponse(val ticket: String? = null)

// Hermes API server (HTTP) payloads, verified against Hermes Agent 0.21.5.

@Serializable
data class HealthResponse(
    val status: String? = null,
    val platform: String? = null,
    val version: String? = null,
)

@Serializable
data class ModelsResponse(val data: List<ModelEntry> = emptyList())

@Serializable
data class ModelEntry(val id: String)

@Serializable
data class CreateSessionBody(
    val id: String? = null,
    val title: String? = null,
    val source: String = "api_server",
)

@Serializable
data class ChatStreamBody(
    val message: String,
    @SerialName("system_message") val systemMessage: String? = null,
    val model: String? = null,
)

@Serializable
data class ChatMessage(val role: String, val content: String)

@Serializable
data class ChatCompletionRequest(
    val model: String,
    val messages: List<ChatMessage>,
    val stream: Boolean = true,
)

@Serializable
data class ChatCompletionChunk(val choices: List<ChunkChoice> = emptyList())

@Serializable
data class ChunkChoice(
    val delta: ChunkDelta? = null,
    @SerialName("finish_reason") val finishReason: String? = null,
)

@Serializable
data class ChunkDelta(val content: String? = null)

@Serializable
data class ApiErrorEnvelope(val error: ApiError? = null)

@Serializable
data class ApiError(val code: String? = null, val message: String? = null)

@Serializable
data class SessionMessagesResponse(
    val data: List<SessionMessage>,
    val pagination: MessagePagination? = null,
)

@Serializable
data class SessionMessage(
    val role: String,
    val content: JsonElement? = null,
    @SerialName("display_kind") val displayKind: String? = null,
)

@Serializable
data class MessagePagination(@SerialName("has_more") val hasMore: Boolean = false)
