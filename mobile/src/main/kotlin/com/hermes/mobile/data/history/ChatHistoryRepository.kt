package com.hermes.mobile.data.history

import androidx.room.withTransaction
import com.hermes.mobile.data.MobileConfigRepository
import com.hermes.watch.protocol.SessionSummary
import com.hermes.watch.protocol.SessionTranscript
import com.hermes.watch.protocol.ToolStatus
import com.hermes.watch.protocol.TranscriptMessage
import com.hermes.watch.protocol.TurnCursor
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

interface ChatHistoryReader {
    fun sessions(profileId: String): Flow<List<SessionSummary>>
    fun latestReply(profileId: String): Flow<String?>
}

interface ChatHistoryRepository : ChatHistoryReader {
    suspend fun cacheSessions(profileId: String, sessions: List<SessionSummary>)
    suspend fun openChat(profileId: String, session: SessionSummary): CachedChat?
    suspend fun activeChat(profileId: String): CachedChat?
    suspend fun clearActiveChat(profileId: String)
    suspend fun history(profileId: String, sessionId: String): CachedHistory?
    suspend fun cacheTranscript(profileId: String, session: SessionSummary, transcript: SessionTranscript.Available): CachedHistory
    suspend fun saveChat(profileId: String, session: SessionSummary, history: CachedHistory)
}

data class CachedChat(val session: SessionSummary, val history: CachedHistory?)

@Serializable
data class CachedHistory(
    val messages: List<CachedMessage> = emptyList(),
    val hasOlderMessages: Boolean = false,
    val unfinishedTurn: UnfinishedTurn? = null,
    val locallyUpdated: Boolean = false,
)

@Serializable
data class CachedMessage(
    val speaker: TranscriptMessage.Speaker,
    val text: String,
    val tools: List<ToolStatus> = emptyList(),
    val interrupted: Boolean = false,
)

@Serializable
data class UnfinishedTurn(
    val turnId: String?,
    val cursor: TurnCursor? = null,
    val partialText: String = "",
    val tools: List<ToolStatus> = emptyList(),
)

internal class RoomChatHistoryRepository(
    private val database: ChatHistoryDatabase,
    private val configStore: MobileConfigRepository,
    private val now: () -> Long = System::currentTimeMillis,
) : ChatHistoryRepository {
    private val dao = database.history()
    private val json = Json { ignoreUnknownKeys = true }

    override fun sessions(profileId: String): Flow<List<SessionSummary>> =
        dao.sessions(profileId).distinctUntilChanged()

    override fun latestReply(profileId: String): Flow<String?> =
        dao.latestReply(profileId).distinctUntilChanged()

    override suspend fun cacheSessions(profileId: String, sessions: List<SessionSummary>) {
        database.withTransaction {
            if (!profileExists(profileId)) return@withTransaction
            dao.putSessions(sessions.map { session -> sessionRow(profileId, session) })
            dao.evictSessions(profileId, SESSION_LIMIT)
        }
    }

    override suspend fun activeChat(profileId: String): CachedChat? = database.withTransaction {
        val id = dao.activeChatId(profileId) ?: return@withTransaction null
        val row = dao.session(profileId, id)
        CachedChat(row?.summary() ?: SessionSummary(id, null, null, null), row?.decodeHistory())
    }

    override suspend fun openChat(profileId: String, session: SessionSummary): CachedChat? =
        database.withTransaction {
            if (!profileExists(profileId)) return@withTransaction null
            val row = sessionRow(profileId, session, activityAt = now())
            dao.putSessions(listOf(row))
            dao.putActiveChat(ActiveChatEntity(profileId, session.id))
            dao.evictSessions(profileId, SESSION_LIMIT)
            CachedChat(row.summary(), row.decodeHistory())
        }

    override suspend fun clearActiveChat(profileId: String) {
        dao.clearActiveChat(profileId)
    }

    override suspend fun history(profileId: String, sessionId: String): CachedHistory? =
        dao.session(profileId, sessionId)?.decodeHistory()

    override suspend fun cacheTranscript(
        profileId: String,
        session: SessionSummary,
        transcript: SessionTranscript.Available,
    ): CachedHistory = database.withTransaction {
        val remote = CachedHistory(
            transcript.messages.map { CachedMessage(it.speaker, it.text) },
            transcript.hasOlderMessages,
        )
        if (!profileExists(profileId)) return@withTransaction remote
        val row = sessionRow(profileId, session)
        val old = row.decodeHistory()
        val history = if (old == null) remote else reconcileHistory(old, remote)
        putHistory(row, old, history, replyAt = session.updatedAtEpochMs)
        dao.evictSessions(profileId, SESSION_LIMIT)
        history
    }

    override suspend fun saveChat(profileId: String, session: SessionSummary, history: CachedHistory) {
        database.withTransaction {
            if (!profileExists(profileId)) return@withTransaction
            val savedAt = now()
            val row = sessionRow(profileId, session, activityAt = savedAt)
            putHistory(row, row.decodeHistory(), history.copy(locallyUpdated = true), replyAt = savedAt)
            dao.evictSessions(profileId, SESSION_LIMIT)
        }
    }

    suspend fun deleteProfile(profileId: String) {
        database.withTransaction {
            dao.clearActiveChat(profileId)
            dao.deleteSessions(profileId)
        }
    }

    suspend fun purgeDeletedProfiles() {
        database.withTransaction {
            val ids = configStore.settings.first().profiles.map { it.id }
            dao.deleteOtherActiveChats(ids)
            dao.deleteOtherSessions(ids)
        }
    }

    private suspend fun profileExists(profileId: String): Boolean =
        configStore.settings.first().profiles.any { it.id == profileId }

    private suspend fun sessionRow(
        profileId: String,
        session: SessionSummary,
        activityAt: Long? = null,
    ): CachedSessionEntity {
        val old = dao.session(profileId, session.id)
            ?: CachedSessionEntity(profileId, session.id, null, null, null, null)
        return old.copy(
            title = session.title ?: old.title,
            updatedAtEpochMs = session.updatedAtEpochMs ?: old.updatedAtEpochMs,
            preview = session.preview ?: old.preview,
            lastActivityAt = listOfNotNull(activityAt, session.updatedAtEpochMs, old.lastActivityAt).maxOrNull(),
        )
    }

    private suspend fun putHistory(
        row: CachedSessionEntity,
        old: CachedHistory?,
        history: CachedHistory,
        replyAt: Long?,
    ) {
        val replies = history.completedReplies()
        dao.putSessions(listOf(row.copy(
            history = json.encodeToString(history),
            latestReply = replies.lastOrNull()?.text,
            latestReplyAt = if (replies == old?.completedReplies()) row.latestReplyAt else replyAt,
        )))
    }

    private fun CachedHistory.completedReplies() =
        messages.filter { it.speaker == TranscriptMessage.Speaker.HERMES && !it.interrupted }
            .map { it.copy(tools = emptyList()) }

    private fun CachedSessionEntity.decodeHistory(): CachedHistory? =
        history?.let { json.decodeFromString<CachedHistory>(it) }

    private fun CachedSessionEntity.summary() = SessionSummary(sessionId, title, updatedAtEpochMs, preview)

    companion object {
        const val SESSION_LIMIT = 50
    }
}

/** A gateway can omit an unfinished prompt or return a truncated transcript. */
internal fun reconcileHistory(local: CachedHistory, remote: CachedHistory): CachedHistory {
    if (local.unfinishedTurn != null) return local
    val lastUser = local.messages.indexOfLast { it.speaker == TranscriptMessage.Speaker.USER }
    if (lastUser < 0) return remote
    val localPrompt = local.messages[lastUser]
    val remoteUser = remote.messages.indexOfLast { it == localPrompt }
    if (local.locallyUpdated) {
        if (remoteUser < 0) return local
        val repeatedPrompt = local.messages.take(lastUser).any { it == localPrompt } ||
            remote.messages.take(remoteUser).any { it == localPrompt }
        if (repeatedPrompt) {
            val previousLocal = local.messages.getOrNull(lastUser - 1)?.copy(tools = emptyList())
            val previousRemote = remote.messages.getOrNull(remoteUser - 1)
            if (previousLocal != null && previousRemote != null && previousLocal != previousRemote) return local
        }
        val localReply = local.messages.drop(lastUser + 1)
        val remoteReply = remote.messages.drop(remoteUser + 1).takeWhile { it.speaker != TranscriptMessage.Speaker.USER }
        if (remoteReply.isEmpty() && localReply.isNotEmpty()) return local
    }
    // Preserve tool results for replies already cached by the chat.
    val matchingSuffix = remote.messages.asReversed().zip(local.messages.asReversed())
        .takeWhile { (server, cached) -> server == cached.copy(tools = emptyList()) }
        .map { (_, cached) -> cached }
    val messages = (remote.messages.dropLast(matchingSuffix.size) + matchingSuffix.reversed()).toMutableList()
    var localEnd = local.messages.size
    var remoteEnd = messages.size
    val promptIndices = local.messages.indices.filter { local.messages[it].speaker == TranscriptMessage.Speaker.USER }
    for (localStart in promptIndices.asReversed()) {
        val prompt = local.messages[localStart]
        val turn = local.messages.subList(localStart, localEnd)
        localEnd = localStart
        val remoteStart = (remoteEnd - 1 downTo 0).firstOrNull { messages[it] == prompt }
        if (remoteStart == null) {
            if (turn.any { it.interrupted }) messages.addAll(remoteEnd, turn)
            continue
        }
        val assistant = messages.getOrNull(remoteStart + 1)?.takeIf {
            remoteStart + 1 < remoteEnd && it.speaker == TranscriptMessage.Speaker.HERMES
        }
        if (assistant == null) {
            messages.addAll(remoteStart + 1, turn.filter { it.interrupted })
        }
        remoteEnd = remoteStart
    }
    return remote.copy(messages = messages)
}
