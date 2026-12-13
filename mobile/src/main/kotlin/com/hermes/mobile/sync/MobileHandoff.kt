package com.hermes.mobile.sync

import android.content.Context
import com.google.android.gms.wearable.CapabilityClient
import com.google.android.gms.wearable.MessageEvent
import com.google.android.gms.wearable.Wearable
import com.google.android.gms.wearable.WearableListenerService
import com.hermes.mobile.HermesMobileApp
import com.hermes.watch.protocol.WatchSyncContract
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import java.util.concurrent.atomic.AtomicLong

data class IncomingPhoneHandoff(
    val id: Long,
    val sessionId: String,
    val profileId: String?,
)

class MobileHandoffCoordinator {
    private val nextId = AtomicLong(1L)
    private val _pending = MutableStateFlow<IncomingPhoneHandoff?>(null)
    val pending: StateFlow<IncomingPhoneHandoff?> = _pending.asStateFlow()

    fun enqueue(sessionId: String, profileId: String?) {
        _pending.value = IncomingPhoneHandoff(
            id = nextId.getAndIncrement(),
            sessionId = sessionId,
            profileId = profileId,
        )
    }

    fun markHandled(id: Long) {
        if (_pending.value?.id == id) {
            _pending.value = null
        }
    }
}

interface MobilePairedNodeVerifier {
    suspend fun isPairedNode(nodeId: String): Boolean
}

class PlayServicesMobilePairedNodeVerifier(private val context: Context) : MobilePairedNodeVerifier {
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

/**
 * Validates and dispatches incoming watch-to-phone session handoff messages.
 * Extracted so JVM tests can verify pairing, version, size, and ID checks without Play Services.
 */
internal class MobileSessionHandoffHandler(
    private val isPairedNode: suspend (String) -> Boolean,
    private val coordinator: MobileHandoffCoordinator,
) {
    suspend fun handle(sourceNodeId: String, data: ByteArray): Boolean {
        if (sourceNodeId.isBlank() || !isPairedNode(sourceNodeId)) return false
        val payload = WatchSyncContract.decodeContinueOnPhone(data) ?: return false
        coordinator.enqueue(sessionId = payload.sessionId, profileId = payload.profileId)
        return true
    }
}

class MobileHandoffListenerService : WearableListenerService() {
    override fun onMessageReceived(messageEvent: MessageEvent) {
        if (messageEvent.path != WatchSyncContract.SESSION_HANDOFF_TO_PHONE_PATH) return
        val container = (applicationContext as HermesMobileApp).container
        val handler = MobileSessionHandoffHandler(
            isPairedNode = { nodeId -> container.pairedNodeVerifier.isPairedNode(nodeId) },
            coordinator = container.handoffCoordinator,
        )
        container.appScope.launch {
            handler.handle(messageEvent.sourceNodeId, messageEvent.data)
        }
    }
}
