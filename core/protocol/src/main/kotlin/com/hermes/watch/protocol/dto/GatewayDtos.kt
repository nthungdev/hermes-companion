package com.hermes.watch.protocol.dto

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

// Experimental WebSocket payloads used by the mock gateway. See the README for differences
// from the upstream `hermes-gateway-v1` contract.

@Serializable
data class GatewayReadyParams(
    val protocol: String? = null,
    @SerialName("server_version") val serverVersion: String? = null,
)

@Serializable
data class ClientInfo(val name: String, val platform: String, val version: String)

@Serializable
data class ClientCapabilitiesParams(
    @SerialName("server_requests") val serverRequests: Boolean,
    val client: ClientInfo,
)

@Serializable
data class ClientCapabilitiesResult(@SerialName("server_requests") val serverRequests: Boolean = false)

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
data class SessionResumeParams(
    @SerialName("session_id") val sessionId: String,
    @SerialName("after_seq") val afterSeq: Long,
)

@Serializable
data class SessionResumeResult(
    @SerialName("turn_id") val turnId: String? = null,
    val events: List<TurnEventParams> = emptyList(),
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

/** `turn.event` notification params. [type] uses the Hermes SSE event names. */
@Serializable
data class TurnEventParams(
    @SerialName("session_id") val sessionId: String? = null,
    @SerialName("turn_id") val turnId: String? = null,
    val seq: Long? = null,
    val type: String,
    val data: JsonObject? = null,
)

/** Server-to-client `approval.request` params. */
@Serializable
data class ApprovalRequestParams(
    @SerialName("request_id") val requestId: String? = null,
    @SerialName("session_id") val sessionId: String? = null,
    @SerialName("turn_id") val turnId: String? = null,
    val tool: String? = null,
    val summary: String? = null,
    val arguments: JsonElement? = null,
)

@Serializable
data class ApprovalResultPayload(val decision: String)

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
