package com.hermes.mobile.ui.tasks

import android.os.Looper
import androidx.compose.material3.adaptive.Posture
import androidx.compose.material3.adaptive.WindowAdaptiveInfo
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.window.core.layout.WindowSizeClass
import com.hermes.mobile.testing.FakeRoutineClient
import com.hermes.mobile.testing.RootHarness
import com.hermes.mobile.testing.routineProfiles
import com.hermes.mobile.testing.saveScreenshot
import com.hermes.mobile.ui.HermesMobileRoot
import com.hermes.mobile.ui.theme.AppearanceSettings
import com.hermes.mobile.ui.theme.HermesTheme
import com.hermes.mobile.ui.theme.ThemeMode
import com.hermes.watch.protocol.ConnectionState
import com.hermes.watch.protocol.GatewayOpResult
import com.hermes.watch.protocol.TransportMode
import java.time.Duration
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Routines inside the whole phone app: gating, the section's states and the confirmation. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w390dp-h844dp-xhdpi")
class RoutinesRootTest {
    @get:Rule
    val rule = createComposeRule()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val client = FakeRoutineClient()
    private lateinit var harness: RootHarness

    @After
    fun tearDown() = scope.cancel()

    private fun launch(mode: ThemeMode = ThemeMode.DARK, fontScale: Float? = null) {
        harness = RootHarness(scope, initialDemoMode = false, profiles = routineProfiles, realClient = client)
        val routines = RoutinesViewModel(harness.gateway)
        rule.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale ?: density.fontScale)) {
                HermesTheme(AppearanceSettings(mode = mode)) {
                    HermesMobileRoot(
                        companionViewModel = harness.companion,
                        chatViewModel = harness.chat,
                        sessionsViewModel = harness.sessions,
                        routinesViewModel = routines,
                        appearance = harness.appearance,
                        incomingConfigureUri = null,
                        onIncomingConfigureHandled = {},
                        notificationChat = null,
                        onNotificationChatHandled = {},
                        onFirstSend = {},
                        windowAdaptiveInfo = WindowAdaptiveInfo(WindowSizeClass.compute(390f, 844f), Posture()),
                    )
                }
            }
        }
        scope.launch { harness.gateway.ensureConnected() }
        settle()
        rule.onNodeWithTag("nav-tasks").performClick()
        settle()
        rule.onNodeWithTag("tasks-screen").assertIsDisplayed()
    }

    private fun settle() {
        repeat(5) {
            Shadows.shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(50))
            rule.waitForIdle()
        }
    }

    private fun scrollTo(tag: String) {
        rule.onNodeWithTag("tasks-list").performScrollToNode(hasTestTag("tasks-routines-slot"))
        rule.onNodeWithTag(tag).performScrollTo()
    }

    private fun count(tag: String) = rule.onAllNodesWithTag(tag).fetchSemanticsNodes().size

    private fun click(tag: String) {
        scrollTo(tag)
        rule.onNodeWithTag(tag).performClick()
        settle()
    }

    private fun shot(name: String) =
        saveScreenshot("routines-screenshots", name, rule.onRoot().captureToImage().asAndroidBitmap())

    private fun dialogShot(name: String) =
        saveScreenshot("routines-screenshots", name, rule.onNode(isDialog()).captureToImage().asAndroidBitmap())

    private fun assertNoRoutinesUi() {
        rule.onNodeWithTag("tasks-routines-slot").assertDoesNotExist()
        rule.onNodeWithText("Routines").assertDoesNotExist()
        rule.onNodeWithTag("routines-section").assertDoesNotExist()
        assertTrue(client.calls.isEmpty())
    }

    private fun assertCoreStillWorks() {
        rule.onNodeWithTag("tasks-empty-state").assertIsDisplayed()
        rule.onNodeWithTag("nav-chat").performClick()
        settle()
        rule.onNodeWithTag("composer").assertIsDisplayed()
    }

    @Test
    fun absentCapabilityShowsNoRoutinesAndLeavesChatAndTasks() {
        client.capabilities = setOf("event-replay-v1")
        launch()
        assertNoRoutinesUi()
        shot("hidden-capability-absent-dark")
        assertCoreStillWorks()
    }

    @Test
    fun absentCapabilityInLight() {
        client.capabilities = emptySet()
        launch(ThemeMode.LIGHT)
        assertNoRoutinesUi()
        shot("hidden-capability-absent-light")
    }

    @Test
    fun httpOnlyShowsNoRoutines() {
        client.mode = TransportMode.HTTP_SSE
        launch()
        assertNoRoutinesUi()
        assertCoreStillWorks()
    }

    @Test
    fun deniedListShowsNoControls() {
        client.listAnswer = GatewayOpResult.Denied
        launch()
        scrollTo("routines-denied")
        rule.onNodeWithTag("routines-denied").assertIsDisplayed()
        assertEquals(0, count("routine-row-job-1"))
        shot("denied-dark")
    }

    @Test
    fun populatedDark() = populated(ThemeMode.DARK, "dark")

    @Test
    fun populatedLight() = populated(ThemeMode.LIGHT, "light")

    private fun populated(mode: ThemeMode, suffix: String) {
        launch(mode)
        scrollTo("routine-row-job-2")
        rule.onNodeWithText("Weekly recap").assertIsDisplayed()
        rule.onNodeWithText("0 17 * * 5").assertIsDisplayed()
        assertEquals(1, rule.onAllNodesWithText("Next run", substring = true, useUnmergedTree = true).fetchSemanticsNodes().size)
        rule.onNodeWithText("PAUSED", useUnmergedTree = true).assertIsDisplayed()
        // Actions stay behind the row, so one stray tap changes nothing.
        assertEquals(0, count("routine-remove-job-1"))
        shot("populated-$suffix")

        click("routine-row-job-1")
        scrollTo("routine-pause-job-1")
        rule.onNodeWithContentDescription("Pause Weekly recap").assertIsDisplayed()
        rule.onAllNodesWithText("Edit").assertCountEquals(0)
        shot("expanded-$suffix")

        click("routine-remove-job-1")
        rule.onNodeWithTag("routine-remove-dialog").assertIsDisplayed()
        rule.onNodeWithText("Remove Weekly recap?").assertIsDisplayed()
        dialogShot("confirm-remove-$suffix")
    }

    @Test
    fun cancelSendsNothingAndConfirmRemovesOnce() {
        launch()
        click("routine-row-job-1")
        click("routine-remove-job-1")
        rule.onNodeWithTag("routine-remove-cancel").performClick()
        settle()
        rule.onNodeWithTag("routine-remove-dialog").assertDoesNotExist()
        assertTrue(client.calls.none { it.startsWith("remove") })

        click("routine-remove-job-1")
        rule.onNodeWithTag("routine-remove-confirm").performClick()
        settle()
        assertEquals(listOf("remove job-1"), client.calls.filter { it.startsWith("remove") })
        assertEquals(0, count("routine-row-job-1"))
        assertEquals(1, count("routine-row-job-2"))
    }

    @Test
    fun pauseAndResumeFollowTheGatewaysAnswer() {
        launch()
        click("routine-row-job-1")
        click("routine-pause-job-1")
        assertEquals(1, count("routine-resume-job-1"))
        click("routine-resume-job-1")
        assertEquals(1, count("routine-pause-job-1"))
        assertEquals(listOf("pause job-1", "resume job-1"), client.calls.filterNot { it == "list" })
    }

    @Test
    fun leavingTasksDropsAnUnconfirmedRemoval() {
        launch()
        click("routine-row-job-1")
        click("routine-remove-job-1")
        // A touch cannot pass the dialog, but a notification or shortcut can change the tab under it.
        rule.onNodeWithTag("nav-chat").performClick()
        settle()
        rule.onNodeWithTag("nav-tasks").performClick()
        settle()
        rule.onNodeWithTag("routine-remove-dialog").assertDoesNotExist()
        assertTrue(client.calls.none { it.startsWith("remove") })
    }

    @Test
    fun switchingProfilesShowsOnlyTheNewProfilesRoutines() {
        launch()
        scrollTo("routine-row-job-1")
        scope.launch {
            harness.configStore.selectProfile("homelab")
            harness.gateway.ensureConnected()
        }
        settle()
        assertEquals(0, count("routine-row-job-1"))
        scrollTo("routines-empty")
        rule.onNodeWithTag("routines-empty").assertIsDisplayed()
        shot("empty-dark")
    }

    @Test
    fun emptyLight() {
        client.jobs["https://studio.example.com"] = emptyList()
        launch(ThemeMode.LIGHT)
        scrollTo("routines-empty")
        shot("empty-light")
    }

    @Test
    fun disconnectingHidesTheSection() {
        launch()
        scrollTo("routine-row-job-1")
        client.emit(ConnectionState.Reconnecting(1, null))
        settle()
        rule.onNodeWithTag("tasks-routines-slot").assertDoesNotExist()
    }

    @Test
    fun largeTextKeepsEveryControlAndItsTargetSize() {
        launch(fontScale = 2f)
        click("routine-row-job-1")
        listOf("routine-row-job-1", "routine-pause-job-1", "routine-remove-job-1").forEach {
            scrollTo(it)
            rule.onNodeWithTag(it).assertIsDisplayed().assertHeightIsAtLeast(48.dp)
        }
        scrollTo("routine-row-job-1")
        rule.onNodeWithTag("routine-row-job-1")
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Expanded"))
        shot("large-text-dark")
    }
}
