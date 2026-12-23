package com.hermes.mobile.data

import com.hermes.watch.protocol.ConnectionState
import com.hermes.watch.protocol.GatewayFeature
import com.hermes.watch.protocol.SkillOperations
import com.hermes.watch.protocol.TransportMode
import kotlinx.coroutines.flow.Flow

/**
 * Proof that the live connection of [profile] lists skills. [connection] changes when the gateway
 * manager opens a new one, so a list from an earlier connection can be dropped.
 */
data class SkillAccess(val profile: GatewayProfileScope, val connection: Long)

/**
 * The skill list of the active profile. Callers run the call inside the [SkillAccess.profile] it was
 * offered for, so a profile switch refuses it instead of asking another gateway. Listing never opens
 * a connection.
 */
interface MobileSkills : SkillOperations {
    /** Null until a WebSocket connection advertises listing: hide the skill control then. */
    val skillAccess: Flow<SkillAccess?>
}

internal fun skillAccessFor(profile: GatewayProfileScope, connection: Long, state: ConnectionState): SkillAccess? {
    if (state !is ConnectionState.Connected || state.mode != TransportMode.WEBSOCKET_RPC) return null
    if (!state.features.has(GatewayFeature.SKILLS_LIST)) return null
    return SkillAccess(profile, connection)
}
