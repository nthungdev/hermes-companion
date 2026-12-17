package com.hermes.watch.protocol.gateway.legacy

import com.hermes.watch.protocol.dto.WireSession
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

// WebSocket payloads aligned with the upstream `hermes-gateway-v1` OpenRPC contract where
// applicable (client.capabilities, approval, approval.cancelled, session.events.since). See README.md
// for remaining differences.

@Serializable
internal data class GatewayReadyParams(
    val protocol: String? = null,
    @SerialName("server_version") val serverVersion: String? = null,
    @SerialName("replay_epoch") val replayEpoch: String? = null,
)

@Serializable
internal data class ClientInfo(val name: String, val version: String, val kind: String? = null)

@Serializable
internal data class ClientCapabilitiesParams(
    @SerialName("server_requests") val serverRequests: Boolean,
    val client: ClientInfo,
)

@Serializable
internal data class ClientCapabilitiesResult(
    @SerialName("server_requests") val serverRequests: List<String> = emptyList(),
)

@Serializable
internal data class RuntimeDescribeResult(
    val version: String? = null,
    val models: List<JsonElement> = emptyList(),
    @SerialName("default_model") val defaultModel: String? = null,
    /** A list of names; any other shape is ignored rather than failing the handshake. */
    val capabilities: JsonElement? = null,
)

@Serializable
internal data class SessionListParams(val limit: Int)

@Serializable
internal data class SessionListResult(val sessions: List<WireSession> = emptyList())

@Serializable
internal data class SessionCreateParams(val title: String? = null)

@Serializable
internal data class SessionCreateResult(@SerialName("session_id") val sessionId: String? = null, val id: String? = null)

@Serializable
internal data class SessionEventsSinceParams(
    @SerialName("session_id") val sessionId: String,
    @SerialName("last_seen") val lastSeen: Long? = null,
    @SerialName("replay_epoch") val replayEpoch: String? = null,
)

@Serializable
internal data class OpenRequestEntry(
    val id: String,
    val method: String,
    val params: JsonObject = JsonObject(emptyMap()),
)

@Serializable
internal data class SessionEventsSinceResult(
    val events: List<TurnEventParams> = emptyList(),
    @SerialName("latest_seq") val latestSeq: Long? = null,
    val truncated: Boolean = false,
    val count: Int = 0,
    val epoch: String? = null,
    @SerialName("replay_epoch") val replayEpoch: String? = null,
    @SerialName("open_requests") val openRequests: List<OpenRequestEntry> = emptyList(),
)

@Serializable
internal data class PromptSubmitParams(
    @SerialName("session_id") val sessionId: String,
    val text: String,
    val model: String? = null,
)

@Serializable
internal data class PromptSubmitResult(@SerialName("turn_id") val turnId: String? = null)

@Serializable
internal data class TurnCancelParams(@SerialName("session_id") val sessionId: String)

/** `turn.event` notification params and `session.events.since` replay event params. */
@Serializable
internal data class TurnEventParams(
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
internal data class ApprovalRequestParams(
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
internal data class ApprovalResultPayload(val choice: String)

@Serializable
internal data class ApprovalCancelledParams(
    @SerialName("session_id") val sessionId: String? = null,
    val reason: String? = null,
    @SerialName("request_ids") val requestIds: List<String> = emptyList(),
)
