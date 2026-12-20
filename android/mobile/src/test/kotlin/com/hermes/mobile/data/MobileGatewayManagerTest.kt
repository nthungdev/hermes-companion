package com.hermes.mobile.data

import com.hermes.mobile.auth.NativeCredentials
import com.hermes.mobile.auth.NativeSignInStatus
import com.hermes.mobile.testing.FakeMobileConfigStore
import com.hermes.mobile.testing.InMemoryNativeGrantStore
import com.hermes.mobile.testing.fakeTokens
import com.hermes.watch.protocol.auth.NativeGrant
import com.hermes.watch.protocol.auth.TokenRefresher
import com.hermes.watch.protocol.ApprovalDecision
import com.hermes.watch.protocol.AuthRequiredException
import com.hermes.watch.protocol.ConnectionState
import com.hermes.watch.protocol.DefaultHermesGatewayClient
import com.hermes.watch.protocol.GatewayConfig
import com.hermes.watch.protocol.GatewayException
import com.hermes.watch.protocol.HealthResult
import com.hermes.watch.protocol.HermesGatewayClient
import com.hermes.watch.protocol.RuntimeInfo
import com.hermes.watch.protocol.SessionSummary
import com.hermes.watch.protocol.SessionTranscript
import com.hermes.watch.protocol.TransportMode
import com.hermes.watch.protocol.TurnEvent
import com.hermes.watch.protocol.TurnSnapshot
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class MobileGatewayManagerTest {
    @Test
    fun profileWithNativeGrantConnectsWithItAndAuthRequiredAsksForSignIn() = runTest {
        val store = FakeMobileConfigStore(
            initial = MobileConfig(gatewayUrl = "https://gw.example"),
            initialToken = "fake-api-key",
        )
        val profileId = MobileSettingsState.DEFAULT_PROFILE_ID
        val grants = InMemoryNativeGrantStore()
        grants.save(profileId, "https://gw.example", fakeTokens())
        val credentials = NativeCredentials(grants, refresherFor = { TokenRefresher { fakeTokens("r") } })
        val realClient = ControllableGatewayClient()
        val managerScope = CoroutineScope(coroutineContext + SupervisorJob())
        try {
            val manager = MobileGatewayManager(
                store, realClient, { realClient }, ControllableGatewayClient(), managerScope, credentials,
            )
            advanceUntilIdle()

            assertTrue(manager.ensureConnected().isSuccess)
            val config = realClient.lastConfig!!
            assertTrue(config.credentials is NativeGrant)
            assertEquals("fake-api-key", config.token)
            // A second connect reuses the same grant, so the config is unchanged and no reconnect happens.
            assertTrue(manager.ensureConnected().isSuccess)
            assertSame(config.credentials, realClient.lastConfig!!.credentials)

            realClient._connectionState.value = ConnectionState.Failed("Signed out", authRequired = true)
            advanceUntilIdle()

            assertEquals(NativeSignInStatus.SignInRequired, grants.snapshot()[profileId])
            assertTrue(manager.reconnectActiveProfile().isSuccess)
            assertNull(realClient.lastConfig!!.credentials)
        } finally {
            managerScope.cancel()
        }
    }

    /** The config the manager hands the client, and the state it shows, for a profile's grant [setup]. */
    private suspend fun kotlinx.coroutines.test.TestScope.connectWith(
        setup: suspend (InMemoryNativeGrantStore, String) -> Unit,
        refuse: Boolean,
    ): Triple<GatewayConfig, ConnectionState, Throwable?> {
        val store = FakeMobileConfigStore(
            initial = MobileConfig(gatewayUrl = "https://hermes.example.com"),
            initialToken = "fake-api-key",
        )
        val profileId = MobileSettingsState.DEFAULT_PROFILE_ID
        val grants = InMemoryNativeGrantStore()
        setup(grants, profileId)
        val credentials = NativeCredentials(grants, refresherFor = { TokenRefresher { fakeTokens("r") } })
        val realClient = ControllableGatewayClient()
        if (refuse) realClient.connectFailure = AuthRequiredException(DefaultHermesGatewayClient.NATIVE_SIGN_IN_ENDED)
        val managerScope = CoroutineScope(coroutineContext + SupervisorJob())
        try {
            val manager = MobileGatewayManager(
                store, realClient, { realClient }, ControllableGatewayClient(), managerScope, credentials,
            )
            advanceUntilIdle()
            val error = manager.ensureConnected().exceptionOrNull()
            advanceUntilIdle()
            return Triple(realClient.lastConfig!!, manager.connectionState.value, error)
        } finally {
            managerScope.cancel()
        }
    }

    @Test
    fun afterASignOutTheStaticKeyIsHeldBackAndTheSessionEndedShows() = runTest {
        val (config, state, error) = connectWith({ grants, id ->
            grants.save(id, "https://hermes.example.com", fakeTokens())
            grants.clear(id)
        }, refuse = true)

        assertTrue(config.nativeSignInEnded)
        assertNull(config.credentials)
        assertEquals(MobileGatewayManager.SESSION_ENDED, state)
        assertEquals(MobileGatewayManager.SESSION_ENDED.reason, error!!.message)
    }

    @Test
    fun afterTheGatewayEndedTheSessionTheStaticKeyIsHeldBack() = runTest {
        val (config, state, _) = connectWith({ grants, id ->
            grants.save(id, "https://hermes.example.com", fakeTokens())
            grants.markSignInRequired(id)
        }, refuse = true)

        assertTrue(config.nativeSignInEnded)
        assertEquals(MobileGatewayManager.SESSION_ENDED, state)
    }

    @Test
    fun aProfileThatNeverSignedInKeepsTheStaticKey() = runTest {
        val (config, state, error) = connectWith({ _, _ -> }, refuse = false)

        assertFalse(config.nativeSignInEnded)
        assertEquals("fake-api-key", config.token)
        assertNull(error)
        assertTrue(state is ConnectionState.Connected)
    }

    @Test
    fun aLiveGrantIsUnchanged() = runTest {
        val (config, _, error) = connectWith({ grants, id ->
            grants.save(id, "https://hermes.example.com", fakeTokens())
        }, refuse = false)

        assertFalse(config.nativeSignInEnded)
        assertTrue(config.credentials is NativeGrant)
        // The static key stays in the config for the HTTP/SSE API host.
        assertEquals("fake-api-key", config.token)
        assertNull(error)
    }

    @Test
    fun refusedConnectAfterTheGatewayEndedTheSignInSaysTheSessionEnded() = runTest {
        val store = FakeMobileConfigStore(
            initial = MobileConfig(gatewayUrl = "https://gw.example"),
            initialToken = "fake-api-key",
        )
        val profileId = MobileSettingsState.DEFAULT_PROFILE_ID
        val grants = InMemoryNativeGrantStore()
        grants.save(profileId, "https://gw.example", fakeTokens())
        val credentials = NativeCredentials(grants, refresherFor = { TokenRefresher { fakeTokens("r") } })
        val realClient = ControllableGatewayClient()
        val managerScope = CoroutineScope(coroutineContext + SupervisorJob())
        try {
            val manager = MobileGatewayManager(
                store, realClient, { realClient }, ControllableGatewayClient(), managerScope, credentials,
            )
            advanceUntilIdle()
            assertTrue(manager.ensureConnected().isSuccess)
            realClient._connectionState.value = ConnectionState.Failed("Signed out", authRequired = true)
            advanceUntilIdle()
            assertEquals(NativeSignInStatus.SignInRequired, grants.snapshot()[profileId])

            // Without the grant the connect falls back to the static API key, which /api/ws refuses.
            realClient.connectFailure = ticketRefusal()
            val result = manager.reconnectActiveProfile()
            advanceUntilIdle()

            val error = result.exceptionOrNull()
            assertTrue(error is AuthRequiredException)
            assertEquals(MobileGatewayManager.SESSION_ENDED.reason, error!!.message)
            assertEquals(MobileGatewayManager.SESSION_ENDED, manager.connectionState.value)

            // The same client reconnects on its own and then fails for another reason: that failure shows.
            realClient._connectionState.value = ConnectionState.Connected(
                mode = TransportMode.WEBSOCKET_RPC,
                runtime = RuntimeInfo(),
                approvalsSupported = true,
            )
            advanceUntilIdle()
            realClient._connectionState.value = ConnectionState.Failed("Network unreachable")
            advanceUntilIdle()
            assertEquals(ConnectionState.Failed("Network unreachable"), manager.connectionState.value)

            // A later connect that works is not relabelled.
            realClient.connectFailure = null
            assertTrue(manager.reconnectActiveProfile().isSuccess)
            advanceUntilIdle()
            assertTrue(manager.connectionState.value is ConnectionState.Connected)
        } finally {
            managerScope.cancel()
        }
    }

    @Test
    fun refusedConnectOfAProfileThatNeverSignedInKeepsTheGatewayMessage() = runTest {
        val store = FakeMobileConfigStore(
            initial = MobileConfig(gatewayUrl = "https://gw.example"),
            initialToken = "fake-api-key",
        )
        val credentials = NativeCredentials(InMemoryNativeGrantStore(), refresherFor = { TokenRefresher { fakeTokens("r") } })
        val realClient = ControllableGatewayClient().apply { connectFailure = ticketRefusal() }
        val managerScope = CoroutineScope(coroutineContext + SupervisorJob())
        try {
            val manager = MobileGatewayManager(
                store, realClient, { realClient }, ControllableGatewayClient(), managerScope, credentials,
            )
            advanceUntilIdle()

            val error = manager.ensureConnected().exceptionOrNull()
            advanceUntilIdle()

            assertEquals(ticketRefusal().message, error!!.message)
            assertEquals(ConnectionState.Failed(ticketRefusal().message!!), manager.connectionState.value)
        } finally {
            managerScope.cancel()
        }
    }

    @Test
    fun turnCancellerSurvivesAutoReconnectButStopsAfterReconnectActiveProfileOrDemoModeSwitch() = runTest {
        val store = FakeMobileConfigStore(
            initial = MobileConfig(gatewayUrl = "https://gw.example"),
            initialToken = "profile-secret-1",
        )
        val realClient = ControllableGatewayClient()
        val demoClient = ControllableGatewayClient()
        val managerScope = CoroutineScope(coroutineContext + SupervisorJob())
        try {
            val manager = MobileGatewayManager(store, realClient, demoClient, managerScope)
            advanceUntilIdle()

            assertTrue(manager.ensureConnected().isSuccess)
            val canceller = manager.turnCanceller()

            // Auto-reconnect on the same socket/client keeps the canceller valid.
            realClient._connectionState.value = ConnectionState.Reconnecting(attempt = 1, lastError = "socket drop")
            advanceUntilIdle()
            realClient._connectionState.value = ConnectionState.Connected(
                mode = TransportMode.WEBSOCKET_RPC,
                runtime = RuntimeInfo(),
                approvalsSupported = true,
            )
            advanceUntilIdle()

            canceller("session-1")
            assertEquals(listOf("session-1"), realClient.cancelledSessions)

            // Manual reconnectActiveProfile bumps generation and invalidates the old canceller.
            assertTrue(manager.reconnectActiveProfile().isSuccess)
            canceller("session-stale-1")
            assertEquals(listOf("session-1"), realClient.cancelledSessions)

            val postReconnectCanceller = manager.turnCanceller()
            postReconnectCanceller("session-2")
            assertEquals(listOf("session-1", "session-2"), realClient.cancelledSessions)

            // Switching to demo mode disconnects realClient and invalidates postReconnectCanceller.
            store.setDemoMode(true)
            advanceUntilIdle()
            assertTrue("expected isDemoMode=true", manager.isDemoMode.value)
            postReconnectCanceller("session-stale-2")
            assertEquals(listOf("session-1", "session-2"), realClient.cancelledSessions)
            assertTrue(demoClient.cancelledSessions.isEmpty())
        } finally {
            managerScope.cancel()
        }
    }

    @Test
    fun notificationRedactorMasksActiveProfileTokenBearerAndQuerySecrets() = runTest {
        val store = FakeMobileConfigStore(
            initial = MobileConfig(gatewayUrl = "https://gw.example"),
            initialToken = "super-secret-profile-token",
        )
        val managerScope = CoroutineScope(coroutineContext + SupervisorJob())
        try {
            val manager = MobileGatewayManager(
                configStore = store,
                realClient = ControllableGatewayClient(),
                demoClient = ControllableGatewayClient(),
                scope = managerScope,
            )
            advanceUntilIdle()

            // Before connecting, Bearer and query secrets are still redacted without a profile token.
            val preConnectRedactor = manager.notificationRedactor()
            assertEquals(
                "Bearer *** https://gw.example/ws?ticket=***&token=***",
                preConnectRedactor("Bearer hdr-secret https://gw.example/ws?ticket=t-1&token=q-2"),
            )

            assertTrue(manager.ensureConnected().isSuccess)
            val redactor = manager.notificationRedactor()

            assertEquals("Key is *** here", redactor("Key is super-secret-profile-token here"))
            assertEquals("Auth: Bearer ***", redactor("Auth: Bearer ephem-999"))
            assertEquals(
                "https://gw.example/ws?ticket=***&token=***&access_token=***&api_key=***",
                redactor("https://gw.example/ws?ticket=abc&token=def&access_token=ghi&api_key=jkl"),
            )
            assertEquals(
                "tok=*** auth=Bearer *** url=https://gw.example?ticket=***",
                redactor("tok=super-secret-profile-token auth=Bearer other-tok url=https://gw.example?ticket=xyz"),
            )
        } finally {
            managerScope.cancel()
        }
    }

    @Test
    fun profileSwitchInvalidatesPreviousTurnCancellerAndClearsConnectedTokenFromRedactor() = runTest {
        val p1 = GatewayProfile("p1", "First", "https://first.example")
        val p2 = GatewayProfile("p2", "Second", "https://second.example")
        val store = FakeMobileConfigStore(initialProfiles = listOf(p1, p2))
        store.saveProfile(p1, "first-secret-token", activate = true)
        store.saveProfile(p2, "second-secret-token", activate = false)
        val clients = mutableListOf<ControllableGatewayClient>()
        val managerScope = CoroutineScope(coroutineContext + SupervisorJob())
        try {
            val manager = MobileGatewayManager(
                configStore = store,
                realClient = ControllableGatewayClient(),
                newRealClient = { ControllableGatewayClient().also(clients::add) },
                demoClient = ControllableGatewayClient(),
                scope = managerScope,
            )
            advanceUntilIdle()

            assertTrue(manager.ensureConnected().isSuccess)
            val canceller = manager.turnCanceller()
            val p1Redactor = manager.notificationRedactor()
            assertEquals("tok=***", p1Redactor("tok=first-secret-token"))

            store.selectProfile(p2.id)
            advanceUntilIdle()
            canceller("stale-session")
            assertTrue(clients.single().cancelledSessions.isEmpty())
            assertEquals("first-secret-token", manager.notificationRedactor()("first-secret-token"))
        } finally {
            managerScope.cancel()
        }
    }
}

private class ControllableGatewayClient : HermesGatewayClient {
    val _connectionState = MutableStateFlow<ConnectionState>(ConnectionState.Disconnected)
    override val connectionState: StateFlow<ConnectionState> = _connectionState.asStateFlow()
    override val events: SharedFlow<TurnEvent> = MutableSharedFlow<TurnEvent>().asSharedFlow()
    override val activeTurn: StateFlow<TurnSnapshot?> = MutableStateFlow<TurnSnapshot?>(null).asStateFlow()

    val cancelledSessions = mutableListOf<String>()
    var lastConfig: GatewayConfig? = null
    var connectFailure: GatewayException? = null

    override suspend fun connect(config: GatewayConfig): Result<ConnectionState.Connected> {
        lastConfig = config
        connectFailure?.let {
            _connectionState.value = ConnectionState.Failed(it.message!!)
            return Result.failure(it)
        }
        val connected = ConnectionState.Connected(
            mode = TransportMode.WEBSOCKET_RPC,
            runtime = RuntimeInfo(),
            approvalsSupported = true,
        )
        _connectionState.value = connected
        return Result.success(connected)
    }

    override suspend fun disconnect() {
        _connectionState.value = ConnectionState.Disconnected
    }

    override suspend fun healthCheck(config: GatewayConfig): HealthResult =
        HealthResult(true, TransportMode.WEBSOCKET_RPC, 10, null, "ok")

    override suspend fun describeRuntime(): RuntimeInfo = RuntimeInfo()
    override suspend fun listSessions(limit: Int): List<SessionSummary> = emptyList()
    override suspend fun getTranscript(sessionId: String): SessionTranscript = SessionTranscript.Unavailable
    override suspend fun createSession(title: String?): String = "s1"
    override suspend fun submitPrompt(sessionId: String, text: String, model: String?): String = "t1"
    override suspend fun resumeSession(sessionId: String) = Unit
    override suspend fun respondToApproval(requestId: String, decision: ApprovalDecision) = Unit
    override suspend fun cancelTurn(sessionId: String) {
        cancelledSessions += sessionId
    }
}

/** What the gateway answers when a static API key is sent on the `/api/ws` upgrade. */
private fun ticketRefusal() = GatewayException(
    "Gateway refused the WebSocket sign-in (HTTP 403). /api/ws needs a ticket: set the ticket endpoint to /api/auth/ws-ticket",
    httpCode = 403,
    authFailed = true,
)
