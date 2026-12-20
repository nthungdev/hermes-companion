package com.hermes.watch.protocol.dto

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

/** A session row in `session.list` (WebSocket) and `GET /api/sessions` (HTTP) results. */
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
    /** The API server's list field. */
    val data: List<SessionMessage>? = null,
    /** The dashboard's list field: `GET /api/sessions/{id}/messages` on the dashboard answers `{session_id, profile, messages, pagination}`. */
    val messages: List<SessionMessage>? = null,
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
