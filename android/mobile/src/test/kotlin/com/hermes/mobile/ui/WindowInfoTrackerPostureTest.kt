package com.hermes.mobile.ui

import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.window.layout.FoldingFeature
import androidx.window.testing.layout.FoldingFeature
import androidx.window.testing.layout.TestWindowLayoutInfo
import androidx.window.testing.layout.WindowLayoutInfoPublisherRule
import com.hermes.mobile.testing.RootHarness
import com.hermes.mobile.ui.theme.HermesTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.rules.TestRule
import org.junit.runner.RunWith
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import java.time.Duration

/**
 * The postures through the real path: Jetpack WindowManager's `WindowInfoTracker` reports a folding feature
 * (published here with the window-testing API), and the app reads it with `currentWindowAdaptiveInfoV2`.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], qualifiers = "w882dp-h851dp")
class WindowInfoTrackerPostureTest {
    private val publisher = WindowLayoutInfoPublisherRule()
    private val compose = createAndroidComposeRule<ComponentActivity>()

    @get:Rule
    val rules: TestRule = RuleChain.outerRule(publisher).around(compose)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    @After
    fun tearDown() = scope.cancel()

    private fun launch() {
        val harness = RootHarness(scope, initialDemoMode = true)
        compose.setContent {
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
                )
            }
        }
        idle()
    }

    private fun idle() {
        repeat(4) {
            Shadows.shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(50))
            compose.waitForIdle()
        }
    }

    private fun publish(state: FoldingFeature.State, orientation: FoldingFeature.Orientation) {
        val feature = FoldingFeature(activity = compose.activity, state = state, orientation = orientation)
        publisher.overrideWindowLayoutInfo(TestWindowLayoutInfo(listOf(feature)))
        idle()
    }

    @Test
    fun halfOpenedHorizontalFoldIsTabletop() {
        launch()
        publish(FoldingFeature.State.HALF_OPENED, FoldingFeature.Orientation.HORIZONTAL)
        assertEquals(1, compose.onAllNodesWithTag("chat-below-hinge").fetchSemanticsNodes().size)
        assertEquals(1, compose.onAllNodesWithTag("workspace-nav-topbar").fetchSemanticsNodes().size)
        assertEquals(1, compose.onAllNodesWithTag("workspace-nav-pill").fetchSemanticsNodes().size)

        // Unfolding flat ends tabletop; the chat goes back to one column.
        publish(FoldingFeature.State.FLAT, FoldingFeature.Orientation.HORIZONTAL)
        assertEquals(0, compose.onAllNodesWithTag("chat-below-hinge").fetchSemanticsNodes().size)
    }
}
