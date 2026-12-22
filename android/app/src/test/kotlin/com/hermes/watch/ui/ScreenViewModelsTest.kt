package com.hermes.watch.ui

import androidx.lifecycle.viewModelScope
import com.hermes.watch.data.AppSettings
import com.hermes.watch.data.GatewayConnection
import com.hermes.watch.data.fake.FakeHermesGatewayClient
import com.hermes.watch.protocol.ApprovalDecision
import com.hermes.watch.protocol.ApprovalRequest
import com.hermes.watch.protocol.ConnectionState
import com.hermes.watch.protocol.RuntimeInfo
import com.hermes.watch.protocol.SessionSummary
import com.hermes.watch.protocol.TransportMode
import com.hermes.watch.protocol.TurnEvent
import com.hermes.watch.testing.FakeSpeechOutput
import com.hermes.watch.testing.InMemoryQuickPrompts
import com.hermes.watch.testing.InMemorySessionCache
import com.hermes.watch.testing.InMemorySettingsRepository
import com.hermes.watch.testing.InMemoryTokenStore
import com.hermes.watch.testing.MainDispatcherRule
import com.hermes.watch.testing.foregroundScope
import com.hermes.watch.ui.approval.ApprovalOutcome
import com.hermes.watch.ui.common.ConnectionBadge
import com.hermes.watch.ui.home.HomeRequestSummary
import com.hermes.watch.ui.home.HomeViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import com.hermes.watch.ui.prompts.QuickPromptsViewModel
import com.hermes.watch.ui.sessions.SessionsViewModel
import com.hermes.watch.ui.settings.SettingsViewModel
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ScreenViewModelsTest {
    @get:Rule
    val mainRule = MainDispatcherRule(StandardTestDispatcher())

    private val scopes = mutableListOf<kotlinx.coroutines.CoroutineScope>()

    @org.junit.After
    fun cancelScopes() = scopes.forEach { it.cancel() }

    private fun TestScope.fakeScope() = foregroundScope().also { scopes += it }

    private fun TestScope.connection(
        client: FakeHermesGatewayClient = FakeHermesGatewayClient(fakeScope(), stepDelayMs = 100),
        settings: InMemorySettingsRepository = InMemorySettingsRepository(),
        tokens: InMemoryTokenStore = InMemoryTokenStore(),
    ) = GatewayConnection(client, settings, tokens, fakeScope(), graceMs = 1_000)

    @Test
    fun sessions_loadFromGatewayMergeWithLocalAndCache() = runTest {
        val cache = InMemorySessionCache(listOf(SessionSummary("local-1", "Started on watch", 1L, null)))
        val vm = SessionsViewModel(connection(), cache)
        advanceUntilIdle()
        val state = vm.state.value
        assertFalse(state.fromCache)
        assertEquals(listOf("demo-homelab", "demo-inbox", "local-1"), state.sessions.map { it.id })
        assertEquals(state.sessions, cache.sessions)
        vm.viewModelScope.cancel()
    }

    @Test
    fun sessions_fallBackToCacheWhenListFails() = runTest {
        val client = FakeHermesGatewayClient(fakeScope(), failListSessions = true)
        val cached = listOf(SessionSummary("cached-1", "Cached", 5L, "preview"))
        val vm = SessionsViewModel(connection(client), InMemorySessionCache(cached))
        advanceUntilIdle()
        val state = vm.state.value
        assertTrue(state.fromCache)
        assertEquals(cached, state.sessions)
        assertEquals("Offline: showing saved list", state.message)
        vm.viewModelScope.cancel()
    }

    @Test
    fun sessions_offlineWhenConnectFails() = runTest {
        val client = FakeHermesGatewayClient(fakeScope(), failConnect = true)
        val vm = SessionsViewModel(connection(client), InMemorySessionCache())
        advanceUntilIdle()
        assertTrue(vm.state.value.fromCache)
        assertEquals("No sessions yet", vm.state.value.message)
        vm.viewModelScope.cancel()
    }

    @Test
    fun settings_rejectsPublicHttpAndSavesValidUrl() = runTest {
        val settings = InMemorySettingsRepository(AppSettings())
        val client = FakeHermesGatewayClient(fakeScope())
        val vm = SettingsViewModel(settings, InMemoryTokenStore(null), connection(client, settings), FakeSpeechOutput())
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.state.collect {} }

        vm.setGatewayUrl("http://example.com")
        advanceUntilIdle()
        assertEquals("", settings.state.value.gatewayUrl)
        assertTrue(vm.state.value.message!!.contains("https"))

        vm.setGatewayUrl("http://192.168.1.20:8642/")
        advanceUntilIdle()
        assertEquals("http://192.168.1.20:8642", settings.state.value.gatewayUrl)
        assertEquals(1, client.connectCount)
        vm.viewModelScope.cancel()
    }

    @Test
    fun settings_setGatewayUrlClearsProfileIdOnlyWhenOriginChanges() = runTest {
        val settings = InMemorySettingsRepository(
            AppSettings(
                gatewayUrl = "https://home.example.com:8443/api",
                ticketEndpoint = "/ws/ticket",
                profileId = "home-profile",
            ),
        )
        val client = FakeHermesGatewayClient(fakeScope())
        val vm = SettingsViewModel(settings, InMemoryTokenStore(null), connection(client, settings), FakeSpeechOutput())
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.state.collect {} }

        vm.setGatewayUrl("https://home.example.com:8443/v2")
        advanceUntilIdle()
        assertEquals("home-profile", settings.state.value.profileId)
        assertEquals("/ws/ticket", settings.state.value.ticketEndpoint)

        vm.setGatewayUrl("https://other.example.com:8443")
        advanceUntilIdle()
        assertNull(settings.state.value.profileId)
        vm.viewModelScope.cancel()
    }

    @Test
    fun settings_tokenSpeedModelsAndHealth() = runTest {
        val settings = InMemorySettingsRepository()
        val tokens = InMemoryTokenStore(null)
        val client = FakeHermesGatewayClient(fakeScope())
        val vm = SettingsViewModel(settings, tokens, connection(client, settings, tokens), FakeSpeechOutput())
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.state.collect {} }

        vm.setToken("  sk-test-123  ")
        advanceUntilIdle()
        assertEquals("sk-test-123", tokens.read())
        assertTrue(vm.state.value.hasToken)
        assertEquals("sk-test-123", client.lastConfig?.token)

        vm.setToken("has space")
        advanceUntilIdle()
        assertEquals("sk-test-123", tokens.read())

        repeat(10) { vm.changeSpeed(1) }
        advanceUntilIdle()
        assertEquals(1.5f, settings.state.value.ttsSpeed)
        repeat(10) { vm.changeSpeed(-1) }
        advanceUntilIdle()
        assertEquals(0.8f, settings.state.value.ttsSpeed)

        vm.loadModels()
        advanceUntilIdle()
        assertEquals(listOf("hermes-default", "claude-sonnet-5-5", "local-llama"), vm.state.value.models)
        vm.setModel("local-llama")
        advanceUntilIdle()
        assertEquals("local-llama", settings.state.value.modelOverride)

        vm.runHealthCheck()
        advanceUntilIdle()
        val health = vm.state.value.health!!
        assertTrue(health.ok)
        assertEquals(TransportMode.WEBSOCKET_RPC, health.mode)
        assertEquals(42L, health.latencyMs)
        assertEquals("0.21.5-demo", health.serverVersion)

        vm.loadVoices()
        advanceUntilIdle()
        assertEquals("en-us-x-sfg", vm.state.value.voices.single().name)
        vm.viewModelScope.cancel()
    }

    @Test
    fun settings_healthCheckWithoutUrlFails() = runTest {
        val settings = InMemorySettingsRepository(AppSettings())
        val vm = SettingsViewModel(settings, InMemoryTokenStore(null), connection(settings = settings), FakeSpeechOutput())
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.state.collect {} }
        vm.runHealthCheck()
        advanceUntilIdle()
        assertFalse(vm.state.value.health!!.ok)
        vm.viewModelScope.cancel()
    }

    @Test
    fun home_badgeFollowsConnection() = runTest {
        val client = FakeHermesGatewayClient(fakeScope())
        val conn = connection(client)
        val vm = HomeViewModel(conn, InMemorySettingsRepository())
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.state.collect {} }
        advanceUntilIdle()
        assertEquals(ConnectionBadge.Offline(null), vm.state.value.badge)
        conn.ensureConnected()
        advanceUntilIdle()
        assertEquals(ConnectionBadge.WebSocket, vm.state.value.badge)
        vm.viewModelScope.cancel()
    }

    @Test
    fun home_surfacesPendingRequestAndResolvedDecision() = runTest {
        val client = FakeHermesGatewayClient(fakeScope())
        val conn = connection(client)
        val resolved = MutableStateFlow<HomeRequestSummary.Resolved?>(null)
        val vm = HomeViewModel(conn, InMemorySettingsRepository(), resolved)
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.state.collect {} }
        conn.ensureConnected()
        advanceUntilIdle()
        assertNull(vm.state.value.requestSummary)

        val request = ApprovalRequest("req-h1", "session-h1", "turn-h1", "calendar", "Move review", "{}", true)
        client.inject(TurnEvent.ApprovalRequested("session-h1", "turn-h1", request))
        advanceUntilIdle()
        val pending = vm.state.value.requestSummary as HomeRequestSummary.Pending
        assertEquals("session-h1", pending.sessionId)
        assertTrue(pending.actionable)

        // When disconnected, pending request becomes non-actionable.
        client.disconnect()
        advanceUntilIdle()
        assertFalse((vm.state.value.requestSummary as HomeRequestSummary.Pending).actionable)

        client.inject(TurnEvent.ApprovalResolved("session-h1", "turn-h1", "req-h1", ApprovalDecision.ALLOW_ONCE))
        resolved.value = HomeRequestSummary.Resolved(
            sessionId = "session-h1",
            outcome = ApprovalOutcome.AllowedWaitingForResult("req-h1", "calendar", ApprovalDecision.ALLOW_ONCE),
        )
        advanceUntilIdle()
        val summary = vm.state.value.requestSummary as HomeRequestSummary.Resolved
        assertEquals("Waiting for result", summary.outcome.headline)
        vm.viewModelScope.cancel()
    }

    @Test
    fun quickPrompts_editAddRemoveReset() = runTest {
        val repo = InMemoryQuickPrompts()
        val vm = QuickPromptsViewModel(repo)
        vm.add("Weather")
        advanceUntilIdle()
        vm.replace(0, "Status please")
        advanceUntilIdle()
        vm.remove(1)
        advanceUntilIdle()
        assertEquals(listOf("Status please", "Check homelab", "Weather"), repo.prompts.first())
        vm.resetDefaults()
        advanceUntilIdle()
        assertEquals(listOf("Status check", "Summarize inbox", "Check homelab"), repo.prompts.first())
        vm.viewModelScope.cancel()
    }

    @Test
    fun connectionBadge_mapping() {
        val runtime = RuntimeInfo()
        assertEquals(
            ConnectionBadge.WebSocket,
            ConnectionBadge.from(ConnectionState.Connected(TransportMode.WEBSOCKET_RPC, runtime, true), true),
        )
        assertEquals(
            ConnectionBadge.HttpApprovalsOff,
            ConnectionBadge.from(ConnectionState.Connected(TransportMode.HTTP_SSE, runtime, false), true),
        )
        assertEquals(
            ConnectionBadge.HttpApprovalsOff,
            ConnectionBadge.from(ConnectionState.Connected(TransportMode.WEBSOCKET_RPC, runtime, false), true),
        )
        assertEquals(ConnectionBadge.NotConfigured, ConnectionBadge.from(ConnectionState.Disconnected, false))
        assertEquals(ConnectionBadge.Offline("boom"), ConnectionBadge.from(ConnectionState.Failed("boom"), true))
        val refused = ConnectionState.Failed("Hermes 2.0.0 is not supported yet.", unsupportedGateway = true)
        assertEquals(ConnectionBadge.Unsupported("Hermes 2.0.0 is not supported yet."), ConnectionBadge.from(refused, true))
        assertEquals("Update needed", ConnectionBadge.from(refused, true).label)
        assertEquals(ConnectionBadge.NotConfigured, ConnectionBadge.from(refused, false))
        assertEquals(ConnectionBadge.Connecting, ConnectionBadge.from(ConnectionState.Reconnecting(2, null), true))
        assertEquals("HTTP · approvals off", ConnectionBadge.HttpApprovalsOff.label)
    }

    @Test
    fun connection_releaseDisconnectsAfterGrace() = runTest {
        val client = FakeHermesGatewayClient(fakeScope())
        val conn = connection(client)
        conn.acquire()
        advanceUntilIdle()
        assertTrue(client.connectionState.value is ConnectionState.Connected)
        conn.release()
        testScheduler.advanceTimeBy(500)
        testScheduler.runCurrent()
        assertTrue(client.connectionState.value is ConnectionState.Connected)
        conn.acquire() // came back before the grace period ended
        testScheduler.advanceTimeBy(2_000)
        testScheduler.runCurrent()
        assertTrue(client.connectionState.value is ConnectionState.Connected)
        conn.release()
        advanceUntilIdle()
        assertNull((client.connectionState.value as? ConnectionState.Connected))
    }
}
