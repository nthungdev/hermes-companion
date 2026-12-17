package com.hermes.watch.protocol.gateway.legacy

/** Method names of the `hermes-gateway-v1` schema, aligned with upstream Hermes OpenRPC where applicable. */
internal object RpcMethods {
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
