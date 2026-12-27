package com.hermes.mobile.ui

import com.hermes.mobile.data.GatewayProfile
import com.hermes.mobile.data.GatewayProfileScope
import com.hermes.mobile.data.MobileGateway
import com.hermes.mobile.data.history.CachedChat
import com.hermes.mobile.data.history.CachedHistory
import com.hermes.mobile.data.history.ChatHistoryRepository
import com.hermes.mobile.data.history.LatestReply
import com.hermes.mobile.testing.FakeMobileConfigStore
import com.hermes.mobile.testing.FakeMobileGateway
import com.hermes.mobile.ui.chat.ChatViewModel
import com.hermes.watch.protocol.SessionSummary
import com.hermes.watch.protocol.SessionTranscript
import com.hermes.watch.protocol.TurnEvent
import com.hermes.watch.protocol.TurnEventDelivery
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.job
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import androidx.lifecycle.viewModelScope
import java.util.concurrent.atomic.AtomicInteger

@OptIn(ExperimentalCoroutinesApi::class)
class ChatViewModelStreamingCheckpointTest {
    private val profile = GatewayProfile("p1", "Primary", "https://hermes.example")
    private val config = FakeMobileConfigStore(initialProfiles = listOf(profile))

    @Before
    fun setUp() {
        Dispatchers.setMain(StandardTestDispatcher())
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun rapidTextDeltasCoalesceHistoryWritesAndStillPersistFinalMessage() = runTest {
        val delegate = FakeMobileGateway()
        val deliveries = MutableSharedFlow<TurnEventDelivery>(extraBufferCapacity = 512)
        val gateway = object : MobileGateway by delegate {
            override fun eventsFor(profile: GatewayProfileScope): Flow<TurnEventDelivery> = deliveries.asSharedFlow()
        }
        val history = CountingHistoryRepository()
        val vm = ChatViewModel(gateway, config, history)
        try {
            vm.state.first { !it.loadingSession }
            vm.sendPrompt("Stream a long answer")
            vm.state.first { it.liveTurn?.turnId == "turn-1" }

            val writesBeforeStream = history.saveCount.get()
            val chunks = (1..200).map { "tok$it " }
            chunks.forEachIndexed { idx, chunk ->
                deliveries.emit(TurnEventDelivery(TurnEvent.TextDelta("session-1", "turn-1", chunk, seq = idx + 1L, replayEpoch = "ep-1")))
            }
            val expectedText = chunks.joinToString("")
            vm.state.first { it.liveTurn?.streamingText == expectedText }

            deliveries.emit(
                TurnEventDelivery(
                    TurnEvent.TurnCompleted("session-1", "turn-1", expectedText.trim(), seq = 201L, replayEpoch = "ep-1"),
                ),
            )
            val completed = vm.state.first { it.liveTurn == null && it.messages.size == 2 }
            assertEquals(expectedText.trim(), completed.messages.last().text)

            val writesDuringAndAfterStream = history.saveCount.get() - writesBeforeStream
            assertTrue(
                "Expected coalesced streaming writes (<= 10), got $writesDuringAndAfterStream for 200 deltas",
                writesDuringAndAfterStream <= 10,
            )
            assertEquals(expectedText.trim(), history.lastSaved?.messages?.lastOrNull()?.text)
            assertEquals(null, history.lastSaved?.unfinishedTurn)
        } finally {
            vm.viewModelScope.coroutineContext.job.cancelAndJoin()
        }
    }

    @Test
    fun inFlightStreamingCheckpointCompletesWithoutAbortingOnTurnCompletion() = runTest {
        val delegate = FakeMobileGateway()
        val deliveries = MutableSharedFlow<TurnEventDelivery>(extraBufferCapacity = 64)
        val gateway = object : MobileGateway by delegate {
            override fun eventsFor(profile: GatewayProfileScope): Flow<TurnEventDelivery> = deliveries.asSharedFlow()
        }
        val firstCheckpointStarted = CompletableDeferred<Unit>()
        val allowCheckpointFinish = CompletableDeferred<Unit>()
        val history = CountingHistoryRepository(
            onSave = { snapshot ->
                if (snapshot.unfinishedTurn?.partialText == "part1 " && !firstCheckpointStarted.isCompleted) {
                    firstCheckpointStarted.complete(Unit)
                    allowCheckpointFinish.await()
                }
            },
        )
        val vm = ChatViewModel(gateway, config, history)
        try {
            vm.state.first { !it.loadingSession }
            vm.sendPrompt("Check in-flight write")
            vm.state.first { it.liveTurn?.turnId == "turn-1" }

            deliveries.emit(TurnEventDelivery(TurnEvent.TextDelta("session-1", "turn-1", "part1 ", seq = 1L, replayEpoch = "ep-1")))
            firstCheckpointStarted.await()

            // A terminal event arrives while the streaming checkpoint write is in flight.
            deliveries.emit(
                TurnEventDelivery(TurnEvent.TurnCompleted("session-1", "turn-1", "part1 part2", seq = 2L, replayEpoch = "ep-1")),
            )
            allowCheckpointFinish.complete(Unit)

            val completed = vm.state.first { it.liveTurn == null && it.messages.size == 2 }
            assertEquals("part1 part2", completed.messages.last().text)
            assertEquals(0, history.cancelledSaves.get())
            assertEquals("part1 part2", history.lastSaved?.messages?.lastOrNull()?.text)
            assertEquals(null, history.lastSaved?.unfinishedTurn)
        } finally {
            vm.viewModelScope.coroutineContext.job.cancelAndJoin()
        }
    }

    private class CountingHistoryRepository(
        private val onSave: suspend (CachedHistory) -> Unit = {},
    ) : ChatHistoryRepository {
        val saveCount = AtomicInteger(0)
        val cancelledSaves = AtomicInteger(0)
        @Volatile var lastSaved: CachedHistory? = null

        override fun sessions(profileId: String): Flow<List<SessionSummary>> = flowOf(emptyList())
        override fun latestReply(profileId: String): Flow<String?> = flowOf(null)
        override fun latestReplyDetails(profileId: String): Flow<LatestReply?> = flowOf(null)
        override suspend fun cacheSessions(profileId: String, sessions: List<SessionSummary>) = Unit
        override suspend fun openChat(profileId: String, session: SessionSummary): CachedChat? = CachedChat(session, null)
        override suspend fun activeChat(profileId: String): CachedChat? = null
        override suspend fun clearActiveChat(profileId: String) = Unit
        override suspend fun history(profileId: String, sessionId: String): CachedHistory? = lastSaved
        override suspend fun cacheTranscript(
            profileId: String,
            session: SessionSummary,
            transcript: SessionTranscript.Available,
            recoveredLocal: CachedHistory?,
        ): CachedHistory = CachedHistory()

        override suspend fun saveChat(profileId: String, session: SessionSummary, history: CachedHistory) {
            try {
                onSave(history)
            } catch (e: kotlinx.coroutines.CancellationException) {
                cancelledSaves.incrementAndGet()
                throw e
            }
            saveCount.incrementAndGet()
            lastSaved = history
        }
    }
}
