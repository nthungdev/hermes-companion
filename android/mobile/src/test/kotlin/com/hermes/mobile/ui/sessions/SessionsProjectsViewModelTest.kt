package com.hermes.mobile.ui.sessions

import android.app.Application
import androidx.lifecycle.viewModelScope
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.hermes.mobile.data.GatewayProfile
import com.hermes.mobile.data.history.CachedHistory
import com.hermes.mobile.data.history.CachedMessage
import com.hermes.mobile.data.history.ChatHistoryDatabase
import com.hermes.mobile.data.history.RoomChatHistoryRepository
import com.hermes.mobile.testing.FakeMobileConfigStore
import com.hermes.mobile.testing.FakeMobileGateway
import com.hermes.watch.protocol.GatewayMutationResult
import com.hermes.watch.protocol.GatewayOpResult
import com.hermes.watch.protocol.GatewayProject
import com.hermes.watch.protocol.ProjectOperations
import com.hermes.watch.protocol.ProjectSession
import com.hermes.watch.protocol.SessionMutationReceipt
import com.hermes.watch.protocol.SessionSummary
import com.hermes.watch.protocol.SessionTranscript
import com.hermes.watch.protocol.TranscriptMessage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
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
class SessionsProjectsViewModelTest {
    private val dispatcher = StandardTestDispatcher()
    private val first = GatewayProfile("first", "Primary", "https://first.example")
    private val second = GatewayProfile("second", "Secondary", "https://second.example")
    private val context get() = ApplicationProvider.getApplicationContext<Application>()

    private val projCompanion = GatewayProject("proj-companion", "Companion app", "/workspace/companion")
    private val projPersonal = GatewayProject("proj-personal", "Personal", "/workspace/personal")

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun allProjectsUsesGatewayDefaultAndFilterLeavesOpenChatIntact() = runTest {
        val s1 = SessionSummary("s1", "Reconnect notes", 200L, "Replay gap")
        val s2 = SessionSummary("s2", "Morning walk", 100L, "Trail loop")
        val ops = RecordingProjectOps(
            projects = listOf(projCompanion, projPersonal),
            sessionsByProject = mapOf(
                projCompanion.id to listOf(ProjectSession("s1", "Reconnect notes", 200L, "Replay gap")),
                projPersonal.id to listOf(ProjectSession("s2", "Morning walk", 100L, "Trail loop")),
            ),
        )
        val gateway = FakeMobileGateway(
            sessions = listOf(s1, s2),
            transcripts = mutableMapOf(
                "s1" to SessionTranscript.Available(listOf(TranscriptMessage(TranscriptMessage.Speaker.HERMES, "Open transcript"))),
            ),
        )
        val caps = SessionProjectCapabilities(
            listProjects = true,
            projectSessions = true,
            createScopedSession = true,
            renameSession = true,
            archiveSession = true,
        )
        val vm = SessionsViewModel(
            gateway = gateway,
            projectOperations = ops,
            initialCapabilities = caps,
        )
        try {
            advanceUntilIdle()
            assertTrue(vm.state.value.newDraftTarget.usesGatewayDefault)
            assertNull(vm.state.value.selectedProjectId)

            vm.openTranscript(s1)
            advanceUntilIdle()
            assertEquals("s1", vm.state.value.selectedSession?.id)

            vm.selectProject(projPersonal.id)
            advanceUntilIdle()
            // Open chat remains untouched when project filter changes.
            assertEquals("s1", vm.state.value.selectedSession?.id)
            assertTrue(vm.state.value.transcriptState is TranscriptViewerState.Loaded)
            assertEquals(listOf("s2"), vm.state.value.displayedSessions.map { it.id })
            assertEquals(projPersonal.id, vm.state.value.newDraftTarget.projectId)
            assertEquals(projPersonal.primaryFolder, vm.state.value.newDraftTarget.primaryFolder)
            assertFalse(vm.state.value.newDraftTarget.usesGatewayDefault)

            vm.selectProject(null)
            advanceUntilIdle()
            assertEquals("s1", vm.state.value.selectedSession?.id)
            assertTrue(vm.state.value.newDraftTarget.usesGatewayDefault)
            assertEquals(listOf("s1", "s2"), vm.state.value.displayedSessions.map { it.id })
            assertTrue(ops.calls.none { it.contains("set_active") })
        } finally {
            vm.viewModelScope.coroutineContext.job.cancelAndJoin()
        }
    }

    @Test
    fun historyOnlyFilterStaysUsableWhenScopedCreationIsUnavailable() = runTest {
        val s1 = SessionSummary("s1", "Companion work", 200L, null)
        val s2 = SessionSummary("s2", "Errands", 100L, null)
        val ops = RecordingProjectOps(
            projects = listOf(projCompanion, projPersonal),
            sessionsByProject = mapOf(projCompanion.id to listOf(ProjectSession("s1", "Companion work", 200L, null))),
        )
        val gateway = FakeMobileGateway(sessions = listOf(s1, s2))
        val historyOnlyCaps = SessionProjectCapabilities(
            listProjects = true,
            projectSessions = true,
            createScopedSession = false,
        )
        val vm = SessionsViewModel(
            gateway = gateway,
            projectOperations = ops,
            initialCapabilities = historyOnlyCaps,
        )
        try {
            advanceUntilIdle()
            vm.selectProject(projCompanion.id)
            advanceUntilIdle()

            assertEquals(listOf("s1"), vm.state.value.displayedSessions.map { it.id })
            assertTrue(vm.state.value.isProjectFilterHistoryOnly)
            assertTrue(vm.state.value.newDraftTarget.usesGatewayDefault)
            assertNull(vm.state.value.newDraftTarget.projectId)
        } finally {
            vm.viewModelScope.coroutineContext.job.cancelAndJoin()
        }
    }

    @Test
    fun lostProjectAccessPreservesScopedDraftOnRefreshOrDenied() = runTest {
        val ops = RecordingProjectOps(
            projects = listOf(projCompanion, projPersonal),
            sessionsByProject = mapOf(projCompanion.id to emptyList()),
        )
        val vm = SessionsViewModel(
            gateway = FakeMobileGateway(sessions = emptyList()),
            projectOperations = ops,
            initialCapabilities = SessionProjectCapabilities(
                listProjects = true,
                projectSessions = true,
                createScopedSession = true,
            ),
        )
        try {
            advanceUntilIdle()
            vm.setActiveScopedDraftProject(projCompanion.id)
            vm.selectProject(projCompanion.id)
            advanceUntilIdle()
            assertFalse(vm.state.value.lostProjectAccess)

            // Project removed from refreshed list.
            ops.projects = listOf(projPersonal)
            vm.refreshProjects()
            advanceUntilIdle()
            assertTrue(vm.state.value.lostProjectAccess)
            assertEquals(projCompanion.id, vm.state.value.preservedScopedDraftProjectId)

            // Denied access also preserves the draft project.
            ops.projects = listOf(projCompanion, projPersonal)
            vm.refreshProjects()
            advanceUntilIdle()
            ops.sessionsResultOverride = GatewayOpResult.Denied
            vm.selectProject(projCompanion.id)
            advanceUntilIdle()
            assertTrue(vm.state.value.lostProjectAccess)
            assertEquals(projCompanion.id, vm.state.value.preservedScopedDraftProjectId)
        } finally {
            vm.viewModelScope.coroutineContext.job.cancelAndJoin()
        }
    }

    @Test
    fun renameArchiveAndRestoreRequireVerifiedReceiptAndHandleConflicts() = runTest {
        val config = FakeMobileConfigStore(initialProfiles = listOf(first, second))
        val s1 = SessionSummary("s1", "Initial title", 200L, "Preview")
        val ops = RecordingProjectOps(projects = listOf(projCompanion))
        val gateway = FakeMobileGateway(sessions = listOf(s1))
        val database = Room.inMemoryDatabaseBuilder(context, ChatHistoryDatabase::class.java).build()
        try {
            val repo = RoomChatHistoryRepository(database, config) { 200L }
            val vm = SessionsViewModel(
                gateway = gateway,
                configStore = config,
                history = repo,
                projectOperations = ops,
                initialCapabilities = SessionProjectCapabilities(
                    listProjects = true,
                    projectSessions = true,
                    renameSession = true,
                    archiveSession = true,
                ),
                revisionProvider = { 1L },
                requestIdGenerator = { "req-fixed" },
            )
            try {
                vm.state.first { it.profile?.profileId == first.id && !it.loading && it.sessions.isNotEmpty() }

                // Malformed receipt must NOT update local history.
                ops.renameResult = GatewayMutationResult.Confirmed(
                    SessionMutationReceipt("s1", 2L, title = "Mismatched title"),
                )
                vm.renameSession("s1", "Renamed")
                vm.state.first { it.mutationState is SessionMutationState.Error }
                assertEquals("Initial title", vm.state.value.sessions.single().title)

                // Conflict must NOT update local history and must refresh before another decision.
                val refreshesBefore = ops.calls.count { it == "listProjects" }
                ops.renameResult = GatewayMutationResult.Conflict(currentRevision = 4L)
                vm.renameSession("s1", "Renamed")
                val conflictState = vm.state.first { it.mutationState is SessionMutationState.Conflict && !it.loading }
                assertEquals("Initial title", conflictState.sessions.single().title)
                val conflict = conflictState.mutationState as SessionMutationState.Conflict
                assertEquals(4L, conflict.latestRevision)
                assertEquals(4L, conflictState.sessionMetadata["s1"]?.revision)
                assertTrue(ops.calls.count { it == "listProjects" } >= refreshesBefore)

                // Confirmed receipt updates title and revision.
                ops.renameResult = GatewayMutationResult.Confirmed(
                    SessionMutationReceipt("s1", 5L, title = "Renamed"),
                )
                vm.renameSession("s1", "Renamed")
                vm.state.first { it.mutationState is SessionMutationState.Confirmed && it.sessions.firstOrNull()?.title == "Renamed" }
                assertEquals("Renamed", repo.sessions(first.id).first().single().title)
                assertEquals(5L, vm.state.value.sessionMetadata["s1"]?.revision)

                // Active turn blocks archive.
                vm.setSessionArchived("s1", archived = true, isTurnActive = true)
                vm.state.first { it.mutationState is SessionMutationState.Error }
                assertEquals(1, vm.state.value.sessions.size)

                // Confirmed archive receipt moves chat into local archive.
                ops.archiveResult = GatewayMutationResult.Confirmed(
                    SessionMutationReceipt("s1", 6L, archived = true),
                )
                vm.setSessionArchived("s1", archived = true)
                val archivedState = vm.state.first { it.archivedOnly && it.archivedSessions.isNotEmpty() && it.sessions.isEmpty() }
                assertEquals(1, archivedState.archivedSessions.size)

                // Confirmed restore receipt brings it back.
                ops.archiveResult = GatewayMutationResult.Confirmed(
                    SessionMutationReceipt("s1", 7L, archived = false),
                )
                vm.setSessionArchived("s1", archived = false)
                val restoredState = vm.state.first { !it.archivedOnly && it.sessions.isNotEmpty() && it.archivedSessions.isEmpty() }
                assertEquals(1, restoredState.sessions.size)
            } finally {
                vm.viewModelScope.coroutineContext.job.cancelAndJoin()
            }
        } finally {
            database.close()
        }
    }

    @Test
    fun searchAndProfileSwitchIsolateLoadedContentAndClearVisibleState() = runTest {
        val config = FakeMobileConfigStore(initialProfiles = listOf(first, second))
        val s1 = SessionSummary("s1", "Gateway check", 200L, "All green")
        val s2 = SessionSummary("s2", "Notes", 100L, "Short preview")
        val gateway = FakeMobileGateway(sessions = listOf(s1, s2), failListSessions = true)
        val ops = RecordingProjectOps(projects = listOf(projCompanion))
        val database = Room.inMemoryDatabaseBuilder(context, ChatHistoryDatabase::class.java).build()
        try {
            val repo = RoomChatHistoryRepository(database, config) { 200L }
            repo.saveChat(
                first.id,
                s1,
                CachedHistory(
                    messages = listOf(
                        CachedMessage(TranscriptMessage.Speaker.USER, "Check websocket"),
                        CachedMessage(TranscriptMessage.Speaker.HERMES, "Replay token mismatch"),
                    ),
                ),
            )
            repo.saveChat(first.id, s2, CachedHistory(emptyList()))
            repo.saveChat(
                second.id,
                SessionSummary("other", "Secondary chat", 300L, "Unrelated"),
                CachedHistory(listOf(CachedMessage(TranscriptMessage.Speaker.HERMES, "Secondary secret"))),
            )

            val vm = SessionsViewModel(
                gateway = gateway,
                configStore = config,
                history = repo,
                projectOperations = ops,
                initialCapabilities = SessionProjectCapabilities(listProjects = true, projectSessions = true),
            )
            try {
                val loadedFirst = vm.state.first { it.profile?.profileId == first.id && !it.loading }
                assertEquals(SessionListSource.OFFLINE_CACHED, loadedFirst.sessionSource)

                vm.onSearchQueryChange("mismatch")
                assertEquals(listOf("s1"), vm.state.value.displayedSessions.map { it.id })
                assertTrue("s1" in vm.state.value.searchMatchedInMessages)

                // Profile switch clears search, visible sessions, metadata, and isolates history.
                config.selectProfile(second.id)
                val loadedSecond = vm.state.first { it.profile?.profileId == second.id && !it.loading }
                assertEquals("", loadedSecond.searchQuery)
                assertEquals(listOf("other"), loadedSecond.displayedSessions.map { it.id })
                assertTrue(loadedSecond.searchMatchedInMessages.isEmpty())
            } finally {
                vm.viewModelScope.coroutineContext.job.cancelAndJoin()
            }
        } finally {
            database.close()
        }
    }

    private class RecordingProjectOps(
        var projects: List<GatewayProject>,
        var sessionsByProject: Map<String, List<ProjectSession>> = emptyMap(),
        var sessionsResultOverride: GatewayOpResult<List<ProjectSession>>? = null,
        var renameResult: GatewayMutationResult = GatewayMutationResult.Unavailable,
        var archiveResult: GatewayMutationResult = GatewayMutationResult.Unavailable,
    ) : ProjectOperations {
        val calls = mutableListOf<String>()

        override suspend fun listProjects(): GatewayOpResult<List<GatewayProject>> {
            calls += "listProjects"
            return GatewayOpResult.Ok(projects)
        }

        override suspend fun projectSessions(projectId: String): GatewayOpResult<List<ProjectSession>> {
            calls += "projectSessions:$projectId"
            return sessionsResultOverride ?: GatewayOpResult.Ok(sessionsByProject[projectId].orEmpty())
        }

        override suspend fun rename(
            sessionId: String,
            title: String,
            expectedRevision: Long,
            requestId: String,
        ): GatewayMutationResult {
            calls += "rename:$sessionId:$expectedRevision:$requestId"
            return renameResult
        }

        override suspend fun setArchived(
            sessionId: String,
            archived: Boolean,
            expectedRevision: Long,
            requestId: String,
        ): GatewayMutationResult {
            calls += "setArchived:$sessionId:$archived:$expectedRevision:$requestId"
            return archiveResult
        }
    }
}
