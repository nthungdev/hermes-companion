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
import com.hermes.mobile.notifications.ChatDestination
import com.hermes.mobile.notifications.ChatGateway
import com.hermes.mobile.notifications.ChatTurnNotifications
import com.hermes.mobile.notifications.TurnResult
import com.hermes.mobile.testing.FakeMobileConfigStore
import com.hermes.mobile.testing.FakeMobileGateway
import com.hermes.mobile.ui.chat.ChatViewModel
import com.hermes.watch.protocol.ApprovalDecision
import com.hermes.watch.protocol.ApprovalRequest
import com.hermes.watch.protocol.ConnectionState
import com.hermes.watch.protocol.Redaction
import com.hermes.watch.protocol.GatewayException
import com.hermes.watch.protocol.SessionSummary
import com.hermes.watch.protocol.SessionTranscript
import com.hermes.watch.protocol.TranscriptMessage
import com.hermes.watch.protocol.TransportMode
import com.hermes.watch.protocol.TurnCursor
import com.hermes.watch.protocol.TurnEvent
import com.hermes.watch.protocol.TurnEventDelivery
import com.hermes.watch.protocol.TurnPhase
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.job
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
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
    fun submissionBufferOverflowReadsTranscriptWithoutAttemptingReplay() = runTest {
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
        delegate.beforeSubmitReturns = {
            repeat(513) {
                gateway.emitDelivery(TurnEventDelivery(TurnEvent.TextDelta(session.id, turnId, "partial")))
            }
        }

        withRepository { repository ->
            val vm = ChatViewModel(gateway, config, repository)
            try {
                vm.state.first { !it.loadingSession }
                vm.sendPrompt(prompt.text)
                val recovered = vm.state.first {
                    it.errorMessage != null || it.messages.size == 2
                }
                assertNull(recovered.errorMessage)
                assertTrue(gateway.resumeRequests.isEmpty())
                assertEquals(listOf(session.id), gateway.transcriptRequests)
                assertEquals(listOf(prompt.text, serverReply), recovered.messages.map { it.text })
                assertNull(repository.history(profile.id, session.id)?.unfinishedTurn)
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

    /** Hermes 1.1.2 replays the text missed while offline as one event. Nothing was lost, so the turn stays live. */
    @Test
    fun joinedReplayKeepsTheTurnLiveAndALaterApprovalIsShownAndNotified() = runTest {
        val gateway = ReplayGateway(canResume = true)
        val notifications = PersistenceTestNotifications()

        withRepository { repository ->
            val vm = ChatViewModel(gateway, config, repository, notifications)
            try {
                vm.state.first { !it.loadingSession }
                vm.sendPrompt("Clean up")
                vm.state.first { it.liveTurn?.turnId == turnId }
                gateway.emit(TurnEvent.TurnStarted(session.id, turnId, seq = 1, replayEpoch = "ep-1"))
                gateway.emit(TurnEvent.TextDelta(session.id, turnId, "one ", seq = 2, replayEpoch = "ep-1"))

                gateway.emit(TurnEvent.TextDelta(session.id, turnId, "two three four ", seq = 5, replayEpoch = "ep-1", firstSeq = 3))
                gateway.emit(TurnEvent.Progress(session.id, turnId, seq = 8, replayEpoch = "ep-1", firstSeq = 6))
                val request = ApprovalRequest("p1", session.id, turnId, "terminal", "rm -rf build", "{}", actionable = true)
                gateway.emit(TurnEvent.ApprovalRequested(session.id, turnId, request, seq = 9, replayEpoch = "ep-1"))

                val waiting = vm.state.first { it.liveTurn?.pendingApproval != null || it.liveTurn == null }
                assertEquals("one two three four ", waiting.liveTurn?.streamingText)
                assertEquals(request, waiting.liveTurn?.pendingApproval)
                assertFalse(waiting.liveTurn!!.interrupted)
                assertEquals(listOf("p1"), notifications.approvals.mapNotNull { it.first?.requestId })
                assertEquals(emptyList<String>(), gateway.transcriptRequests)
            } finally {
                vm.viewModelScope.coroutineContext.job.cancelAndJoin()
            }
        }
    }

    /** A joined event that starts after the next number leaves a hole, and one that starts before it repeats text. */
    @Test
    fun joinedReplayThatDoesNotStartAtTheNextNumberFallsBackToTranscript() = runTest {
        for (firstSeq in listOf(cursor.seq + 2, cursor.seq)) {
            context.deleteDatabase(DATABASE_NAME)
            saveCheckpoint()
            val reply = "All services are healthy."
            val transcript = SessionTranscript.Available(
                listOf(TranscriptMessage(prompt.speaker, prompt.text), TranscriptMessage(TranscriptMessage.Speaker.HERMES, reply)),
            )
            val gateway = ReplayGateway(canResume = true, transcripts = mapOf(session.id to transcript))

            withRepository { repository ->
                val vm = ChatViewModel(gateway, config, repository)
                try {
                    vm.state.first { it.errorMessage != null || it.liveTurn?.interrupted == false }
                    gateway.emit(TurnEvent.TextDelta(session.id, turnId, "healthy", 12, cursor.epoch, firstSeq = firstSeq))

                    val recovered = vm.state.first { it.sessionId == session.id && it.liveTurn == null }
                    assertEquals(listOf(session.id), gateway.transcriptRequests)
                    assertEquals(listOf(prompt.text, reply), recovered.messages.map { it.text })
                } finally {
                    vm.viewModelScope.coroutineContext.job.cancelAndJoin()
                }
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

    @Test
    fun handoffSwitchResumesAndCachesChatOnTheConfirmedProfile() = runTest {
        val otherProfile = GatewayProfile("other", "Other", "https://other.example")
        val settings = FakeMobileConfigStore(initialProfiles = listOf(profile, otherProfile))
        val delegate = FakeMobileGateway(
            transcripts = mutableMapOf(
                session.id to SessionTranscript.Available(
                    listOf(TranscriptMessage(TranscriptMessage.Speaker.USER, prompt.text)),
                ),
            ),
        )
        var resumedProfile: String? = null
        val gateway = object : MobileGateway by delegate {
            override suspend fun resumeSession(sessionId: String) {
                resumedProfile = currentCoroutineContext()[GatewayProfileScope]?.profileId
                delegate._events.emit(TurnEvent.TextDelta(sessionId, turnId, "Answer"))
            }
        }

        withRepository(settings) { repository ->
            val vm = ChatViewModel(gateway, settings, repository)
            try {
                vm.state.first { !it.loadingSession }
                vm.handleIncomingHandoff(session.id, otherProfile.id)
                vm.state.first { it.handoffProfilePrompt != null }
                vm.confirmProfileSwitchAndOpen()

                val resumed = vm.state.first {
                    it.sessionId == session.id && it.liveTurn?.streamingText == "Answer"
                }
                assertEquals(otherProfile.id, resumedProfile)
                assertEquals(listOf(prompt.text), resumed.messages.map { it.text })
                assertEquals(session.id, repository.activeChat(otherProfile.id)?.session?.id)
                assertNull(repository.activeChat(profile.id))
            } finally {
                vm.viewModelScope.coroutineContext.job.cancelAndJoin()
            }
        }
    }

    @Test
    fun notificationTapOpensPersistedChatImmediatelyAndRejectsOtherProfileDestination() = runTest {
        val otherProfile = GatewayProfile("other", "Other", "https://other.example")
        val targetSession = SessionSummary("session-notify", "Notify chat", 10L, "Cached reply")
        val cachedMessages = listOf(
            CachedMessage(TranscriptMessage.Speaker.USER, "Check disk"),
            CachedMessage(TranscriptMessage.Speaker.HERMES, "Cached reply"),
        )
        val refreshedReply = "Refreshed reply"
        val delegate = FakeMobileGateway(
            transcripts = mutableMapOf(
                targetSession.id to SessionTranscript.Available(
                    listOf(
                        TranscriptMessage(TranscriptMessage.Speaker.USER, "Check disk"),
                        TranscriptMessage(TranscriptMessage.Speaker.HERMES, refreshedReply),
                    ),
                ),
            ),
        )
        val releaseTranscript = CompletableDeferred<Unit>()
        val gateway = ReplayGateway(
            canResume = false,
            delegate = delegate,
            onGetTranscript = { releaseTranscript.await() },
        )

        withRepository { repository ->
            repository.saveChat(profile.id, targetSession, CachedHistory(cachedMessages))
            val vm = ChatViewModel(gateway, config, repository)
            try {
                vm.state.first { !it.loadingSession }

                assertFalse(
                    vm.openNotification(
                        ChatDestination(ChatGateway(otherProfile.id, otherProfile.gatewayUrl, false), targetSession.id),
                    ),
                )
                assertNull(vm.state.value.sessionId)

                val opened = vm.openNotification(
                    ChatDestination(ChatGateway(profile.id, profile.gatewayUrl, false), targetSession.id),
                )
                assertTrue(opened)
                val cachedState = vm.state.first { it.sessionId == targetSession.id && it.messages.size == 2 }
                assertTrue(cachedState.showingCached)
                assertEquals(listOf("Check disk", "Cached reply"), cachedState.messages.map { it.text })

                releaseTranscript.complete(Unit)
                val refreshed = vm.state.first {
                    it.messages.lastOrNull()?.text == refreshedReply && !it.showingCached
                }
                assertEquals(listOf(targetSession.id), gateway.transcriptRequests)
                assertEquals(listOf("Check disk", refreshedReply), refreshed.messages.map { it.text })
                assertEquals(targetSession.id, repository.activeChat(profile.id)?.session?.id)
            } finally {
                vm.viewModelScope.coroutineContext.job.cancelAndJoin()
            }
        }
    }

    @Test
    fun backgroundTurnPersistsCompletedReplyAndPostsRedactedNotification() = runTest {
        val notifications = PersistenceTestNotifications()
        val delegate = FakeMobileGateway()
        val gateway = object : MobileGateway by delegate {
            private val _deliveries = MutableSharedFlow<TurnEventDelivery>(extraBufferCapacity = 32)
            override fun eventsFor(profile: GatewayProfileScope): Flow<TurnEventDelivery> = _deliveries.asSharedFlow()
            override fun notificationRedactor(): (String) -> String = { Redaction.redact(it) }
            suspend fun emit(event: TurnEvent) {
                delegate._events.emit(event)
                _deliveries.emit(TurnEventDelivery(event))
            }
        }

        withRepository { repository ->
            val vm = ChatViewModel(gateway, config, repository, notifications)
            try {
                vm.state.first { !it.loadingSession }
                vm.sendPrompt("Check containers")
                vm.state.first { it.liveTurn?.turnId == "turn-1" }

                val request = ApprovalRequest(
                    requestId = "req-bg",
                    sessionId = "session-1",
                    turnId = "turn-1",
                    toolName = "terminal",
                    summary = "Bearer secret-token",
                    argumentsJson = "{}",
                    actionable = true,
                )
                gateway.emit(TurnEvent.ApprovalRequested("session-1", "turn-1", request))
                vm.state.first { it.liveTurn?.pendingApproval?.requestId == "req-bg" }
                assertEquals(listOf(request to "Bearer ***"), notifications.approvals)

                val job = vm.respondToApprovalFromNotification("req-bg", ApprovalDecision.ALLOW_ONCE)
                assertNotNull(job)
                job!!.join()
                gateway.emit(TurnEvent.TextDelta("session-1", "turn-1", "All healthy ", seq = 1L, replayEpoch = "ep-1"))
                gateway.emit(TurnEvent.TurnCompleted("session-1", "turn-1", "Bearer secret-token ok", seq = 2L, replayEpoch = "ep-1"))

                val completed = vm.state.first { it.liveTurn == null && it.messages.size == 2 }
                assertEquals("Bearer secret-token ok", completed.messages.last().text)
                assertEquals("Bearer secret-token ok", repository.latestReply(profile.id).first { it != null })
                awaitNotification { notifications.results.isNotEmpty() }
                assertEquals(listOf(TurnResult.Reply("Bearer *** ok")), notifications.results)
                assertEquals(1, notifications.destinations.size)
                assertEquals("session-1", notifications.destinations.single().sessionId)
            } finally {
                vm.viewModelScope.coroutineContext.job.cancelAndJoin()
            }
        }
    }

    @Test
    fun permanentDisconnectStopsNotificationWhileKeepingInterruptedCheckpointForResume() = runTest {
        val notifications = PersistenceTestNotifications()
        val delegate = FakeMobileGateway()
        val gateway = object : MobileGateway by delegate {
            private val _deliveries = MutableSharedFlow<TurnEventDelivery>(extraBufferCapacity = 32)
            override fun eventsFor(profile: GatewayProfileScope): Flow<TurnEventDelivery> = _deliveries.asSharedFlow()
            override fun isConnected(): Boolean = delegate._connectionState.value is ConnectionState.Connected
            suspend fun emit(event: TurnEvent) {
                delegate._events.emit(event)
                _deliveries.emit(TurnEventDelivery(event))
            }
        }

        withRepository { repository ->
            val vm = ChatViewModel(gateway, config, repository, notifications)
            try {
                vm.state.first { !it.loadingSession }
                vm.sendPrompt("Check status")
                vm.state.first { it.liveTurn?.turnId == "turn-1" }

                gateway.emit(TurnEvent.TextDelta("session-1", "turn-1", "All services ", seq = 7L, replayEpoch = "epoch-1"))
                vm.state.first { it.liveTurn?.streamingText == "All services " }
                withContext(Dispatchers.Default) {
                    withTimeout(5_000) {
                        while (repository.history(profile.id, "session-1")?.unfinishedTurn?.partialText != "All services ") {
                            delay(10)
                        }
                    }
                }

                delegate._connectionState.value = ConnectionState.Disconnected
                val interrupted = vm.state.first { it.liveTurn?.interrupted == true }
                awaitNotification { notifications.results.isNotEmpty() }
                assertEquals("All services ", interrupted.liveTurn?.streamingText)
                assertEquals(listOf(TurnResult.Failed), notifications.results)

                val saved = repository.history(profile.id, "session-1")
                assertEquals(UnfinishedTurn("turn-1", TurnCursor(7L, "epoch-1"), "All services "), saved?.unfinishedTurn)
            } finally {
                vm.viewModelScope.coroutineContext.job.cancelAndJoin()
            }
        }
    }

    private class PersistenceTestNotifications : ChatTurnNotifications {
        val destinations = mutableListOf<ChatDestination>()
        val approvals = mutableListOf<Pair<ApprovalRequest?, String>>()
        val results = mutableListOf<TurnResult>()
        override fun started() = Unit
        override fun sessionReady(destination: ChatDestination) { destinations += destination }
        override fun approvalChanged(approval: ApprovalRequest?, safeSummary: String) { approvals += approval to safeSummary }
        override fun finished(result: TurnResult) { results += result }
    }

    /**
     * The view model saves the chat to Room before it posts the turn result. Room finishes the
     * write on its own thread, so the view model resumes on the test dispatcher only after that
     * thread hands control back. advanceUntilIdle alone can return before that happens.
     */
    private suspend fun TestScope.awaitNotification(condition: () -> Boolean) {
        // Real-time deadline: withTimeout would use the test scheduler's virtual clock.
        val deadline = System.nanoTime() + 5_000_000_000L
        while (true) {
            testScheduler.advanceUntilIdle()
            if (condition()) return
            check(System.nanoTime() < deadline) { "Notification was not posted within 5 seconds" }
            withContext(Dispatchers.Default) { delay(10) }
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

    private suspend fun withRepository(
        settings: FakeMobileConfigStore = config,
        block: suspend (RoomChatHistoryRepository) -> Unit,
    ) {
        val database = Room.databaseBuilder(context, ChatHistoryDatabase::class.java, DATABASE_NAME).build()
        try {
            block(RoomChatHistoryRepository(database, settings))
        } finally {
            database.close()
        }
    }

    /** The gateway answered the prompt with an RPC error: it was not admitted and the socket is fine. */
    @Test
    fun promptTheGatewayRefusedFailsWithRetryAndStaysOnline() = runTest {
        val delegate = FakeMobileGateway(submitFailure = GatewayException.Refused(4001, "RPC error 4001: invalid_params"))
        val gateway = ReplayGateway(canResume = true, delegate = delegate)

        withRepository { repository ->
            val vm = ChatViewModel(gateway, config, repository)
            try {
                vm.state.first { !it.loadingSession }
                vm.sendPrompt("what time is it?")

                val failed = vm.state.first { it.errorMessage != null }
                assertEquals("RPC error 4001: invalid_params", failed.errorMessage)
                assertFalse(failed.offline)
                assertNull(failed.liveTurn)
                assertEquals("what time is it?", failed.lastFailedPrompt)
            } finally {
                vm.viewModelScope.coroutineContext.job.cancelAndJoin()
            }
        }
    }

    /** Hermes 1.0.8 cancelled prompt.submit before starting a turn: stay online, do not interrupt, allow next send. */
    @Test
    fun promptCancelledBeforeTurnStaysOnlineWithoutCancelOrRetryAndAllowsNextSend() = runTest {
        val reason = "The gateway cancelled the prompt before starting a turn"
        val delegate = FakeMobileGateway(submitFailure = GatewayException.PromptCancelled(reason))
        val gateway = ReplayGateway(canResume = true, delegate = delegate)

        withRepository { repository ->
            val vm = ChatViewModel(gateway, config, repository)
            try {
                vm.state.first { !it.loadingSession }
                vm.sendPrompt("resume goal")

                val cancelled = vm.state.first { it.errorMessage != null }
                assertEquals(reason, cancelled.errorMessage)
                assertFalse(cancelled.offline)
                assertFalse(cancelled.showingCached)
                assertFalse(cancelled.submitting)
                assertNull(cancelled.liveTurn)
                assertNull(cancelled.lastFailedPrompt)
                assertTrue(delegate.cancelledSessions.isEmpty())

                // Next prompt submits normally once the cancellation is settled.
                delegate.submitFailure = null
                vm.sendPrompt("try again")
                val nextTurn = vm.state.first { it.liveTurn?.turnId == "turn-1" }
                assertFalse(nextTurn.offline)
                assertNull(nextTurn.errorMessage)
                gateway.emit(TurnEvent.TurnCompleted("session-1", "turn-1", "ok", seq = 1L, replayEpoch = "ep-1"))
                val done = vm.state.first { it.liveTurn == null && it.messages.lastOrNull()?.text == "ok" }
                assertEquals(1, delegate.submittedPrompts.size)
                assertEquals("try again", delegate.submittedPrompts.single().second)
                assertFalse(done.offline)
                assertTrue(delegate.cancelledSessions.isEmpty())
            } finally {
                vm.viewModelScope.coroutineContext.job.cancelAndJoin()
            }
        }
    }

    /** A plain GatewayException after submit may have started a turn: keep unknown-submission recovery and never replay. */
    @Test
    fun unknownPromptSubmissionFailureStillMarksOfflineWithoutReplay() = runTest {
        val reason = "The gateway accepted the prompt but started no turn"
        val delegate = FakeMobileGateway(submitFailure = GatewayException(reason))
        val gateway = ReplayGateway(canResume = true, delegate = delegate)

        withRepository { repository ->
            val vm = ChatViewModel(gateway, config, repository)
            try {
                vm.state.first { !it.loadingSession }
                vm.sendPrompt("maybe submitted")

                val failed = vm.state.first { it.errorMessage != null }
                assertEquals(reason, failed.errorMessage)
                assertTrue(failed.offline)
                assertEquals(true, failed.liveTurn?.interrupted)
                assertNull(failed.lastFailedPrompt)
                assertTrue(delegate.submittedPrompts.isEmpty())
            } finally {
                vm.viewModelScope.coroutineContext.job.cancelAndJoin()
            }
        }
    }

    @Test
    fun eventsTheAppDoesNotShowKeepTheStreamLiveThroughALongTurn() = runTest {
        // The numbering of contract/v1/rpc/turn-long.jsonl: the gateway numbers session.info,
        // agent.step, thinking.delta and session.usage too, and the transport passes them on as Progress.
        val gateway = ReplayGateway(canResume = true)

        withRepository { repository ->
            val vm = ChatViewModel(gateway, config, repository)
            try {
                vm.state.first { !it.loadingSession }
                vm.sendPrompt("Write a 600 word story about a lighthouse keeper.")
                vm.state.first { it.liveTurn?.turnId == "turn-1" }

                gateway.emit(TurnEvent.TurnStarted("session-1", "turn-1", seq = 2L, replayEpoch = "ep-1"))
                val thinking = vm.state.first { it.liveTurn?.statusLine == "Thinking..." }
                assertEquals(TurnPhase.THINKING, thinking.liveTurn?.phase)
                for (seq in 3L..8L) gateway.emit(TurnEvent.Progress("session-1", "turn-1", seq, "ep-1"))
                gateway.emit(TurnEvent.ToolStarted("session-1", "turn-1", "call-1", "todo", null, seq = 9L, replayEpoch = "ep-1"))
                gateway.emit(TurnEvent.ToolFinished("session-1", "turn-1", "call-1", "todo", true, null, seq = 10L, replayEpoch = "ep-1"))
                for (seq in 11L..14L) gateway.emit(TurnEvent.Progress("session-1", "turn-1", seq, "ep-1"))
                val words = (1..40).map { "word$it " }
                words.forEachIndexed { i, word ->
                    gateway.emit(TurnEvent.TextDelta("session-1", "turn-1", word, seq = 15L + i, replayEpoch = "ep-1"))
                }
                val streamed = vm.state.first { it.liveTurn?.streamingText == words.joinToString("") }
                assertEquals(TurnPhase.RESPONDING, streamed.liveTurn?.phase)
                assertFalse(streamed.liveTurn!!.interrupted)
                gateway.emit(TurnEvent.Progress("session-1", "turn-1", 55L, "ep-1"))
                gateway.emit(TurnEvent.TurnCompleted("session-1", "turn-1", words.joinToString("").trim(), seq = 56L, replayEpoch = "ep-1"))

                val done = vm.state.first { it.liveTurn == null && it.messages.size == 2 }
                assertEquals(words.joinToString("").trim(), done.messages.last().text)
                assertEquals(emptyList<String>(), gateway.transcriptRequests)
                assertEquals(0, gateway.resumeRequests.size)
            } finally {
                vm.viewModelScope.coroutineContext.job.cancelAndJoin()
            }
        }
    }

    private class ReplayGateway(
        private val canResume: Boolean,
        transcripts: Map<String, SessionTranscript> = emptyMap(),
        private val delegate: FakeMobileGateway = FakeMobileGateway(transcripts = transcripts.toMutableMap()),
        private val onResume: suspend () -> Unit = {},
        private val onGetTranscript: suspend () -> Unit = {},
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
            onGetTranscript()
            return delegate.getTranscript(sessionId)
        }
    }

    private companion object {
        const val DATABASE_NAME = "chat-restart-test.db"
    }
}
