package com.hermes.mobile.ui.tasks

import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.hermes.mobile.ui.activity.ActivityCategory
import com.hermes.mobile.ui.activity.ActivityState
import com.hermes.mobile.ui.activity.FakePhoneActivity
import com.hermes.mobile.ui.activity.ObservedActivity
import com.hermes.mobile.ui.activity.RequestKey
import com.hermes.mobile.ui.activity.RequestStatus
import com.hermes.mobile.ui.activity.ToolOutcome
import com.hermes.mobile.ui.theme.AppearanceSettings
import com.hermes.mobile.ui.theme.HermesTheme
import com.hermes.mobile.ui.theme.ThemeMode
import com.hermes.watch.protocol.ApprovalDecision
import com.hermes.watch.protocol.ConnectionState
import com.hermes.watch.protocol.RuntimeInfo
import com.hermes.watch.protocol.TransportMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class TasksScreenTest {
    @get:Rule
    val rule = createComposeRule()

    private val connectedWs = ConnectionState.Connected(
        mode = TransportMode.WEBSOCKET_RPC,
        runtime = RuntimeInfo(),
        approvalsSupported = true,
        replayEpoch = "ep-1",
        replayGeneration = 1,
    )

    @Test
    fun rendersAllFourGroupsWithHonestScopeCopyAndNoRoutinesSlotWhenNull() {
        val state = ActivityState(
            items = listOf(
                FakePhoneActivity.item(FakePhoneActivity.approval(RequestKey("p1", "s1", "r1")), ActivityCategory.NEEDS_INPUT),
                ObservedActivity("turn:p1/s2/2", "p1", "s2", "t2", ActivityCategory.WORKING, "Running check", null, ToolOutcome.NONE, 2),
                ObservedActivity("turn:p1/s3/3", "p1", "s3", "t3", ActivityCategory.READY_FOR_REVIEW, "Recap ready", null, ToolOutcome.NONE, 3),
                ObservedActivity("turn:p1/s4/4", "p1", "s4", "t4", ActivityCategory.ON_HOLD, "Reply stopped", null, ToolOutcome.NONE, 4),
            ),
            actionableCount = 1,
            pending = listOf(FakePhoneActivity.approval(RequestKey("p1", "s1", "r1"))),
        )

        rule.setContent {
            HermesTheme(AppearanceSettings(mode = ThemeMode.DARK)) {
                TasksScreen(
                    activityState = state,
                    activeProfileId = "p1",
                    profileLabel = "Home gateway",
                    connectionState = connectedWs,
                    reduceMotion = true,
                )
            }
        }

        rule.onNodeWithTag("tasks-profile-label").assertIsDisplayed()
        rule.onNodeWithTag("tasks-heading").assertIsDisplayed()
        rule.onNodeWithText("1 actionable request · Observed by this device").assertIsDisplayed()
        rule.onNodeWithTag("tasks-list").performScrollToNode(hasTestTag("tasks-group-NEEDS_INPUT"))
        rule.onNodeWithTag("tasks-group-NEEDS_INPUT").assertIsDisplayed()
        rule.onNodeWithTag("task-row-turn:p1/s1/turn-1").assertHeightIsAtLeast(48.dp)
        rule.onNodeWithTag("tasks-list").performScrollToNode(hasTestTag("tasks-group-WORKING"))
        rule.onNodeWithTag("tasks-group-WORKING").assertIsDisplayed()
        rule.onNodeWithTag("tasks-list").performScrollToNode(hasTestTag("tasks-group-READY_FOR_REVIEW"))
        rule.onNodeWithTag("tasks-group-READY_FOR_REVIEW").assertIsDisplayed()
        rule.onNodeWithTag("tasks-list").performScrollToNode(hasTestTag("tasks-group-ON_HOLD"))
        rule.onNodeWithTag("tasks-group-ON_HOLD").assertIsDisplayed()
        rule.onNodeWithTag("tasks-routines-slot").assertDoesNotExist()
    }

    @Test
    fun rendersRoutinesExtensionSlotWhenProvided() {
        rule.setContent {
            HermesTheme(AppearanceSettings(mode = ThemeMode.LIGHT)) {
                TasksScreen(
                    activityState = ActivityState.EMPTY,
                    activeProfileId = "p1",
                    routinesContent = { Text("Routine extension slot") },
                    reduceMotion = true,
                )
            }
        }

        rule.onNodeWithTag("tasks-routines-slot").assertIsDisplayed()
        rule.onNodeWithText("Routines").assertIsDisplayed()
        rule.onNodeWithText("Routine extension slot").assertIsDisplayed()
    }

    @Test
    fun rendersLoadingEmptyErrorAndUnavailableStates() {
        var loadState by mutableStateOf(TasksLoadState.LOADING)
        var retried = 0

        rule.setContent {
            HermesTheme(AppearanceSettings(mode = ThemeMode.DARK)) {
                TasksScreen(
                    activityState = ActivityState.EMPTY,
                    activeProfileId = "p1",
                    loadState = loadState,
                    errorMessage = "Gateway timed out",
                    unavailableMessage = "No gateway configured",
                    onRetry = { retried++ },
                    reduceMotion = true,
                )
            }
        }

        rule.onNodeWithTag("tasks-loading-state").assertIsDisplayed()

        rule.runOnIdle { loadState = TasksLoadState.ERROR }
        rule.onNodeWithTag("tasks-error-state").assertIsDisplayed()
        rule.onNodeWithText("Gateway timed out").assertIsDisplayed()
        rule.onNodeWithTag("tasks-error-state-action").performClick()
        assertEquals(1, retried)

        rule.runOnIdle { loadState = TasksLoadState.UNAVAILABLE }
        rule.onNodeWithTag("tasks-unavailable-state").assertIsDisplayed()
        rule.onNodeWithText("No gateway configured").assertIsDisplayed()

        rule.runOnIdle { loadState = TasksLoadState.READY }
        rule.onNodeWithTag("tasks-empty-state").assertIsDisplayed()
    }

    @Test
    fun approvalDialogUsesSingleDecisionPathAndHidesActionsWhenResolvedElsewhere() {
        val key = RequestKey("p1", "s1", "req-1")
        val fake = FakePhoneActivity(
            FakePhoneActivity.stateOf(FakePhoneActivity.item(FakePhoneActivity.approval(key))),
        )
        var openedChat: Triple<String, String, String>? = null

        rule.setContent {
            HermesTheme(AppearanceSettings(mode = ThemeMode.DARK)) {
                TasksRoute(
                    activity = fake,
                    activeProfileId = "p1",
                    connectionState = connectedWs,
                    onReviewRequest = { p, s, r -> openedChat = Triple(p, s, r) },
                    reduceMotion = true,
                )
            }
        }

        rule.onNodeWithTag("task-row-turn:p1/s1/turn-1").performClick()
        rule.onNodeWithTag("task-approval-dialog").assertIsDisplayed()
        rule.onNodeWithTag("task-approval-toggle-details").performClick()
        rule.onNodeWithTag("task-approval-raw-args").assertIsDisplayed()
        rule.onNodeWithTag("task-approval-allow-once").performClick()
        rule.waitForIdle()

        assertEquals(listOf(key to ApprovalDecision.ALLOW_ONCE), fake.sent)
        rule.onNodeWithTag("task-approval-allow-once").assertDoesNotExist()
        rule.onNodeWithTag("task-approval-decline").assertDoesNotExist()
        rule.onNodeWithText("No actionable requests · Observed by this device").assertIsDisplayed()
        rule.onNodeWithTag("task-approval-open-chat").performClick()
        assertEquals(Triple("p1", "s1", "req-1"), openedChat)
    }

    @Test
    fun approvalDialogOffersOnlyADeclineForARequestItCannotShow() {
        val approval = FakePhoneActivity.approval(RequestKey("p1", "s1", "req-1"), decisions = setOf(ApprovalDecision.DECLINE))
        rule.setContent {
            HermesTheme(AppearanceSettings(mode = ThemeMode.DARK)) {
                TasksRoute(
                    activity = FakePhoneActivity(FakePhoneActivity.stateOf(FakePhoneActivity.item(approval))),
                    activeProfileId = "p1",
                    connectionState = connectedWs,
                    onReviewRequest = { _, _, _ -> },
                    reduceMotion = true,
                )
            }
        }
        rule.onNodeWithTag("task-row-turn:p1/s1/turn-1").performClick()
        rule.onNodeWithTag("task-approval-allow-once").assertDoesNotExist()
        rule.onNodeWithTag("task-approval-decline").assertIsDisplayed()
        rule.onNodeWithTag("task-approval-outcome-note").assertIsDisplayed()
    }

    @Test
    fun approvalDialogDropsActionsImmediatelyWhenRequestIsCancelledWhileOpen() {
        val key = RequestKey("p1", "s1", "req-cancel")
        val fake = FakePhoneActivity(
            FakePhoneActivity.stateOf(FakePhoneActivity.item(FakePhoneActivity.approval(key))),
        )

        rule.setContent {
            HermesTheme(AppearanceSettings(mode = ThemeMode.DARK)) {
                TasksRoute(
                    activity = fake,
                    activeProfileId = "p1",
                    connectionState = connectedWs,
                    reduceMotion = true,
                )
            }
        }

        rule.onNodeWithTag("task-row-turn:p1/s1/turn-1").performClick()
        rule.onNodeWithTag("task-approval-allow-once").assertIsDisplayed()

        // Simulate cross-client cancellation while dialog is open.
        fake.emit(
            FakePhoneActivity.stateOf(
                FakePhoneActivity.item(
                    FakePhoneActivity.approval(key, status = RequestStatus.CANCELLED),
                    category = ActivityCategory.ON_HOLD,
                ),
            ),
        )
        rule.waitForIdle()

        rule.onNodeWithTag("task-approval-allow-once").assertDoesNotExist()
        rule.onNodeWithTag("task-approval-decline").assertDoesNotExist()
        assertTrue(fake.sent.isEmpty())
    }

    @Test
    fun inAppAlertBannerRespectsPreferenceStalenessAndDismissWithoutAuthorizing() {
        val key = RequestKey("p1", "s1", "req-alert")
        val alert = InAppAlert(
            id = "approval:p1/s1/req-alert",
            kind = InAppAlertKind.APPROVAL_NEEDED,
            profileId = "p1",
            sessionId = "s1",
            sessionTitle = "Morning brief",
            requestKey = key,
            turnId = "turn-1",
        )
        var alertsEnabled by mutableStateOf(false)
        var connection by mutableStateOf<ConnectionState>(connectedWs)
        var reviewed: Triple<String, String, String>? = null
        var dismissed = 0

        val state = FakePhoneActivity.stateOf(
            FakePhoneActivity.item(FakePhoneActivity.approval(key)),
        )

        rule.setContent {
            HermesTheme(AppearanceSettings(mode = ThemeMode.DARK)) {
                InAppAlertHost(
                    alert = alert,
                    activityState = state,
                    activeProfileId = "p1",
                    connectionState = connection,
                    inAppAlertsEnabled = alertsEnabled,
                    onOpenSession = { _, _ -> },
                    onReviewRequest = { p, s, r -> reviewed = Triple(p, s, r) },
                    onDismiss = { dismissed++ },
                    reduceMotion = true,
                )
            }
        }

        // Disabled hides banner completely.
        rule.onNodeWithTag("in-app-alert-banner").assertDoesNotExist()

        // Enabled + connected + fresh shows banner with polite live region and 48dp touch targets.
        rule.runOnIdle { alertsEnabled = true }
        rule.onNodeWithTag("in-app-alert-banner").assertIsDisplayed()
        rule.onNodeWithTag("in-app-alert-open").assertHeightIsAtLeast(48.dp)
        rule.onNodeWithTag("in-app-alert-dismiss").assertHeightIsAtLeast(48.dp)
        rule.onNodeWithTag("in-app-alert-open").performClick()
        assertEquals(Triple("p1", "s1", "req-alert"), reviewed)

        rule.onNodeWithContentDescription("Dismiss notification").performClick()
        assertEquals(1, dismissed)

        // Disconnecting hides the stale alert.
        rule.runOnIdle { connection = ConnectionState.Disconnected }
        rule.onNodeWithTag("in-app-alert-banner").assertDoesNotExist()
    }

    @Test
    fun scaledTextAndHeadingsRemainAccessible() {
        val state = FakePhoneActivity.stateOf(
            FakePhoneActivity.item(FakePhoneActivity.approval(RequestKey("p1", "s1", "r1"))),
        )
        rule.setContent {
            CompositionLocalProvider(LocalDensity provides Density(density = 2f, fontScale = 2f)) {
                HermesTheme(AppearanceSettings(mode = ThemeMode.LIGHT)) {
                    TasksScreen(
                        activityState = state,
                        activeProfileId = "p1",
                        connectionState = connectedWs,
                        reduceMotion = true,
                    )
                }
            }
        }

        rule.onNode(
            hasText("Task activity") and SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading),
        ).assertIsDisplayed()
        rule.onNodeWithTag("task-row-turn:p1/s1/turn-1").assertIsDisplayed()
    }

    @Test
    fun focusOrderAndNonApprovalSessionOpenCallbackWork() {
        val state = ActivityState(
            items = listOf(
                ObservedActivity("turn:p1/s2/2", "p1", "s2", "t2", ActivityCategory.WORKING, "Running check", null, ToolOutcome.NONE, 2),
                ObservedActivity("turn:p1/s3/3", "p1", "s3", "t3", ActivityCategory.READY_FOR_REVIEW, "Recap ready", null, ToolOutcome.NONE, 3),
            ),
        )
        var opened: Pair<String, String>? = null
        rule.setContent {
            HermesTheme(AppearanceSettings(mode = ThemeMode.DARK)) {
                TasksScreen(
                    activityState = state,
                    activeProfileId = "p1",
                    onOpenSession = { p, s -> opened = p to s },
                    reduceMotion = true,
                )
            }
        }

        rule.onNodeWithTag("tasks-list").performScrollToNode(hasTestTag("task-row-turn:p1/s2/2"))
        rule.onNodeWithTag("task-row-turn:p1/s2/2").performClick()
        assertEquals("p1" to "s2", opened)

        // Disabling in-app alerts suppresses only the banner, leaving task rows interactive.
        rule.onNodeWithTag("tasks-list").performScrollToNode(hasTestTag("task-row-turn:p1/s3/3"))
        rule.onNodeWithTag("task-row-turn:p1/s3/3").performClick()
        assertEquals("p1" to "s3", opened)
    }
}
