package com.hermes.mobile.ui

import androidx.lifecycle.viewModelScope
import com.hermes.mobile.data.GatewayProfile
import com.hermes.mobile.data.MobileConfig
import com.hermes.mobile.data.MobileConfigRepository
import com.hermes.mobile.sync.WatchNode
import com.hermes.mobile.testing.FakeMobileConfigStore
import com.hermes.mobile.testing.FakeMobileGateway
import com.hermes.mobile.testing.FakeRawGatewayClient
import com.hermes.mobile.testing.FakeWatchSync
import com.hermes.watch.protocol.HealthResult
import com.hermes.watch.protocol.RuntimeInfo
import com.hermes.watch.protocol.TransportMode
import com.hermes.watch.protocol.WatchSyncContract
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import java.util.UUID
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
        val vm = CompanionViewModel(FakeMobileConfigStore(), FakeRawGatewayClient(), FakeWatchSync())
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
        val store = FakeMobileConfigStore()
        val gateway = FakeRawGatewayClient(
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
        val store = FakeMobileConfigStore(
            initial = MobileConfig(gatewayUrl = "https://hermes-api.hungnguyen.app"),
            initialToken = "saved-token",
        )
        val sync = FakeWatchSync(
            watches = listOf(WatchNode("node-1", "Pixel Watch 5", isNearby = true)),
        )
        val vm = CompanionViewModel(store, FakeRawGatewayClient(), sync)
        advanceUntilIdle()

        vm.syncToWatch()
        advanceUntilIdle()

        assertEquals(1, sync.sentConfigs.size)
        val (nodeId, payload) = sync.sentConfigs.single()
        assertEquals("node-1", nodeId)
        assertEquals("https://hermes-api.hungnguyen.app", payload.url)
        assertEquals("saved-token", payload.token)
        assertEquals(vm.state.value.activeProfileId, payload.profileId)
        assertNotNull(payload.profileId)
        assertTrue(vm.state.value.syncStatus!!.contains("Pixel Watch 5"))

        sync.acksFlow.emit(WatchSyncContract.ConfigAckPayload(accepted = true, host = "hermes-api.hungnguyen.app"))
        advanceUntilIdle()
        assertEquals("Saved on watch (hermes-api.hungnguyen.app)", vm.state.value.syncStatus)
        vm.viewModelScope.cancel()
    }

    @Test
    fun syncReportsWhenNoWatchConnected() = runTest {
        val vm = CompanionViewModel(
            FakeMobileConfigStore(),
            FakeRawGatewayClient(),
            FakeWatchSync(watches = emptyList()),
        )
        advanceUntilIdle()

        vm.onUrlChange("http://192.168.8.240:8643")
        vm.syncToWatch()
        advanceUntilIdle()

        assertEquals("No connected watch found", vm.state.value.syncStatus)
        vm.viewModelScope.cancel()
    }

    @Test
    fun managesMultipleProfilesLoadsModelsAndImportsQrLink() = runTest {
        val p1 = GatewayProfile("p1", "Home", "https://home.example.com")
        val p2 = GatewayProfile("p2", "Office", "http://192.168.8.50:8643")
        val store = FakeMobileConfigStore(initialProfiles = listOf(p1, p2))
        val mobileGateway = FakeMobileGateway(
            runtime = RuntimeInfo("0.21.5", "hermes-gateway-v1", listOf("hermes-default", "gpt-5")),
        )
        val sync = FakeWatchSync(watches = listOf(WatchNode("w1", "Pixel Watch 5", isNearby = true)))
        val vm = CompanionViewModel(store, FakeRawGatewayClient(), sync, mobileGateway)
        advanceUntilIdle()

        assertEquals("p1", vm.state.value.activeProfileId)
        vm.selectProfile("p2")
        advanceUntilIdle()
        assertEquals("p2", vm.state.value.activeProfileId)
        assertEquals("http://192.168.8.50:8643", vm.state.value.url)
        assertEquals(1, mobileGateway.reconnectCount)

        vm.loadRuntimeModels()
        advanceUntilIdle()
        assertEquals(listOf("hermes-default", "gpt-5"), vm.state.value.availableModels)

        val imported = vm.importQrLink(
            "hermes-watch://configure?url=https%3A%2F%2Fqr.example.com&token=qr_tok&model=gpt-5&ticket_endpoint=%2Fapi%2Fauth%2Fws-ticket",
        )
        assertTrue(imported)
        assertEquals("https://qr.example.com", vm.state.value.url)
        assertEquals("qr_tok", vm.state.value.token)
        assertEquals("gpt-5", vm.state.value.model)
        assertEquals("/api/auth/ws-ticket", vm.state.value.ticketEndpoint)
        assertNotNull(vm.state.value.qrPrefilledBanner)

        vm.syncToWatch()
        advanceUntilIdle()
        assertEquals("https://qr.example.com", sync.sentConfigs.single().second.url)
        assertEquals("qr_tok", sync.sentConfigs.single().second.token)

        vm.deleteProfile("p1")
        advanceUntilIdle()
        assertFalse(vm.state.value.profiles.any { it.id == "p1" })
        vm.viewModelScope.cancel()
    }

    @Test
    fun qrImportPreservesExistingProfileAndSavingKeepsActiveGateway() = runTest {
        val home = GatewayProfile("home", "Home", "https://home.example.com")
        val office = GatewayProfile("office", "My office", "https://office.example.com", "/ticket", "office-model")
        val store = FakeMobileConfigStore(initialProfiles = listOf(home, office))
        store.saveProfile(office, "office-token", activate = false)
        val gateway = FakeMobileGateway()
        val vm = CompanionViewModel(store, FakeRawGatewayClient(), FakeWatchSync(), gateway)
        advanceUntilIdle()

        assertTrue(vm.importQrLink("hermes-watch://configure?url=https%3A%2F%2Foffice.example.com"))
        advanceUntilIdle()
        assertEquals(office.id, vm.state.value.editingProfileId)
        assertEquals(office.name, vm.state.value.profileName)
        assertEquals(office.modelOverride, vm.state.value.model)
        assertEquals(office.ticketEndpoint, vm.state.value.ticketEndpoint)
        assertTrue(vm.state.value.hasSavedToken)

        vm.onTokenChange("updated-office-token")
        vm.saveProfileOnly()
        advanceUntilIdle()

        assertEquals(home.id, vm.state.value.activeProfileId)
        assertEquals(office.id, vm.state.value.editingProfileId)
        assertEquals(office, vm.state.value.profiles.single { it.id == office.id })
        assertEquals("updated-office-token", store.readToken(office.id))
        assertEquals(0, gateway.reconnectCount)
        vm.viewModelScope.cancel()
    }

    @Test
    fun savingNewProfileActivatesAndReconnects() = runTest {
        val home = GatewayProfile("home", "Home", "https://home.example.com")
        val store = FakeMobileConfigStore(initialProfiles = listOf(home))
        val gateway = FakeMobileGateway()
        val vm = CompanionViewModel(store, FakeRawGatewayClient(), FakeWatchSync(), gateway)
        advanceUntilIdle()

        vm.startNewProfile()
        vm.onUrlChange("https://office.example.com")
        vm.saveProfileOnly()
        advanceUntilIdle()

        assertEquals(vm.state.value.editingProfileId, vm.state.value.activeProfileId)
        assertEquals("https://office.example.com", vm.state.value.profiles.last().gatewayUrl)
        assertEquals(1, gateway.reconnectCount)
        vm.viewModelScope.cancel()
    }

    @Test
    fun editsAndSyncsQuickPromptsAndHandlesAck() = runTest {
        val store = FakeMobileConfigStore()
        val sync = FakeWatchSync(watches = listOf(WatchNode("w1", "Pixel Watch 5", isNearby = true)))
        val vm = CompanionViewModel(store, FakeRawGatewayClient(), sync)
        advanceUntilIdle()

        vm.onNewQuickPromptChange("Check deployments")
        vm.addQuickPrompt()
        advanceUntilIdle()

        assertTrue(vm.state.value.quickPrompts.contains("Check deployments"))

        vm.syncQuickPromptsToWatch()
        advanceUntilIdle()

        assertEquals(1, sync.sentPrompts.size)
        assertTrue(sync.sentPrompts.single().second.prompts.contains("Check deployments"))

        sync.promptsAcksFlow.emit(WatchSyncContract.QuickPromptsAckPayload(accepted = true, count = 4))
        advanceUntilIdle()
        assertEquals("Synced 4 quick prompts to watch", vm.state.value.promptsSyncStatus)
        vm.viewModelScope.cancel()
    }

    @Test
    fun editingGatewayUrlToDifferentOriginClearsTypedAndSavedTokenBeforeTestSaveOrSync() = runTest {
        val delegate = FakeMobileConfigStore(
            initial = MobileConfig(gatewayUrl = "https://first.example.com"),
            initialToken = "saved-token-first",
        )
        val savedProfileTokens = mutableListOf<Pair<String, String?>>()
        val store = object : MobileConfigRepository by delegate {
            override suspend fun saveProfile(
                profile: GatewayProfile,
                token: String?,
                activate: Boolean,
            ): GatewayProfile {
                savedProfileTokens += profile.gatewayUrl to token
                val existing = delegate.settings.first().profiles.firstOrNull { it.id == profile.id }
                val target = if (existing != null && existing.gatewayUrl != profile.gatewayUrl) {
                    delegate.deleteProfile(existing.id)
                    profile.copy(id = UUID.randomUUID().toString())
                } else {
                    profile
                }
                return delegate.saveProfile(target, token, activate)
            }
        }
        val gateway = FakeRawGatewayClient(
            health = HealthResult(true, TransportMode.WEBSOCKET_RPC, 12, "0.21.5", "ok"),
        )
        val sync = FakeWatchSync(watches = listOf(WatchNode("w1", "Pixel Watch 5", isNearby = true)))
        val vm = CompanionViewModel(store, gateway, sync)
        advanceUntilIdle()

        assertTrue(vm.state.value.hasSavedToken)
        vm.onTokenChange("draft-token-first")
        assertEquals("draft-token-first", vm.state.value.token)

        vm.onUrlChange("https://second.example.com")
        assertEquals("", vm.state.value.token)
        assertFalse(vm.state.value.hasSavedToken)

        vm.saveProfileOnly()
        advanceUntilIdle()
        assertEquals(listOf("https://second.example.com" to null), savedProfileTokens)
        assertEquals("", vm.state.value.token)
        assertFalse(vm.state.value.hasSavedToken)

        // Ensure replacing the origin also never leaks the old token via testConnection or syncToWatch.
        vm.onUrlChange("https://third.example.com")
        vm.testConnection()
        advanceUntilIdle()
        assertEquals("https://third.example.com", gateway.lastHealthConfig?.baseUrl)
        assertNull(gateway.lastHealthConfig?.token)

        vm.syncToWatch()
        advanceUntilIdle()
        assertEquals(1, sync.sentConfigs.size)
        assertEquals("https://third.example.com", sync.sentConfigs.single().second.url)
        assertNull(sync.sentConfigs.single().second.token)
        vm.viewModelScope.cancel()
    }

    @Test
    fun editingGatewayUrlToDifferentOriginClearsQrImportedDraftToken() = runTest {
        val store = FakeMobileConfigStore()
        val gateway = FakeRawGatewayClient(
            health = HealthResult(true, TransportMode.WEBSOCKET_RPC, 12, "0.21.5", "ok"),
        )
        val sync = FakeWatchSync(watches = listOf(WatchNode("w1", "Pixel Watch 5", isNearby = true)))
        val vm = CompanionViewModel(store, gateway, sync)
        advanceUntilIdle()

        assertTrue(
            vm.importQrLink("hermes-watch://configure?url=https%3A%2F%2Fqr.example.com&token=qr_draft_tok"),
        )
        assertEquals("qr_draft_tok", vm.state.value.token)
        assertFalse(vm.state.value.hasSavedToken)

        vm.onUrlChange("https://replacement.example.com")
        assertEquals("", vm.state.value.token)
        assertFalse(vm.state.value.hasSavedToken)

        vm.saveProfileOnly()
        advanceUntilIdle()
        assertNull(store.savedToken)
        assertNull(store.readToken(vm.state.value.activeProfileId))

        vm.testConnection()
        advanceUntilIdle()
        assertEquals("https://replacement.example.com", gateway.lastHealthConfig?.baseUrl)
        assertNull(gateway.lastHealthConfig?.token)

        vm.syncToWatch()
        advanceUntilIdle()
        assertEquals("https://replacement.example.com", sync.sentConfigs.single().second.url)
        assertNull(sync.sentConfigs.single().second.token)
        vm.viewModelScope.cancel()
    }

    @Test
    fun savingProfileWithTokenClearsDraftTokenAndKeepsHasSavedToken() = runTest {
        val store = FakeMobileConfigStore()
        val vm = CompanionViewModel(store, FakeRawGatewayClient(), FakeWatchSync())
        advanceUntilIdle()

        vm.onUrlChange("https://home.example.com")
        vm.onTokenChange("tok_saved_123")
        vm.saveProfileOnly()
        advanceUntilIdle()

        assertEquals("", vm.state.value.token)
        assertTrue(vm.state.value.hasSavedToken)
        assertEquals("tok_saved_123", store.readToken(vm.state.value.activeProfileId))
        vm.viewModelScope.cancel()
    }

    @Test
    fun trailingSlashAndWhitespaceEditsOnSameOriginKeepDraftTokenIntact() = runTest {
        val store = FakeMobileConfigStore(
            initial = MobileConfig(gatewayUrl = "https://home.example.com"),
            initialToken = "saved-token",
        )
        val vm = CompanionViewModel(store, FakeRawGatewayClient(), FakeWatchSync())
        advanceUntilIdle()

        vm.onTokenChange("draft-token")
        vm.onUrlChange("https://home.example.com/")
        assertEquals("draft-token", vm.state.value.token)
        assertTrue(vm.state.value.hasSavedToken)

        vm.onUrlChange("  https://home.example.com/  ")
        assertEquals("draft-token", vm.state.value.token)
        assertTrue(vm.state.value.hasSavedToken)

        vm.onUrlChange("https://home.example.com:443/")
        assertEquals("draft-token", vm.state.value.token)
        assertTrue(vm.state.value.hasSavedToken)

        vm.onUrlChange("https://home.example.com:8443")
        assertEquals("", vm.state.value.token)
        assertFalse(vm.state.value.hasSavedToken)
        vm.viewModelScope.cancel()
    }

    @Test
    fun syncToWatchIncludesActiveProfileIdInConfigPayload() = runTest {
        val p1 = GatewayProfile("p1", "Home", "https://home.example.com")
        val p2 = GatewayProfile("p2", "Office", "https://office.example.com")
        val store = FakeMobileConfigStore(initialProfiles = listOf(p1, p2))
        val sync = FakeWatchSync(watches = listOf(WatchNode("w1", "Pixel Watch 5", isNearby = true)))
        val vm = CompanionViewModel(store, FakeRawGatewayClient(), sync)
        advanceUntilIdle()

        vm.selectProfile("p2")
        advanceUntilIdle()
        vm.syncToWatch()
        advanceUntilIdle()

        assertEquals(1, sync.sentConfigs.size)
        assertEquals("p2", sync.sentConfigs.single().second.profileId)
        assertEquals("https://office.example.com", sync.sentConfigs.single().second.url)
        vm.viewModelScope.cancel()
    }
}
