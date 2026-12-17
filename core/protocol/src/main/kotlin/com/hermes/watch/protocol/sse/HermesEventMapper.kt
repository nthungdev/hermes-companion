package com.hermes.watch.protocol.sse

import com.hermes.watch.protocol.ApprovalDecision
import com.hermes.watch.protocol.ApprovalRequest
import com.hermes.watch.protocol.TurnEvent
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * Maps the HTTP SSE stream's Hermes event names and payloads to [TurnEvent]. The WebSocket dialect
 * maps its own `message.*` and `tool.*` events. Field names follow what Hermes 0.21.5 emits:
 * `assistant.delta.delta`, `assistant.commentary.text`, `tool.*.tool_name` and `preview`,
 * `assistant.completed.content`, `error.message`, `approval.request.command` or `description`.
 */
object HermesEventMapper {
    const val RUN_STARTED = "run.started"
    const val COMMENTARY = "assistant.commentary"
    const val TOOL_STARTED = "tool.started"
    const val TOOL_COMPLETED = "tool.completed"
    const val TOOL_FAILED = "tool.failed"
    const val DELTA = "assistant.delta"
    const val APPROVAL_REQUEST = "approval.request"
    const val APPROVAL_RESOLVED = "approval.resolved"
    const val COMPLETED = "assistant.completed"
    const val ERROR = "error"
    const val DONE = "done"

    private val pretty = Json { prettyPrint = true }

    fun map(
        type: String,
        data: JsonObject?,
        sessionId: String?,
        turnId: String?,
        seq: Long?,
        approvalsActionable: Boolean,
        replayEpoch: String? = null,
    ): TurnEvent? {
        val d = data ?: JsonObject(emptyMap())
        return when (type) {
            RUN_STARTED -> TurnEvent.TurnStarted(sessionId, turnId, seq, replayEpoch)
            COMMENTARY -> d.str("text")?.let { TurnEvent.Commentary(sessionId, turnId, it, seq, replayEpoch) }
            TOOL_STARTED -> {
                val name = d.str("tool_name") ?: d.str("tool") ?: d.str("name") ?: "tool"
                TurnEvent.ToolStarted(sessionId, turnId, callId(d, name), name, d.str("preview") ?: d.str("summary"), seq, replayEpoch)
            }
            TOOL_COMPLETED, TOOL_FAILED -> {
                val name = d.str("tool_name") ?: d.str("tool") ?: d.str("name")
                TurnEvent.ToolFinished(
                    sessionId, turnId, callId(d, name ?: "tool"), name,
                    success = type == TOOL_COMPLETED,
                    summary = d.str("preview") ?: d.str("summary") ?: d.str("error"),
                    seq = seq,
                    replayEpoch = replayEpoch,
                )
            }
            DELTA -> (d.str("delta") ?: d.str("text"))?.let { TurnEvent.TextDelta(sessionId, turnId, it, seq, replayEpoch) }
            APPROVAL_REQUEST -> TurnEvent.ApprovalRequested(
                sessionId, turnId,
                ApprovalRequest(
                    requestId = d.str("request_id") ?: d.str("id") ?: "approval-${turnId ?: "turn"}-${seq ?: 0}",
                    sessionId = d.str("session_id") ?: sessionId,
                    turnId = d.str("turn_id") ?: turnId,
                    toolName = d.str("tool_name") ?: d.str("tool") ?: "tool",
                    summary = d.str("summary") ?: d.str("command") ?: d.str("description") ?: "a dangerous tool action",
                    argumentsJson = prettyJson(d["arguments"] ?: d),
                    actionable = approvalsActionable,
                ),
                seq,
                replayEpoch,
            )
            APPROVAL_RESOLVED -> d.str("request_id")?.let { id ->
                TurnEvent.ApprovalResolved(sessionId, turnId, id, decisionFromWire(d.str("decision")), seq, replayEpoch)
            }
            COMPLETED -> TurnEvent.TurnCompleted(sessionId, turnId, d.str("content"), seq, replayEpoch)
            ERROR -> TurnEvent.TurnFailed(sessionId, turnId, d.str("message") ?: "Unknown error", seq = seq, replayEpoch = replayEpoch)
            DONE -> TurnEvent.TurnCompleted(sessionId, turnId, null, seq, replayEpoch)
            else -> null
        }
    }

    fun decisionFromWire(value: String?): ApprovalDecision? = ApprovalDecision.entries.firstOrNull { it.wireValue == value }

    fun prettyJson(element: JsonElement): String = pretty.encodeToString(JsonElement.serializer(), element)

    private fun callId(d: JsonObject, fallback: String): String =
        d.str("call_id") ?: d.str("tool_call_id") ?: d.str("id") ?: fallback

    private fun JsonObject.str(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull
}
