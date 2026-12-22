package com.hermes.mobile.ui

import android.os.Looper
import androidx.compose.material3.adaptive.WindowAdaptiveInfo
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.InputModeManager
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.printToString
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.hermes.mobile.config.SharedDraft
import com.hermes.mobile.data.DemoHermesGatewayClient
import com.hermes.mobile.data.GatewayProfile
import com.hermes.mobile.data.MobileGatewayManager
import com.hermes.mobile.launch.LaunchRequest
import com.hermes.mobile.launch.PendingLaunch
import com.hermes.mobile.sync.IncomingPhoneHandoff
import com.hermes.mobile.testing.FakeMobileConfigStore
import com.hermes.mobile.testing.FakeRawGatewayClient
import com.hermes.mobile.testing.FakeWatchSync
import com.hermes.mobile.testing.RootHarness
import com.hermes.mobile.testing.adaptiveInfo
import com.hermes.mobile.testing.book
import com.hermes.mobile.testing.saveScreenshot
import com.hermes.mobile.testing.tabletop
import com.hermes.mobile.ui.chat.ChatViewModel
import com.hermes.mobile.ui.sessions.SessionsViewModel
import com.hermes.mobile.ui.theme.HermesTheme
import com.hermes.mobile.voice.MobileSpeechEvent
import com.hermes.mobile.voice.MobileSpeechInput
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.onCompletion
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.Duration

/**
 * Focused tests for assignment B:
 * - Chat and Tasks only in primary navigation, single navigation across cover/unfolded/hinge layouts
 * - WorkspaceCallbacks and DraftKey/PendingRequestRef contracts
 * - Tasks placeholder with default actionableCount = 0 and badge updates
 * - Preserving draft, focus, session, and pending approval identity across fold, resize, rotation, and back
 * - Entry points with fakes: widget/shortcuts, sharing, QR deep link, watch handoff, streaming, and dictation
 * - Cover and unfolded Chat and Tasks simulated captures
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class WorkspaceRoutesAndFlowsTest {
    @get:Rule
    val rule = createComposeRule()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    @After
    fun tearDown() = scope.cancel()

    private var window by mutableStateOf(adaptiveInfo(390, 844))
    private val profiles = listOf(
        GatewayProfile(id = "home", name = "Homelab", gatewayUrl = "https://home.example.com"),
        GatewayProfile(id = "work", name = "Work", gatewayUrl = "https://work.example.com"),
    )

    private val composerField = hasSetTextAction() and hasAnyAncestor(hasTestTag("composer"))

    private fun settle() {
        repeat(6) {
            Shadows.shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(50))
            rule.waitForIdle()
        }
    }

    private fun waitUntil(what: String, condition: () -> Boolean) {
        try {
            rule.waitUntil(5_000) {
                Shadows.shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(20))
                condition()
            }
        } catch (t: Throwable) {
            throw AssertionError("Timed out waiting for $what. Tree:\n${rule.onRoot().printToString()}", t)
        }
    }

    private class FakeSpeechInput : MobileSpeechInput {
        private val mutableEvents = MutableSharedFlow<MobileSpeechEvent>(extraBufferCapacity = 16)
        var listenCancelledCount = 0
        override fun isAvailable(): Boolean = true
        override fun hasSystemFallback(): Boolean = false
        override fun listen(): Flow<MobileSpeechEvent> =
            mutableEvents.asSharedFlow().onCompletion { cause ->
                if (cause != null) listenCancelledCount++
            }
        override fun stopListening() = Unit

        fun emitReady() {
            mutableEvents.tryEmit(MobileSpeechEvent.Ready)
        }

        fun emitPartial(text: String) {
            mutableEvents.tryEmit(MobileSpeechEvent.Partial(text))
        }
    }

    private fun launchRoot(
        info: WindowAdaptiveInfo = adaptiveInfo(390, 844),
        demoMode: Boolean = true,
        actionableCount: Int = 0,
        callbacks: WorkspaceCallbacks? = null,
        incomingConfigureUri: String? = null,
        onIncomingConfigureHandled: () -> Unit = {},
        incomingHandoffRequested: Boolean = false,
        onIncomingHandoffRequestedHandled: () -> Unit = {},
        pendingHandoff: IncomingPhoneHandoff? = null,
        onPendingHandoffHandled: (Long) -> Unit = {},
        incomingSharedDraft: SharedDraft? = null,
        onIncomingSharedDraftHandled: () -> Unit = {},
        launchRequest: PendingLaunch? = null,
        onLaunchHandled: () -> Unit = {},
        restoration: StateRestorationTester? = null,
    ): RootHarness {
        window = info
        val harness = RootHarness(scope, initialDemoMode = demoMode, profiles = profiles)
        val content: @androidx.compose.runtime.Composable () -> Unit = {
            HermesTheme {
                HermesMobileRoot(
                    companionViewModel = harness.companion,
                    chatViewModel = harness.chat,
                    sessionsViewModel = harness.sessions,
                    appearance = harness.appearance,
                    incomingConfigureUri = incomingConfigureUri,
                    onIncomingConfigureHandled = onIncomingConfigureHandled,
                    incomingHandoffRequested = incomingHandoffRequested,
                    onIncomingHandoffRequestedHandled = onIncomingHandoffRequestedHandled,
                    pendingHandoff = pendingHandoff,
                    onPendingHandoffHandled = onPendingHandoffHandled,
                    incomingSharedDraft = incomingSharedDraft,
                    onIncomingSharedDraftHandled = onIncomingSharedDraftHandled,
                    notificationChat = null,
                    onNotificationChatHandled = {},
                    launch = launchRequest,
                    onLaunchHandled = onLaunchHandled,
                    onFirstSend = {},
                    windowAdaptiveInfo = window,
                    actionableCount = actionableCount,
                    workspaceCallbacks = callbacks,
                )
            }
        }
        if (restoration != null) restoration.setContent(content) else rule.setContent(content)
        settle()
        return harness
    }

    private fun assertExactlyOneNav() {
        rule.onAllNodesWithTag("workspace-nav-pill").assertCountEquals(1)
        rule.onAllNodesWithTag("nav-chat").assertCountEquals(1)
        rule.onAllNodesWithTag("nav-tasks").assertCountEquals(1)
        rule.onAllNodesWithTag("nav-sessions").assertCountEquals(0)
    }

    @Test
    fun destinationsContainOnlyChatAndTasks() {
        assertEquals(listOf(MobileDestination.CHAT, MobileDestination.TASKS), MobileDestination.entries)
    }

    @Test
    fun draftKeyAndPendingRequestRefContractsAreStable() {
        val sessionKey = DraftKey.forSession(profileId = "home", sessionId = "sess-1")
        assertEquals("session:home:sess-1", sessionKey.storageKey)

        val draftA = DraftKey.forNewDraft(profileId = "home", draftId = "draft-1", projectId = "proj-alpha")
        val draftB = DraftKey.forNewDraft(profileId = "home", draftId = "draft-2", projectId = "proj-alpha")
        assertEquals("draft:home:draft-1:proj-alpha", draftA.storageKey)
        assertNotEquals(draftA.storageKey, draftB.storageKey)

        val defaultProjectDraft = DraftKey.forNewDraft(profileId = "home", draftId = "draft-3", projectId = null)
        assertEquals("draft:home:draft-3:", defaultProjectDraft.storageKey)
        assertNull(defaultProjectDraft.projectId)

        val generated = DraftKey.forNewDraft(profileId = "home", projectId = "proj-beta")
        assertTrue(!generated.draftId.isNullOrBlank())

        val ref = PendingRequestRef(profileId = "home", sessionId = "sess-1", requestId = "req-42")
        assertEquals("home", ref.profileId)
        assertEquals("sess-1", ref.sessionId)
        assertEquals("req-42", ref.requestId)
    }

    @Test
    fun reconcileWorkspaceRoutingPreservesScopedDraftAcrossNewChatTransition() {
        val scoped = DraftKey.forNewDraft(profileId = "home", draftId = "draft-scoped", projectId = "proj-alpha")

        // Before newChat() clears the previous sessionId from chatState, the lagging sessionId must not overwrite the scoped draft.
        val whileLagging = reconcileWorkspaceRouting(
            currentDraftKey = scoped,
            currentPendingRequest = null,
            lastSyncedProfileId = "home",
            lastSyncedSessionId = "sess-prev",
            activeProfileId = "home",
            activeSessionId = "sess-prev",
        )
        assertEquals(scoped, whileLagging.draftKey)

        // Once newChat() sets sessionId to null, the scoped draft and its projectId remain intact.
        val afterCleared = reconcileWorkspaceRouting(
            currentDraftKey = whileLagging.draftKey,
            currentPendingRequest = null,
            lastSyncedProfileId = whileLagging.lastSyncedProfileId,
            lastSyncedSessionId = whileLagging.lastSyncedSessionId,
            activeProfileId = "home",
            activeSessionId = null,
        )
        assertEquals(scoped, afterCleared.draftKey)
        assertEquals("proj-alpha", afterCleared.draftKey.projectId)

        // Opening a different session later replaces the draft key cleanly with that session's key.
        val afterOpenSession = reconcileWorkspaceRouting(
            currentDraftKey = afterCleared.draftKey,
            currentPendingRequest = null,
            lastSyncedProfileId = afterCleared.lastSyncedProfileId,
            lastSyncedSessionId = afterCleared.lastSyncedSessionId,
            activeProfileId = "home",
            activeSessionId = "sess-next",
        )
        assertEquals(DraftKey.forSession("home", "sess-next"), afterOpenSession.draftKey)
    }

    @Test
    fun reconcileWorkspaceRoutingPreservesCrossProfileReviewRefUntilProfileChanges() {
        val crossProfileRef = PendingRequestRef(profileId = "work", sessionId = "sess-2", requestId = "req-9")

        // Active profile is still "home" while handoff confirmation dialog is shown: keep the ref.
        val awaitingConfirmation = reconcileWorkspaceRouting(
            currentDraftKey = DraftKey.forSession("home", "sess-1"),
            currentPendingRequest = crossProfileRef,
            lastSyncedProfileId = "home",
            lastSyncedSessionId = "sess-1",
            activeProfileId = "home",
            activeSessionId = "sess-1",
        )
        assertEquals(crossProfileRef, awaitingConfirmation.pendingRequestRef)

        // Confirming the switch to "work" matches the ref's profileId: keep it.
        val confirmed = reconcileWorkspaceRouting(
            currentDraftKey = awaitingConfirmation.draftKey,
            currentPendingRequest = awaitingConfirmation.pendingRequestRef,
            lastSyncedProfileId = awaitingConfirmation.lastSyncedProfileId,
            lastSyncedSessionId = awaitingConfirmation.lastSyncedSessionId,
            activeProfileId = "work",
            activeSessionId = "sess-2",
        )
        assertEquals(crossProfileRef, confirmed.pendingRequestRef)

        // Switching to a different profile ("other") invalidates the stale ref.
        val switchedElsewhere = reconcileWorkspaceRouting(
            currentDraftKey = confirmed.draftKey,
            currentPendingRequest = confirmed.pendingRequestRef,
            lastSyncedProfileId = confirmed.lastSyncedProfileId,
            lastSyncedSessionId = confirmed.lastSyncedSessionId,
            activeProfileId = "other",
            activeSessionId = null,
        )
        assertNull(switchedElsewhere.pendingRequestRef)
    }

    @Test
    @Config(sdk = [35], qualifiers = "w390dp-h844dp-xhdpi")
    fun navSegmentsAndAvatarButtonAcceptKeyboardFocus() {
        var inputModeManager: InputModeManager? = null
        val harness = RootHarness(scope, initialDemoMode = true, profiles = profiles)
        rule.setContent {
            inputModeManager = LocalInputModeManager.current
            HermesTheme {
                HermesMobileRoot(
                    companionViewModel = harness.companion,
                    chatViewModel = harness.chat,
                    sessionsViewModel = harness.sessions,
                    incomingConfigureUri = null,
                    onIncomingConfigureHandled = {},
                    notificationChat = null,
                    onNotificationChatHandled = {},
                    onFirstSend = {},
                    windowAdaptiveInfo = adaptiveInfo(390, 844),
                    actionableCount = 0,
                )
            }
        }
        settle()
        rule.runOnIdle { inputModeManager?.requestInputMode(InputMode.Keyboard) }
        settle()
        rule.onNodeWithTag("nav-chat").performSemanticsAction(SemanticsActions.RequestFocus)
        settle()
        rule.onNodeWithTag("nav-chat").assertIsFocused()

        rule.onNodeWithTag("nav-tasks").performSemanticsAction(SemanticsActions.RequestFocus)
        settle()
        rule.onNodeWithTag("nav-tasks").assertIsFocused()

        rule.onNodeWithTag("nav-settings").performSemanticsAction(SemanticsActions.RequestFocus)
        settle()
        rule.onNodeWithTag("nav-settings").assertIsFocused()
    }

    @Test
    @Config(sdk = [35], qualifiers = "w390dp-h844dp-xhdpi")
    fun retainedReviewRequestCallbackReadsLiveProfileAfterSwitch() {
        var retainedCallback: ((String, String, String) -> Unit)? = null
        val harness = RootHarness(scope, initialDemoMode = false, profiles = profiles)
        rule.setContent {
            HermesTheme {
                HermesMobileRoot(
                    companionViewModel = harness.companion,
                    chatViewModel = harness.chat,
                    sessionsViewModel = harness.sessions,
                    incomingConfigureUri = null,
                    onIncomingConfigureHandled = {},
                    notificationChat = null,
                    onNotificationChatHandled = {},
                    onFirstSend = {},
                    windowAdaptiveInfo = adaptiveInfo(390, 844),
                    tasksContent = { _, onReviewRequest ->
                        if (retainedCallback == null) retainedCallback = onReviewRequest
                    },
                )
            }
        }
        settle()
        rule.onNodeWithTag("nav-tasks").performClick()
        settle()
        assertNotNull(retainedCallback)

        // Switch active profile from "home" to "work" AFTER tasksContent retained the callback.
        harness.companion.selectProfile("work")
        waitUntil("profile switched to work") { harness.companion.state.value.activeProfileId == "work" }
        settle()

        // Invoking the retained callback targeting "home" must detect the live mismatch against "work".
        retainedCallback!!.invoke("home", "sess-home", "req-1")
        waitUntil("cross-profile handoff prompt for home") {
            harness.chat.state.value.handoffProfilePrompt?.requestedProfileId == "home"
        }
        assertEquals("sess-home", harness.chat.state.value.handoffProfilePrompt?.sessionId)
    }

    @Test
    @Config(sdk = [35], qualifiers = "w390dp-h844dp-xhdpi")
    fun tasksDefaultsToZeroWithNoBadge_andShowsBadgeWhenActionableCountIsPositive() {
        launchRoot(info = adaptiveInfo(390, 844), actionableCount = 0)
        assertExactlyOneNav()
        rule.onAllNodesWithTag("tasks-badge").assertCountEquals(0)
        rule.onNodeWithTag("nav-tasks").performClick()
        settle()
        rule.onNodeWithTag("tasks-screen").assertIsDisplayed()
        rule.onNodeWithTag("tasks-empty-state").assertIsDisplayed()
        rule.onNodeWithText("No actionable requests", substring = true).assertIsDisplayed()
    }

    @Test
    @Config(sdk = [35], qualifiers = "w390dp-h844dp-xhdpi")
    fun tasksBadgeDisplaysCountAndCapsAt99Plus() {
        var count by mutableStateOf(3)
        val harness = RootHarness(scope, initialDemoMode = true, profiles = profiles)
        rule.setContent {
            HermesTheme {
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
                    actionableCount = count,
                )
            }
        }
        settle()
        rule.onNodeWithTag("tasks-badge", useUnmergedTree = true).assertIsDisplayed()
        rule.onNodeWithText("3", useUnmergedTree = true).assertIsDisplayed()
        rule.onNodeWithContentDescription("Tasks, 3 needing action").assertExists()

        count = 120
        settle()
        rule.onNodeWithText("99+", useUnmergedTree = true).assertIsDisplayed()
        rule.onNodeWithContentDescription("Tasks, 120 needing action").assertExists()
    }

    @Test
    @Config(sdk = [35], qualifiers = "w851dp-h882dp-xhdpi")
    fun singleNavigationAcrossCoverUnfoldedBookAndTabletop() {
        launchRoot(info = adaptiveInfo(390, 844))
        assertExactlyOneNav()
        rule.onNodeWithTag("workspace-nav-topbar").assertExists()

        window = adaptiveInfo(851, 882)
        settle()
        assertExactlyOneNav()
        rule.onNodeWithTag("workspace-nav-sidebar").assertExists()

        window = adaptiveInfo(851, 882, book(Rect(845f, 0f, 857f, 1764f)))
        settle()
        assertExactlyOneNav()
        rule.onNodeWithTag("workspace-nav-sidebar").assertExists()

        window = adaptiveInfo(882, 851, tabletop(Rect(0f, 840f, 1764f, 862f)))
        settle()
        assertExactlyOneNav()
        rule.onNodeWithTag("workspace-nav-topbar").assertExists()
    }

    @Test
    @Config(sdk = [35], qualifiers = "w851dp-h882dp-xhdpi")
    fun pendingApprovalIdentityAndDraftSurviveTasksFoldResizeAndReviewCallback() {
        val restoration = StateRestorationTester(rule)
        val reviewed = mutableListOf<Triple<String, String, String>>()
        val callbacks = WorkspaceCallbacks(
            reviewRequest = { p, s, r -> reviewed.add(Triple(p, s, r)) },
        )
        val harness = launchRoot(
            info = adaptiveInfo(851, 882),
            actionableCount = 1,
            callbacks = callbacks,
            restoration = restoration,
        )

        // Start a streaming turn in demo mode that pauses on an approval request.
        rule.onNodeWithText("Check homelab").performClick()
        waitUntil("pending approval") { harness.chat.state.value.liveTurn?.pendingApproval != null }
        val expectedSessionId = harness.chat.state.value.sessionId
        val expectedRequestId = harness.chat.state.value.liveTurn!!.pendingApproval!!.requestId
        assertNotNull(expectedSessionId)

        // Switch to Tasks and verify the pending request identity is preserved and surfaced.
        rule.onNodeWithTag("nav-tasks").performClick()
        settle()
        rule.onNodeWithTag("tasks-screen").assertIsDisplayed()
        rule.onNodeWithTag("tasks-group-NEEDS_INPUT").assertIsDisplayed()
        rule.onNodeWithContentDescription("Review approval", substring = true).performClick()
        settle()
        rule.onNodeWithTag("task-approval-dialog").assertIsDisplayed()
        rule.onNodeWithText("Request $expectedRequestId", substring = true).assertIsDisplayed()

        // Fold to cover, rotate to landscape, and unfold with state restoration.
        window = adaptiveInfo(390, 844)
        restoration.emulateSavedInstanceStateRestore()
        settle()
        assertEquals(expectedRequestId, harness.chat.state.value.liveTurn?.pendingApproval?.requestId)
        rule.onNodeWithTag("task-approval-dialog").assertExists()
        rule.onNodeWithText("Request $expectedRequestId", substring = true).assertExists()

        window = adaptiveInfo(851, 882)
        restoration.emulateSavedInstanceStateRestore()
        settle()
        assertEquals(expectedRequestId, harness.chat.state.value.liveTurn?.pendingApproval?.requestId)
        rule.onNodeWithTag("task-approval-dialog").assertExists()

        // Review request routes back to Chat and fires WorkspaceCallbacks.reviewRequest with exact strings.
        rule.onNodeWithTag("task-approval-open-chat").performClick()
        settle()
        assertEquals(1, reviewed.size)
        assertEquals(Triple(com.hermes.mobile.ui.activity.RequestKey.LOCAL_PROFILE, expectedSessionId!!, expectedRequestId), reviewed.single())
        rule.onNodeWithText("Allow once").performScrollTo().assertIsDisplayed()
    }

    @Test
    @Config(sdk = [35], qualifiers = "w851dp-h882dp-xhdpi")
    fun startScopedDraftCallbackFiresFromSidebarNewChat() {
        val drafts = mutableListOf<Pair<String, String?>>()
        val callbacks = WorkspaceCallbacks(
            startScopedDraft = { p, projectId -> drafts.add(p to projectId) },
        )
        launchRoot(info = adaptiveInfo(851, 882), callbacks = callbacks)
        rule.onNodeWithTag("workspace-new-chat").performClick()
        settle()
        assertEquals(listOf("demo" to null), drafts)
    }

    @Test
    @Config(sdk = [35], qualifiers = "w390dp-h844dp-xhdpi")
    fun widgetLaunchRequestOpensChatWithDraftAndFocusesComposer() {
        var handled = false
        val launch = PendingLaunch(id = "launch-1", request = LaunchRequest.DraftPrompt("Check disk usage"))
        val harness = launchRoot(
            info = adaptiveInfo(390, 844),
            launchRequest = launch,
            onLaunchHandled = { handled = true },
        )
        waitUntil("draft applied") { harness.chat.state.value.draftPrompt == "Check disk usage" }
        assertTrue(handled)
        rule.onNode(composerField and hasText("Check disk usage")).assertIsDisplayed()
    }

    @Test
    @Config(sdk = [35], qualifiers = "w390dp-h844dp-xhdpi")
    fun sharedDraftOpensChatAndPreservesDraftFromTasks() {
        var handled = false
        var shared by mutableStateOf<SharedDraft?>(null)
        val harness = RootHarness(scope, initialDemoMode = true, profiles = profiles)
        rule.setContent {
            HermesTheme {
                HermesMobileRoot(
                    companionViewModel = harness.companion,
                    chatViewModel = harness.chat,
                    sessionsViewModel = harness.sessions,
                    incomingConfigureUri = null,
                    onIncomingConfigureHandled = {},
                    incomingSharedDraft = shared,
                    onIncomingSharedDraftHandled = {
                        handled = true
                        shared = null
                    },
                    notificationChat = null,
                    onNotificationChatHandled = {},
                    onFirstSend = {},
                    windowAdaptiveInfo = adaptiveInfo(390, 844),
                )
            }
        }
        settle()
        rule.onNodeWithTag("nav-tasks").performClick()
        settle()
        rule.onNodeWithTag("tasks-screen").assertIsDisplayed()

        shared = SharedDraft(text = "Shared error log", wasTruncated = false)
        waitUntil("shared draft applied") { handled && harness.chat.state.value.draftPrompt == "Shared error log" }
        rule.onNode(composerField and hasText("Shared error log")).assertIsDisplayed()
    }

    @Test
    @Config(sdk = [35], qualifiers = "w390dp-h844dp-xhdpi")
    fun qrConfigureDeepLinkOpensSettingsFromAvatarWorkspace() {
        var handled = false
        launchRoot(
            info = adaptiveInfo(390, 844),
            demoMode = false,
            incomingConfigureUri = "hermes-watch://configure?url=https%3A%2F%2Fqr-b.example.com&token=t1",
            onIncomingConfigureHandled = { handled = true },
        )
        assertTrue(handled)
        rule.onNodeWithTag("settings-screen").assertIsDisplayed()
        rule.onNodeWithTag("settings-back").assertIsDisplayed().performClick()
        settle()
        assertExactlyOneNav()
        rule.onNodeWithTag("workspace-top-bar").assertIsDisplayed()
    }

    @Test
    @Config(sdk = [35], qualifiers = "w390dp-h844dp-xhdpi")
    fun watchHandoffRoutesToChatAndPromptsOnDifferentProfile() {
        var handledId: Long? = null
        val harness = launchRoot(
            info = adaptiveInfo(390, 844),
            demoMode = false,
            pendingHandoff = IncomingPhoneHandoff(id = 7L, sessionId = "watch-sess-1", profileId = "work"),
            onPendingHandoffHandled = { handledId = it },
        )
        waitUntil("handoff prompt") {
            harness.chat.state.value.handoffProfilePrompt?.sessionId == "watch-sess-1"
        }
        assertEquals(7L, handledId)
        assertEquals("work", harness.chat.state.value.handoffProfilePrompt?.requestedProfileId)
        rule.onNodeWithText("Switch gateway profile?").assertIsDisplayed()
    }

    @Test
    @Config(sdk = [35], qualifiers = "w851dp-h882dp-xhdpi")
    fun streamingAndDictationDraftSurviveFoldAndFocusRestoration() {
        val speech = FakeSpeechInput()
        val configStore = FakeMobileConfigStore(initialDemoMode = true, initialProfiles = profiles)
        val realClient = FakeRawGatewayClient()
        val demoClient = DemoHermesGatewayClient(scope = scope, stepDelayMs = 40L)
        val gateway = MobileGatewayManager(
            configStore = configStore,
            realClient = realClient,
            demoClient = demoClient,
            scope = scope,
        )
        val companion = CompanionViewModel(
            configStore = configStore,
            gatewayClient = realClient,
            watchSync = FakeWatchSync(),
            gateway = gateway,
        )
        val chat = ChatViewModel(
            gateway = gateway,
            configStore = configStore,
            speechInput = speech,
        )
        val sessions = SessionsViewModel(gateway = gateway)

        window = adaptiveInfo(851, 882)
        rule.setContent {
            HermesTheme {
                HermesMobileRoot(
                    companionViewModel = companion,
                    chatViewModel = chat,
                    sessionsViewModel = sessions,
                    incomingConfigureUri = null,
                    onIncomingConfigureHandled = {},
                    notificationChat = null,
                    onNotificationChatHandled = {},
                    onFirstSend = {},
                    windowAdaptiveInfo = window,
                )
            }
        }
        settle()

        // Start dictation and emit partial transcript.
        chat.startVoiceInput()
        settle()
        speech.emitReady()
        speech.emitPartial("Dictated check status")
        waitUntil("partial transcript") { chat.state.value.partialTranscript == "Dictated check status" }

        // Fold to tabletop and back while listening.
        window = adaptiveInfo(882, 851, tabletop(Rect(0f, 840f, 1764f, 862f)))
        settle()
        assertTrue(chat.state.value.isListening)
        assertEquals("Dictated check status", chat.state.value.partialTranscript)

        window = adaptiveInfo(390, 844)
        settle()
        assertTrue(chat.state.value.isListening)
        assertEquals("Dictated check status", chat.state.value.partialTranscript)

        // Stop dictation, keep editable text, and focus across fold.
        chat.stopVoiceInput(cancel = false)
        settle()
        rule.onNode(composerField).performSemanticsAction(SemanticsActions.RequestFocus)
        rule.onNode(composerField).assertIsFocused()

        window = adaptiveInfo(851, 882)
        settle()
        rule.onNode(composerField).assertIsFocused()
    }

    @Test
    @Config(sdk = [35], qualifiers = "w390dp-h844dp-xhdpi")
    fun settingsRoundTripPreservesDraftAndCallsSetChatActiveFalse() {
        val speech = FakeSpeechInput()
        val configStore = FakeMobileConfigStore(initialDemoMode = true, initialProfiles = profiles)
        val realClient = FakeRawGatewayClient()
        val demoClient = DemoHermesGatewayClient(scope = scope, stepDelayMs = 40L)
        val gateway = MobileGatewayManager(
            configStore = configStore,
            realClient = realClient,
            demoClient = demoClient,
            scope = scope,
        )
        val companion = CompanionViewModel(
            configStore = configStore,
            gatewayClient = realClient,
            watchSync = FakeWatchSync(),
            gateway = gateway,
        )
        val chat = ChatViewModel(
            gateway = gateway,
            configStore = configStore,
            speechInput = speech,
        )
        val sessions = SessionsViewModel(gateway = gateway)

        rule.setContent {
            HermesTheme {
                HermesMobileRoot(
                    companionViewModel = companion,
                    chatViewModel = chat,
                    sessionsViewModel = sessions,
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

        // Enter a draft and activate voice input so setChatActive(false) produces an observable stop.
        rule.onNode(composerField).performTextInput("Draft across settings")
        settle()
        chat.startVoiceInput()
        settle()
        speech.emitReady()
        waitUntil("listening active") { chat.state.value.isListening }
        assertEquals(0, speech.listenCancelledCount)

        // Opening Settings disposes ChatScreen, invoking setChatActive(false) which cancels voice input.
        rule.onNodeWithTag("nav-settings").performClick()
        settle()
        rule.onNodeWithTag("settings-screen").assertIsDisplayed()
        assertTrue("expected setChatActive(false) to stop listening", !chat.state.value.isListening)
        assertTrue("expected active listen flow cancelled when Settings opened", speech.listenCancelledCount >= 1)
        assertEquals("Draft across settings", chat.state.value.draftPrompt)

        // Returning from Settings preserves the draft text from ChatViewModel.
        rule.onNodeWithTag("settings-back").performClick()
        settle()
        rule.onNode(composerField and hasText("Draft across settings")).assertIsDisplayed()
        assertEquals("Draft across settings", chat.state.value.draftPrompt)
    }

    @Test
    @Config(sdk = [35], qualifiers = "w390dp-h844dp-xhdpi")
    fun captureCoverChatAndTasks() {
        launchRoot(info = adaptiveInfo(390, 844), actionableCount = 0)
        assertExactlyOneNav()
        saveScreenshot("workspace-screenshots", "cover-chat", rule.onRoot().captureToImage().asAndroidBitmap())
        rule.onNodeWithTag("nav-tasks").performClick()
        settle()
        saveScreenshot("workspace-screenshots", "cover-tasks", rule.onRoot().captureToImage().asAndroidBitmap())
    }

    @Test
    @Config(sdk = [35], qualifiers = "w851dp-h882dp-xhdpi")
    fun captureUnfoldedChatAndTasks() {
        launchRoot(info = adaptiveInfo(851, 882), actionableCount = 0)
        assertExactlyOneNav()
        saveScreenshot("workspace-screenshots", "unfolded-chat", rule.onRoot().captureToImage().asAndroidBitmap())
        rule.onNodeWithTag("nav-tasks").performClick()
        settle()
        saveScreenshot("workspace-screenshots", "unfolded-tasks", rule.onRoot().captureToImage().asAndroidBitmap())
    }
}
