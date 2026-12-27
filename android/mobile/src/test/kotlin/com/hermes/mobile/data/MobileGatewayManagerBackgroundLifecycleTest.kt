package com.hermes.mobile.data

import com.hermes.mobile.testing.FakeMobileConfigStore
import com.hermes.watch.protocol.ConnectionState
import com.hermes.watch.protocol.GatewayConfig
import com.hermes.watch.protocol.HealthResult
import com.hermes.watch.protocol.HermesGatewayClient
import com.hermes.watch.protocol.RuntimeInfo
import com.hermes.watch.protocol.SessionSummary
import com.hermes.watch.protocol.SessionTranscript
import com.hermes.watch.protocol.TransportMode
import com.hermes.watch.protocol.TurnEvent
import com.hermes.watch.protocol.TurnSnapshot
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class MobileGatewayManagerBackgroundLifecycleTest {
    private val profile = GatewayProfile("p1", "Home", "https://hermes.example")

    @Test
    fun disconnectsAfterGraceWhenBackgroundedIdleAndReconnectsOnForeground() = runTest {
        val config = FakeMobileConfigStore(initialProfiles = listOf(profile))
        val client = RecordingGatewayClient()
        val manager = MobileGatewayManager(
            configStore = config,
            realClient = client,
            newRealClient = { client },
            demoClient = client,
            scope = backgroundScope,
            isTurnActive = { false },
            idleDisconnectGraceMs = 15_000L,
        )

        assertTrue(manager.ensureConnected().isSuccess)
        assertEquals(1, client.connectCount)
        assertEquals(0, client.disconnectCount)
        assertTrue(manager.shouldAutoReconnectOnNetwork)

        manager.setForeground(false)
        assertFalse(manager.shouldAutoReconnectOnNetwork)

        // Before grace window expires, socket remains open.
        advanceTimeBy(14_000L)
        assertEquals(0, client.disconnectCount)

        // Once grace window passes while backgrounded and idle, socket disconnects.
        advanceTimeBy(2_000L)
        assertEquals(1, client.disconnectCount)
        assertEquals(ConnectionState.Disconnected, manager.connectionState.value)

        // Returning to foreground reconnects automatically.
        manager.setForeground(true)
        runCurrent()
        assertTrue(manager.shouldAutoReconnectOnNetwork)
        assertEquals(2, client.connectCount)
        assertTrue(manager.connectionState.value is ConnectionState.Connected)
    }

    @Test
    fun staysConnectedWhenBackgroundedDuringActiveTurn() = runTest {
        val config = FakeMobileConfigStore(initialProfiles = listOf(profile))
        val client = RecordingGatewayClient()
        var activeTurn = true
        val manager = MobileGatewayManager(
            configStore = config,
            realClient = client,
            newRealClient = { client },
            demoClient = client,
            scope = backgroundScope,
            isTurnActive = { activeTurn },
            idleDisconnectGraceMs = 15_000L,
        )

        assertTrue(manager.ensureConnected().isSuccess)
        manager.setForeground(false)
        assertTrue(manager.shouldAutoReconnectOnNetwork)

        advanceTimeBy(20_000L)
        assertEquals(0, client.disconnectCount)
        assertTrue(manager.connectionState.value is ConnectionState.Connected)

        activeTurn = false
        assertFalse(manager.shouldAutoReconnectOnNetwork)
    }

    @Test
    fun reconnectsWhenForegroundArrivesDuringInFlightIdleDisconnect() = runTest {
        val config = FakeMobileConfigStore(initialProfiles = listOf(profile))
        val disconnectEntered = CompletableDeferred<Unit>()
        val allowDisconnectFinish = CompletableDeferred<Unit>()
        val client = RecordingGatewayClient(
            onDisconnect = {
                disconnectEntered.complete(Unit)
                allowDisconnectFinish.await()
            },
        )
        val manager = MobileGatewayManager(
            configStore = config,
            realClient = client,
            newRealClient = { client },
            demoClient = client,
            scope = backgroundScope,
            isTurnActive = { false },
            idleDisconnectGraceMs = 15_000L,
        )

        assertTrue(manager.ensureConnected().isSuccess)
        assertEquals(1, client.connectCount)

        manager.setForeground(false)
        // Trigger the idle disconnect job and pause while disconnect() holds connectMutex.
        advanceTimeBy(16_000L)
        assertTrue(disconnectEntered.isCompleted)

        // Foreground arrives mid-disconnect; once disconnect finishes, manager must reconnect.
        manager.setForeground(true)
        allowDisconnectFinish.complete(Unit)
        runCurrent()

        assertEquals(1, client.disconnectCount)
        assertEquals(2, client.connectCount)
        assertTrue(manager.connectionState.value is ConnectionState.Connected)
    }

    private class RecordingGatewayClient(
        private val onDisconnect: suspend () -> Unit = {},
    ) : HermesGatewayClient {
        var connectCount = 0
        var disconnectCount = 0
        private val _state = MutableStateFlow<ConnectionState>(ConnectionState.Disconnected)
        override val connectionState: StateFlow<ConnectionState> = _state
        override val events: SharedFlow<TurnEvent> = MutableSharedFlow()
        override val activeTurn: StateFlow<TurnSnapshot?> = MutableStateFlow(null)

        override suspend fun connect(config: GatewayConfig): Result<ConnectionState.Connected> {
            connectCount++
            val connected = ConnectionState.Connected(TransportMode.WEBSOCKET_RPC, RuntimeInfo(), approvalsSupported = true)
            _state.value = connected
            return Result.success(connected)
        }

        override suspend fun disconnect() {
            onDisconnect()
            disconnectCount++
            _state.value = ConnectionState.Disconnected
        }

        override suspend fun healthCheck(config: GatewayConfig) = HealthResult(true, TransportMode.WEBSOCKET_RPC, 10, "1.1.1", "OK")
        override suspend fun describeRuntime() = RuntimeInfo()
        override suspend fun listSessions(limit: Int) = emptyList<SessionSummary>()
        override suspend fun getTranscript(sessionId: String) = SessionTranscript.Unavailable
        override suspend fun createSession(title: String?) = "s1"
        override suspend fun submitPrompt(sessionId: String, text: String, model: String?) = "t1"
        override suspend fun resumeSession(sessionId: String) = Unit
        override suspend fun respondToApproval(requestId: String, decision: com.hermes.watch.protocol.ApprovalDecision) = Unit
        override suspend fun cancelTurn(sessionId: String) = Unit
    }
}
