package com.hermes.mobile.ui

import android.os.Looper
import androidx.compose.material3.adaptive.WindowAdaptiveInfo
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.printToString
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.hermes.mobile.testing.RootHarness
import com.hermes.mobile.testing.adaptiveInfo
import com.hermes.mobile.testing.book
import com.hermes.mobile.testing.saveScreenshot
import com.hermes.mobile.testing.tabletop
import com.hermes.mobile.ui.adaptive.chatPanesDirective
import com.hermes.mobile.ui.theme.HermesTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.Duration

/**
 * Sessions plus Chat as sidebar and detail panes, foldable postures, single navigation placement,
 * and state preservation across resize, fold, and rotation.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PanesAndPosturesTest {
    @get:Rule
    val rule = createComposeRule()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    @After
    fun tearDown() = scope.cancel()

    private var window by mutableStateOf(adaptiveInfo(411, 915))

    private fun launch(info: WindowAdaptiveInfo, restoration: StateRestorationTester? = null): RootHarness {
        window = info
        val harness = RootHarness(scope, initialDemoMode = true)
        val content: @androidx.compose.runtime.Composable () -> Unit = {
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
                    windowAdaptiveInfo = window,
                )
            }
        }
        if (restoration != null) restoration.setContent(content) else rule.setContent(content)
        settle()
        return harness
    }

    private fun resizeTo(restoration: StateRestorationTester, widthDp: Int, heightDp: Int) {
        window = adaptiveInfo(widthDp, heightDp)
        restoration.emulateSavedInstanceStateRestore()
        settle()
    }

    private fun settle() {
        repeat(6) {
            Shadows.shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(50))
            rule.waitForIdle()
        }
    }

    private fun waitForSession(harness: RootHarness, id: String) {
        rule.waitUntil(5_000) {
            Shadows.shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(20))
            val state = harness.chat.state.value
            state.sessionId == id && state.messages.isNotEmpty() && !state.loadingSession
        }
        settle()
    }

    private fun waitForText(text: String) {
        try {
            rule.waitUntil(5_000) {
                Shadows.shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(20))
                rule.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()
            }
        } catch (t: Throwable) {
            throw AssertionError("Timed out waiting for '$text'. Tree:\n${rule.onRoot().printToString()}", t)
        }
    }

    private fun boundsInWindow(tag: String): Rect = rule.onNodeWithTag(tag).fetchSemanticsNode().boundsInRoot.let { local ->
        val origin = rule.onNodeWithTag(tag).fetchSemanticsNode().positionInWindow
        Rect(origin.x, origin.y, origin.x + local.width, origin.y + local.height)
    }

    private fun shot(name: String) =
        saveScreenshot("adaptive-screenshots", name, rule.onRoot().captureToImage().asAndroidBitmap())

    private fun shotWithHinge(name: String, hinge: Rect) {
        val bitmap = rule.onRoot().captureToImage().asAndroidBitmap().copy(android.graphics.Bitmap.Config.ARGB_8888, true)
        val origin = rule.onRoot().fetchSemanticsNode().positionInWindow
        val band = android.graphics.RectF(hinge.left - origin.x, hinge.top - origin.y, hinge.right - origin.x, hinge.bottom - origin.y)
        if (band.height() < 6f) band.inset(0f, -3f)
        if (band.width() < 6f) band.inset(-3f, 0f)
        android.graphics.Canvas(bitmap).drawRect(band, android.graphics.Paint().apply { color = 0x99E53935.toInt() })
        saveScreenshot("adaptive-screenshots", name, bitmap)
    }

    private val composerField = hasSetTextAction() and hasAnyAncestor(hasTestTag("composer"))
    private val selected = SemanticsMatcher.expectValue(SemanticsProperties.Selected, true)

    @Test
    @Config(sdk = [35], qualifiers = "w1280dp-h800dp-xhdpi")
    fun expandedShowsSessionsAndChatSideBySide_andOpensASessionInTheChatPane() {
        val harness = launch(adaptiveInfo(1280, 800))
        rule.onNodeWithTag("pane-list").assertIsDisplayed()
        rule.onNodeWithTag("pane-detail").assertIsDisplayed()
        rule.onAllNodesWithTag("workspace-nav-pill").assertCountEquals(1)
        assertTrue(boundsInWindow("pane-list").right <= boundsInWindow("pane-detail").left)

        waitForText("Homelab check")
        rule.onNodeWithTag("session-demo-homelab").performClick()
        waitForSession(harness, "demo-homelab")
        rule.onNodeWithTag("session-demo-homelab").assert(selected)
        rule.onNode(composerField).assertIsDisplayed()
        settle()
        shot("expanded-1280dp-list-detail")
    }

    @Test
    @Config(sdk = [35], qualifiers = "w851dp-h882dp-xhdpi")
    fun unfoldedFoldShowsBothPanesAndSingleSidebarNav() {
        val harness = launch(adaptiveInfo(851, 882))
        rule.onNodeWithTag("pane-list").assertIsDisplayed()
        rule.onNodeWithTag("pane-detail").assertIsDisplayed()
        rule.onNodeWithTag("workspace-nav-sidebar").assertExists()
        rule.onAllNodesWithTag("workspace-nav-pill").assertCountEquals(1)
        waitForText("Homelab check")
        rule.onNodeWithTag("session-demo-homelab").performClick()
        waitForSession(harness, "demo-homelab")
        settle()
        shot("fold-unfolded-851dp-list-detail")
    }

    @Test
    @Config(sdk = [35], qualifiers = "w411dp-h915dp-xhdpi")
    fun compactKeepsOnePaneAndOpensHistoryFromDrawer() {
        launch(adaptiveInfo(411, 915))
        rule.onAllNodesWithTag("pane-list").assertCountEquals(0)
        rule.onNodeWithTag("workspace-nav-topbar").assertExists()
        rule.onAllNodesWithTag("workspace-nav-pill").assertCountEquals(1)
        rule.onNodeWithTag("nav-history").performClick()
        settle()
        waitForText("Homelab check")
        rule.onNodeWithTag("session-demo-homelab").performClick()
        waitForText("Continue")
        rule.onNodeWithText("Continue").assertIsDisplayed()
    }

    @Test
    @Config(sdk = [35], qualifiers = "w1280dp-h915dp-xhdpi")
    fun selectedSessionAndDraftSurviveAResize() {
        val restoration = StateRestorationTester(rule)
        val harness = launch(adaptiveInfo(1280, 800), restoration)
        waitForText("Homelab check")
        rule.onNodeWithTag("session-demo-homelab").performClick()
        waitForSession(harness, "demo-homelab")
        rule.onNode(composerField).performTextInput("Half-typed follow up")
        settle()

        // Shrink to a cover/phone window: the activity is recreated with the new size.
        resizeTo(restoration, 411, 915)
        rule.onAllNodesWithTag("pane-list").assertCountEquals(0)
        rule.onNodeWithTag("workspace-nav-topbar").assertExists()
        rule.onAllNodesWithTag("workspace-nav-pill").assertCountEquals(1)
        rule.onNode(composerField and hasText("Half-typed follow up")).assertIsDisplayed()
        rule.onAllNodesWithText("Homelab check").fetchSemanticsNodes().isNotEmpty().let(::assertTrue)
        assertEquals("demo-homelab", harness.chat.state.value.sessionId)

        // And back to the wide window: the same session is still marked in the sidebar.
        resizeTo(restoration, 1280, 800)
        rule.onNodeWithTag("workspace-nav-sidebar").assertExists()
        rule.onAllNodesWithTag("workspace-nav-pill").assertCountEquals(1)
        rule.onNodeWithTag("session-demo-homelab").assert(selected)
        rule.onNode(composerField and hasText("Half-typed follow up")).assertIsDisplayed()
    }

    @Test
    @Config(sdk = [35], qualifiers = "w1280dp-h915dp-xhdpi")
    fun selectedSessionAndDraftSurviveARotation() {
        val restoration = StateRestorationTester(rule)
        val harness = launch(adaptiveInfo(411, 915), restoration)
        rule.onNodeWithTag("nav-history").performClick()
        settle()
        waitForText("Homelab check")
        rule.onNodeWithTag("session-demo-homelab").performClick()
        waitForText("Continue")
        rule.onNodeWithText("Continue").performClick()
        waitForSession(harness, "demo-homelab")
        rule.onNode(composerField).performTextInput("Draft before rotating")
        settle()

        // Landscape phone: 915 by 411dp.
        resizeTo(restoration, 915, 411)
        assertEquals("demo-homelab", harness.chat.state.value.sessionId)
        rule.onNode(composerField and hasText("Draft before rotating")).assertIsDisplayed()
        rule.onNodeWithTag("workspace-nav-sidebar").assertExists()
        rule.onAllNodesWithTag("workspace-nav-pill").assertCountEquals(1)

        resizeTo(restoration, 411, 915)
        rule.onNodeWithTag("workspace-nav-topbar").assertExists()
        rule.onAllNodesWithTag("workspace-nav-pill").assertCountEquals(1)
        rule.onNode(composerField and hasText("Draft before rotating")).assertIsDisplayed()
        assertEquals("demo-homelab", harness.chat.state.value.sessionId)
    }

    @Test
    @Config(sdk = [35], qualifiers = "w882dp-h851dp-xhdpi")
    fun unfoldingDoesNotFocusTheComposerUntilATap() {
        // In touch mode buttons take no focus, so a focus request on the chat pane lands on the composer.
        InstrumentationRegistry.getInstrumentation().setInTouchMode(true)
        launch(adaptiveInfo(411, 851))
        rule.onAllNodes(isFocused()).assertCountEquals(0)

        window = adaptiveInfo(882, 851)
        settle()
        rule.onNodeWithTag("workspace-nav-sidebar").assertExists()
        rule.onAllNodes(isFocused()).assertCountEquals(0)

        rule.onNode(composerField).performClick()
        settle()
        rule.onNode(composerField).assertIsFocused()
    }

    @Test
    fun paneScaffoldNeverMovesFocusByItself() {
        listOf(adaptiveInfo(411, 915), adaptiveInfo(882, 851), adaptiveInfo(915, 411), adaptiveInfo(1280, 800)).forEach {
            assertFalse(chatPanesDirective(it).shouldAutoFocusCurrentDestination)
        }
    }

    @Test
    @Config(sdk = [35], qualifiers = "w882dp-h851dp-xhdpi")
    fun foldingIntoTabletopAndBackKeepsTheComposerFocused() {
        val hinge = Rect(0f, 840f, 1764f, 862f)
        launch(adaptiveInfo(882, 851))
        rule.onNode(composerField).performClick()
        rule.onNode(composerField).performTextInput("Typed while folding")
        settle()
        rule.onNode(composerField).assertIsFocused()

        window = adaptiveInfo(882, 851, tabletop(hinge))
        settle()
        assertEquals(1, rule.onAllNodesWithTag("chat-below-hinge").fetchSemanticsNodes().size)
        rule.onNodeWithTag("workspace-nav-topbar").assertExists()
        rule.onAllNodesWithTag("workspace-nav-pill").assertCountEquals(1)
        rule.onNode(composerField and hasText("Typed while folding")).assertIsFocused()

        window = adaptiveInfo(882, 851)
        settle()
        assertEquals(0, rule.onAllNodesWithTag("chat-below-hinge").fetchSemanticsNodes().size)
        rule.onNodeWithTag("workspace-nav-sidebar").assertExists()
        rule.onAllNodesWithTag("workspace-nav-pill").assertCountEquals(1)
        rule.onNode(composerField and hasText("Typed while folding")).assertIsFocused()
    }

    @Test
    @Config(sdk = [35], qualifiers = "w882dp-h851dp-xhdpi")
    fun tabletopPutsTheComposerBelowTheHinge() {
        val hinge = Rect(0f, 840f, 1764f, 862f)
        val harness = launch(adaptiveInfo(882, 851, tabletop(hinge)))
        rule.onNodeWithTag("workspace-nav-topbar").assertExists()
        rule.onAllNodesWithTag("workspace-nav-pill").assertCountEquals(1)
        rule.onAllNodesWithTag("pane-list").assertCountEquals(0)

        rule.onNodeWithTag("nav-history").performClick()
        settle()
        waitForText("Homelab check")
        rule.onNodeWithTag("session-demo-homelab").performClick()
        waitForText("Continue")
        rule.onNodeWithText("Continue").performClick()
        rule.waitUntil(5_000) {
            Shadows.shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(20))
            val state = harness.chat.state.value
            state.sessionId == "demo-homelab" && state.messages.isNotEmpty() && !state.loadingSession
        }
        settle()

        val messages = boundsInWindow("chat-messages")
        val composer = boundsInWindow("composer")
        assertTrue("message list ends at or above the hinge top: $messages", messages.bottom <= hinge.top + 0.5f)
        assertTrue("composer starts at or below the hinge bottom: $composer", composer.top >= hinge.bottom - 0.5f)
        assertTrue("lower half starts below the hinge", boundsInWindow("chat-below-hinge").top >= hinge.bottom - 0.5f)
        shotWithHinge("fold-tabletop", hinge)
    }

    @Test
    @Config(sdk = [35], qualifiers = "w851dp-h882dp-xhdpi")
    fun bookPutsThePanesOnEitherSideOfTheHinge() {
        val hinge = Rect(845f, 0f, 857f, 1764f)
        launch(adaptiveInfo(851, 882, book(hinge)))
        val list = boundsInWindow("pane-list")
        val detail = boundsInWindow("pane-detail")
        rule.onNodeWithTag("workspace-nav-sidebar").assertExists()
        rule.onAllNodesWithTag("workspace-nav-pill").assertCountEquals(1)
        assertTrue("list pane ends at the hinge: $list", list.right <= hinge.left + 0.5f)
        assertTrue("chat pane starts after the hinge: $detail", detail.left >= hinge.right - 0.5f)
        shotWithHinge("fold-book", hinge)
    }

    @Test
    @Config(sdk = [35], qualifiers = "w851dp-h882dp-xhdpi")
    fun flatFoldIgnoresTheNonSeparatingHinge() {
        launch(adaptiveInfo(851, 882))
        assertTrue(boundsInWindow("pane-list").width < 851f)
        assertEquals(0, rule.onAllNodesWithTag("chat-below-hinge").fetchSemanticsNodes().size)
    }
}
