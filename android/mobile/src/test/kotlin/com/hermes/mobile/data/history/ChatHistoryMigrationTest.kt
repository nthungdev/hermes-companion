package com.hermes.mobile.data.history

import android.app.Application
import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.hermes.mobile.data.GatewayProfile
import com.hermes.mobile.testing.FakeMobileConfigStore
import com.hermes.watch.protocol.SessionMutationReceipt
import com.hermes.watch.protocol.SessionSummary
import com.hermes.watch.protocol.TranscriptMessage
import java.io.File
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class ChatHistoryMigrationTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    private val first = GatewayProfile("first", "First", "https://first.example")
    private val second = GatewayProfile("second", "Second", "https://second.example")

    private fun schemaDir(): File {
        val relative = "schemas/com.hermes.mobile.data.history.ChatHistoryDatabase"
        return listOf(File(relative), File("mobile", relative)).firstOrNull { it.isDirectory }
            ?: error("Cannot locate Room schemas directory from ${File(".").absolutePath}")
    }

    @Test
    fun migratesExportedSchemaV1ToV2PreservingRowsAndDefaults() = runTest {
        val v1File = File(schemaDir(), "1.json")
        assertTrue("Expected exported schema 1.json at ${v1File.absolutePath}", v1File.isFile)
        val json = Json.parseToJsonElement(v1File.readText()).jsonObject
        val dbObj = json.getValue("database").jsonObject
        val dbFile = tempFolder.newFile("chat_history_v1.db")

        val rawDb = SQLiteDatabase.openOrCreateDatabase(dbFile, null)
        try {
            dbObj.getValue("entities").jsonArray.forEach { entry ->
                val entity = entry.jsonObject
                val tableName = entity.getValue("tableName").jsonPrimitive.content
                val createSql = entity.getValue("createSql").jsonPrimitive.content.replace("\${TABLE_NAME}", tableName)
                rawDb.execSQL(createSql)
            }
            dbObj.getValue("setupQueries").jsonArray.forEach { query ->
                rawDb.execSQL(query.jsonPrimitive.content)
            }
            rawDb.execSQL(
                """
                INSERT INTO cached_session (profileId, sessionId, title, updatedAtEpochMs, preview, lastActivityAt, history, latestReply, latestReplyAt)
                VALUES ('first', 's1', 'Migrated chat', 5000, 'Preview line', 5000, NULL, 'Saved reply', 5000)
                """.trimIndent(),
            )
            rawDb.execSQL("INSERT INTO active_chat (profileId, sessionId) VALUES ('first', 's1')")
            rawDb.version = 1
        } finally {
            rawDb.close()
        }

        val config = FakeMobileConfigStore(initialProfiles = listOf(first, second))
        val migrated = Room.databaseBuilder(
            ApplicationProvider.getApplicationContext(),
            ChatHistoryDatabase::class.java,
            dbFile.absolutePath,
        )
            .addMigrations(*ChatHistoryDatabase.MIGRATIONS)
            .build()
        try {
            val repo = RoomChatHistoryRepository(migrated, config) { 9000L }
            val sessions = repo.sessions(first.id).first()
            assertEquals(listOf(SessionSummary("s1", "Migrated chat", 5000L, "Preview line")), sessions)
            assertEquals("Saved reply", repo.latestReply(first.id).first())
            val meta = repo.sessionMetadata(first.id).first()["s1"]
            assertNotNull(meta)
            assertNull(meta?.projectId)
            assertFalse(meta?.archived ?: true)
            assertNull(meta?.revision)
            assertEquals(SessionSummary("s1", "Migrated chat", 5000L, "Preview line"), repo.activeChat(first.id)?.session)
        } finally {
            migrated.close()
        }

        val v2File = File(schemaDir(), "2.json")
        assertTrue("Expected exported schema 2.json at ${v2File.absolutePath}", v2File.isFile)
    }

    @Test
    fun receiptUpdatesMetadataEnforcesArchiveIsolationAndPreservesSessionLimit() = runTest {
        val config = FakeMobileConfigStore(initialProfiles = listOf(first, second))
        val database = Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext(),
            ChatHistoryDatabase::class.java,
        ).build()
        try {
            val repo = RoomChatHistoryRepository(database, config) { 200L }
            val summary = SessionSummary("s1", "Original", 10L, "Preview")
            repo.openChat(first.id, summary)
            repo.saveChat(
                first.id,
                summary,
                CachedHistory(
                    messages = listOf(
                        CachedMessage(TranscriptMessage.Speaker.USER, "Check logs"),
                        CachedMessage(TranscriptMessage.Speaker.HERMES, "Found reconnect gap"),
                    ),
                ),
            )
            repo.assignProjectSessions(first.id, "proj-a", listOf(summary))

            // Invalid receipt rejected.
            assertFalse(repo.applyMutationReceipt(first.id, SessionMutationReceipt("s1", -1L, title = "Bad")))
            assertEquals("Original", repo.sessions(first.id).first().single().title)

            // Confirmed rename receipt updates title and revision.
            assertTrue(repo.applyMutationReceipt(first.id, SessionMutationReceipt("s1", 2L, title = "Renamed")))
            assertEquals("Renamed", repo.sessions(first.id).first().single().title)
            assertEquals(2L, repo.sessionMetadata(first.id).first()["s1"]?.revision)
            assertEquals("proj-a", repo.sessionMetadata(first.id).first()["s1"]?.projectId)

            // Confirmed archive receipt moves row out of active list and clears active chat, isolated to profile.
            assertTrue(repo.applyMutationReceipt(first.id, SessionMutationReceipt("s1", 3L, archived = true)))
            assertTrue(repo.sessions(first.id).first().isEmpty())
            assertEquals(listOf(summary.copy(title = "Renamed")), repo.archivedSessions(first.id).first())
            assertNull(repo.activeChat(first.id))
            assertNull(repo.latestReply(first.id).first())
            assertTrue(repo.archivedSessions(second.id).first().isEmpty())

            // Cached search entries include loaded transcript body within active profile only.
            val searchable = repo.cachedSearchEntries(first.id)
            assertEquals(1, searchable.size)
            assertTrue(searchable.single().messages.any { it.text.contains("reconnect gap") })
            assertTrue(repo.cachedSearchEntries(second.id).isEmpty())

            // Confirmed restore receipt returns row to active list.
            assertTrue(repo.applyMutationReceipt(first.id, SessionMutationReceipt("s1", 4L, archived = false)))
            assertEquals(listOf(summary.copy(title = "Renamed")), repo.sessions(first.id).first())
            assertTrue(repo.archivedSessions(first.id).first().isEmpty())

            // Eviction limit remains 50 per profile even after project session assignments.
            val many = (1..55).map { SessionSummary("bulk-$it", "Chat $it", it.toLong(), null) }
            repo.assignProjectSessions(first.id, "proj-a", many)
            assertEquals(RoomChatHistoryRepository.SESSION_LIMIT, repo.sessions(first.id).first().size)
        } finally {
            database.close()
        }
    }

    @Test
    fun ignoresMutationReceiptsForDeletedProfiles() = runTest {
        val config = FakeMobileConfigStore(initialProfiles = listOf(first))
        val database = Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext(),
            ChatHistoryDatabase::class.java,
        ).build()
        try {
            val repo = RoomChatHistoryRepository(database, config) { 200L }
            config.deleteProfile(first.id)
            assertFalse(repo.applyMutationReceipt(first.id, SessionMutationReceipt("s1", 2L, title = "Should fail")))
            assertTrue(repo.sessions(first.id).first().isEmpty())
        } finally {
            database.close()
        }
    }
}
