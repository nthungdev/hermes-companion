package com.hermes.mobile.ui

import android.content.ClipData
import android.os.Looper
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.printToString
import androidx.compose.ui.test.rightClick
import androidx.compose.ui.test.withKeyDown
import androidx.compose.ui.semantics.SemanticsActions
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.hermes.mobile.testing.RootHarness
import com.hermes.mobile.ui.theme.HermesTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import java.time.Duration

/** Hardware keyboard and mouse input: Enter, Ctrl+N, Esc, right-click menus, and dropped text. */
@OptIn(ExperimentalTestApi::class)
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], qualifiers = "w851dp-h882dp")
class KeyboardAndPointerTest {
    @get:Rule
    val rule = createComposeRule()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val shortcuts = ShortcutRegistry()

    @After
    fun tearDown() = scope.cancel()

    private fun launch(): RootHarness {
        val harness = RootHarness(scope, initialDemoMode = true)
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
                    shortcuts = shortcuts,
                )
            }
        }
        idle()
        return harness
    }

    private fun idle() {
        repeat(4) {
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

    private fun composer() = rule.onNode(hasSetTextAction() and hasAnyAncestor(hasTestTag("composer")))

    private fun typeAndFocus(text: String) {
        composer().performClick()
        composer().performTextInput(text)
        idle()
    }

    @Test
    fun enterSendsTheDraft() {
        val harness = launch()
        typeAndFocus("Status check")
        composer().performKeyInput { pressKey(Key.Enter) }
        waitUntil("the user message") { harness.chat.state.value.messages.any { it.text == "Status check" } }
        assertEquals("", harness.chat.state.value.draftPrompt)
    }

    @Test
    fun shiftEnterDoesNotSend() {
        val harness = launch()
        typeAndFocus("First line")
        composer().performKeyInput { withKeyDown(Key.ShiftLeft) { pressKey(Key.Enter) } }
        idle()
        assertTrue(harness.chat.state.value.messages.isEmpty())
        assertTrue(harness.chat.state.value.draftPrompt.startsWith("First line"))
    }

    @Test
    fun ctrlNStartsANewChat() {
        val harness = launch()
        waitUntil("the sessions list") { rule.onAllNodesWithTag("session-demo-homelab").fetchSemanticsNodes().isNotEmpty() }
        rule.onNode(hasTestTag("session-demo-homelab")).performClick()
        waitUntil("the session to load") {
            val state = harness.chat.state.value
            state.sessionId == "demo-homelab" && state.messages.isNotEmpty() && !state.loadingSession
        }
        composer().performClick()
        composer().performKeyInput { withKeyDown(Key.CtrlLeft) { pressKey(Key.N) } }
        idle()
        assertTrue(harness.chat.state.value.messages.isEmpty())
        assertNull(harness.chat.state.value.sessionId)
        rule.onNodeWithText("Ask Hermes anything").assertIsDisplayed()
    }

    @Test
    fun escCancelsARunningTurn() {
        val harness = launch()
        // The demo homelab check stops at an approval, so the turn stays running.
        rule.onNodeWithText("Check homelab").performClick()
        waitUntil("the approval") { rule.onAllNodesWithText("Allow once").fetchSemanticsNodes().isNotEmpty() }
        assertTrue(harness.chat.state.value.isTurnActive)
        // The composer is disabled during a turn, so focus sits on another control, here the Allow once button.
        rule.onNodeWithText("Allow once").performSemanticsAction(SemanticsActions.RequestFocus)
        rule.onNodeWithText("Allow once").performKeyInput { pressKey(Key.Escape) }
        waitUntil("the turn to end") { !harness.chat.state.value.isTurnActive }
        assertFalse(harness.chat.state.value.isTurnActive)
    }

    @Test
    fun escWithNothingFocusedReachesTheRootThroughTheActivity() {
        val harness = launch()
        rule.onNodeWithText("Check homelab").performClick()
        waitUntil("the approval") { rule.onAllNodesWithText("Allow once").fetchSemanticsNodes().isNotEmpty() }
        // Ctrl+N does nothing during a reply, so it reports the key as not handled.
        assertFalse(rule.runOnIdle { shortcuts.handler!!.invoke(MobileShortcut.NEW_CHAT) })
        // MainActivity.onKeyDown hands shortcuts that no view handled to the registry.
        val handled = rule.runOnIdle { shortcuts.handler!!.invoke(MobileShortcut.CANCEL_TURN) }
        assertTrue(handled)
        waitUntil("the turn to end") { !harness.chat.state.value.isTurnActive }
        // With no reply running, Esc is left alone so it can still go back.
        assertFalse(rule.runOnIdle { shortcuts.handler!!.invoke(MobileShortcut.CANCEL_TURN) })
    }

    @Test
    fun rightClickOnAMessageOpensItsMenu() {
        val harness = launch()
        typeAndFocus("Status check")
        composer().performKeyInput { pressKey(Key.Enter) }
        waitUntil("the user message") { harness.chat.state.value.messages.isNotEmpty() }
        idle()
        rule.onAllNodesWithTag("message-bubble").onFirst().performMouseInput { rightClick() }
        idle()
        rule.onNodeWithText("Select text").assertIsDisplayed()
        rule.onNodeWithText("Share").assertIsDisplayed()
    }

    @Test
    fun droppedTextJoinsTheDraft() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val clip = ClipData.newPlainText("note", "disk usage on nas")
        clip.addItem(ClipData.Item("and the backup log"))
        assertEquals("disk usage on nas\nand the backup log", droppedText(clip, context))
        assertNull(droppedText(null, context))
        assertNull(droppedText(ClipData.newPlainText("blank", "  "), context))
        assertEquals("check", appendDroppedText("", "check"))
        assertEquals("Please check", appendDroppedText("Please", "check"))
        assertEquals("Please\ncheck", appendDroppedText("Please\n", "check"))
    }
}
