package com.hermes.mobile.ui

import androidx.activity.OnBackPressedDispatcher
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import androidx.window.core.layout.WindowSizeClass
import com.hermes.mobile.data.DemoHermesGatewayClient
import com.hermes.mobile.data.GatewayProfile
import com.hermes.mobile.data.InMemoryAppearanceRepository
import com.hermes.mobile.data.MobileGatewayManager
import com.hermes.mobile.notifications.ChatDestination
import com.hermes.mobile.notifications.ChatGateway
import com.hermes.mobile.notifications.NotificationApprovalTarget
import com.hermes.mobile.testing.FakeMobileConfigStore
import com.hermes.mobile.testing.FakeRawGatewayClient
import com.hermes.mobile.testing.FakeWatchSync
import com.hermes.mobile.testing.RootHarness
import com.hermes.mobile.testing.saveScreenshot
import com.hermes.mobile.ui.activity.RequestKey
import com.hermes.mobile.ui.chat.BriefArtwork
import com.hermes.mobile.ui.chat.ChatViewModel
import com.hermes.mobile.ui.sessions.SessionsViewModel
import com.hermes.mobile.ui.theme.AppearanceSettings
import com.hermes.mobile.ui.theme.HermesTheme
import com.hermes.mobile.ui.theme.ThemeMode
import com.hermes.watch.protocol.GatewayFeature
import com.hermes.watch.protocol.GatewayFeatures
import com.hermes.watch.protocol.GatewayMutationResult
import com.hermes.watch.protocol.GatewayOpResult
import com.hermes.watch.protocol.GatewayProject
import com.hermes.watch.protocol.HermesGatewayClient
import com.hermes.watch.protocol.ProjectOperations
import com.hermes.watch.protocol.ProjectSession
import com.hermes.watch.protocol.SessionMutationReceipt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * End-to-end integration tests for Assignment K (`OMA-183`):
 * - H device preference bindings wired live to E (ChatScreen), G (TasksRoute, InAppAlertHost), Settings, and Appearance
 * - G real TasksRoute replacing TasksPlaceholderScreen with live D actionableCount
 * - InAppAlertHost suppression when inAppAlertsEnabled is toggled off
 * - Notification approval deep-link routing and stale target rejection
 * - Core-only mode keeping unverified optional operations (J + unnegotiated F) disabled
 * - MobileGatewayManager implementing ProjectOperations without auto-reconnecting on mutations
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class IntegrationKRootTest {
    @get:Rule
    val rule = createComposeRule()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private val profiles = listOf(
        GatewayProfile(
            id = "studio",
            name = "Studio",
            gatewayUrl = "https://studio.example.com",
        ),
        GatewayProfile(
            id = "homelab",
            name = "Homelab",
            gatewayUrl = "https://home.example.com",
        ),
    )

    @After
    fun tearDown() {
        scope.cancel()
    }

    private fun adaptiveInfo(widthDp: Int, heightDp: Int) =
        androidx.compose.material3.adaptive.WindowAdaptiveInfo(
            windowSizeClass = WindowSizeClass.compute(widthDp.toFloat(), heightDp.toFloat()),
            windowPosture = androidx.compose.material3.adaptive.Posture(),
        )

    private fun settle() {
        rule.waitForIdle()
        rule.mainClock.advanceTimeBy(400)
        rule.waitForIdle()
    }

    private fun waitUntil(message: String, timeoutMs: Long = 5_000L, condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            settle()
            if (condition()) return
            Thread.sleep(20)
        }
        throw AssertionError("Timed out waiting for: $message")
    }

    @Test
    @Config(sdk = [35], qualifiers = "w390dp-h844dp-xhdpi")
    fun devicePreferenceBindingsPersistFromAppearanceAndSettings() = runBlocking {
        val harness = RootHarness(scope, initialDemoMode = true, profiles = profiles)
        rule.setContent {
            HermesTheme(settings = AppearanceSettings(mode = ThemeMode.DARK)) {
                HermesMobileRoot(
                    companionViewModel = harness.companion,
                    chatViewModel = harness.chat,
                    sessionsViewModel = harness.sessions,
                    appearance = harness.appearance,
                    incomingConfigureUri = null,
                    onIncomingConfigureHandled = {},
                    notificationChat = null,
                    onNotificationChatHandled = {},
                    onFirstSend = {},
                    windowAdaptiveInfo = adaptiveInfo(390, 844),
                )
            }
        }
        settle()

        // Navigate to Settings -> Appearance and verify H's local preference controls are wired.
        rule.onNodeWithTag("nav-settings").performClick()
        settle()
        rule.onNodeWithTag("open-appearance").performScrollTo().performClick()
        settle()
        rule.onNodeWithTag("appearance-screen").assertIsDisplayed()

        rule.onNodeWithTag("appearance-artwork-moonlight").performScrollTo().performClick()
        rule.onNodeWithTag("appearance-in-app-alerts").performScrollTo().performClick()
        rule.onNodeWithTag("appearance-reduce-motion").performScrollTo().performClick()
        settle()

        val persisted = harness.appearance.devicePreferences.first()
        assertEquals(BriefArtwork.MOONLIGHT, persisted.briefArtwork)
        assertFalse(persisted.inAppAlertsEnabled)
        assertTrue(persisted.reduceMotion)

        val bindings = harness.companion.devicePreferenceBindings()
        assertEquals(BriefArtwork.MOONLIGHT, bindings.forChat.briefArtwork)
        assertTrue(bindings.forChat.reduceMotion)
        assertFalse(bindings.forTasks.inAppAlertsEnabled)
        assertTrue(bindings.forTasks.reduceMotion)
    }

    @Test
    @Config(sdk = [35], qualifiers = "w390dp-h844dp-xhdpi")
    fun realTasksRouteUsesLiveActivityCountAndInAppAlertRespectsToggle() {
        val harness = RootHarness(scope, initialDemoMode = true, profiles = profiles)
        rule.setContent {
            HermesTheme(settings = AppearanceSettings(mode = ThemeMode.DARK)) {
                HermesMobileRoot(
                    companionViewModel = harness.companion,
                    chatViewModel = harness.chat,
                    sessionsViewModel = harness.sessions,
                    appearance = harness.appearance,
                    incomingConfigureUri = null,
                    onIncomingConfigureHandled = {},
                    notificationChat = null,
                    onNotificationChatHandled = {},
                    onFirstSend = {},
                    windowAdaptiveInfo = adaptiveInfo(390, 844),
                )
            }
        }
        settle()

        // No manual actionableCount passed; badge should start absent.
        rule.onAllNodesWithTag("tasks-badge").assertCountEquals(0)

        // Start a demo turn that pauses on an approval request.
        rule.onNodeWithText("Check homelab").performClick()
        waitUntil("live pending approval in D") {
            harness.chat.activity.state.value.actionableCount == 1
        }
        val expectedSessionId = harness.chat.state.value.sessionId!!
        val expectedRequestId = harness.chat.activity.state.value.pending.single().key.requestId

        // Live badge updates automatically from D without caller override.
        rule.onNodeWithTag("tasks-badge", useUnmergedTree = true).assertIsDisplayed()
        rule.onNodeWithText("1", useUnmergedTree = true).assertIsDisplayed()

        // Switching to Tasks displays the single-slot InAppAlertHost banner (since Chat is no longer visible).
        rule.onNodeWithTag("nav-tasks").performClick()
        settle()
        rule.onNodeWithTag("tasks-screen").assertIsDisplayed()
        rule.onNodeWithTag("in-app-alert-banner").assertIsDisplayed()

        // Disabling in-app alerts hides the banner without cancelling or resolving the pending request.
        harness.companion.setInAppAlertsEnabled(false)
        settle()
        rule.onAllNodesWithTag("in-app-alert-banner").assertCountEquals(0)
        assertEquals(1, harness.chat.activity.state.value.actionableCount)

        // Re-enabling shows the banner again, and tapping Open navigates straight back to the approval in Chat.
        harness.companion.setInAppAlertsEnabled(true)
        settle()
        rule.onNodeWithTag("in-app-alert-open").performClick()
        settle()
        assertEquals(expectedSessionId, harness.chat.state.value.sessionId)
        assertEquals(expectedRequestId, harness.chat.activity.state.value.pending.single().key.requestId)
        rule.onNodeWithText("Allow once").performScrollTo().assertIsDisplayed()
    }

    @Test
    @Config(sdk = [35], qualifiers = "w390dp-h844dp-xhdpi")
    fun notificationApprovalTargetRoutesExactLiveRequestAndIgnoresStaleTarget() {
        val reviewed = mutableListOf<Triple<String, String, String>>()
        var target by mutableStateOf<NotificationApprovalTarget?>(null)
        var handledCount = 0
        val harness = RootHarness(scope, initialDemoMode = true, profiles = profiles)
        rule.setContent {
            HermesTheme(settings = AppearanceSettings(mode = ThemeMode.DARK)) {
                HermesMobileRoot(
                    companionViewModel = harness.companion,
                    chatViewModel = harness.chat,
                    sessionsViewModel = harness.sessions,
                    appearance = harness.appearance,
                    incomingConfigureUri = null,
                    onIncomingConfigureHandled = {},
                    notificationChat = null,
                    onNotificationChatHandled = {},
                    notificationApprovalTarget = target,
                    onNotificationApprovalTargetHandled = {
                        handledCount++
                        target = null
                    },
                    onFirstSend = {},
                    windowAdaptiveInfo = adaptiveInfo(390, 844),
                    workspaceCallbacks = WorkspaceCallbacks(
                        reviewRequest = { p, s, r -> reviewed.add(Triple(p, s, r)) },
                    ),
                )
            }
        }
        settle()

        // Start a demo turn to produce a live approval.
        rule.onNodeWithText("Check homelab").performClick()
        waitUntil("pending approval") { harness.chat.activity.state.value.pending.isNotEmpty() }
        val liveKey = harness.chat.activity.state.value.pending.single().key

        // Stale request target must NOT invoke reviewRequest.
        target = NotificationApprovalTarget(
            requestKey = RequestKey(liveKey.profileId, liveKey.sessionId, "stale-req-999"),
            destination = ChatDestination(ChatGateway(null, null, demo = true), liveKey.sessionId),
        )
        waitUntil("stale target handled") { handledCount == 1 }
        assertTrue(reviewed.isEmpty())

        // Exact matching live target MUST route through reviewRequest with exact (profileId, sessionId, requestId).
        target = NotificationApprovalTarget(
            requestKey = liveKey,
            destination = ChatDestination(ChatGateway(null, null, demo = true), liveKey.sessionId),
        )
        waitUntil("live target routed") { handledCount == 2 }
        assertEquals(listOf(Triple(liveKey.profileId, liveKey.sessionId, liveKey.requestId)), reviewed)
    }

    @Test
    @Config(sdk = [35], qualifiers = "w390dp-h844dp-xhdpi")
    fun coreOnlyModeKeepsUnverifiedOptionalOperationsDisabled() {
        val harness = RootHarness(scope, initialDemoMode = true, profiles = profiles)
        rule.setContent {
            HermesTheme(settings = AppearanceSettings(mode = ThemeMode.DARK)) {
                HermesMobileRoot(
                    companionViewModel = harness.companion,
                    chatViewModel = harness.chat,
                    sessionsViewModel = harness.sessions,
                    appearance = harness.appearance,
                    incomingConfigureUri = null,
                    onIncomingConfigureHandled = {},
                    notificationChat = null,
                    onNotificationChatHandled = {},
                    onFirstSend = {},
                    windowAdaptiveInfo = adaptiveInfo(390, 844),
                )
            }
        }
        settle()

        // No unverified optional brief header or project context bar on core-only Chat.
        rule.onAllNodesWithTag("brief-header").assertCountEquals(0)
        rule.onAllNodesWithTag("project-context-bar").assertCountEquals(0)

        // History drawer keeps search usable without exposing unnegotiated project picker.
        rule.onNodeWithContentDescription("Open history").performClick()
        settle()
        rule.onAllNodesWithTag("project-picker-chip").assertCountEquals(0)
        rule.onNode(hasSetTextAction() and hasAnyAncestor(hasTestTag("history-drawer"))).assertIsDisplayed()
        rule.onNodeWithContentDescription("Close history").performClick()
        settle()

        // Tasks has no unverified J routines section.
        rule.onNodeWithTag("nav-tasks").performClick()
        settle()
        rule.onNodeWithTag("tasks-screen").assertIsDisplayed()
        rule.onAllNodesWithTag("tasks-routines-slot").assertCountEquals(0)

        // Add-to-chat menu exposes quick prompts only, with no unverified J attachment/skill/connector items.
        rule.onNodeWithTag("nav-chat").performClick()
        settle()
        rule.onNodeWithTag("composer-add-button").performClick()
        settle()
        rule.onNodeWithTag("add-to-chat-menu").assertIsDisplayed()
        rule.onAllNodesWithText("Attach", substring = true).assertCountEquals(0)
        rule.onAllNodesWithText("Skill", substring = true).assertCountEquals(0)
        rule.onAllNodesWithText("Connector", substring = true).assertCountEquals(0)
    }

    @Test
    fun mobileGatewayManagerImplementsProjectOperationsSafely() = runBlocking {
        val calls = mutableListOf<String>()
        val configStore = FakeMobileConfigStore(initialDemoMode = false, initialProfiles = profiles)
        val fakeClient = RecordingProjectGatewayClient(calls)
        val manager = MobileGatewayManager(
            configStore = configStore,
            realClient = fakeClient,
            newRealClient = { fakeClient },
            demoClient = DemoHermesGatewayClient(scope = scope),
            scope = scope,
        )

        // Cast check verifies ProjectOperations is implemented for SessionsViewModel DI.
        val ops: ProjectOperations = manager

        // Mutations must NOT silently auto-reconnect when disconnected.
        val renameDisconnected = ops.rename("s1", "New title", 1L, "req-1")
        assertTrue(renameDisconnected is GatewayMutationResult.Failed)
        assertTrue(calls.none { it == "connect" })

        val archiveDisconnected = ops.setArchived("s1", true, 1L, "req-2")
        assertTrue(archiveDisconnected is GatewayMutationResult.Failed)
        assertTrue(calls.none { it == "connect" })

        // Read operations connect and delegate cleanly.
        val projects = ops.listProjects()
        assertTrue(projects is GatewayOpResult.Ok)
        assertEquals(listOf("proj-1"), (projects as GatewayOpResult.Ok).value.map { it.id })

        val sessions = ops.projectSessions("proj-1")
        assertTrue(sessions is GatewayOpResult.Ok)

        // Connected mutations delegate with revision and requestId intact.
        val renamed = ops.rename("s1", "Renamed", 2L, "req-3")
        assertTrue(renamed is GatewayMutationResult.Confirmed)

        val archived = ops.setArchived("s1", true, 3L, "req-4")
        assertTrue(archived is GatewayMutationResult.Confirmed)

        assertTrue(calls.contains("listProjects"))
        assertTrue(calls.contains("projectSessions:proj-1"))
        assertTrue(calls.contains("rename:s1:2:req-3"))
        assertTrue(calls.contains("setArchived:s1:true:3:req-4"))
        assertTrue(calls.none { it.contains("set_active") })
    }

    @Test
    @Config(sdk = [35], qualifiers = "w390dp-h844dp-xhdpi")
    fun captureIntegratedCoverScreenshots() {
        val harness = RootHarness(scope, initialDemoMode = true, profiles = profiles)
        rule.setContent {
            HermesTheme(settings = AppearanceSettings(mode = ThemeMode.DARK)) {
                HermesMobileRoot(
                    companionViewModel = harness.companion,
                    chatViewModel = harness.chat,
                    sessionsViewModel = harness.sessions,
                    appearance = harness.appearance,
                    incomingConfigureUri = null,
                    onIncomingConfigureHandled = {},
                    notificationChat = null,
                    onNotificationChatHandled = {},
                    onFirstSend = {},
                    windowAdaptiveInfo = adaptiveInfo(390, 844),
                )
            }
        }
        settle()
        saveScreenshot("integration-k", "cover-chat-dark", rule.onRoot().captureToImage().asAndroidBitmap())

        rule.onNodeWithTag("nav-tasks").performClick()
        settle()
        saveScreenshot("integration-k", "cover-tasks-empty-dark", rule.onRoot().captureToImage().asAndroidBitmap())

        rule.onNodeWithTag("nav-chat").performClick()
        settle()
        rule.onNodeWithText("Check homelab").performClick()
        waitUntil("demo approval") { harness.chat.activity.state.value.actionableCount == 1 }

        rule.onNodeWithTag("nav-tasks").performClick()
        settle()
        saveScreenshot("integration-k", "cover-tasks-alert-dark", rule.onRoot().captureToImage().asAndroidBitmap())

        rule.onNodeWithTag("nav-settings").performClick()
        settle()
        saveScreenshot("integration-k", "cover-settings-dark", rule.onRoot().captureToImage().asAndroidBitmap())
    }

    @Test
    @Config(sdk = [35], qualifiers = "w390dp-h844dp-xhdpi")
    fun openingHistoryDrawerDoesNotFocusSearchAndFirstBackClosesDrawer() {
        var backDispatcher: OnBackPressedDispatcher? = null
        val harness = RootHarness(scope, initialDemoMode = true, profiles = profiles)
        rule.setContent {
            backDispatcher = LocalOnBackPressedDispatcherOwner.current?.onBackPressedDispatcher
            HermesTheme(settings = AppearanceSettings(mode = ThemeMode.DARK)) {
                HermesMobileRoot(
                    companionViewModel = harness.companion,
                    chatViewModel = harness.chat,
                    sessionsViewModel = harness.sessions,
                    appearance = harness.appearance,
                    incomingConfigureUri = null,
                    onIncomingConfigureHandled = {},
                    notificationChat = null,
                    onNotificationChatHandled = {},
                    onFirstSend = {},
                    windowAdaptiveInfo = adaptiveInfo(390, 844),
                )
            }
        }
        settle()

        // From Tasks, opening History must not auto-focus the search field.
        rule.onNodeWithTag("nav-tasks").performClick()
        settle()
        rule.onNodeWithContentDescription("Open history").performClick()
        settle()
        val searchInDrawer = hasTestTag("sessions-search-input") and hasAnyAncestor(hasTestTag("history-drawer"))
        rule.onNode(searchInDrawer).assertIsDisplayed()
        rule.onNode(searchInDrawer).assertIsNotFocused()

        // Intentional tap into the search field still focuses it.
        rule.onNode(searchInDrawer).performClick()
        settle()
        rule.onNode(searchInDrawer).assertIsFocused()

        // Close and reopen from Chat: search remains unfocused and the first Back closes the drawer directly.
        rule.onNodeWithContentDescription("Close history").performClick()
        settle()
        rule.onNodeWithTag("nav-chat").performClick()
        settle()
        rule.onNodeWithContentDescription("Open history").performClick()
        settle()
        rule.onNode(searchInDrawer).assertIsDisplayed()
        rule.onNode(searchInDrawer).assertIsNotFocused()

        rule.runOnIdle { backDispatcher!!.onBackPressed() }
        settle()
        rule.onAllNodesWithTag("sessions-search-input").assertCountEquals(0)
        rule.onNodeWithContentDescription("Open history").assertIsDisplayed()
    }

    @Test
    @Config(sdk = [35], qualifiers = "w851dp-h882dp-xhdpi")
    fun captureIntegratedUnfoldedScreenshot() {
        val harness = RootHarness(scope, initialDemoMode = true, profiles = profiles)
        rule.setContent {
            HermesTheme(settings = AppearanceSettings(mode = ThemeMode.DARK)) {
                HermesMobileRoot(
                    companionViewModel = harness.companion,
                    chatViewModel = harness.chat,
                    sessionsViewModel = harness.sessions,
                    appearance = harness.appearance,
                    incomingConfigureUri = null,
                    onIncomingConfigureHandled = {},
                    notificationChat = null,
                    onNotificationChatHandled = {},
                    onFirstSend = {},
                    windowAdaptiveInfo = adaptiveInfo(851, 882),
                )
            }
        }
        settle()
        saveScreenshot("integration-k", "unfolded-workspace-dark", rule.onRoot().captureToImage().asAndroidBitmap())
    }

    private class RecordingProjectGatewayClient(
        private val calls: MutableList<String>,
        private val delegate: FakeRawGatewayClient = FakeRawGatewayClient(),
    ) : HermesGatewayClient by delegate {
        override suspend fun connect(config: com.hermes.watch.protocol.GatewayConfig) =
            delegate.connect(config).also { calls += "connect" }

        override suspend fun listProjects(): GatewayOpResult<List<GatewayProject>> {
            calls += "listProjects"
            return GatewayOpResult.Ok(
                listOf(GatewayProject(id = "proj-1", name = "Companion", primaryFolder = "/work/companion")),
            )
        }

        override suspend fun projectSessions(projectId: String): GatewayOpResult<List<ProjectSession>> {
            calls += "projectSessions:$projectId"
            return GatewayOpResult.Ok(
                listOf(ProjectSession(id = "s1", title = "Check", updatedAtEpochMs = 1L, preview = "hi")),
            )
        }

        override suspend fun rename(
            sessionId: String,
            title: String,
            expectedRevision: Long,
            requestId: String,
        ): GatewayMutationResult {
            calls += "rename:$sessionId:$expectedRevision:$requestId"
            return GatewayMutationResult.Confirmed(
                SessionMutationReceipt(sessionId = sessionId, revision = expectedRevision + 1, title = title),
            )
        }

        override suspend fun setArchived(
            sessionId: String,
            archived: Boolean,
            expectedRevision: Long,
            requestId: String,
        ): GatewayMutationResult {
            calls += "setArchived:$sessionId:$archived:$expectedRevision:$requestId"
            return GatewayMutationResult.Confirmed(
                SessionMutationReceipt(sessionId = sessionId, revision = expectedRevision + 1, archived = archived),
            )
        }
    }
}
