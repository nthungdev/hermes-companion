package com.hermes.mobile.data.history

import androidx.room.withTransaction
import com.hermes.mobile.data.MobileConfigRepository
import com.hermes.watch.protocol.SessionMutationReceipt
import com.hermes.watch.protocol.SessionSummary
import com.hermes.watch.protocol.SessionTranscript
import com.hermes.watch.protocol.ToolStatus
import com.hermes.watch.protocol.TranscriptMessage
import com.hermes.watch.protocol.TurnCursor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json

interface ChatHistoryReader {
    fun sessions(profileId: String): Flow<List<SessionSummary>>
    fun latestReply(profileId: String): Flow<String?>

    /** Latest completed reply with the chat that holds it and when it was stored. */
    fun latestReplyDetails(profileId: String): Flow<LatestReply?>
}

data class LatestReply(
    val sessionId: String,
    val text: String,
    val repliedAtEpochMs: Long?,
)

data class SessionMetadata(
    val sessionId: String,
    val projectId: String? = null,
    val archived: Boolean = false,
    val revision: Long? = null,
)

data class SearchableSessionEntry(
    val session: SessionSummary,
    val projectId: String? = null,
    val archived: Boolean = false,
    val revision: Long? = null,
    val messages: List<CachedMessage> = emptyList(),
)

interface ChatHistoryRepository : ChatHistoryReader {
    suspend fun cacheSessions(profileId: String, sessions: List<SessionSummary>)
    suspend fun openChat(profileId: String, session: SessionSummary): CachedChat?
    suspend fun activeChat(profileId: String): CachedChat?
    suspend fun clearActiveChat(profileId: String)
    suspend fun history(profileId: String, sessionId: String): CachedHistory?
    suspend fun cacheTranscript(
        profileId: String,
        session: SessionSummary,
        transcript: SessionTranscript.Available,
        recoveredLocal: CachedHistory? = null,
    ): CachedHistory
    suspend fun saveChat(profileId: String, session: SessionSummary, history: CachedHistory)

    /** Locally archived sessions created/tracked on this device for [profileId]. */
    fun archivedSessions(profileId: String): Flow<List<SessionSummary>> = flowOf(emptyList())

    /** Cached project, archive, and revision metadata keyed by sessionId within [profileId]. */
    fun sessionMetadata(profileId: String): Flow<Map<String, SessionMetadata>> = flowOf(emptyMap())

    /** Loaded cached session rows and message bodies for local search within [profileId]. */
    suspend fun cachedSearchEntries(profileId: String): List<SearchableSessionEntry> = emptyList()

    /** Records project membership returned by `projects.project_sessions` within [profileId]. */
    suspend fun assignProjectSessions(
        profileId: String,
        projectId: String,
        sessions: List<SessionSummary>,
    ) = Unit

    /** Applies a confirmed gateway [SessionMutationReceipt] to local history within [profileId]. */
    suspend fun applyMutationReceipt(
        profileId: String,
        receipt: SessionMutationReceipt,
    ): Boolean = false

    /** Stores a refreshed authoritative revision without mutating title or archive state. */
    suspend fun updateKnownRevision(
        profileId: String,
        sessionId: String,
        revision: Long,
    ): Boolean = false
}

data class CachedChat(val session: SessionSummary, val history: CachedHistory?)

@Serializable
data class CachedHistory(
    val messages: List<CachedMessage> = emptyList(),
    val hasOlderMessages: Boolean = false,
    val unfinishedTurn: UnfinishedTurn? = null,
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

    override fun archivedSessions(profileId: String): Flow<List<SessionSummary>> =
        dao.archivedSessions(profileId).distinctUntilChanged()

    override fun sessionMetadata(profileId: String): Flow<Map<String, SessionMetadata>> =
        dao.sessionMetadata(profileId)
            .map { rows ->
                rows.associate { row ->
                    row.sessionId to SessionMetadata(
                        sessionId = row.sessionId,
                        projectId = row.projectId,
                        archived = row.archived,
                        revision = row.revision,
                    )
                }
            }
            .distinctUntilChanged()

    override suspend fun cachedSearchEntries(profileId: String): List<SearchableSessionEntry> {
        val rows = dao.allSessions(profileId)
        if (rows.isEmpty()) return emptyList()
        return withContext(Dispatchers.Default) {
            rows.map { row ->
                SearchableSessionEntry(
                    session = row.summary(),
                    projectId = row.projectId,
                    archived = row.archived,
                    revision = row.revision,
                    messages = row.decodeStored()?.toCached()?.messages.orEmpty(),
                )
            }
        }
    }

    override suspend fun assignProjectSessions(
        profileId: String,
        projectId: String,
        sessions: List<SessionSummary>,
    ) {
        if (projectId.isBlank() || sessions.isEmpty()) return
        database.withTransaction {
            if (!profileExists(profileId)) return@withTransaction
            val rows = sessions.map { session ->
                sessionRow(profileId, session).copy(projectId = projectId)
            }
            dao.putSessions(rows)
            dao.evictSessions(profileId, SESSION_LIMIT)
        }
    }

    override suspend fun applyMutationReceipt(
        profileId: String,
        receipt: SessionMutationReceipt,
    ): Boolean {
        if (receipt.sessionId.isBlank() || receipt.revision < 0L) return false
        return database.withTransaction {
            if (!profileExists(profileId)) return@withTransaction false
            val cleanTitle = receipt.title?.trim()?.takeIf { it.isNotEmpty() }
            val updated = dao.updateSessionReceipt(
                profileId = profileId,
                sessionId = receipt.sessionId,
                title = cleanTitle,
                archived = receipt.archived,
                revision = receipt.revision,
            )
            if (updated == 0) {
                dao.putSessions(
                    listOf(
                        CachedSessionEntity(
                            profileId = profileId,
                            sessionId = receipt.sessionId,
                            title = cleanTitle,
                            updatedAtEpochMs = now(),
                            preview = null,
                            lastActivityAt = now(),
                            archived = receipt.archived ?: false,
                            revision = receipt.revision,
                        ),
                    ),
                )
                dao.evictSessions(profileId, SESSION_LIMIT)
            }
            if (receipt.archived == true && dao.activeChatId(profileId) == receipt.sessionId) {
                dao.clearActiveChat(profileId)
            }
            true
        }
    }

    override suspend fun updateKnownRevision(
        profileId: String,
        sessionId: String,
        revision: Long,
    ): Boolean {
        if (sessionId.isBlank() || revision < 0L) return false
        return database.withTransaction {
            if (!profileExists(profileId)) return@withTransaction false
            dao.updateKnownRevision(profileId, sessionId, revision) > 0
        }
    }

    override fun latestReply(profileId: String): Flow<String?> =
        dao.latestReply(profileId).distinctUntilChanged()

    override fun latestReplyDetails(profileId: String): Flow<LatestReply?> =
        dao.latestReplyDetails(profileId).distinctUntilChanged()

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
        CachedChat(row?.summary() ?: SessionSummary(id, null, null, null), row?.decodeStored()?.toCached())
    }

    override suspend fun openChat(profileId: String, session: SessionSummary): CachedChat? =
        database.withTransaction {
            if (!profileExists(profileId)) return@withTransaction null
            val row = sessionRow(profileId, session, activityAt = now())
            dao.putSessions(listOf(row))
            dao.putActiveChat(ActiveChatEntity(profileId, session.id))
            dao.evictSessions(profileId, SESSION_LIMIT)
            CachedChat(row.summary(), row.decodeStored()?.toCached())
        }

    override suspend fun clearActiveChat(profileId: String) {
        dao.clearActiveChat(profileId)
    }

    override suspend fun history(profileId: String, sessionId: String): CachedHistory? {
        val row = dao.session(profileId, sessionId) ?: return null
        if (row.history == null) return null
        return withContext(Dispatchers.Default) { row.decodeStored()?.toCached() }
    }

    override suspend fun cacheTranscript(
        profileId: String,
        session: SessionSummary,
        transcript: SessionTranscript.Available,
        recoveredLocal: CachedHistory?,
    ): CachedHistory = database.withTransaction {
        val remote = CachedHistory(
            transcript.messages.map { CachedMessage(it.speaker, it.text) },
            transcript.hasOlderMessages,
        )
        if (!profileExists(profileId)) return@withTransaction remote
        val row = sessionRow(profileId, session)
        val oldStored = row.decodeStored()
        val local = recoveredLocal ?: oldStored?.toCached()
        val localUpdated = if (recoveredLocal != null) true else oldStored?.locallyUpdated == true
        val reconciled = if (local == null) {
            ReconciledHistory(remote, locallyUpdated = false)
        } else {
            reconcileHistory(local, remote, localUpdated)
        }
        putHistory(
            row = row,
            old = oldStored?.toCached(),
            history = reconciled.history,
            locallyUpdated = reconciled.locallyUpdated,
            replyAt = session.updatedAtEpochMs ?: row.lastActivityAt ?: now(),
        )
        dao.evictSessions(profileId, SESSION_LIMIT)
        reconciled.history
    }

    override suspend fun saveChat(profileId: String, session: SessionSummary, history: CachedHistory) {
        database.withTransaction {
            if (!profileExists(profileId)) return@withTransaction
            val savedAt = now()
            val row = sessionRow(profileId, session, activityAt = savedAt)
            putHistory(row, row.decodeStored()?.toCached(), history, locallyUpdated = true, replyAt = savedAt)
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
            if (ids.isEmpty()) {
                dao.deleteAllActiveChats()
                dao.deleteAllSessions()
            } else {
                dao.deleteOtherActiveChats(ids)
                dao.deleteOtherSessions(ids)
            }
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
        locallyUpdated: Boolean,
        replyAt: Long?,
    ) {
        val replies = history.completedReplies()
        val stored = StoredHistory(history.messages, history.hasOlderMessages, history.unfinishedTurn, locallyUpdated)
        dao.putSessions(listOf(row.copy(
            history = json.encodeToString(stored),
            latestReply = replies.lastOrNull()?.text,
            latestReplyAt = if (replies == old?.completedReplies()) row.latestReplyAt else replyAt,
        )))
    }

    private fun CachedHistory.completedReplies() =
        messages.filter { it.speaker == TranscriptMessage.Speaker.HERMES && !it.interrupted }
            .map { it.copy(tools = emptyList()) }

    private fun CachedSessionEntity.decodeStored(): StoredHistory? =
        history?.let {
            try {
                json.decodeFromString<StoredHistory>(it)
            } catch (_: SerializationException) {
                null
            }
        }

    private fun CachedSessionEntity.summary() = SessionSummary(sessionId, title, updatedAtEpochMs, preview)

    @Serializable
    private data class StoredHistory(
        val messages: List<CachedMessage> = emptyList(),
        val hasOlderMessages: Boolean = false,
        val unfinishedTurn: UnfinishedTurn? = null,
        val locallyUpdated: Boolean = false,
    ) {
        fun toCached() = CachedHistory(messages, hasOlderMessages, unfinishedTurn)
    }

    companion object {
        const val SESSION_LIMIT = 50
    }
}

internal data class ReconciledHistory(
    val history: CachedHistory,
    val locallyUpdated: Boolean,
)

/** A gateway can omit an unfinished prompt or return a truncated transcript. */
internal fun reconcileHistory(
    local: CachedHistory,
    remote: CachedHistory,
    locallyUpdated: Boolean = false,
): ReconciledHistory {
    if (local.unfinishedTurn != null) return ReconciledHistory(local, locallyUpdated)
    val lastUser = local.messages.indexOfLast { it.speaker == TranscriptMessage.Speaker.USER }
    if (lastUser < 0) return ReconciledHistory(remote, locallyUpdated = false)
    val localPrompt = local.messages[lastUser]
    val remoteUser = remote.messages.indexOfLast { it == localPrompt }
    if (locallyUpdated) {
        if (remoteUser < 0) return ReconciledHistory(local, locallyUpdated = true)
        val repeatedPrompt = local.messages.take(lastUser).any { it == localPrompt } ||
            remote.messages.take(remoteUser).any { it == localPrompt }
        if (repeatedPrompt) {
            val previousLocal = local.messages.getOrNull(lastUser - 1)?.copy(tools = emptyList())
            val previousRemote = remote.messages.getOrNull(remoteUser - 1)
            if (previousLocal != null && previousRemote != null && previousLocal != previousRemote) {
                return ReconciledHistory(local, locallyUpdated = true)
            }
            val localPromptCount = local.messages.count { it == localPrompt }
            val remotePromptCount = remote.messages.count { it == localPrompt }
            if (!remote.hasOlderMessages && localPromptCount > remotePromptCount) {
                return ReconciledHistory(local, locallyUpdated = true)
            }
        }
        val localReply = local.messages.drop(lastUser + 1)
        val remoteReply = remote.messages.drop(remoteUser + 1).takeWhile { it.speaker != TranscriptMessage.Speaker.USER }
        if (remoteReply.isEmpty() && localReply.isNotEmpty()) return ReconciledHistory(local, locallyUpdated = true)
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
    return ReconciledHistory(remote.copy(messages = messages), locallyUpdated = false)
}
