package com.hermes.mobile.ui

import android.os.Looper
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.hermes.mobile.data.GatewayProfile
import com.hermes.mobile.testing.RootHarness
import com.hermes.mobile.ui.theme.HermesTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import java.time.Duration

/**
 * Every control from the former Watch & Setup tab is reachable under Settings, on a phone and on an
 * unfolded Fold. The PR checklist lists the same controls, one per line. Native sign-in has its own
 * test in [NativeSignInProfileTest].
 */
@RunWith(AndroidJUnit4::class)
class SettingsReachabilityTest {
    @get:Rule
    val rule = createComposeRule()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    @After
    fun tearDown() = scope.cancel()

    private fun openSettings() {
        val harness = RootHarness(
            scope,
            initialDemoMode = false,
            profiles = listOf(
                GatewayProfile(id = "home", name = "Homelab", gatewayUrl = "https://home.example.com"),
                GatewayProfile(id = "work", name = "Work", gatewayUrl = "https://work.example.com"),
            ),
        )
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
                )
            }
        }
        idle()
        rule.onNodeWithTag("nav-settings").performClick()
        idle()
    }

    private fun idle() {
        Shadows.shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(50))
        rule.waitForIdle()
    }

    private fun SemanticsNodeInteraction.reachable() = performScrollTo().assertIsDisplayed()

    private fun assertEveryControlReachable() {
        // Top bar
        rule.onNodeWithText("Scan QR").assertIsDisplayed()
        // Profiles
        rule.onNodeWithText("Demo mode").reachable()
        rule.onNodeWithText("Gateway profiles").reachable()
        rule.onNodeWithText("New").reachable()
        rule.onNodeWithContentDescription("Delete Homelab").reachable()
        rule.onNodeWithContentDescription("Delete Work").reachable()
        rule.onNodeWithText("Profile name").reachable()
        rule.onNodeWithText("Gateway URL").reachable()
        rule.onNodeWithText("API Token").reachable()
        rule.onNodeWithText("Show").reachable()
        rule.onNodeWithText("QR / Link").reachable()
        rule.onNodeWithText("Model & ticket settings").reachable().performClick()
        idle()
        rule.onNodeWithText("Fetch models").reachable()
        rule.onNodeWithText("Model override").reachable()
        rule.onNodeWithText("Ticket endpoint").reachable()
        rule.onNodeWithText("Save").reachable()
        rule.onNodeWithText("Test").reachable()
        // Watch
        rule.onNodeWithText("Watch sync").reachable()
        rule.onNodeWithContentDescription("Refresh watches").reachable()
        rule.onNodeWithText("Sync to Watch").reachable()
        rule.onNodeWithText("Watch quick prompts").reachable()
        rule.onNodeWithText("Reset").reachable()
        rule.onNodeWithText("Add quick prompt").reachable()
        rule.onNodeWithText("Add").reachable()
        rule.onNodeWithText("Sync prompts to Watch").reachable()
        // Notifications
        rule.onNodeWithText("Notification settings").reachable()
        rule.onNodeWithText("Auto-read replies").reachable()
        // About
        rule.onNodeWithText("Version", substring = true).reachable()
        // Appearance, a page inside Settings
        rule.onNodeWithTag("open-appearance").reachable().performClick()
        idle()
        rule.onNodeWithText("Mode").reachable()
        rule.onNodeWithText("Colors").reachable()
        rule.onNodeWithText("Pure black").reachable()
        rule.onNodeWithText("Chat text size").reachable()
        rule.onNodeWithContentDescription("Back").performClick()
        idle()
        // QR scanner, a page inside Settings
        rule.onNodeWithText("Scan QR").performClick()
        idle()
        rule.onNodeWithText("Scan setup QR").assertIsDisplayed()
    }

    @Test
    @Config(sdk = [35], qualifiers = "w375dp-h812dp")
    fun everyControlReachableOnPhone() {
        openSettings()
        assertEveryControlReachable()
    }

    @Test
    @Config(sdk = [35], qualifiers = "w851dp-h882dp")
    fun everyControlReachableOnUnfoldedFold() {
        openSettings()
        assertEveryControlReachable()
    }
}
