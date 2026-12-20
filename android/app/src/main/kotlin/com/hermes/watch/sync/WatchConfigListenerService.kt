package com.hermes.watch.sync

import android.content.Intent
import android.util.Log
import com.google.android.gms.wearable.MessageEvent
import com.google.android.gms.wearable.Wearable
import com.google.android.gms.wearable.WearableListenerService
import com.hermes.watch.ConfigureActivity
import com.hermes.watch.MainActivity
import com.hermes.watch.appContainer
import com.hermes.watch.config.ConfigIntentParser
import com.hermes.watch.data.QuickPromptsRepository
import com.hermes.watch.data.current
import com.hermes.watch.protocol.WatchSyncContract
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/**
 * Decodes gateway config sync payloads from the phone companion, forwards accepted static-token
 * configs to the launcher callback, and emits an ack payload for rejections. Extracted so JVM tests
 * can exercise validation without Play Services.
 */
internal class WatchConfigSyncHandler(
    private val isPairedNode: suspend (String) -> Boolean,
    private val sendAck: suspend (nodeId: String, path: String, payload: ByteArray) -> Unit,
    private val onAccepted: suspend (sourceNodeId: String, payload: WatchSyncContract.ConfigSyncPayload) -> Unit,
) {
    suspend fun handle(sourceNodeId: String, data: ByteArray): Boolean {
        if (sourceNodeId.isBlank() || !isPairedNode(sourceNodeId)) return false
        val payload = when (val result = WatchSyncContract.checkConfig(data)) {
            is WatchSyncContract.ConfigDecodeResult.Accepted -> result.payload
            is WatchSyncContract.ConfigDecodeResult.Rejected -> {
                sendRejectionAck(sourceNodeId, result.reason)
                return false
            }
        }
        if (payload.isNativeGrant) {
            sendRejectionAck(sourceNodeId, "Watch does not support native sign-in grants yet")
            return false
        }
        onAccepted(sourceNodeId, payload)
        return true
    }

    private suspend fun sendRejectionAck(sourceNodeId: String, reason: String) {
        val ack = WatchSyncContract.encodeAck(
            WatchSyncContract.ConfigAckPayload(accepted = false, reason = reason),
        )
        try {
            sendAck(sourceNodeId, WatchSyncContract.CONFIG_ACK_PATH, ack)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // Best-effort ack back to the companion phone.
        }
    }
}

/**
 * Decodes quick-prompts sync payloads from the phone companion, updates [QuickPromptsRepository],
 * and emits an ack payload. Extracted so JVM tests can exercise it without Play Services.
 */
internal class WatchQuickPromptsSyncHandler(
    private val quickPromptsRepository: QuickPromptsRepository,
    private val isPairedNode: suspend (String) -> Boolean,
    private val sendAck: suspend (nodeId: String, path: String, payload: ByteArray) -> Unit,
) {
    constructor(
        quickPromptsRepository: QuickPromptsRepository,
        sendAck: suspend (nodeId: String, path: String, payload: ByteArray) -> Unit,
    ) : this(quickPromptsRepository, { true }, sendAck)
    suspend fun handle(sourceNodeId: String, data: ByteArray) {
        if (sourceNodeId.isBlank() || !isPairedNode(sourceNodeId)) return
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
        } catch (e: CancellationException) {
            throw e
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
 * Receives gateway config, quick prompts, and session handoffs pushed from the companion phone app
 * over Wear OS Data Layer.
 */
class WatchConfigListenerService : WearableListenerService() {
    override fun onMessageReceived(messageEvent: MessageEvent) {
        when (messageEvent.path) {
            WatchSyncContract.CONFIG_SYNC_PATH -> handleConfigSync(messageEvent)
            WatchSyncContract.QUICK_PROMPTS_SYNC_PATH -> handleQuickPromptsSync(messageEvent)
            WatchSyncContract.SESSION_HANDOFF_TO_WATCH_PATH -> handleSessionHandoff(messageEvent)
        }
    }

    private fun handleConfigSync(messageEvent: MessageEvent) {
        val container = applicationContext.appContainer
        val messageClient = Wearable.getMessageClient(this)
        val handler = WatchConfigSyncHandler(
            isPairedNode = { nodeId ->
                val paired = container.pairedNodeVerifier.isPairedNode(nodeId)
                if (!paired) Log.w(TAG, "Rejected config sync from unverified node")
                paired
            },
            sendAck = { nodeId, path, bytes -> messageClient.sendMessage(nodeId, path, bytes) },
            onAccepted = { sourceNodeId, payload ->
                val intent = Intent(this@WatchConfigListenerService, ConfigureActivity::class.java).apply {
                    action = ConfigIntentParser.ACTION_CONFIGURE
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                    putExtra(ConfigIntentParser.EXTRA_URL, payload.url)
                    payload.token?.let { putExtra(ConfigIntentParser.EXTRA_TOKEN, it) }
                    payload.ticketEndpoint?.let { putExtra(ConfigIntentParser.EXTRA_TICKET_ENDPOINT, it) }
                    payload.model?.let { putExtra(ConfigIntentParser.EXTRA_MODEL, it) }
                    payload.profileId?.let { putExtra(ConfigureActivity.EXTRA_PROFILE_ID, it) }
                    putExtra(ConfigureActivity.EXTRA_FROM_COMPANION, true)
                    putExtra(ConfigureActivity.EXTRA_SOURCE_NODE_ID, sourceNodeId)
                    putExtra(MainActivity.EXTRA_LAUNCH_TOKEN, container.launchGuard.token)
                }
                try {
                    startActivity(intent)
                } catch (e: Exception) {
                    Log.w(TAG, "Failed to launch ConfigureActivity for config sync", e)
                }
            },
        )
        container.appScope.launch {
            handler.handle(messageEvent.sourceNodeId, messageEvent.data)
        }
    }

    private fun handleQuickPromptsSync(messageEvent: MessageEvent) {
        val container = applicationContext.appContainer
        val messageClient = Wearable.getMessageClient(this)
        val handler = WatchQuickPromptsSyncHandler(
            quickPromptsRepository = container.quickPrompts,
            sendAck = { nodeId, path, bytes -> messageClient.sendMessage(nodeId, path, bytes) },
            isPairedNode = { nodeId -> container.pairedNodeVerifier.isPairedNode(nodeId) },
        )
        container.appScope.launch {
            handler.handle(messageEvent.sourceNodeId, messageEvent.data)
        }
    }

    private fun handleSessionHandoff(messageEvent: MessageEvent) {
        val container = applicationContext.appContainer
        container.appScope.launch {
            val handler = WatchSessionHandoffHandler(
                isPairedNode = { nodeId -> container.pairedNodeVerifier.isPairedNode(nodeId) },
                onOpenPayload = { payload ->
                    // Read watch state only after the handler has verified the sender and payload.
                    val watchProfileId = try {
                        container.settings.current().profileId
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        null
                    }
                    val mismatch = isHandoffProfileMismatch(watchProfileId, payload.profileId)
                    val intent = MainActivity.handoffSessionIntent(
                        context = this@WatchConfigListenerService,
                        launchToken = container.launchGuard.token,
                        sessionId = payload.sessionId,
                        profileMismatch = mismatch,
                    )
                    try {
                        startActivity(intent)
                    } catch (e: Exception) {
                        Log.w(TAG, "Failed to launch MainActivity for handoff", e)
                    }
                },
            )
            handler.handle(messageEvent.sourceNodeId, messageEvent.data)
        }
    }

    private companion object {
        const val TAG = "WatchSyncListener"
    }
}
