package com.hermes.mobile.ui

import androidx.lifecycle.viewModelScope
import com.hermes.mobile.data.MobileConfig
import com.hermes.mobile.data.MobileConfigRepository
import com.hermes.mobile.sync.WatchNode
import com.hermes.mobile.sync.WatchSyncGateway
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
import com.hermes.watch.protocol.WatchSyncContract
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class CompanionViewModelTest {
    private val dispatcher = StandardTestDispatcher()

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun rejectsPublicPlainHttpUrl() = runTest {
        val vm = CompanionViewModel(FakeConfigStore(), FakeGatewayClient(), FakeWatchSync())
        advanceUntilIdle()

        vm.onUrlChange("http://example.com")
        vm.testConnection()
        advanceUntilIdle()

        assertNotNull(vm.state.value.validationError)
        assertTrue(vm.state.value.validationError!!.contains("https", ignoreCase = true))
        vm.viewModelScope.cancel()
    }

    @Test
    fun testConnectionRunsHealthCheckAndSavesConfig() = runTest {
        val store = FakeConfigStore()
        val gateway = FakeGatewayClient(
            health = HealthResult(true, TransportMode.HTTP_SSE, 19, "0.21.5", "ok"),
        )
        val vm = CompanionViewModel(store, gateway, FakeWatchSync())
        advanceUntilIdle()

        vm.onUrlChange("https://hermes-api.hungnguyen.app/")
        vm.onTokenChange("tok_abc")
        vm.testConnection()
        advanceUntilIdle()

        assertNull(vm.state.value.validationError)
        assertEquals(true, vm.state.value.health?.ok)
        assertEquals("https://hermes-api.hungnguyen.app", store.savedConfig.gatewayUrl)
        assertEquals("tok_abc", store.savedToken)
        assertEquals("https://hermes-api.hungnguyen.app", gateway.lastHealthConfig?.baseUrl)
        vm.viewModelScope.cancel()
    }

    @Test
    fun syncToWatchSendsPayloadAndUpdatesOnAck() = runTest {
        val store = FakeConfigStore(
            initial = MobileConfig(gatewayUrl = "https://hermes-api.hungnguyen.app"),
            initialToken = "saved-token",
        )
        val sync = FakeWatchSync(
            watches = listOf(WatchNode("node-1", "Pixel Watch 5", isNearby = true)),
        )
        val vm = CompanionViewModel(store, FakeGatewayClient(), sync)
        advanceUntilIdle()

        vm.syncToWatch()
        advanceUntilIdle()

        assertEquals(1, sync.sent.size)
        val (nodeId, payload) = sync.sent.single()
        assertEquals("node-1", nodeId)
        assertEquals("https://hermes-api.hungnguyen.app", payload.url)
        assertEquals("saved-token", payload.token)
        assertTrue(vm.state.value.syncStatus!!.contains("Pixel Watch 5"))

        sync.acksFlow.emit(WatchSyncContract.ConfigAckPayload(accepted = true, host = "hermes-api.hungnguyen.app"))
        advanceUntilIdle()
        assertEquals("Saved on watch (hermes-api.hungnguyen.app)", vm.state.value.syncStatus)
        vm.viewModelScope.cancel()
    }

    @Test
    fun syncReportsWhenNoWatchConnected() = runTest {
        val vm = CompanionViewModel(
            FakeConfigStore(),
            FakeGatewayClient(),
            FakeWatchSync(watches = emptyList()),
        )
        advanceUntilIdle()

        vm.onUrlChange("http://192.168.8.240:8643")
        vm.syncToWatch()
        advanceUntilIdle()

        assertEquals("No connected watch found", vm.state.value.syncStatus)
        vm.viewModelScope.cancel()
    }

    private class FakeConfigStore(
        initial: MobileConfig = MobileConfig(),
        initialToken: String? = null,
    ) : MobileConfigRepository {
        var savedConfig = initial
        var savedToken = initialToken
        private val configFlow = MutableStateFlow(initial)
        private val hasTokenFlow = MutableStateFlow(initialToken != null)

        override val config: Flow<MobileConfig> = configFlow.asStateFlow()
        override val hasToken: Flow<Boolean> = hasTokenFlow.asStateFlow()
        override suspend fun readToken(): String? = savedToken
        override suspend fun save(config: MobileConfig, token: String?) {
            savedConfig = config
            configFlow.value = config
            if (!token.isNullOrEmpty()) {
                savedToken = token
                hasTokenFlow.value = true
            }
        }
    }

    private class FakeWatchSync(
        var watches: List<WatchNode> = emptyList(),
    ) : WatchSyncGateway {
        val sent = mutableListOf<Pair<String, WatchSyncContract.ConfigSyncPayload>>()
        val acksFlow = MutableSharedFlow<WatchSyncContract.ConfigAckPayload>(extraBufferCapacity = 8)
        override val acks: Flow<WatchSyncContract.ConfigAckPayload> = acksFlow.asSharedFlow()
        override suspend fun connectedWatches(): List<WatchNode> = watches
        override suspend fun sendConfig(nodeId: String, payload: WatchSyncContract.ConfigSyncPayload) {
            sent += nodeId to payload
        }
    }

    private class FakeGatewayClient(
        private val health: HealthResult = HealthResult(true, TransportMode.HTTP_SSE, 10, null, "ok"),
    ) : HermesGatewayClient {
        var lastHealthConfig: GatewayConfig? = null
        override val connectionState: StateFlow<ConnectionState> =
            MutableStateFlow<ConnectionState>(ConnectionState.Disconnected).asStateFlow()
        override val events: SharedFlow<TurnEvent> = MutableSharedFlow<TurnEvent>().asSharedFlow()
        override val activeTurn: StateFlow<TurnSnapshot?> = MutableStateFlow<TurnSnapshot?>(null).asStateFlow()
        override suspend fun connect(config: GatewayConfig) =
            Result.success(ConnectionState.Connected(TransportMode.HTTP_SSE, RuntimeInfo(), approvalsSupported = false))
        override suspend fun disconnect() = Unit
        override suspend fun healthCheck(config: GatewayConfig): HealthResult {
            lastHealthConfig = config
            return health
        }
        override suspend fun describeRuntime(): RuntimeInfo = RuntimeInfo()
        override suspend fun listSessions(limit: Int): List<SessionSummary> = emptyList()
        override suspend fun getTranscript(sessionId: String): SessionTranscript = SessionTranscript.Unavailable
        override suspend fun createSession(title: String?): String = "s1"
        override suspend fun submitPrompt(sessionId: String, text: String, model: String?): String = "t1"
        override suspend fun resumeSession(sessionId: String) = Unit
        override suspend fun respondToApproval(requestId: String, decision: com.hermes.watch.protocol.ApprovalDecision) = Unit
        override suspend fun cancelTurn(sessionId: String) = Unit
    }
}
