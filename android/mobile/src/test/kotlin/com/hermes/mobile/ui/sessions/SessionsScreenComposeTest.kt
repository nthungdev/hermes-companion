package com.hermes.mobile.ui.sessions

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.hermes.mobile.data.GatewayProfile
import com.hermes.mobile.data.history.SessionMetadata
import com.hermes.mobile.testing.saveScreenshot
import com.hermes.mobile.ui.ProfileStatus
import com.hermes.mobile.ui.theme.AppearanceSettings
import com.hermes.mobile.ui.theme.HermesTheme
import com.hermes.mobile.ui.theme.ThemeMode
import com.hermes.watch.protocol.ConnectionState
import com.hermes.watch.protocol.GatewayProject
import com.hermes.watch.protocol.RuntimeInfo
import com.hermes.watch.protocol.SessionSummary
import com.hermes.watch.protocol.TransportMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-xxhdpi")
class SessionsScreenComposeTest {
    @get:Rule
    val rule = createComposeRule()

    private val projects = listOf(
        GatewayProject("proj-companion", "Companion app", "/workspace/companion"),
        GatewayProject("proj-personal", "Personal", "/workspace/personal"),
    )
    private val sessions = listOf(
        SessionSummary("s1", "Gateway reconnect", 1_760_000_000_000L, "Replay resumed cleanly"),
        SessionSummary("s2", "Weekly recap", 1_759_990_000_000L, "Three fixes merged"),
    )
    private val connectedProfile = ProfileStatus(
        profiles = listOf(GatewayProfile("p1", "Primary gateway", "https://gateway.example")),
        activeProfileId = "p1",
        connectionState = ConnectionState.Connected(TransportMode.WEBSOCKET_RPC, RuntimeInfo(), approvalsSupported = true),
    )

    private fun render(
        state: SessionsUiState,
        settings: AppearanceSettings = AppearanceSettings(mode = ThemeMode.DARK),
        fontScale: Float = 1f,
        reduceMotion: Boolean = false,
        isTurnActive: Boolean = false,
        onSelectProject: (String?) -> Unit = {},
        onSearchQueryChange: (String) -> Unit = {},
        onRenameSession: (String, String) -> Unit = { _, _ -> },
        onSetSessionArchived: (String, Boolean) -> Unit = { _, _ -> },
        onOpenDetails: (SessionSummary) -> Unit = {},
        onCloseDetails: () -> Unit = {},
        onToggleArchivedView: () -> Unit = {},
        onRefresh: () -> Unit = {},
        onStartScopedDraft: ((ScopedDraftTarget) -> Unit)? = null,
    ) {
        rule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(baseDensity.density, fontScale)) {
                HermesTheme(settings = settings) {
                    SessionsScreen(
                        state = state,
                        onRefresh = onRefresh,
                        onSelectSession = {},
                        onCloseTranscript = {},
                        onReloadTranscript = {},
                        onContinueInChat = {},
                        onOpenSetup = {},
                        profileStatus = connectedProfile,
                        selectedSessionId = "s1",
                        onSearchQueryChange = onSearchQueryChange,
                        onSelectProject = onSelectProject,
                        onToggleArchivedView = onToggleArchivedView,
                        onOpenDetails = onOpenDetails,
                        onCloseDetails = onCloseDetails,
                        onRenameSession = onRenameSession,
                        onSetSessionArchived = onSetSessionArchived,
                        onStartScopedDraft = onStartScopedDraft,
                        reduceMotion = reduceMotion,
                        isTurnActive = isTurnActive,
                    )
                }
            }
        }
    }

    @Test
    fun rendersHistoryProjectPickerAndHistoryOnlyNotice() {
        var selectedProject: String? = null
        val state = SessionsUiState(
            sessions = sessions,
            displayedSessions = sessions,
            sessionSource = SessionListSource.LIVE,
            capabilities = SessionProjectCapabilities(
                listProjects = true,
                projectSessions = true,
                createScopedSession = false,
                renameSession = true,
                archiveSession = true,
            ),
            projects = projects,
            selectedProjectId = "proj-companion",
            sessionMetadata = mapOf(
                "s1" to SessionMetadata("s1", projectId = "proj-companion", revision = 2L),
            ),
        )
        render(state, onSelectProject = { selectedProject = it }, onStartScopedDraft = {})

        rule.onNodeWithTag("sessions-source-banner").assertIsDisplayed()
        rule.onNodeWithText("LIVE").assertIsDisplayed()
        rule.onNodeWithTag("project-history-only-hint").assertIsDisplayed()
        rule.onNodeWithText("History only. New chats use the gateway default.").assertIsDisplayed()
        rule.onNodeWithTag("project-scoped-new-chat").assertIsDisplayed()
        rule.onNodeWithText("New chat (gateway default)").assertIsDisplayed()
        saveScreenshot("assignment-f", "history_projects_history_only", rule.onRoot().captureToImage().asAndroidBitmap())

        rule.onNodeWithTag("project-filter-button").performClick()
        rule.onNodeWithTag("project-option-all").performClick()
        assertEquals(null, selectedProject)
    }

    @Test
    fun rendersLiveDarkHistoryScreenshot() {
        val state = SessionsUiState(
            sessions = sessions,
            displayedSessions = sessions,
            sessionSource = SessionListSource.LIVE,
            capabilities = SessionProjectCapabilities(
                listProjects = true,
                projectSessions = true,
                createScopedSession = true,
                renameSession = true,
                archiveSession = true,
            ),
            projects = projects,
            archivedSessions = listOf(SessionSummary("a1", "Archived item", 1_759_900_000_000L, null)),
            sessionMetadata = mapOf(
                "s1" to SessionMetadata("s1", projectId = "proj-companion", revision = 3L),
                "a1" to SessionMetadata("a1", projectId = "proj-personal", archived = true, revision = 1L),
            ),
        )
        render(state, settings = AppearanceSettings(mode = ThemeMode.DARK))
        rule.onNodeWithTag("local-archive-toggle").assertIsDisplayed()
        rule.onNodeWithContentDescription("Search chats").assertIsDisplayed()
        rule.onNodeWithContentDescription("Chat details for Gateway reconnect").assertIsDisplayed()
        saveScreenshot("assignment-f", "history_projects_dark", rule.onRoot().captureToImage().asAndroidBitmap())
    }

    @Test
    fun rendersScaledLightHistoryWithOfflineCachedBanner() {
        val state = SessionsUiState(
            sessions = sessions,
            displayedSessions = sessions,
            sessionSource = SessionListSource.OFFLINE_CACHED,
            offline = true,
            capabilities = SessionProjectCapabilities(
                listProjects = true,
                projectSessions = true,
                createScopedSession = true,
                renameSession = true,
                archiveSession = true,
            ),
            projects = projects,
            archivedSessions = listOf(SessionSummary("a1", "Archived item", 1_759_900_000_000L, null)),
            sessionMetadata = mapOf(
                "s1" to SessionMetadata("s1", projectId = "proj-companion", revision = 3L),
                "a1" to SessionMetadata("a1", projectId = "proj-personal", archived = true, revision = 1L),
            ),
        )
        render(
            state = state,
            settings = AppearanceSettings(mode = ThemeMode.LIGHT),
            fontScale = 1.6f,
            reduceMotion = true,
        )
        rule.onNodeWithText("OFFLINE · CACHED HISTORY").assertIsDisplayed()
        rule.onNodeWithText("Gateway reconnect").assertIsDisplayed()
        saveScreenshot("assignment-f", "history_scaled_text_light", rule.onRoot().captureToImage().asAndroidBitmap())
    }

    @Test
    fun retryStaysOnOneLineInTheHistoryDrawerAtLargeText() {
        var fontScale by mutableFloatStateOf(1f)
        var retries = 0
        rule.setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale)) {
                HermesTheme {
                    // The drawer is 320dp wide with 16dp of list padding on each side.
                    Box(Modifier.width(288.dp)) {
                        HistorySourceBanner(
                            source = SessionListSource.OFFLINE_CACHED,
                            loading = false,
                            errorMessage = null,
                            onRetry = { retries++ },
                        )
                    }
                }
            }
        }

        listOf(1f, 1.15f, 1.3f, 1.4f, 2f).forEachIndexed { index, scale ->
            rule.runOnIdle { fontScale = scale }
            rule.waitForIdle()

            val layouts = mutableListOf<TextLayoutResult>()
            rule.onNodeWithText("Retry", useUnmergedTree = true)
                .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
            val layout = layouts.single()
            assertEquals("Retry lines at $scale", 1, layout.lineCount)
            assertTrue("Retry clipped at $scale", layout.getLineRight(0) <= layout.size.width)

            val banner = rule.onNodeWithTag("sessions-source-banner").getUnclippedBoundsInRoot()
            val label = rule.onNodeWithText("OFFLINE · CACHED HISTORY").getUnclippedBoundsInRoot()
            val retry = rule.onNodeWithTag("sessions-source-retry").getUnclippedBoundsInRoot()
            assertTrue("Retry leaves the banner at $scale", retry.right <= banner.right + 0.5.dp)
            assertTrue("the label overlaps Retry at $scale", label.right <= retry.left)
            assertTrue("Retry target at $scale", retry.bottom - retry.top >= 48.dp)

            rule.onNodeWithTag("sessions-source-retry").performClick()
            assertEquals(index + 1, retries)
        }
    }

    @Test
    fun rendersLocalArchiveViewNote() {
        val archived = SessionSummary("a1", "Archived item", 1_759_900_000_000L, null)
        render(
            SessionsUiState(
                sessions = sessions,
                archivedSessions = listOf(archived),
                archivedOnly = true,
                displayedSessions = listOf(archived),
                sessionMetadata = mapOf("a1" to SessionMetadata("a1", archived = true, revision = 2L)),
            ),
        )
        rule.onNodeWithTag("local-archive-note").assertIsDisplayed()
        rule.onNodeWithText("Only chats archived from this device are listed here.").assertIsDisplayed()
        rule.onNodeWithText("Back to chats").assertIsDisplayed()
    }

    @Test
    fun chatDetailsDialogHidesUnsupportedActionsAndCapturesScreenshot() {
        val detailsState = SessionsUiState(
            sessions = sessions,
            displayedSessions = sessions,
            sessionSource = SessionListSource.LIVE,
            capabilities = SessionProjectCapabilities(
                listProjects = true,
                projectSessions = true,
                renameSession = true,
                archiveSession = false,
            ),
            projects = projects,
            detailsSession = sessions.first(),
            sessionMetadata = mapOf(
                "s1" to SessionMetadata("s1", projectId = "proj-companion", revision = 3L),
            ),
        )
        render(detailsState)

        rule.onNodeWithTag("chat-details-dialog").assertIsDisplayed()
        rule.onNodeWithText("/workspace/companion").assertIsDisplayed()
        rule.onNodeWithText("Revision 3").assertIsDisplayed()
        rule.onNodeWithTag("details-show-project-chats").assertIsDisplayed()
        rule.onNodeWithTag("details-rename-chat").assertIsDisplayed()
        rule.onNodeWithTag("details-archive-chat").assertDoesNotExist()
        saveScreenshot("assignment-f", "chat_details_dialog", rule.onRoot().captureToImage().asAndroidBitmap())
    }

    @Test
    fun chatDetailsDialogSupportsRenameValidation() {
        var renamedTo: String? = null
        val detailsState = SessionsUiState(
            sessions = sessions,
            displayedSessions = sessions,
            sessionSource = SessionListSource.LIVE,
            capabilities = SessionProjectCapabilities(
                listProjects = true,
                projectSessions = true,
                renameSession = true,
                archiveSession = false,
            ),
            projects = projects,
            detailsSession = sessions.first(),
            sessionMetadata = mapOf(
                "s1" to SessionMetadata("s1", projectId = "proj-companion", revision = 3L),
            ),
        )
        render(detailsState, onRenameSession = { _, title -> renamedTo = title })

        rule.onNodeWithTag("chat-details-dialog").assertIsDisplayed()
        rule.onNodeWithTag("details-rename-chat").assertIsDisplayed()
        rule.onNodeWithTag("details-rename-chat").performClick()
        rule.onNodeWithTag("rename-chat-dialog").assertIsDisplayed()
        // Unchanged title cannot be saved.
        rule.onNodeWithTag("rename-chat-save").assertIsNotEnabled()
        rule.onNodeWithTag("rename-chat-input").performTextClearance()
        rule.onNodeWithTag("rename-chat-save").assertIsNotEnabled()
        rule.onNodeWithTag("rename-chat-input").performTextInput("Updated reconnect title")
        rule.onNodeWithTag("rename-chat-save").performClick()
        assertEquals("Updated reconnect title", renamedTo)
    }

    @Test
    fun rendersLostProjectAccessAndConflictAndBusyAndUnavailableStates() {
        render(
            SessionsUiState(
                sessions = sessions,
                displayedSessions = sessions,
                capabilities = SessionProjectCapabilities(listProjects = true, projectSessions = true, renameSession = true, archiveSession = true),
                projects = projects,
                lostProjectAccess = true,
                preservedScopedDraftProjectId = "proj-removed",
                detailsSession = sessions.first(),
                mutationState = SessionMutationState.Conflict(
                    sessionId = "s1",
                    operation = "rename",
                    latestRevision = 9L,
                    message = "This chat changed elsewhere.",
                ),
            ),
            isTurnActive = true,
        )
        rule.onNodeWithTag("lost-project-access-notice").assertIsDisplayed()
        rule.onNodeWithTag("chat-details-conflict").assertIsDisplayed()
        rule.onNodeWithTag("details-turn-busy-note").assertIsDisplayed()
    }

    @Test
    fun rendersLoadingState() {
        render(SessionsUiState(loading = true), reduceMotion = true)
        rule.onNodeWithTag("sessions-loading").assertIsDisplayed()
    }

    @Test
    fun rendersErrorState() {
        render(SessionsUiState(errorMessage = "Network down"))
        rule.onNodeWithText("Sessions unavailable").assertIsDisplayed()
    }

    @Test
    fun rendersUnavailableProjectFilterState() {
        render(
            SessionsUiState(
                projectFilterUnavailable = true,
                projectFilterError = "Not supported",
            ),
        )
        rule.onNodeWithTag("project-filter-unavailable").assertIsDisplayed()
    }

    @Test
    fun rendersEmptyState() {
        render(SessionsUiState())
        rule.onNodeWithText("No sessions yet").assertIsDisplayed()
    }
}
