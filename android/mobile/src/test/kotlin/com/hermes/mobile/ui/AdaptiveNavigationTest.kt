package com.hermes.mobile.ui

import android.os.Looper
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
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
 * The workspace renders a single Chat/Tasks navigation pill: in the top bar on cover/compact phones
 * (with history in a modal drawer), and inside the left history sidebar on unfolded foldables and tablets.
 * Settings is reached through the circular avatar button.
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

    private fun launch(demo: Boolean = true, actionableCount: Int = 0): RootHarness {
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
                    actionableCount = actionableCount,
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

    private fun capture(name: String, openHistoryDrawer: Boolean = false) {
        rule.onNodeWithTag("nav-chat").performClick()
        settle()
        saveScreenshot("adaptive-screenshots", "$name-chat", rule.onRoot().captureToImage().asAndroidBitmap())
        rule.onNodeWithTag("nav-tasks").performClick()
        settle()
        saveScreenshot("adaptive-screenshots", "$name-tasks", rule.onRoot().captureToImage().asAndroidBitmap())
        if (openHistoryDrawer) {
            rule.onNodeWithTag("nav-history").performClick()
            settle()
            saveScreenshot("adaptive-screenshots", "$name-history", rule.onRoot().captureToImage().asAndroidBitmap())
            rule.onNodeWithTag("drawer-close").performClick()
            settle()
        }
        rule.onNodeWithTag("nav-settings").performClick()
        settle()
        saveScreenshot("adaptive-screenshots", "$name-settings", rule.onRoot().captureToImage().asAndroidBitmap())
        rule.onNodeWithTag("open-appearance").performScrollTo().performClick()
        settle()
        saveScreenshot("adaptive-screenshots", "$name-appearance", rule.onRoot().captureToImage().asAndroidBitmap())
    }

    private fun assertSingleNavigation(expectedPlacementTag: String) {
        listOf("workspace-nav-topbar", "workspace-nav-sidebar", "workspace-nav-hidden").forEach { tag ->
            rule.onAllNodesWithTag(tag).assertCountEquals(if (tag == expectedPlacementTag) 1 else 0)
        }
        rule.onAllNodesWithTag("workspace-nav-pill").assertCountEquals(1)
        rule.onAllNodesWithTag("nav-chat").assertCountEquals(1)
        rule.onAllNodesWithTag("nav-tasks").assertCountEquals(1)
    }

    private fun widthOf(tag: String): Dp = rule.onNodeWithTag(tag).getUnclippedBoundsInRoot().let { it.right - it.left }

    @Test
    @Config(sdk = [35], qualifiers = "w375dp-h812dp-xhdpi")
    fun compactCoverUsesTopBarAndDrawer() {
        launch()
        assertSingleNavigation("workspace-nav-topbar")
        rule.onNodeWithTag("workspace-top-bar").assertIsDisplayed()
        rule.onNodeWithTag("nav-history").assertIsDisplayed()
        rule.onAllNodesWithTag("workspace-sidebar-header").assertCountEquals(0)
        val root = rule.onRoot().getUnclippedBoundsInRoot()
        val topBar = rule.onNodeWithTag("workspace-top-bar").getUnclippedBoundsInRoot()
        assertTrue("top bar sits at the top edge: $topBar", topBar.top <= root.top + 1.dp)
        capture("cover-375dp", openHistoryDrawer = true)
    }

    @Test
    @Config(sdk = [35], qualifiers = "w700dp-h1000dp-xhdpi")
    fun mediumWindowUsesSidebarNavigation() {
        launch()
        assertSingleNavigation("workspace-nav-sidebar")
        rule.onNodeWithTag("workspace-sidebar-header").assertIsDisplayed()
        rule.onAllNodesWithTag("workspace-top-bar").assertCountEquals(0)
        val sidebar = rule.onNodeWithTag("pane-list").getUnclippedBoundsInRoot()
        assertTrue("sidebar sits on the start edge: $sidebar", sidebar.left <= 1.dp)
        capture("medium-700dp")
    }

    @Test
    @Config(sdk = [35], qualifiers = "w851dp-h882dp-xhdpi")
    fun unfoldedFoldUsesSidebarAndCapsSettingsWidth() {
        launch()
        assertSingleNavigation("workspace-nav-sidebar")
        rule.onNodeWithTag("nav-settings").performClick()
        settle()
        // Rows stop at a readable width instead of running across the unfolded screen.
        assertTrue(widthOf("open-appearance") <= 640.dp)
        rule.onNodeWithTag("open-appearance").performScrollTo().performClick()
        settle()
        assertTrue(widthOf("appearance-preview") <= 640.dp)
        rule.onNodeWithContentDescription("Back").performClick()
        settle()
        rule.onNodeWithTag("settings-back").performClick()
        settle()
        capture("fold-unfolded-851dp")
    }

    @Test
    @Config(sdk = [35], qualifiers = "w1280dp-h800dp-xhdpi")
    fun wideTabletUsesSidebarNavigation() {
        launch()
        assertSingleNavigation("workspace-nav-sidebar")
        val sidebar = rule.onNodeWithTag("workspace-sidebar-header").getUnclippedBoundsInRoot()
        assertTrue("sidebar header is wide: $sidebar", sidebar.right - sidebar.left >= 200.dp)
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
        val content = rule.onNodeWithText("Demo mode").getUnclippedBoundsInRoot()
        // Settings uses the full width without the sidebar, centering its two readable columns.
        assertTrue("content is centered: $content, root: $root", content.left > 160.dp)
        rule.onNodeWithTag("settings-back").performClick()
        settle()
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
