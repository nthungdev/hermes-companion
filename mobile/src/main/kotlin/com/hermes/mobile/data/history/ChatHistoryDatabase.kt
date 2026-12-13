package com.hermes.mobile.data.history

import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Query
import androidx.room.RoomDatabase
import androidx.room.Upsert
import androidx.room.migration.Migration
import com.hermes.watch.protocol.SessionSummary
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "cached_session", primaryKeys = ["profileId", "sessionId"])
internal data class CachedSessionEntity(
    val profileId: String,
    val sessionId: String,
    val title: String?,
    val updatedAtEpochMs: Long?,
    val preview: String?,
    val lastActivityAt: Long?,
    val history: String? = null,
    val latestReply: String? = null,
    val latestReplyAt: Long? = null,
)

@Entity(tableName = "active_chat", primaryKeys = ["profileId"])
internal data class ActiveChatEntity(val profileId: String, val sessionId: String)

@Dao
internal interface ChatHistoryDao {
    @Query("""
        SELECT sessionId AS id, title, updatedAtEpochMs, preview
        FROM cached_session WHERE profileId = :profileId
        ORDER BY lastActivityAt DESC, sessionId
    """)
    fun sessions(profileId: String): Flow<List<SessionSummary>>

    @Query("""
        SELECT latestReply FROM cached_session WHERE profileId = :profileId AND latestReply IS NOT NULL
        ORDER BY latestReplyAt DESC, sessionId LIMIT 1
    """)
    fun latestReply(profileId: String): Flow<String?>

    @Query("""
        SELECT sessionId, latestReply AS text, latestReplyAt AS repliedAtEpochMs
        FROM cached_session WHERE profileId = :profileId AND latestReply IS NOT NULL
        ORDER BY latestReplyAt DESC, sessionId LIMIT 1
    """)
    fun latestReplyDetails(profileId: String): Flow<LatestReply?>

    @Query("SELECT * FROM cached_session WHERE profileId = :profileId AND sessionId = :sessionId")
    suspend fun session(profileId: String, sessionId: String): CachedSessionEntity?

    @Query("SELECT sessionId FROM active_chat WHERE profileId = :profileId")
    suspend fun activeChatId(profileId: String): String?

    @Upsert
    suspend fun putSessions(sessions: List<CachedSessionEntity>)

    @Upsert
    suspend fun putActiveChat(state: ActiveChatEntity)

    @Query("DELETE FROM active_chat WHERE profileId = :profileId")
    suspend fun clearActiveChat(profileId: String)

    @Query("""
        DELETE FROM cached_session WHERE profileId = :profileId AND sessionId IN (
            SELECT sessionId FROM cached_session WHERE profileId = :profileId
            ORDER BY lastActivityAt DESC, sessionId LIMIT -1 OFFSET :keep
        )
    """)
    suspend fun evictSessions(profileId: String, keep: Int)

    @Query("DELETE FROM cached_session WHERE profileId = :profileId")
    suspend fun deleteSessions(profileId: String)

    @Query("DELETE FROM cached_session WHERE profileId NOT IN (:profileIds)")
    suspend fun deleteOtherSessions(profileIds: List<String>)

    @Query("DELETE FROM active_chat WHERE profileId NOT IN (:profileIds)")
    suspend fun deleteOtherActiveChats(profileIds: List<String>)

    @Query("DELETE FROM cached_session")
    suspend fun deleteAllSessions()

    @Query("DELETE FROM active_chat")
    suspend fun deleteAllActiveChats()
}

@Database(entities = [CachedSessionEntity::class, ActiveChatEntity::class], version = 1, exportSchema = true)
internal abstract class ChatHistoryDatabase : RoomDatabase() {
    abstract fun history(): ChatHistoryDao

    companion object {
        const val DATABASE_NAME = "chat_history.db"
        val MIGRATIONS: Array<Migration> = emptyArray()
    }
}
