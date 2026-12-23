package com.hermes.mobile.data

import com.hermes.watch.protocol.ConnectionState
import com.hermes.watch.protocol.ConnectorOperations
import com.hermes.watch.protocol.GatewayFeature
import com.hermes.watch.protocol.TransportMode
import kotlinx.coroutines.flow.Flow

/**
 * Proof that the live connection of [profile] reports connector status. [connection] changes when the
 * gateway manager opens a new one, so a list from an earlier connection can be dropped.
 */
data class ConnectorAccess(val profile: GatewayProfileScope, val connection: Long)

/**
 * Connector status of a session on the active profile. Callers run the call inside the
 * [ConnectorAccess.profile] it was offered for, so a profile switch refuses it instead of asking
 * another gateway. Reading never opens a connection.
 */
interface MobileConnectors : ConnectorOperations {
    /** Null until a WebSocket connection advertises the list: hide the connector control then. */
    val connectorAccess: Flow<ConnectorAccess?>
}

internal fun connectorAccessFor(profile: GatewayProfileScope, connection: Long, state: ConnectionState): ConnectorAccess? {
    if (state !is ConnectionState.Connected || state.mode != TransportMode.WEBSOCKET_RPC) return null
    if (!state.features.has(GatewayFeature.CONNECTORS_LIST)) return null
    return ConnectorAccess(profile, connection)
}
