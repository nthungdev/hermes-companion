package com.hermes.watch.sync

import android.content.Intent
import com.google.android.gms.wearable.MessageEvent
import com.google.android.gms.wearable.Wearable
import com.google.android.gms.wearable.WearableListenerService
import com.hermes.watch.ConfigureActivity
import com.hermes.watch.appContainer
import com.hermes.watch.config.ConfigIntentParser
import com.hermes.watch.data.QuickPromptsRepository
import com.hermes.watch.protocol.WatchSyncContract
import kotlinx.coroutines.launch

/**
 * Decodes quick-prompts sync payloads from the phone companion, updates [QuickPromptsRepository],
 * and emits an ack payload. Extracted so JVM tests can exercise it without Play Services.
 */
internal class WatchQuickPromptsSyncHandler(
    private val quickPromptsRepository: QuickPromptsRepository,
    private val sendAck: suspend (nodeId: String, path: String, payload: ByteArray) -> Unit,
) {
    suspend fun handle(sourceNodeId: String, data: ByteArray) {
        val payload = WatchSyncContract.decodeQuickPrompts(data)
        if (payload == null) {
            val ack = WatchSyncContract.encodeQuickPromptsAck(
                WatchSyncContract.QuickPromptsAckPayload(accepted = false, reason = "Invalid quick prompts payload"),
            )
            sendAck(sourceNodeId, WatchSyncContract.QUICK_PROMPTS_ACK_PATH, ack)
            return
        }
        try {
            quickPromptsRepository.setPrompts(payload.prompts)
            val ack = WatchSyncContract.encodeQuickPromptsAck(
                WatchSyncContract.QuickPromptsAckPayload(accepted = true, count = payload.prompts.size),
            )
            sendAck(sourceNodeId, WatchSyncContract.QUICK_PROMPTS_ACK_PATH, ack)
        } catch (e: Exception) {
            val ack = WatchSyncContract.encodeQuickPromptsAck(
                WatchSyncContract.QuickPromptsAckPayload(
                    accepted = false,
                    reason = e.message ?: "Failed to save quick prompts",
                ),
            )
            sendAck(sourceNodeId, WatchSyncContract.QUICK_PROMPTS_ACK_PATH, ack)
        }
    }
}

/**
 * Receives gateway config and quick prompts pushed from the companion phone app over Wear OS Data Layer.
 * Config pushes open [ConfigureActivity] for watch-side confirmation; quick prompts update
 * [QuickPromptsRepository] and send an ack back to the phone.
 */
class WatchConfigListenerService : WearableListenerService() {
    override fun onMessageReceived(messageEvent: MessageEvent) {
        when (messageEvent.path) {
            WatchSyncContract.CONFIG_SYNC_PATH -> handleConfigSync(messageEvent)
            WatchSyncContract.QUICK_PROMPTS_SYNC_PATH -> handleQuickPromptsSync(messageEvent)
        }
    }

    private fun handleConfigSync(messageEvent: MessageEvent) {
        val payload = WatchSyncContract.decodeConfig(messageEvent.data)
        if (payload == null) {
            val ack = WatchSyncContract.encodeAck(
                WatchSyncContract.ConfigAckPayload(accepted = false, reason = "Invalid payload"),
            )
            Wearable.getMessageClient(this).sendMessage(
                messageEvent.sourceNodeId,
                WatchSyncContract.CONFIG_ACK_PATH,
                ack,
            )
            return
        }

        val intent = Intent(this, ConfigureActivity::class.java).apply {
            action = ConfigIntentParser.ACTION_CONFIGURE
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            putExtra(ConfigIntentParser.EXTRA_URL, payload.url)
            payload.token?.let { putExtra(ConfigIntentParser.EXTRA_TOKEN, it) }
            payload.ticketEndpoint?.let { putExtra(ConfigIntentParser.EXTRA_TICKET_ENDPOINT, it) }
            payload.model?.let { putExtra(ConfigIntentParser.EXTRA_MODEL, it) }
            putExtra(ConfigureActivity.EXTRA_FROM_COMPANION, true)
            putExtra(ConfigureActivity.EXTRA_SOURCE_NODE_ID, messageEvent.sourceNodeId)
        }
        startActivity(intent)
    }

    private fun handleQuickPromptsSync(messageEvent: MessageEvent) {
        val container = applicationContext.appContainer
        val messageClient = Wearable.getMessageClient(this)
        val handler = WatchQuickPromptsSyncHandler(container.quickPrompts) { nodeId, path, bytes ->
            messageClient.sendMessage(nodeId, path, bytes)
        }
        container.appScope.launch {
            handler.handle(messageEvent.sourceNodeId, messageEvent.data)
        }
    }
}
