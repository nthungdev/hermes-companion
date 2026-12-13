package com.hermes.mobile.data.history

import android.app.Application
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.hermes.mobile.data.GatewayProfile
import com.hermes.mobile.testing.FakeMobileConfigStore
import com.hermes.watch.protocol.SessionSummary
import com.hermes.watch.protocol.SessionTranscript
import com.hermes.watch.protocol.TranscriptMessage
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class RoomChatHistoryRepositoryTest {
    private val first = GatewayProfile("first", "First", "https://first.example")
    private val second = GatewayProfile("second", "Second", "https://second.example")
    private val config = FakeMobileConfigStore(initialProfiles = listOf(first, second))
    private lateinit var database: ChatHistoryDatabase
    private lateinit var repository: RoomChatHistoryRepository

    @Before
    fun setUp() {
        database = Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext(),
            ChatHistoryDatabase::class.java,
        ).build()
        repository = RoomChatHistoryRepository(database, config) { 100L }
    }

    @After
    fun tearDown() {
        database.close()
    }

    @Test
    fun sameSessionIdKeepsIndependentHistoryAndSelectionForEachProfile() = runTest {
        val firstSession = SessionSummary("shared", "First chat", 1L, "First preview")
        val secondSession = firstSession.copy(title = "Second chat", preview = "Second preview")
        val firstHistory = reply("First reply")
        val secondHistory = reply("Second reply")
        repository.openChat(first.id, firstSession)
        repository.saveChat(first.id, firstSession, firstHistory)
        repository.openChat(second.id, secondSession)
        repository.saveChat(second.id, secondSession, secondHistory)

        assertEquals(listOf(firstSession), repository.sessions(first.id).first())
        assertEquals(listOf(secondSession), repository.sessions(second.id).first())
        assertEquals(CachedChat(firstSession, firstHistory), repository.activeChat(first.id))
        assertEquals(CachedChat(secondSession, secondHistory), repository.activeChat(second.id))
        assertEquals("First reply", repository.latestReply(first.id).first())
        assertEquals("Second reply", repository.latestReply(second.id).first())

        repository.clearActiveChat(first.id)

        assertNull(repository.activeChat(first.id))
        assertEquals(firstHistory, repository.history(first.id, firstSession.id))
        assertEquals(CachedChat(secondSession, secondHistory), repository.activeChat(second.id))
    }

    @Test
    fun latestReplyDetailsNamesTheChatAndTimeOfTheNewestReplyPerProfile() = runTest {
        val older = SessionSummary("older", "Older", 1L, null)
        val newer = SessionSummary("newer", "Newer", 2L, null)
        assertNull(repository.latestReplyDetails(first.id).first())

        repository.saveChat(first.id, older, reply("Older reply"))
        assertEquals(LatestReply("older", "Older reply", 100L), repository.latestReplyDetails(first.id).first())

        repository.saveChat(first.id, newer, reply("Newer reply"))
        assertEquals(LatestReply("newer", "Newer reply", 100L), repository.latestReplyDetails(first.id).first())
        assertNull(repository.latestReplyDetails(second.id).first())
    }

    @Test
    fun purgesDeletedProfileHistoryAndIgnoresLateWritesForThatProfile() = runTest {
        val session = SessionSummary("shared", "Chat", 1L, null)
        val removedHistory = reply("Removed reply")
        val retainedHistory = reply("Retained reply")
        repository.openChat(first.id, session)
        repository.saveChat(first.id, session, removedHistory)
        repository.openChat(second.id, session)
        repository.saveChat(second.id, session, retainedHistory)

        config.deleteProfile(first.id)
        repository.purgeDeletedProfiles()
        repository.saveChat(first.id, session, removedHistory)
        repository.cacheSessions(first.id, listOf(session))

        assertEquals(emptyList<SessionSummary>(), repository.sessions(first.id).first())
        assertNull(repository.history(first.id, session.id))
        assertNull(repository.activeChat(first.id))
        assertNull(repository.latestReply(first.id).first())
        assertEquals(CachedChat(session, retainedHistory), repository.activeChat(second.id))
        assertEquals(listOf(session), repository.sessions(second.id).first())
        assertEquals("Retained reply", repository.latestReply(second.id).first())

        config.saveProfile(first, token = null, activate = false)
        repository.cacheSessions(first.id, listOf(session))

        assertNull(repository.activeChat(first.id))
    }

    @Test
    fun keepsOnlyTheFiftyMostRecentlyActiveSessionsForEachProfile() = runTest {
        val sessions = (1..51).map { SessionSummary("session-$it", null, it.toLong(), null) }
        val oldest = sessions.first()
        val cachedReply = reply("Cached reply")
        val otherReply = reply("Other profile reply")
        repository.saveChat(first.id, oldest, cachedReply)
        repository.saveChat(second.id, oldest, otherReply)
        val nextOldest = sessions[1]
        repository.cacheTranscript(
            first.id,
            nextOldest,
            SessionTranscript.Available(listOf(TranscriptMessage(TranscriptMessage.Speaker.HERMES, "Evict me"))),
        )

        repository.cacheSessions(first.id, sessions)

        val recent = sessions.drop(2).asReversed()
        assertEquals(listOf(oldest) + recent, repository.sessions(first.id).first())
        assertNull(repository.history(first.id, nextOldest.id))
        assertEquals(cachedReply, repository.history(first.id, oldest.id))
        assertEquals(listOf(oldest), repository.sessions(second.id).first())
        assertEquals(otherReply, repository.history(second.id, oldest.id))

        // A session with newer activity displaces the oldest untouched session.
        val newest = SessionSummary("newest", null, 101L, null)
        repository.cacheSessions(first.id, listOf(newest))

        assertEquals(listOf(newest, oldest) + recent.dropLast(1), repository.sessions(first.id).first())
    }

    @Test
    fun purgeDeletedProfilesClearsAllRowsWhenZeroProfilesRemain() = runTest {
        val firstSession = SessionSummary("s1", "First chat", 1L, null)
        val secondSession = SessionSummary("s2", "Second chat", 2L, null)
        repository.openChat(first.id, firstSession)
        repository.saveChat(first.id, firstSession, reply("First reply"))
        repository.openChat(second.id, secondSession)
        repository.saveChat(second.id, secondSession, reply("Second reply"))

        config.deleteProfile(first.id)
        config.deleteProfile(second.id)
        repository.purgeDeletedProfiles()

        assertEquals(emptyList<SessionSummary>(), repository.sessions(first.id).first())
        assertEquals(emptyList<SessionSummary>(), repository.sessions(second.id).first())
        assertNull(repository.activeChat(first.id))
        assertNull(repository.activeChat(second.id))
        assertNull(repository.history(first.id, firstSession.id))
        assertNull(repository.history(second.id, secondSession.id))
        assertNull(repository.latestReply(first.id).first())
        assertNull(repository.latestReply(second.id).first())

        config.saveProfile(first, token = null, activate = true)
        assertEquals(emptyList<SessionSummary>(), repository.sessions(first.id).first())
        assertNull(repository.activeChat(first.id))
        assertNull(repository.history(first.id, firstSession.id))
    }

    @Test
    fun reconcileHistoryPreservesRepeatedSecondUserPromptWhenRemoteContainsOnlyFirstTurn() = runTest {
        val prompt = CachedMessage(TranscriptMessage.Speaker.USER, "Check status")
        val firstReply = CachedMessage(TranscriptMessage.Speaker.HERMES, "All systems operational")
        val local = CachedHistory(messages = listOf(prompt, firstReply, prompt))
        val remote = CachedHistory(
            messages = listOf(prompt, firstReply),
            hasOlderMessages = false,
        )

        val reconciled = reconcileHistory(local, remote, locallyUpdated = true)

        assertEquals(ReconciledHistory(local, locallyUpdated = true), reconciled)

        val session = SessionSummary("repeat-prompt", "Repeat prompt", 10L, null)
        repository.openChat(first.id, session)
        repository.saveChat(first.id, session, local)
        val cached = repository.cacheTranscript(
            first.id,
            session,
            SessionTranscript.Available(
                messages = listOf(
                    TranscriptMessage(TranscriptMessage.Speaker.USER, prompt.text),
                    TranscriptMessage(TranscriptMessage.Speaker.HERMES, firstReply.text),
                ),
                hasOlderMessages = false,
            ),
        )

        assertEquals(local, cached)
        assertEquals(local, repository.history(first.id, session.id))
    }

    @Test
    fun treatsCorruptStoredHistoryAsMissingAndRecoversOnNextTranscript() = runTest {
        val session = SessionSummary("corrupt", "Corrupt", 1L, null)
        database.history().putSessions(
            listOf(CachedSessionEntity(first.id, session.id, "Corrupt", 1L, null, 1L, history = "{not json")),
        )
        database.history().putActiveChat(ActiveChatEntity(first.id, session.id))

        assertNull(repository.history(first.id, session.id))
        assertEquals(CachedChat(session.copy(preview = null), null), repository.activeChat(first.id))
        assertNull(repository.openChat(first.id, session)?.history)

        val remote = SessionTranscript.Available(
            listOf(TranscriptMessage(TranscriptMessage.Speaker.HERMES, "Fresh")),
            hasOlderMessages = false,
        )
        val cached = repository.cacheTranscript(first.id, session, remote)

        assertEquals(reply("Fresh"), cached)
        assertEquals(cached, repository.history(first.id, session.id))
    }

    private fun reply(text: String) = CachedHistory(
        messages = listOf(CachedMessage(TranscriptMessage.Speaker.HERMES, text)),
    )
}
