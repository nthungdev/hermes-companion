package com.hermes.watch.sync

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.concurrent.futures.await
import androidx.wear.remote.interactions.RemoteActivityHelper
import com.google.android.gms.wearable.CapabilityClient
import com.google.android.gms.wearable.Node
import com.google.android.gms.wearable.Wearable
import com.hermes.watch.protocol.Redaction
import com.hermes.watch.protocol.WatchSyncContract
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.tasks.await

/** Verifies whether an incoming Wear OS Data Layer node ID is an actively paired, authorized peer. */
interface WatchPairedNodeVerifier {
    suspend fun isPairedNode(nodeId: String): Boolean
}

class PlayServicesWatchPairedNodeVerifier(private val context: Context) : WatchPairedNodeVerifier {
    private val appContext = context.applicationContext
    private val nodeClient by lazy { Wearable.getNodeClient(appContext) }
    private val capabilityClient by lazy { Wearable.getCapabilityClient(appContext) }

    override suspend fun isPairedNode(nodeId: String): Boolean {
        if (nodeId.isBlank()) return false
        val connected = try {
            nodeClient.connectedNodes.await()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            return false
        }
        if (connected.none { it.id == nodeId }) return false
        val capableNodes = try {
            capabilityClient
                .getCapability(WatchSyncContract.HANDOFF_CAPABILITY, CapabilityClient.FILTER_REACHABLE)
                .await()
                .nodes
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            return false
        }
        return capableNodes.any { it.id == nodeId }
    }
}

sealed interface HandoffSendResult {
    data class Sent(val openedPhone: Boolean) : HandoffSendResult
    data object NoPhoneConnected : HandoffSendResult
    data class Failed(val reason: String) : HandoffSendResult
}

interface WatchSessionHandoffSender {
    suspend fun sendContinueOnPhone(sessionId: String, profileId: String?): HandoffSendResult
}

object NoopWatchSessionHandoffSender : WatchSessionHandoffSender {
    override suspend fun sendContinueOnPhone(sessionId: String, profileId: String?): HandoffSendResult =
        HandoffSendResult.NoPhoneConnected
}

class PlayServicesWatchSessionHandoffSender(private val context: Context) : WatchSessionHandoffSender {
    private val appContext = context.applicationContext
    private val nodeClient by lazy { Wearable.getNodeClient(appContext) }
    private val capabilityClient by lazy { Wearable.getCapabilityClient(appContext) }
    private val messageClient by lazy { Wearable.getMessageClient(appContext) }
    private val remoteActivityHelper by lazy { RemoteActivityHelper(appContext) }

    override suspend fun sendContinueOnPhone(sessionId: String, profileId: String?): HandoffSendResult {
        if (!WatchSyncContract.isValidId(sessionId)) {
            return HandoffSendResult.Failed("Invalid session ID")
        }
        val validProfileId = profileId?.takeIf { WatchSyncContract.isValidId(it) }
        val target = resolvePhoneNode() ?: return HandoffSendResult.NoPhoneConnected
        val bytes = WatchSyncContract.encodeContinueOnPhone(
            WatchSyncContract.ContinueOnPhonePayload(
                sessionId = sessionId,
                profileId = validProfileId,
            ),
        )
        return try {
            messageClient.sendMessage(target.id, WatchSyncContract.SESSION_HANDOFF_TO_PHONE_PATH, bytes).await()
            val opened = try {
                remoteActivityHelper.startRemoteActivity(
                    Intent(Intent.ACTION_VIEW, Uri.parse(WatchSyncContract.HANDOFF_PHONE_URI))
                        .addCategory(Intent.CATEGORY_BROWSABLE),
                    target.id,
                ).await()
                true
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                false
            }
            HandoffSendResult.Sent(openedPhone = opened)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            HandoffSendResult.Failed(Redaction.redact(e.message ?: "Could not reach phone"))
        }
    }

    private suspend fun resolvePhoneNode(): Node? {
        val capable = try {
            capabilityClient
                .getCapability(WatchSyncContract.HANDOFF_CAPABILITY, CapabilityClient.FILTER_REACHABLE)
                .await()
                .nodes
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            emptySet()
        }
        val candidates = capable.ifEmpty {
            try {
                nodeClient.connectedNodes.await()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                emptyList()
            }
        }
        return candidates.firstOrNull { it.isNearby } ?: candidates.firstOrNull()
    }
}

/**
 * Decodes incoming session handoff payloads from a paired companion phone and opens the target
 * session when the peer node and payload pass validation. Extracted for JVM unit testing.
 */
internal class WatchSessionHandoffHandler(
    private val isPairedNode: suspend (String) -> Boolean,
    private val onOpenSession: (sessionId: String) -> Unit = {},
    private val onOpenPayload: (suspend (WatchSyncContract.ContinueOnWatchPayload) -> Unit)? = null,
) {
    suspend fun handle(sourceNodeId: String, data: ByteArray): Boolean {
        if (sourceNodeId.isBlank() || !isPairedNode(sourceNodeId)) return false
        val payload = WatchSyncContract.decodeContinueOnWatch(data) ?: return false
        if (onOpenPayload != null) {
            onOpenPayload.invoke(payload)
        } else {
            onOpenSession(payload.sessionId)
        }
        return true
    }
}

/** A phone handoff naming a profile mismatches unless the watch has that same profile; an unknown watch profile counts as a mismatch. */
internal fun isHandoffProfileMismatch(watchProfileId: String?, payloadProfileId: String?): Boolean =
    payloadProfileId != null && watchProfileId != payloadProfileId
