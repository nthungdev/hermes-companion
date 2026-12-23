package com.hermes.mobile.data

import com.hermes.watch.protocol.ConnectionState
import com.hermes.watch.protocol.GatewayFeature
import com.hermes.watch.protocol.RoutineOperations
import com.hermes.watch.protocol.TransportMode
import kotlinx.coroutines.flow.Flow

/**
 * Proof that the live connection of [profile] offers routines. [connection] changes when the gateway
 * manager opens a new one, so results from an earlier connection can be told apart.
 */
data class RoutineAccess(
    val profile: GatewayProfileScope,
    val connection: Long,
    val canPause: Boolean,
    val canResume: Boolean,
    val canRemove: Boolean,
)

/**
 * The routine operations of the active profile. Callers run each one inside the [RoutineAccess.profile]
 * it was offered for, so a profile switch refuses the call instead of sending it to another gateway.
 * None of them opens a connection.
 */
interface MobileRoutines : RoutineOperations {
    /** Null until a WebSocket connection advertises listing: hide every routine control then. */
    val routineAccess: Flow<RoutineAccess?>
}

internal fun routineAccessFor(profile: GatewayProfileScope, connection: Long, state: ConnectionState): RoutineAccess? {
    if (state !is ConnectionState.Connected || state.mode != TransportMode.WEBSOCKET_RPC) return null
    if (!state.features.has(GatewayFeature.ROUTINES_LIST)) return null
    return RoutineAccess(
        profile = profile,
        connection = connection,
        canPause = state.features.has(GatewayFeature.ROUTINE_PAUSE),
        canResume = state.features.has(GatewayFeature.ROUTINE_RESUME),
        canRemove = state.features.has(GatewayFeature.ROUTINE_REMOVE),
    )
}
