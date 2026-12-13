package com.hermes.mobile.ui

import android.app.Application
import androidx.lifecycle.viewModelScope
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.hermes.mobile.data.GatewayProfile
import com.hermes.mobile.data.MobileGateway
import com.hermes.mobile.data.history.CachedHistory
import com.hermes.mobile.data.history.CachedMessage
import com.hermes.mobile.data.history.ChatHistoryDatabase
import com.hermes.mobile.data.history.RoomChatHistoryRepository
import com.hermes.mobile.testing.FakeMobileConfigStore
import com.hermes.mobile.testing.FakeMobileGateway
import com.hermes.mobile.ui.sessions.SessionsViewModel
import com.hermes.mobile.ui.sessions.TranscriptViewerState
import com.hermes.watch.protocol.ConnectionState
import com.hermes.watch.protocol.SessionSummary
import com.hermes.watch.protocol.SessionTranscript
import com.hermes.watch.protocol.TranscriptMessage
import com.hermes.watch.protocol.TransportMode
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.job
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class SessionsViewModelTest {
    private val dispatcher = StandardTestDispatcher()
    private val first = GatewayProfile("first", "First", "https://first.example")
    private val second = GatewayProfile("second", "Second", "https://second.example")
    private val context get() = ApplicationProvider.getApplicationContext<Application>()

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun loadsSessionsAndChronologicalTranscript() = runTest {
        val summary = SessionSummary("s1", "Homelab check", 1234L, "All green")
        val gateway = FakeMobileGateway(
            sessions = listOf(summary),
            transcripts = mutableMapOf(
                "s1" to SessionTranscript.Available(
                    messages = listOf(
                        TranscriptMessage(TranscriptMessage.Speaker.USER, "Status?"),
                        TranscriptMessage(TranscriptMessage.Speaker.HERMES, "All green."),
                    ),
                    hasOlderMessages = true,
                ),
            ),
        )
        val vm = SessionsViewModel(gateway)
        advanceUntilIdle()

        assertEquals(listOf(summary), vm.state.value.sessions)
        assertNull(vm.state.value.errorMessage)

        vm.openTranscript(summary)
        advanceUntilIdle()

        val viewer = vm.state.value.transcriptState
        assertTrue(viewer is TranscriptViewerState.Loaded)
        val loaded = viewer as TranscriptViewerState.Loaded
        assertEquals(2, loaded.messages.size)
        assertTrue(loaded.hasOlderMessages)

        vm.closeTranscript()
        assertNull(vm.state.value.selectedSession)
        assertNull(vm.state.value.transcriptState)
        vm.viewModelScope.cancel()
    }

    @Test
    fun surfacesUnavailableAndErrorStates() = runTest {
        val summary = SessionSummary("missing", "Old session", 100L, null)
        val gateway = FakeMobileGateway(
            sessions = listOf(summary),
            failListSessions = true,
        )
        val vm = SessionsViewModel(gateway)
        advanceUntilIdle()

        assertNotNull(vm.state.value.errorMessage)
        assertTrue(vm.state.value.sessions.isEmpty())

        gateway.failListSessions = false
        vm.refresh()
        advanceUntilIdle()
        assertEquals(1, vm.state.value.sessions.size)

        vm.openTranscript(summary)
        advanceUntilIdle()
        assertEquals(TranscriptViewerState.Unavailable, vm.state.value.transcriptState)

        gateway.failTranscript = true
        vm.reloadSelectedTranscript()
        advanceUntilIdle()
        assertTrue(vm.state.value.transcriptState is TranscriptViewerState.Error)
        vm.viewModelScope.cancel()
    }

    @Test
    fun showsCachedSessionsAndTranscriptImmediatelyWhileRefreshing() = runTest {
        val config = FakeMobileConfigStore(initialProfiles = listOf(first))
        val cachedSession = SessionSummary("s1", "Cached check", 10L, "Cached preview")
        val freshSession = SessionSummary("s2", "Fresh check", 200L, "Fresh preview")
        val listGate = CompletableDeferred<Unit>()
        val transcriptGate = CompletableDeferred<Unit>()
        val delegate = FakeMobileGateway(
            sessions = listOf(freshSession, cachedSession),
            transcripts = mutableMapOf(
                cachedSession.id to SessionTranscript.Available(
                    listOf(
                        TranscriptMessage(TranscriptMessage.Speaker.USER, "Cached Q"),
                        TranscriptMessage(TranscriptMessage.Speaker.HERMES, "Fresh A"),
                    ),
                ),
            ),
        )
        val gateway = GatedGateway(delegate, listGate = listGate, transcriptGate = transcriptGate)

        withRepository(config) { repository ->
            repository.cacheSessions(first.id, listOf(cachedSession))
            repository.saveChat(
                first.id,
                cachedSession,
                CachedHistory(
                    listOf(
                        CachedMessage(TranscriptMessage.Speaker.USER, "Cached Q"),
                        CachedMessage(TranscriptMessage.Speaker.HERMES, "Cached A"),
                    ),
                ),
            )

            val vm = SessionsViewModel(gateway, config, repository)
            try {
                val whileRefreshing = vm.state.first { it.sessions == listOf(cachedSession) }
                assertTrue(whileRefreshing.loading)
                assertFalse(whileRefreshing.offline)

                listGate.complete(Unit)
                val refreshed = vm.state.first { !it.loading }
                assertEquals(listOf(freshSession, cachedSession), refreshed.sessions)
                assertFalse(refreshed.offline)

                vm.openTranscript(cachedSession)
                val cachedViewer = vm.state.first { it.transcriptState is TranscriptViewerState.Loaded }
                val loadedCached = cachedViewer.transcriptState as TranscriptViewerState.Loaded
                assertEquals(listOf("Cached Q", "Cached A"), loadedCached.messages.map { it.text })
                assertTrue(loadedCached.cached)
                assertFalse(loadedCached.offline)

                transcriptGate.complete(Unit)
                val freshViewer = vm.state.first {
                    (it.transcriptState as? TranscriptViewerState.Loaded)?.cached == false
                }
                val loadedFresh = freshViewer.transcriptState as TranscriptViewerState.Loaded
                assertEquals(listOf("Cached Q", "Fresh A"), loadedFresh.messages.map { it.text })
                assertFalse(loadedFresh.cached)
                assertFalse(loadedFresh.offline)
            } finally {
                vm.viewModelScope.coroutineContext.job.cancelAndJoin()
            }
        }
    }

    @Test
    fun keepsCachedSessionsAndTranscriptWithOfflineTrueWhenGatewayFails() = runTest {
        val config = FakeMobileConfigStore(initialProfiles = listOf(first))
        val cachedSession = SessionSummary("s1", "Cached check", 10L, "Cached preview")
        val gateway = FakeMobileGateway(
            sessions = listOf(cachedSession),
            transcripts = mutableMapOf(
                cachedSession.id to SessionTranscript.Available(
                    listOf(
                        TranscriptMessage(TranscriptMessage.Speaker.USER, "Cached Q"),
                        TranscriptMessage(TranscriptMessage.Speaker.HERMES, "Recovered A"),
                    ),
                ),
            ),
            failListSessions = true,
            failTranscript = true,
        )

        withRepository(config) { repository ->
            repository.cacheSessions(first.id, listOf(cachedSession))
            repository.saveChat(
                first.id,
                cachedSession,
                CachedHistory(
                    listOf(
                        CachedMessage(TranscriptMessage.Speaker.USER, "Cached Q"),
                        CachedMessage(TranscriptMessage.Speaker.HERMES, "Cached A"),
                    ),
                ),
            )

            val vm = SessionsViewModel(gateway, config, repository)
            try {
                val offlineState = vm.state.first { !it.loading && it.errorMessage != null }
                assertEquals(listOf(cachedSession), offlineState.sessions)
                assertTrue(offlineState.offline)

                vm.openTranscript(cachedSession)
                val offlineViewer = vm.state.first {
                    (it.transcriptState as? TranscriptViewerState.Loaded)?.offline == true
                }
                val loadedOffline = offlineViewer.transcriptState as TranscriptViewerState.Loaded
                assertEquals(listOf("Cached Q", "Cached A"), loadedOffline.messages.map { it.text })
                assertTrue(loadedOffline.offline)
                assertTrue(loadedOffline.cached)

                gateway.failListSessions = false
                gateway.failTranscript = false
                gateway._connectionState.value = ConnectionState.Reconnecting(1, "dropped")
                advanceUntilIdle()
                gateway._connectionState.value = ConnectionState.Connected(
                    TransportMode.WEBSOCKET_RPC,
                    gateway.runtime,
                    approvalsSupported = true,
                )

                val recovered = vm.state.first {
                    !it.offline && (it.transcriptState as? TranscriptViewerState.Loaded)?.let { loaded ->
                        !loaded.offline && !loaded.cached
                    } == true
                }
                val loadedRecovered = recovered.transcriptState as TranscriptViewerState.Loaded
                assertEquals(listOf("Cached Q", "Recovered A"), loadedRecovered.messages.map { it.text })
                assertFalse(recovered.offline)
            } finally {
                vm.viewModelScope.coroutineContext.job.cancelAndJoin()
            }
        }
    }

    @Test
    fun isolatesCachedSessionsAndTranscriptsAcrossProfilesAndDemoMode() = runTest {
        val config = FakeMobileConfigStore(initialProfiles = listOf(first, second))
        val firstSession = SessionSummary("shared", "First chat", 10L, "First preview")
        val secondSession = SessionSummary("shared", "Second chat", 20L, "Second preview")
        val demoSession = SessionSummary("demo-1", "Demo chat", 30L, null)
        val gateway = FakeMobileGateway(
            sessions = listOf(demoSession),
            failListSessions = true,
            failTranscript = true,
        )

        withRepository(config) { repository ->
            repository.cacheSessions(first.id, listOf(firstSession))
            repository.saveChat(
                first.id,
                firstSession,
                CachedHistory(
                    listOf(
                        CachedMessage(TranscriptMessage.Speaker.USER, "First Q"),
                        CachedMessage(TranscriptMessage.Speaker.HERMES, "First A"),
                    ),
                ),
            )
            repository.cacheSessions(second.id, listOf(secondSession))
            repository.saveChat(
                second.id,
                secondSession,
                CachedHistory(
                    listOf(
                        CachedMessage(TranscriptMessage.Speaker.USER, "Second Q"),
                        CachedMessage(TranscriptMessage.Speaker.HERMES, "Second A"),
                    ),
                ),
            )

            val vm = SessionsViewModel(gateway, config, repository)
            try {
                val firstState = vm.state.first { it.profile?.profileId == first.id && !it.loading }
                assertEquals(listOf(firstSession), firstState.sessions)
                vm.openTranscript(firstSession)
                val firstViewer = vm.state.first {
                    it.transcriptState is TranscriptViewerState.Loaded
                }.transcriptState as TranscriptViewerState.Loaded
                assertEquals(listOf("First Q", "First A"), firstViewer.messages.map { it.text })

                config.selectProfile(second.id)
                val secondState = vm.state.first { it.profile?.profileId == second.id && !it.loading }
                assertEquals(listOf(secondSession), secondState.sessions)
                assertNull(secondState.selectedSession)
                assertNull(secondState.transcriptState)

                vm.openTranscript(secondSession)
                val secondViewer = vm.state.first {
                    it.transcriptState is TranscriptViewerState.Loaded
                }.transcriptState as TranscriptViewerState.Loaded
                assertEquals(listOf("Second Q", "Second A"), secondViewer.messages.map { it.text })

                gateway.failListSessions = false
                config.setDemoMode(true)
                val demoState = vm.state.first { it.profile?.demo == true && !it.loading }
                assertEquals(listOf(demoSession), demoState.sessions)
                assertTrue(repository.sessions(first.id).first().none { it.id == demoSession.id })
                assertTrue(repository.sessions(second.id).first().none { it.id == demoSession.id })
            } finally {
                vm.viewModelScope.coroutineContext.job.cancelAndJoin()
            }
        }
    }

    private suspend fun withRepository(
        config: FakeMobileConfigStore,
        block: suspend (RoomChatHistoryRepository) -> Unit,
    ) {
        val database = Room.inMemoryDatabaseBuilder(context, ChatHistoryDatabase::class.java).build()
        try {
            block(RoomChatHistoryRepository(database, config) { 100L })
        } finally {
            database.close()
        }
    }

    private class GatedGateway(
        private val delegate: FakeMobileGateway,
        private val listGate: CompletableDeferred<Unit>,
        private val transcriptGate: CompletableDeferred<Unit>,
    ) : MobileGateway by delegate {
        override suspend fun listSessions(limit: Int): List<SessionSummary> {
            listGate.await()
            return delegate.listSessions(limit)
        }

        override suspend fun getTranscript(sessionId: String): SessionTranscript {
            transcriptGate.await()
            return delegate.getTranscript(sessionId)
        }
    }
}
