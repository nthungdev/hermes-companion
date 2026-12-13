package com.hermes.mobile.sync

import android.content.Context
import com.google.android.gms.wearable.CapabilityClient
import com.google.android.gms.wearable.MessageClient
import com.google.android.gms.wearable.Wearable
import com.hermes.watch.protocol.WatchSyncContract
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.tasks.await

data class WatchNode(
    val id: String,
    val displayName: String,
    val isNearby: Boolean,
)

interface WatchSyncGateway {
    suspend fun connectedWatches(): List<WatchNode>
    suspend fun sendConfig(nodeId: String, payload: WatchSyncContract.ConfigSyncPayload)
    suspend fun sendQuickPrompts(nodeId: String, payload: WatchSyncContract.QuickPromptsSyncPayload)
    suspend fun sendContinueOnWatch(nodeId: String, payload: WatchSyncContract.ContinueOnWatchPayload)
    val acks: Flow<WatchSyncContract.ConfigAckPayload>
    val quickPromptsAcks: Flow<WatchSyncContract.QuickPromptsAckPayload>
}

class PlayServicesWatchSyncGateway(private val context: Context) : WatchSyncGateway {
    private val nodeClient by lazy { Wearable.getNodeClient(context.applicationContext) }
    private val capabilityClient by lazy { Wearable.getCapabilityClient(context.applicationContext) }
    private val messageClient by lazy { Wearable.getMessageClient(context.applicationContext) }

    override suspend fun connectedWatches(): List<WatchNode> {
        val capable = try {
            capabilityClient
                .getCapability(WatchSyncContract.HANDOFF_CAPABILITY, CapabilityClient.FILTER_REACHABLE)
                .await()
                .nodes
                .toList()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            emptyList()
        }
        val nodes = capable.ifEmpty { nodeClient.connectedNodes.await() }
        return nodes.map { node ->
            WatchNode(
                id = node.id,
                displayName = node.displayName.ifBlank { "Wear OS watch" },
                isNearby = node.isNearby,
            )
        }
    }

    override suspend fun sendConfig(nodeId: String, payload: WatchSyncContract.ConfigSyncPayload) {
        val bytes = WatchSyncContract.encodeConfig(payload)
        require(bytes.size <= WatchSyncContract.MAX_PAYLOAD_BYTES) { "Config payload exceeds limit" }
        messageClient.sendMessage(nodeId, WatchSyncContract.CONFIG_SYNC_PATH, bytes).await()
    }

    override suspend fun sendQuickPrompts(nodeId: String, payload: WatchSyncContract.QuickPromptsSyncPayload) {
        val bytes = WatchSyncContract.encodeQuickPrompts(payload)
        require(bytes.size <= WatchSyncContract.MAX_PAYLOAD_BYTES) { "Quick prompts payload exceeds limit" }
        messageClient.sendMessage(nodeId, WatchSyncContract.QUICK_PROMPTS_SYNC_PATH, bytes).await()
    }

    override suspend fun sendContinueOnWatch(nodeId: String, payload: WatchSyncContract.ContinueOnWatchPayload) {
        val bytes = WatchSyncContract.encodeContinueOnWatch(payload)
        messageClient.sendMessage(nodeId, WatchSyncContract.SESSION_HANDOFF_TO_WATCH_PATH, bytes).await()
    }

    override val acks: Flow<WatchSyncContract.ConfigAckPayload> = callbackFlow {
        val listener = MessageClient.OnMessageReceivedListener { event ->
            if (event.path == WatchSyncContract.CONFIG_ACK_PATH) {
                WatchSyncContract.decodeAck(event.data)?.let(::trySend)
            }
        }
        messageClient.addListener(listener)
        awaitClose { messageClient.removeListener(listener) }
    }

    override val quickPromptsAcks: Flow<WatchSyncContract.QuickPromptsAckPayload> = callbackFlow {
        val listener = MessageClient.OnMessageReceivedListener { event ->
            if (event.path == WatchSyncContract.QUICK_PROMPTS_ACK_PATH) {
                WatchSyncContract.decodeQuickPromptsAck(event.data)?.let(::trySend)
            }
        }
        messageClient.addListener(listener)
        awaitClose { messageClient.removeListener(listener) }
    }
}
