package com.hermes.watch.sync

import android.content.Intent
import com.google.android.gms.wearable.MessageEvent
import com.google.android.gms.wearable.Wearable
import com.google.android.gms.wearable.WearableListenerService
import com.hermes.watch.ConfigureActivity
import com.hermes.watch.config.ConfigIntentParser
import com.hermes.watch.protocol.WatchSyncContract

/**
 * Receives gateway config pushed from the companion phone app over Wear OS Data Layer and opens
 * [ConfigureActivity] so the user confirms on the watch before saving.
 */
class WatchConfigListenerService : WearableListenerService() {
    override fun onMessageReceived(messageEvent: MessageEvent) {
        if (messageEvent.path != WatchSyncContract.CONFIG_SYNC_PATH) return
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
}
