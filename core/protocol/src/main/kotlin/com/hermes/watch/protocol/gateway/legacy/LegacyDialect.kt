package com.hermes.watch.protocol.gateway.legacy

import com.hermes.watch.protocol.ApprovalDecision
import com.hermes.watch.protocol.DialectHandshake
import com.hermes.watch.protocol.GatewayDialect
import com.hermes.watch.protocol.GatewayException
import com.hermes.watch.protocol.GatewayHello
import com.hermes.watch.protocol.GatewayNotification
import com.hermes.watch.protocol.OpenRequest
import com.hermes.watch.protocol.ReplayCheckpoint
import com.hermes.watch.protocol.ReplayPage
import com.hermes.watch.protocol.RpcCall
import com.hermes.watch.protocol.RuntimeDescription
import com.hermes.watch.protocol.SessionSummary
import com.hermes.watch.protocol.TurnEvent
import com.hermes.watch.protocol.WireApproval
import com.hermes.watch.protocol.WireTurnEvent
import com.hermes.watch.protocol.rpc.JsonRpcCodec
import com.hermes.watch.protocol.sse.HermesEventMapper
import com.hermes.watch.protocol.transport.ClientIdentity
import kotlinx.serialization.KSerializer
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * The dialect the app has spoken since before Hermes 1.0: every notification is named by its JSON-RPC
 * `method` (`gateway.ready`, `turn.event`, `approval.cancelled`), turns are cancelled with
 * `turn.cancel`, and approvals arrive as `approval` or `approval.request` server requests answered
 * with a `choice` of `once`, `session` or `deny`. Turn event types and payloads are the ones the
 * HTTP SSE stream uses, so both share [HermesEventMapper].
 */
internal object LegacyDialect : GatewayDialect {
    private val json = JsonRpcCodec.json

    override val subprotocol: String = RpcMethods.SUBPROTOCOL

    override val readyNotification: String = RpcMethods.GATEWAY_READY

    override fun handshake(identity: ClientIdentity) = DialectHandshake(
        capabilities = RpcCall(
            RpcMethods.CLIENT_CAPABILITIES,
            encode(
                ClientCapabilitiesParams.serializer(),
                ClientCapabilitiesParams(true, ClientInfo(identity.name, identity.version, identity.platform)),
            ),
        ),
        approvalsNegotiated = { result ->
            result
                ?.let { decodeOrNull(ClientCapabilitiesResult.serializer(), it) }
                ?.let { RpcMethods.APPROVAL in it.serverRequests }
        },
    )

    override fun describe() = RpcCall(RpcMethods.RUNTIME_DESCRIBE, null)

    override fun decodeRuntime(result: JsonElement?): RuntimeDescription {
        val describe = decodeResult(RpcMethods.RUNTIME_DESCRIBE, RuntimeDescribeResult.serializer(), result)
        val capabilities = (describe.capabilities as? JsonArray).orEmpty()
            .mapNotNull { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content }
            .toSet()
        return RuntimeDescription(describe.version, describe.models.mapNotNull { modelId(it) }, describe.defaultModel, capabilities)
    }

    override fun listSessions(limit: Int) =
        RpcCall(RpcMethods.SESSION_LIST, encode(SessionListParams.serializer(), SessionListParams(limit)))

    override fun decodeSessions(result: JsonElement?): List<SessionSummary> =
        decodeResult(RpcMethods.SESSION_LIST, SessionListResult.serializer(), result).sessions.mapNotNull { s ->
            val id = s.id ?: s.sessionId ?: return@mapNotNull null
            SessionSummary(id, s.title, epochMs(s.updatedAt), s.preview ?: s.lastMessage)
        }

    override fun createSession(title: String?) =
        RpcCall(RpcMethods.SESSION_CREATE, encode(SessionCreateParams.serializer(), SessionCreateParams(title)))

    override fun decodeCreatedSession(result: JsonElement?): String {
        val created = decodeResult(RpcMethods.SESSION_CREATE, SessionCreateResult.serializer(), result)
        return created.sessionId ?: created.id ?: throw GatewayException("session.create returned no session_id")
    }

    override fun submitPrompt(sessionId: String, text: String, model: String?) = RpcCall(
        RpcMethods.PROMPT_SUBMIT,
        encode(PromptSubmitParams.serializer(), PromptSubmitParams(sessionId, text, model)),
    )

    override fun decodeTurnId(result: JsonElement?): String =
        decodeResult(RpcMethods.PROMPT_SUBMIT, PromptSubmitResult.serializer(), result).turnId
            ?: throw GatewayException("prompt.submit returned no turn_id")

    override fun cancel(sessionId: String) =
        RpcCall(RpcMethods.TURN_CANCEL, encode(TurnCancelParams.serializer(), TurnCancelParams(sessionId)))

    override fun eventsSince(checkpoint: ReplayCheckpoint) = RpcCall(
        RpcMethods.SESSION_EVENTS_SINCE,
        encode(
            SessionEventsSinceParams.serializer(),
            SessionEventsSinceParams(checkpoint.sessionId, checkpoint.lastSeen, checkpoint.replayEpoch),
        ),
    )

    override fun decodeReplay(result: JsonElement?): ReplayPage? {
        val replay = result?.let { decodeOrNull(SessionEventsSinceResult.serializer(), it) } ?: return null
        return ReplayPage(
            events = replay.events.map { it.toWire() },
            latestSeq = replay.latestSeq,
            truncated = replay.truncated,
            epoch = replay.epoch,
            replayEpoch = replay.replayEpoch,
            openRequests = replay.openRequests.map { OpenRequest(it.id, it.method, it.params) },
        )
    }

    override fun decodeNotification(method: String, params: JsonElement?): GatewayNotification? = when (method) {
        RpcMethods.GATEWAY_READY -> {
            val ready = params?.let { decodeOrNull(GatewayReadyParams.serializer(), it) } ?: GatewayReadyParams()
            GatewayNotification.Ready(GatewayHello(ready.protocol, ready.serverVersion, ready.replayEpoch))
        }
        RpcMethods.TURN_EVENT -> params
            ?.let { decodeOrNull(TurnEventParams.serializer(), it) }
            ?.let { GatewayNotification.Turn(it.toWire()) }
        RpcMethods.APPROVAL_CANCELLED -> params
            ?.let { decodeOrNull(ApprovalCancelledParams.serializer(), it) }
            ?.let { GatewayNotification.ApprovalCancelled(it.sessionId, it.requestIds) }
        else -> null
    }

    override fun toTurnEvent(event: WireTurnEvent, approvalsActionable: Boolean, replayEpoch: String?): TurnEvent? =
        HermesEventMapper.map(
            event.type, event.data, event.sessionId, event.turnId, event.seq, approvalsActionable, replayEpoch,
        )

    override fun isApprovalRequest(method: String): Boolean =
        method == RpcMethods.APPROVAL || method == RpcMethods.APPROVAL_REQUEST

    override fun decodeApprovalRequest(rpcId: JsonElement, params: JsonElement?): WireApproval {
        val p = params?.let { decodeOrNull(ApprovalRequestParams.serializer(), it) } ?: ApprovalRequestParams()
        val summary = p.summary?.takeIf { it.isNotBlank() }
            ?: p.command?.takeIf { it.isNotBlank() }
            ?: p.description?.takeIf { it.isNotBlank() }
            ?: p.label?.takeIf { it.isNotBlank() }
            ?: listOfNotNull(p.access?.takeIf { it.isNotBlank() }, p.path?.takeIf { it.isNotBlank() })
                .joinToString(" ").takeIf { it.isNotBlank() }
            ?: p.host?.takeIf { it.isNotBlank() }
            ?: p.toolName?.takeIf { it.isNotBlank() }
            ?: p.tool?.takeIf { it.isNotBlank() }
            ?: "Tool action"
        return WireApproval(
            requestId = p.requestId ?: (rpcId as? JsonPrimitive)?.contentOrNull ?: rpcId.toString(),
            sessionId = p.sessionId,
            turnId = p.turnId,
            toolName = p.toolName ?: p.tool ?: p.kind ?: "tool",
            summary = summary,
            argumentsJson = HermesEventMapper.prettyJson(p.arguments ?: params ?: JsonNull),
        )
    }

    override fun approvalResult(decision: ApprovalDecision): JsonElement =
        encode(ApprovalResultPayload.serializer(), ApprovalResultPayload(decision.toUpstreamChoice()))

    private fun TurnEventParams.toWire() = WireTurnEvent(sessionId, turnId, seq, replayEpoch, type, effectiveData())

    private fun ApprovalDecision.toUpstreamChoice(): String = when (this) {
        ApprovalDecision.ALLOW_ONCE -> "once"
        ApprovalDecision.ALWAYS_ALLOW_SESSION -> "session"
        ApprovalDecision.DECLINE -> "deny"
    }

    /** Throws "Malformed [method] result" when [result] does not decode, as every RPC result has. */
    private fun <T> decodeResult(method: String, serializer: KSerializer<T>, result: JsonElement?): T = try {
        json.decodeFromJsonElement(serializer, result ?: JsonNull)
    } catch (e: Exception) {
        throw GatewayException("Malformed $method result")
    }

    private fun <T> encode(serializer: KSerializer<T>, value: T): JsonElement = json.encodeToJsonElement(serializer, value)

    private fun <T> decodeOrNull(serializer: KSerializer<T>, element: JsonElement): T? =
        runCatching { json.decodeFromJsonElement(serializer, element) }.getOrNull()

    private fun modelId(element: JsonElement): String? = when (element) {
        is JsonPrimitive -> element.contentOrNull
        is JsonObject -> (element["id"] as? JsonPrimitive)?.contentOrNull
        else -> null
    }

    private fun epochMs(element: JsonElement?): Long? {
        val p = element as? JsonPrimitive ?: return null
        val n = p.contentOrNull?.toDoubleOrNull() ?: return null
        // Values below 10^11 are seconds.
        return if (n < 1e11) (n * 1000).toLong() else n.toLong()
    }
}
