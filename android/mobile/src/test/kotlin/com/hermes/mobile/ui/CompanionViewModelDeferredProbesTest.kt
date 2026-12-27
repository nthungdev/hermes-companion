package com.hermes.mobile.ui

import androidx.lifecycle.viewModelScope
import com.hermes.mobile.auth.GatewayAuthFlows
import com.hermes.mobile.auth.NativeAuthController
import com.hermes.mobile.auth.NativeSignInStatus
import com.hermes.mobile.data.GatewayProfile
import com.hermes.mobile.sync.WatchNode
import com.hermes.mobile.sync.WatchSyncGateway
import com.hermes.mobile.testing.FakeMobileConfigStore
import com.hermes.watch.protocol.ConnectionState
import com.hermes.watch.protocol.GatewayConfig
import com.hermes.watch.protocol.HealthResult
import com.hermes.watch.protocol.HermesGatewayClient
import com.hermes.watch.protocol.RuntimeInfo
import com.hermes.watch.protocol.SessionSummary
import com.hermes.watch.protocol.SessionTranscript
import com.hermes.watch.protocol.TurnEvent
import com.hermes.watch.protocol.TurnSnapshot
import com.hermes.watch.protocol.WatchSyncContract
import com.hermes.watch.protocol.auth.CredentialSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.job
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class CompanionViewModelDeferredProbesTest {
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
    fun deferredSettingsProbesWaitUntilSettingsOpens() = runTest(dispatcher) {
        val profile = GatewayProfile("p1", "Home", "https://hermes.example")
        val config = FakeMobileConfigStore(initialProfiles = listOf(profile))
        var watchQueries = 0
        var authFlowProbes = 0
        val watchSync = object : WatchSyncGateway {
            override suspend fun connectedWatches(): List<WatchNode> {
                watchQueries++
                return listOf(WatchNode("w1", "Pixel Watch", isNearby = true))
            }
            override suspend fun sendConfig(nodeId: String, payload: WatchSyncContract.ConfigSyncPayload) = Unit
            override suspend fun sendQuickPrompts(nodeId: String, payload: WatchSyncContract.QuickPromptsSyncPayload) = Unit
            override suspend fun sendContinueOnWatch(nodeId: String, payload: WatchSyncContract.ContinueOnWatchPayload) = Unit
            override val acks: Flow<WatchSyncContract.ConfigAckPayload> = emptyFlow()
            override val quickPromptsAcks: Flow<WatchSyncContract.QuickPromptsAckPayload> = emptyFlow()
        }
        val nativeAuth = object : NativeAuthController {
            override val statuses: Flow<Map<String, NativeSignInStatus>> = flowOf(emptyMap())
            override suspend fun authFlows(baseUrl: String): Set<String> {
                authFlowProbes++
                return setOf(GatewayAuthFlows.NATIVE_PKCE)
            }
            override suspend fun credentialsFor(profileId: String?, gatewayUrl: String): CredentialSource? = null
            override suspend fun signOut(profileId: String) = Unit
        }
        val noopClient = object : HermesGatewayClient {
            override val connectionState: StateFlow<ConnectionState> = MutableStateFlow(ConnectionState.Disconnected)
            override val events: SharedFlow<TurnEvent> = MutableSharedFlow()
            override val activeTurn: StateFlow<TurnSnapshot?> = MutableStateFlow(null)
            override suspend fun connect(config: GatewayConfig) = Result.failure<ConnectionState.Connected>(IllegalStateException())
            override suspend fun disconnect() = Unit
            override suspend fun healthCheck(config: GatewayConfig) = HealthResult(false, null, null, null, "")
            override suspend fun describeRuntime() = RuntimeInfo()
            override suspend fun listSessions(limit: Int) = emptyList<SessionSummary>()
            override suspend fun getTranscript(sessionId: String) = SessionTranscript.Unavailable
            override suspend fun createSession(title: String?) = "s1"
            override suspend fun submitPrompt(sessionId: String, text: String, model: String?) = "t1"
            override suspend fun resumeSession(sessionId: String) = Unit
            override suspend fun respondToApproval(requestId: String, decision: com.hermes.watch.protocol.ApprovalDecision) = Unit
            override suspend fun cancelTurn(sessionId: String) = Unit
        }

        val vm = CompanionViewModel(
            configStore = config,
            gatewayClient = noopClient,
            watchSync = watchSync,
            nativeAuth = nativeAuth,
            deferSettingsProbes = true,
        )
        try {
            advanceUntilIdle()
            assertEquals(0, watchQueries)
            assertEquals(0, authFlowProbes)

            vm.onSettingsOpened()
            advanceUntilIdle()
            assertEquals(1, watchQueries)
            assertEquals(1, authFlowProbes)
            assertTrue(vm.state.value.nativeSignInAvailable)
            assertEquals(1, vm.state.value.watches.size)
        } finally {
            vm.viewModelScope.coroutineContext.job.cancelAndJoin()
        }
    }
}
