package com.hermes.watch.protocol

import com.hermes.watch.protocol.gateway.v1.V1Dialect

/**
 * Picks the WebSocket dialect from the version gate's result, before the socket opens. Only this
 * object names a dialect package; transports and callers get a [GatewayDialect].
 *
 * Every version [SupportedGateway] accepts (1.0.3 up to 2.0) speaks the 1.0.x contract. A gateway
 * that did not report its version is assumed to be in that range: the post-connect gate still
 * refuses it if a transport reports a version outside it.
 */
internal object GatewayDialects {
    fun select(compatibility: GatewayCompatibility?): GatewayDialect = when (compatibility) {
        is GatewayCompatibility.Unsupported ->
            throw IllegalArgumentException("No dialect for an unsupported gateway: ${compatibility.reason}")
        is GatewayCompatibility.Supported, is GatewayCompatibility.Newer, is GatewayCompatibility.Unverified, null -> V1Dialect
    }
}
