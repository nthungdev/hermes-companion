package com.hermes.watch.ui

import com.hermes.watch.data.GatewayConnection
import com.hermes.watch.data.fake.FakeHermesGatewayClient
import com.hermes.watch.protocol.GatewayConfig
import com.hermes.watch.protocol.HermesGatewayClient
import com.hermes.watch.protocol.SessionSummary
import com.hermes.watch.testing.InMemorySessionCache
import com.hermes.watch.testing.InMemorySettingsRepository
import com.hermes.watch.testing.InMemoryTokenStore
import com.hermes.watch.ui.sessions.SessionsViewModel
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SessionsViewModelCacheFirstTest {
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
    fun emitsCachedSessionsBeforeRemoteListCompletes() = runTest(dispatcher) {
        val remoteGate = CompletableDeferred<List<SessionSummary>>()
        val delegate = FakeHermesGatewayClient(backgroundScope)
        val slowClient = object : HermesGatewayClient by delegate {
            override suspend fun listSessions(limit: Int): List<SessionSummary> = remoteGate.await()
        }
        val settings = InMemorySettingsRepository(
            com.hermes.watch.data.AppSettings(gatewayUrl = "https://hermes.example"),
        )
        val connection = GatewayConnection(slowClient, settings, InMemoryTokenStore(), backgroundScope)
        val cached = listOf(SessionSummary("cached-1", "Cached chat", 1_000L, "Saved preview"))
        val cache = InMemorySessionCache(cached)

        val vm = SessionsViewModel(connection, cache)
        advanceUntilIdle()

        // Cached sessions are already visible while remote refresh is still in flight.
        assertTrue(vm.state.value.loading)
        assertTrue(vm.state.value.fromCache)
        assertEquals(cached, vm.state.value.sessions)

        val remote = listOf(SessionSummary("remote-1", "Fresh chat", 2_000L, "Latest"))
        remoteGate.complete(remote)
        advanceUntilIdle()

        assertFalse(vm.state.value.loading)
        assertFalse(vm.state.value.fromCache)
        assertEquals(listOf("remote-1", "cached-1"), vm.state.value.sessions.map { it.id })
    }
}
