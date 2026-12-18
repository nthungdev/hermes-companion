package com.hermes.mobile.ui

import android.os.Looper
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.hermes.mobile.data.GatewayProfile
import com.hermes.mobile.testing.RootHarness
import com.hermes.mobile.testing.saveScreenshot
import com.hermes.mobile.ui.theme.HermesTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.Duration

/**
 * The navigation follows the window width: a bar on phones, a rail on medium windows and an unfolded
 * Pixel Fold (about 851 by 882dp), and a permanent drawer on wide tablets. Each test saves screenshots
 * of Chat and Settings under `mobile/build/outputs/adaptive-screenshots`.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class AdaptiveNavigationTest {
    @get:Rule
    val rule = createComposeRule()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    @After
    fun tearDown() = scope.cancel()

    private val profiles = listOf(
        GatewayProfile(id = "home", name = "Homelab", gatewayUrl = "https://home.example.com"),
        GatewayProfile(id = "work", name = "Work", gatewayUrl = "https://work.example.com"),
    )

    private fun launch(demo: Boolean = true): RootHarness {
        val harness = RootHarness(scope, initialDemoMode = demo, profiles = profiles)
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
        settle()
        return harness
    }

    private fun settle() {
        repeat(5) {
            Shadows.shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(50))
            rule.waitForIdle()
        }
    }

    private fun capture(name: String) {
        rule.onNodeWithTag("nav-chat").performClick()
        settle()
        saveScreenshot("adaptive-screenshots", "$name-chat", rule.onRoot().captureToImage().asAndroidBitmap())
        rule.onNodeWithTag("nav-sessions").performClick()
        settle()
        saveScreenshot("adaptive-screenshots", "$name-sessions", rule.onRoot().captureToImage().asAndroidBitmap())
        rule.onNodeWithTag("nav-settings").performClick()
        settle()
        saveScreenshot("adaptive-screenshots", "$name-settings", rule.onRoot().captureToImage().asAndroidBitmap())
        rule.onNodeWithTag("open-appearance").performScrollTo().performClick()
        settle()
        saveScreenshot("adaptive-screenshots", "$name-appearance", rule.onRoot().captureToImage().asAndroidBitmap())
    }

    private fun assertOnly(tag: String) {
        val all = listOf("navigation-bar", "navigation-rail", "navigation-drawer")
        all.forEach { candidate ->
            rule.onAllNodesWithTag(candidate).assertCountEquals(if (candidate == tag) 1 else 0)
        }
    }

    private fun widthOf(tag: String): Dp = rule.onNodeWithTag(tag).getUnclippedBoundsInRoot().let { it.right - it.left }

    @Test
    @Config(sdk = [35], qualifiers = "w375dp-h812dp-xhdpi")
    fun compactPhoneUsesBottomBar() {
        launch()
        assertOnly("navigation-bar")
        val root = rule.onRoot().getUnclippedBoundsInRoot()
        val settings = rule.onNodeWithTag("nav-settings").getUnclippedBoundsInRoot()
        // The bar runs along the bottom edge, and its items share the width.
        assertTrue("bar item sits at the bottom: $settings", settings.bottom >= root.bottom - 1.dp)
        assertTrue("bar item is in the right third: $settings", settings.left > root.right / 2)
        capture("compact-375dp")
    }

    @Test
    @Config(sdk = [35], qualifiers = "w700dp-h1000dp-xhdpi")
    fun mediumWindowUsesRail() {
        launch()
        assertOnly("navigation-rail")
        val settings = rule.onNodeWithTag("nav-settings").getUnclippedBoundsInRoot()
        assertTrue("rail item sits on the start edge: $settings", settings.right <= 120.dp)
        capture("medium-700dp")
    }

    @Test
    @Config(sdk = [35], qualifiers = "w851dp-h882dp-xhdpi")
    fun unfoldedFoldUsesRailAndCapsSettingsWidth() {
        launch()
        assertOnly("navigation-rail")
        rule.onNodeWithTag("nav-settings").performClick()
        settle()
        // Rows stop at a readable width instead of running across the unfolded screen.
        assertTrue(widthOf("open-appearance") <= 640.dp)
        rule.onNodeWithTag("open-appearance").performScrollTo().performClick()
        settle()
        assertTrue(widthOf("appearance-preview") <= 640.dp)
        rule.onNodeWithContentDescription("Back").performClick()
        settle()
        capture("fold-unfolded-851dp")
    }

    @Test
    @Config(sdk = [35], qualifiers = "w1280dp-h800dp-xhdpi")
    fun wideTabletUsesPermanentDrawer() {
        launch()
        assertOnly("navigation-drawer")
        val settings = rule.onNodeWithTag("nav-settings").getUnclippedBoundsInRoot()
        // A drawer item is a wide row with its label beside the icon, not a 80dp rail item.
        assertTrue("drawer item is wide: $settings", settings.right - settings.left >= 200.dp)
        capture("expanded-1280dp")
    }

    @Test
    @Config(sdk = [35], qualifiers = "w375dp-h812dp-xhdpi")
    fun statusChipShowsProfileAndSwitchesProfiles() {
        val harness = launch(demo = false)
        rule.onNodeWithText("Homelab · Not connected", substring = true).assertExists()
        rule.onNodeWithTag("profile-status").performClick()
        settle()
        rule.onNodeWithText("Work").performClick()
        settle()
        assertEquals("work", runBlocking { harness.configStore.settings.first() }.activeProfileId)
        rule.onAllNodesWithText("Work · ", substring = true).assertCountEquals(1)
    }

    @Test
    @Config(sdk = [35], qualifiers = "w375dp-h812dp-xhdpi")
    fun switcherSaysPickingAProfileEndsDemoMode() {
        val harness = launch(demo = true)
        rule.onNodeWithTag("profile-status").performClick()
        settle()
        rule.onNodeWithText("Picking a profile turns off Demo mode.").assertExists()
        rule.onNodeWithText("Work").performClick()
        settle()
        val settings = runBlocking { harness.configStore.settings.first() }
        assertEquals("work", settings.activeProfileId)
        assertEquals(false, settings.demoMode)
    }

    @Test
    @Config(sdk = [35], qualifiers = "w2000dp-h1200dp-mdpi")
    fun wideSettingsCentersItsTwoColumns() {
        launch()
        rule.onNodeWithTag("nav-settings").performClick()
        settle()
        val root = rule.onRoot().getUnclippedBoundsInRoot()
        val drawer = rule.onNodeWithTag("nav-settings").getUnclippedBoundsInRoot()
        val content = rule.onNodeWithText("Demo mode").getUnclippedBoundsInRoot()
        // The content column starts well right of the drawer: centered, not pinned to the leading edge.
        assertTrue("content is centered: $content, drawer: $drawer, root: $root", content.left - drawer.right > 80.dp)
        capture("wide-2000dp")
    }

    @Test
    @Config(sdk = [35], qualifiers = "w375dp-h812dp-xhdpi")
    fun statusChipManageProfilesOpensSettings() {
        launch(demo = false)
        rule.onNodeWithTag("profile-status").performClick()
        settle()
        rule.onNodeWithText("Manage profiles").performClick()
        settle()
        rule.onNodeWithTag("settings-screen").assertExists()
    }
}
