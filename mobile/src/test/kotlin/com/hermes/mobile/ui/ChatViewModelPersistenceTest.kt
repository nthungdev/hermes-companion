package com.hermes.mobile.ui

import android.app.Application
import androidx.lifecycle.viewModelScope
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.hermes.mobile.data.GatewayProfile
import com.hermes.mobile.data.GatewayProfileScope
import com.hermes.mobile.data.MobileGateway
import com.hermes.mobile.data.history.CachedHistory
import com.hermes.mobile.data.history.CachedMessage
import com.hermes.mobile.data.history.ChatHistoryDatabase
import com.hermes.mobile.data.history.RoomChatHistoryRepository
import com.hermes.mobile.data.history.UnfinishedTurn
import com.hermes.mobile.testing.FakeMobileConfigStore
import com.hermes.mobile.testing.FakeMobileGateway
import com.hermes.mobile.ui.chat.ChatViewModel
import com.hermes.watch.protocol.ConnectionState
import com.hermes.watch.protocol.SessionSummary
import com.hermes.watch.protocol.SessionTranscript
import com.hermes.watch.protocol.TranscriptMessage
import com.hermes.watch.protocol.TransportMode
import com.hermes.watch.protocol.TurnCursor
import com.hermes.watch.protocol.TurnEvent
import com.hermes.watch.protocol.TurnEventDelivery
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.job
import kotlinx.coroutines.test.StandardTestDispatcher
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
class ChatViewModelPersistenceTest {
    private val profile = GatewayProfile("first", "First", "https://first.example")
    private val config = FakeMobileConfigStore(initialProfiles = listOf(profile))
    private val session = SessionSummary("session-1", "Saved chat", 1L, null)
    private val turnId = "turn-1"
    private val cursor = TurnCursor(7, "epoch-1")
    private val prompt = CachedMessage(TranscriptMessage.Speaker.USER, "Check status")
    private val context get() = ApplicationProvider.getApplicationContext<Application>()

    @Before
    fun setUp() {
        Dispatchers.setMain(StandardTestDispatcher())
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
        context.deleteDatabase(DATABASE_NAME)
    }

    @Test
    fun restartResumesFromStoredCursorAndSkipsDuplicateReplay() = runTest {
        saveCheckpoint()
        val gateway = ReplayGateway(canResume = true)

        withRepository { repository ->
            val vm = ChatViewModel(gateway, config, repository)
            try {
                val resumed = vm.state.first { it.errorMessage != null || it.liveTurn?.interrupted == false }
                assertNull(resumed.errorMessage)
                assertEquals(session.id, resumed.sessionId)
                assertEquals("All services ", resumed.liveTurn?.streamingText)
                assertEquals(listOf(Triple(session.id, turnId, cursor)), gateway.resumeRequests)
                assertEquals(emptyList<String>(), gateway.transcriptRequests)

                gateway.emit(TurnEvent.TextDelta(session.id, turnId, "duplicate", cursor.seq, cursor.epoch))
                gateway.emit(TurnEvent.TextDelta(session.id, turnId, "healthy", 8, cursor.epoch))
                gateway.emit(TurnEvent.TurnCompleted(session.id, turnId, null, 9, cursor.epoch))

                val completed = vm.state.first { it.messages.size == 2 && it.liveTurn == null }
                assertEquals(listOf(prompt.text, "All services healthy"), completed.messages.map { it.text })
                assertFalse(completed.messages.last().interrupted)
                assertEquals("All services healthy", repository.latestReply(profile.id).first { it != null })
                assertNull(repository.history(profile.id, session.id)?.unfinishedTurn)
            } finally {
                vm.viewModelScope.coroutineContext.job.cancelAndJoin()
            }
        }
    }

    @Test
    fun restartFetchesAndPersistsTranscriptWhenStoredCursorCannotResume() = runTest {
        saveCheckpoint()
        val serverReply = "All services are healthy."
        val gateway = ReplayGateway(
            canResume = false,
            transcripts = mapOf(
                session.id to SessionTranscript.Available(
                    listOf(
                        TranscriptMessage(prompt.speaker, prompt.text),
                        TranscriptMessage(TranscriptMessage.Speaker.HERMES, serverReply),
                    ),
                ),
            ),
        )

        withRepository { repository ->
            val vm = ChatViewModel(gateway, config, repository)
            try {
                val recovered = vm.state.first {
                    it.errorMessage != null || (it.sessionId == session.id && it.liveTurn == null)
                }
                assertNull(recovered.errorMessage)
                assertEquals(listOf(Triple(session.id, turnId, cursor)), gateway.resumeRequests)
                assertEquals(listOf(session.id), gateway.transcriptRequests)
                assertEquals(listOf(prompt.text, serverReply), recovered.messages.map { it.text })
                assertFalse(recovered.messages.last().interrupted)
                assertFalse(recovered.showingCached)
                assertEquals(
                    CachedHistory(listOf(prompt, CachedMessage(TranscriptMessage.Speaker.HERMES, serverReply))),
                    repository.history(profile.id, session.id),
                )
            } finally {
                vm.viewModelScope.coroutineContext.job.cancelAndJoin()
            }
        }
    }

    @Test
    fun gapBeforeDuringReplayFallsBackToTranscriptInsteadOfPersistingTruncatedSuffix() = runTest {
        saveCheckpoint()
        val serverReply = "All services are healthy."
        lateinit var gateway: ReplayGateway
        gateway = ReplayGateway(
            canResume = true,
            transcripts = mapOf(
                session.id to SessionTranscript.Available(
                    listOf(
                        TranscriptMessage(prompt.speaker, prompt.text),
                        TranscriptMessage(TranscriptMessage.Speaker.HERMES, serverReply),
                    ),
                ),
            ),
            onResume = {
                gateway.emitDelivery(
                    TurnEventDelivery(
                        TurnEvent.TextDelta(session.id, turnId, "suffix", 9, cursor.epoch),
                        ordinal = 10L,
                        gapBefore = true,
                    ),
                )
                gateway.emitDelivery(
                    TurnEventDelivery(
                        TurnEvent.TurnCompleted(session.id, turnId, null, 10, cursor.epoch),
                        ordinal = 11L,
                    ),
                )
            },
        )

        withRepository { repository ->
            val vm = ChatViewModel(gateway, config, repository)
            try {
                val recovered = vm.state.first {
                    it.errorMessage != null || (it.sessionId == session.id && it.liveTurn == null)
                }
                assertNull(recovered.errorMessage)
                assertEquals(listOf(session.id), gateway.transcriptRequests)
                assertEquals(listOf(prompt.text, serverReply), recovered.messages.map { it.text })
                assertFalse(recovered.messages.last().interrupted)
                assertEquals(
                    CachedHistory(listOf(prompt, CachedMessage(TranscriptMessage.Speaker.HERMES, serverReply))),
                    repository.history(profile.id, session.id),
                )
                assertNull(repository.history(profile.id, session.id)?.unfinishedTurn)
            } finally {
                vm.viewModelScope.coroutineContext.job.cancelAndJoin()
            }
        }
    }

    @Test
    fun ordinalJumpDuringReplayFallsBackToTranscriptInsteadOfPersistingTruncatedSuffix() = runTest {
        saveCheckpoint()
        val serverReply = "All services are healthy."
        val gateway = ReplayGateway(
            canResume = true,
            transcripts = mapOf(
                session.id to SessionTranscript.Available(
                    listOf(
                        TranscriptMessage(prompt.speaker, prompt.text),
                        TranscriptMessage(TranscriptMessage.Speaker.HERMES, serverReply),
                    ),
                ),
            ),
        )

        withRepository { repository ->
            val vm = ChatViewModel(gateway, config, repository)
            try {
                vm.state.first { it.errorMessage != null || it.liveTurn?.interrupted == false }

                gateway.emitDelivery(
                    TurnEventDelivery(
                        TurnEvent.TextDelta(session.id, turnId, "suffix", 8, cursor.epoch),
                        ordinal = 1L,
                    ),
                )
                gateway.emitDelivery(
                    TurnEventDelivery(
                        TurnEvent.TurnCompleted(session.id, turnId, null, 10, cursor.epoch),
                        ordinal = 4L,
                    ),
                )

                val recovered = vm.state.first {
                    it.errorMessage != null || (it.sessionId == session.id && it.liveTurn == null)
                }
                assertNull(recovered.errorMessage)
                assertEquals(listOf(session.id), gateway.transcriptRequests)
                assertEquals(listOf(prompt.text, serverReply), recovered.messages.map { it.text })
                assertFalse(recovered.messages.last().interrupted)
                assertEquals(
                    CachedHistory(listOf(prompt, CachedMessage(TranscriptMessage.Speaker.HERMES, serverReply))),
                    repository.history(profile.id, session.id),
                )
            } finally {
                vm.viewModelScope.coroutineContext.job.cancelAndJoin()
            }
        }
    }

    @Test
    fun sequenceGapAgainstStoredCursorFallsBackToTranscript() = runTest {
        saveCheckpoint()
        val serverReply = "All services are healthy."
        val gateway = ReplayGateway(
            canResume = true,
            transcripts = mapOf(
                session.id to SessionTranscript.Available(
                    listOf(
                        TranscriptMessage(prompt.speaker, prompt.text),
                        TranscriptMessage(TranscriptMessage.Speaker.HERMES, serverReply),
                    ),
                ),
            ),
        )

        withRepository { repository ->
            val vm = ChatViewModel(gateway, config, repository)
            try {
                vm.state.first { it.errorMessage != null || it.liveTurn?.interrupted == false }

                // Skip seq = 8 against stored cursor seq = 7.
                gateway.emit(TurnEvent.TextDelta(session.id, turnId, "healthy", 9, cursor.epoch))
                gateway.emit(TurnEvent.TurnCompleted(session.id, turnId, null, 10, cursor.epoch))

                val recovered = vm.state.first {
                    it.errorMessage != null || (it.sessionId == session.id && it.liveTurn == null)
                }
                assertNull(recovered.errorMessage)
                assertEquals(listOf(session.id), gateway.transcriptRequests)
                assertEquals(listOf(prompt.text, serverReply), recovered.messages.map { it.text })
                assertFalse(recovered.messages.last().interrupted)
                assertEquals(
                    CachedHistory(listOf(prompt, CachedMessage(TranscriptMessage.Speaker.HERMES, serverReply))),
                    repository.history(profile.id, session.id),
                )
            } finally {
                vm.viewModelScope.coroutineContext.job.cancelAndJoin()
            }
        }
    }

    @Test
    fun automaticReconnectWithReplayResetFallsBackToTranscript() = runTest {
        saveCheckpoint()
        val serverReply = "All services are healthy."
        val delegate = FakeMobileGateway(
            transcripts = mutableMapOf(
                session.id to SessionTranscript.Available(
                    listOf(
                        TranscriptMessage(prompt.speaker, prompt.text),
                        TranscriptMessage(TranscriptMessage.Speaker.HERMES, serverReply),
                    ),
                ),
            ),
        )
        val gateway = ReplayGateway(canResume = true, delegate = delegate)

        withRepository { repository ->
            val vm = ChatViewModel(gateway, config, repository)
            try {
                vm.state.first { it.liveTurn?.interrupted == false }

                delegate._connectionState.value = ConnectionState.Reconnecting(1, "dropped")
                vm.state.first { it.liveTurn?.interrupted == true }

                delegate._connectionState.value = ConnectionState.Connected(
                    TransportMode.WEBSOCKET_RPC,
                    delegate.runtime,
                    approvalsSupported = true,
                    replayEpoch = "ep-2",
                    replayReset = true,
                )

                val recovered = vm.state.first {
                    it.errorMessage != null || (it.sessionId == session.id && it.liveTurn == null)
                }
                assertNull(recovered.errorMessage)
                assertEquals(1, gateway.resumeRequests.size)
                assertEquals(listOf(session.id), gateway.transcriptRequests)
                assertEquals(listOf(prompt.text, serverReply), recovered.messages.map { it.text })
                assertFalse(recovered.messages.last().interrupted)
                assertEquals(
                    CachedHistory(listOf(prompt, CachedMessage(TranscriptMessage.Speaker.HERMES, serverReply))),
                    repository.history(profile.id, session.id),
                )
            } finally {
                vm.viewModelScope.coroutineContext.job.cancelAndJoin()
            }
        }
    }

    @Test
    fun automaticReconnectWithEpochMismatchFallsBackToTranscriptAndKeepsInterruptedUntilRecovered() = runTest {
        saveCheckpoint()
        val delegate = FakeMobileGateway(failTranscript = true)
        val gateway = ReplayGateway(canResume = true, delegate = delegate)

        withRepository { repository ->
            val vm = ChatViewModel(gateway, config, repository)
            try {
                vm.state.first { it.liveTurn?.interrupted == false }

                delegate._connectionState.value = ConnectionState.Reconnecting(1, "dropped")
                vm.state.first { it.liveTurn?.interrupted == true }

                delegate._connectionState.value = ConnectionState.Connected(
                    TransportMode.WEBSOCKET_RPC,
                    delegate.runtime,
                    approvalsSupported = true,
                    replayEpoch = "ep-2",
                    replayReset = false,
                )

                val failedTranscript = vm.state.first {
                    it.connectionState is ConnectionState.Connected && it.errorMessage != null
                }
                assertEquals(listOf(session.id), gateway.transcriptRequests)
                assertEquals(1, gateway.resumeRequests.size)
                assertTrue(failedTranscript.liveTurn?.interrupted == true)
                assertEquals("All services ", failedTranscript.liveTurn?.streamingText)
            } finally {
                vm.viewModelScope.coroutineContext.job.cancelAndJoin()
            }
        }
    }

    @Test
    fun offlineStartupAndReconnectKeepPartialInterruptedText() = runTest {
        saveCheckpoint()
        val delegate = FakeMobileGateway(failConnect = true).apply {
            _connectionState.value = ConnectionState.Disconnected
        }
        val gateway = ReplayGateway(canResume = false, delegate = delegate)

        withRepository { repository ->
            val vm = ChatViewModel(gateway, config, repository)
            try {
                val offline = vm.state.first { it.errorMessage != null && !it.loadingSession }
                assertTrue(offline.offline)
                assertTrue(offline.showingCached)
                assertEquals(listOf(prompt.text), offline.messages.map { it.text })
                assertEquals("All services ", offline.liveTurn?.streamingText)
                assertTrue(offline.liveTurn?.interrupted == true)
                assertNotNull(repository.history(profile.id, session.id)?.unfinishedTurn)

                delegate.failConnect = false
                delegate.failTranscript = true
                delegate._connectionState.value = ConnectionState.Reconnecting(1, "reconnecting")
                vm.state.first { it.connectionState is ConnectionState.Reconnecting }
                delegate._connectionState.value = ConnectionState.Connected(
                    TransportMode.WEBSOCKET_RPC,
                    delegate.runtime,
                    approvalsSupported = true,
                    replayReset = true,
                )

                val stillInterrupted = vm.state.first {
                    it.connectionState is ConnectionState.Connected && !it.loadingSession && it.errorMessage != null
                }
                assertEquals("All services ", stillInterrupted.liveTurn?.streamingText)
                assertTrue(stillInterrupted.liveTurn?.interrupted == true)
                assertTrue(stillInterrupted.offline)
            } finally {
                vm.viewModelScope.coroutineContext.job.cancelAndJoin()
            }
        }
    }

    @Test
    fun demoModeKeepsChatAndTranscriptsOutOfRoom() = runTest {
        val demoConfig = FakeMobileConfigStore(initialProfiles = listOf(profile), initialDemoMode = true)
        val demoSession = SessionSummary("demo-session", "Demo chat", 10L, null)
        val gateway = ReplayGateway(
            canResume = false,
            transcripts = mapOf(
                demoSession.id to SessionTranscript.Available(
                    listOf(
                        TranscriptMessage(TranscriptMessage.Speaker.USER, "Hi"),
                        TranscriptMessage(TranscriptMessage.Speaker.HERMES, "Demo transcript"),
                    ),
                ),
            ),
        )

        withRepository { repository ->
            val vm = ChatViewModel(gateway, demoConfig, repository)
            try {
                vm.state.first { !it.loadingSession && it.isDemoMode }

                vm.sendPrompt("Demo prompt")
                vm.state.first { it.sessionId != null && !it.submitting }
                gateway.emit(TurnEvent.TextDelta("session-1", "turn-1", "Demo reply"))
                gateway.emit(TurnEvent.TurnCompleted("session-1", "turn-1", "Demo reply"))
                val afterReply = vm.state.first { it.messages.size == 2 && it.liveTurn == null }
                assertEquals(listOf("Demo prompt", "Demo reply"), afterReply.messages.map { it.text })

                vm.openSession(demoSession)
                val afterOpen = vm.state.first { it.sessionId == demoSession.id && !it.loadingSession }
                assertEquals(listOf("Hi", "Demo transcript"), afterOpen.messages.map { it.text })

                assertNull(repository.activeChat(profile.id))
                assertEquals(emptyList<SessionSummary>(), repository.sessions(profile.id).first())
                assertNull(repository.history(profile.id, "session-1"))
                assertNull(repository.history(profile.id, demoSession.id))
                assertNull(repository.latestReply(profile.id).first())
            } finally {
                vm.viewModelScope.coroutineContext.job.cancelAndJoin()
            }
        }
    }

    @Test
    fun nullableCursorEpochDedupsMatchingSeqAndFallsBackToTranscriptOnSeqGap() = runTest {
        val nullEpochCursor = TurnCursor(7, null)
        saveCheckpoint(nullEpochCursor)
        val serverReply = "All services are healthy."
        val gateway = ReplayGateway(
            canResume = true,
            transcripts = mapOf(
                session.id to SessionTranscript.Available(
                    listOf(
                        TranscriptMessage(prompt.speaker, prompt.text),
                        TranscriptMessage(TranscriptMessage.Speaker.HERMES, serverReply),
                    ),
                ),
            ),
        )

        withRepository { repository ->
            val vm = ChatViewModel(gateway, config, repository)
            try {
                vm.state.first { it.errorMessage != null || it.liveTurn?.interrupted == false }

                gateway.emit(TurnEvent.TextDelta(session.id, turnId, "duplicate", 7, "ep-1"))
                testScheduler.advanceUntilIdle()
                assertEquals("All services ", vm.state.value.liveTurn?.streamingText)
                assertEquals(emptyList<String>(), gateway.transcriptRequests)

                gateway.emit(TurnEvent.TextDelta(session.id, turnId, "skipped", 9, "ep-1"))
                val recovered = vm.state.first {
                    it.errorMessage != null || (it.sessionId == session.id && it.liveTurn == null)
                }
                assertNull(recovered.errorMessage)
                assertEquals(listOf(session.id), gateway.transcriptRequests)
                assertEquals(listOf(prompt.text, serverReply), recovered.messages.map { it.text })
                assertFalse(recovered.messages.last().interrupted)
                assertEquals(
                    CachedHistory(listOf(prompt, CachedMessage(TranscriptMessage.Speaker.HERMES, serverReply))),
                    repository.history(profile.id, session.id),
                )
            } finally {
                vm.viewModelScope.coroutineContext.job.cancelAndJoin()
            }
        }
    }

    @Test
    fun rapidDoubleReconnectDetectsReplayGenerationIncrementAndFallsBackToTranscript() = runTest {
        saveCheckpoint()
        val serverReply = "All services are healthy."
        val delegate = FakeMobileGateway(
            transcripts = mutableMapOf(
                session.id to SessionTranscript.Available(
                    listOf(
                        TranscriptMessage(prompt.speaker, prompt.text),
                        TranscriptMessage(TranscriptMessage.Speaker.HERMES, serverReply),
                    ),
                ),
            ),
        )
        val gateway = ReplayGateway(canResume = true, delegate = delegate)

        withRepository { repository ->
            val vm = ChatViewModel(gateway, config, repository)
            try {
                vm.state.first { it.liveTurn?.interrupted == false }

                delegate._connectionState.value = ConnectionState.Reconnecting(1, "dropped")
                vm.state.first { it.liveTurn?.interrupted == true }

                delegate._connectionState.value = ConnectionState.Connected(
                    TransportMode.WEBSOCKET_RPC,
                    delegate.runtime,
                    approvalsSupported = true,
                    replayEpoch = cursor.epoch,
                    replayReset = true,
                    replayGeneration = 1L,
                )
                delegate._connectionState.value = ConnectionState.Reconnecting(2, "dropped again")
                delegate._connectionState.value = ConnectionState.Connected(
                    TransportMode.WEBSOCKET_RPC,
                    delegate.runtime,
                    approvalsSupported = true,
                    replayEpoch = cursor.epoch,
                    replayReset = false,
                    replayGeneration = 1L,
                )

                val recovered = vm.state.first {
                    it.errorMessage != null || (it.sessionId == session.id && it.liveTurn == null)
                }
                assertNull(recovered.errorMessage)
                assertEquals(1, gateway.resumeRequests.size)
                assertEquals(listOf(session.id), gateway.transcriptRequests)
                assertEquals(listOf(prompt.text, serverReply), recovered.messages.map { it.text })
                assertFalse(recovered.messages.last().interrupted)
                assertEquals(
                    CachedHistory(listOf(prompt, CachedMessage(TranscriptMessage.Speaker.HERMES, serverReply))),
                    repository.history(profile.id, session.id),
                )
            } finally {
                vm.viewModelScope.coroutineContext.job.cancelAndJoin()
            }
        }
    }

    private suspend fun saveCheckpoint(savedCursor: TurnCursor = cursor) {
        withRepository { repository ->
            repository.openChat(profile.id, session)
            repository.saveChat(
                profile.id,
                session,
                CachedHistory(listOf(prompt), unfinishedTurn = UnfinishedTurn(turnId, savedCursor, "All services ")),
            )
        }
    }

    private suspend fun withRepository(block: suspend (RoomChatHistoryRepository) -> Unit) {
        val database = Room.databaseBuilder(context, ChatHistoryDatabase::class.java, DATABASE_NAME).build()
        try {
            block(RoomChatHistoryRepository(database, config))
        } finally {
            database.close()
        }
    }

    private class ReplayGateway(
        private val canResume: Boolean,
        transcripts: Map<String, SessionTranscript> = emptyMap(),
        private val delegate: FakeMobileGateway = FakeMobileGateway(transcripts = transcripts.toMutableMap()),
        private val onResume: suspend () -> Unit = {},
    ) : MobileGateway by delegate {
        private val _deliveries = MutableSharedFlow<TurnEventDelivery>(extraBufferCapacity = 32)
        val resumeRequests = mutableListOf<Triple<String, String, TurnCursor?>>()
        val transcriptRequests = mutableListOf<String>()

        override fun eventsFor(profile: GatewayProfileScope): Flow<TurnEventDelivery> = _deliveries.asSharedFlow()

        suspend fun emit(event: TurnEvent) {
            delegate._events.emit(event)
            _deliveries.emit(TurnEventDelivery(event))
        }

        suspend fun emitDelivery(delivery: TurnEventDelivery) {
            _deliveries.emit(delivery)
        }

        override suspend fun resumeTurn(sessionId: String, turnId: String, cursor: TurnCursor?): Boolean {
            resumeRequests += Triple(sessionId, turnId, cursor)
            onResume()
            return canResume
        }

        override suspend fun getTranscript(sessionId: String): SessionTranscript {
            transcriptRequests += sessionId
            return delegate.getTranscript(sessionId)
        }
    }

    private companion object {
        const val DATABASE_NAME = "chat-restart-test.db"
    }
}
