package com.hermes.watch.protocol.rpc

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject

/** JSON-RPC 2.0 frames used by the `hermes-gateway-v1` WebSocket protocol. */
@Serializable
data class RpcRequest(
    val jsonrpc: String = "2.0",
    val id: JsonElement? = null,
    val method: String,
    val params: JsonElement? = null,
)

@Serializable
data class RpcResponse(
    val jsonrpc: String = "2.0",
    val id: JsonElement,
    val result: JsonElement? = null,
    val error: RpcError? = null,
)

@Serializable
data class RpcError(val code: Int, val message: String, val data: JsonElement? = null)

/** A decoded inbound frame. */
sealed interface RpcInbound {
    /** Server-to-client request (has `id` and `method`). */
    data class Request(val id: JsonElement, val method: String, val params: JsonElement?) : RpcInbound

    /** Notification (has `method`, no `id`). */
    data class Notification(val method: String, val params: JsonElement?) : RpcInbound

    /** Response to one of our requests. */
    data class Response(val id: JsonElement, val result: JsonElement?, val error: RpcError?) : RpcInbound

    data class Malformed(val reason: String) : RpcInbound
}

object JsonRpcCodec {
    val json: Json = Json {
        ignoreUnknownKeys = true
        explicitNulls = false
        encodeDefaults = true
        isLenient = true
    }

    fun decode(text: String): RpcInbound {
        val obj: JsonObject = try {
            json.parseToJsonElement(text).jsonObject
        } catch (e: Exception) {
            return RpcInbound.Malformed("Not a JSON object")
        }
        val id = obj["id"]?.takeUnless { it is JsonNull }
        val method = (obj["method"] as? JsonPrimitive)?.contentOrNull
        val params = obj["params"]
        return when {
            method != null && id != null -> RpcInbound.Request(id, method, params)
            method != null -> RpcInbound.Notification(method, params)
            id != null && ("result" in obj || "error" in obj) -> RpcInbound.Response(
                id = id,
                result = obj["result"],
                error = obj["error"]?.takeUnless { it is JsonNull }?.let { json.decodeFromJsonElement(RpcError.serializer(), it) },
            )
            else -> RpcInbound.Malformed("Frame has neither method nor result")
        }
    }

    fun encodeRequest(id: Long?, method: String, params: JsonElement?): String =
        json.encodeToString(RpcRequest.serializer(), RpcRequest(id = id?.let(::JsonPrimitive), method = method, params = params))

    fun encodeResult(id: JsonElement, result: JsonElement): String =
        json.encodeToString(RpcResponse.serializer(), RpcResponse(id = id, result = result))

    fun encodeError(id: JsonElement, code: Int, message: String): String =
        json.encodeToString(RpcResponse.serializer(), RpcResponse(id = id, error = RpcError(code, message)))
}

/** Method names of the `hermes-gateway-v1` schema, aligned with upstream Hermes OpenRPC where applicable. */
object RpcMethods {
    const val SUBPROTOCOL = "hermes-gateway-v1"
    const val GATEWAY_READY = "gateway.ready"
    const val CLIENT_CAPABILITIES = "client.capabilities"
    const val RUNTIME_DESCRIBE = "runtime.describe"
    const val SESSION_LIST = "session.list"
    const val SESSION_CREATE = "session.create"
    const val SESSION_RESUME = "session.resume"
    const val SESSION_EVENTS_SINCE = "session.events.since"
    const val PROMPT_SUBMIT = "prompt.submit"
    const val TURN_CANCEL = "turn.cancel"
    const val TURN_EVENT = "turn.event"
    const val APPROVAL = "approval"
    const val APPROVAL_REQUEST = "approval.request"
    const val APPROVAL_CANCELLED = "approval.cancelled"
}
