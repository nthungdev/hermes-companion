package com.hermes.mobile.data

import com.hermes.watch.protocol.AttachmentOperations
import com.hermes.watch.protocol.ConnectionState
import com.hermes.watch.protocol.GatewayFeature
import com.hermes.watch.protocol.StagedImage
import com.hermes.watch.protocol.TransportMode
import kotlinx.coroutines.flow.Flow

/**
 * Proof that the live connection of [profile] takes documents, images or both. [connection] changes
 * when the gateway manager opens a new one, so staging from an earlier connection can be dropped.
 */
data class AttachmentAccess(
    val profile: GatewayProfileScope,
    val connection: Long,
    val documents: Boolean,
    val images: Boolean,
)

/**
 * Attachment staging of the active profile. Callers run each call inside the [AttachmentAccess.profile]
 * it was offered for, so a profile switch refuses it instead of sending a file to another gateway.
 * Uploads never open a connection.
 */
interface MobileAttachments : AttachmentOperations {
    /** Null until a WebSocket connection advertises a kind: hide every attachment control then. */
    val attachmentAccess: Flow<AttachmentAccess?>

    suspend fun submitPromptWithImages(sessionId: String, text: String, images: List<StagedImage>): String
}

internal fun attachmentAccessFor(profile: GatewayProfileScope, connection: Long, state: ConnectionState): AttachmentAccess? {
    if (state !is ConnectionState.Connected || state.mode != TransportMode.WEBSOCKET_RPC) return null
    val documents = state.features.has(GatewayFeature.FILE_ATTACH)
    val images = state.features.has(GatewayFeature.IMAGE_ATTACH)
    if (!documents && !images) return null
    return AttachmentAccess(profile, connection, documents, images)
}
