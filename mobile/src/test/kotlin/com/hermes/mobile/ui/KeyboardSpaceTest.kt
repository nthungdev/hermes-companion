package com.hermes.mobile.ui

import android.os.Looper
import android.view.View
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextInputSelection
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.hermes.mobile.data.GatewayProfile
import com.hermes.mobile.testing.RootHarness
import com.hermes.mobile.testing.saveScreenshot
import com.hermes.mobile.ui.chat.ChatScreen
import com.hermes.mobile.ui.chat.ChatUiState
import com.hermes.mobile.ui.theme.HermesTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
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
 * The chat keeps its height while the on-screen keyboard is open, and the composer keeps its cursor across a
 * recreation. The keyboard is a window inset given to the Compose view, as the system gives it on a phone.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class KeyboardSpaceTest {
    @get:Rule
    val rule = createComposeRule()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private lateinit var view: View

    @After
    fun tearDown() = scope.cancel()

    private fun launch() {
        val harness = RootHarness(
            scope,
            initialDemoMode = true,
            profiles = listOf(GatewayProfile(id = "home", name = "Homelab", gatewayUrl = "https://home.example.com")),
        )
        rule.setContent {
            view = LocalView.current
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
    }

    private fun settle() {
        repeat(5) {
            Shadows.shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(50))
            rule.waitForIdle()
        }
    }

    /** Opens the keyboard: an IME inset of [height] at the bottom, under a [statusBar] at the top. */
    private fun showKeyboard(height: Dp, statusBar: Dp = 0.dp) {
        val density = view.resources.displayMetrics.density
        val px = (height.value * density).toInt()
        rule.runOnIdle {
            val insets = WindowInsetsCompat.Builder()
                .setInsets(WindowInsetsCompat.Type.ime(), Insets.of(0, 0, 0, px))
                .setVisible(WindowInsetsCompat.Type.ime(), true)
                .setInsets(WindowInsetsCompat.Type.statusBars(), Insets.of(0, (statusBar.value * density).toInt(), 0, 0))
                .build()
            ViewCompat.dispatchApplyWindowInsets(view, insets)
        }
        settle()
    }

    private fun heightOf(tag: String): Dp = rule.onNodeWithTag(tag).getUnclippedBoundsInRoot().let { it.bottom - it.top }

    @Test
    @Config(sdk = [35], qualifiers = "w411dp-h914dp-port-xxhdpi")
    fun portraitPhoneHidesTheBottomBarWhileTyping() {
        launch()
        rule.onNodeWithTag("nav-chat").assertIsDisplayed()
        val transcriptBefore = heightOf("chat-messages")
        val keyboard = 330.dp

        showKeyboard(keyboard)
        saveScreenshot("keyboard-screenshots", "portrait-typing", rule.onRoot().captureToImage().asAndroidBitmap())

        rule.onAllNodesWithTag("nav-chat").assertCountEquals(0)
        val root = rule.onRoot().getUnclippedBoundsInRoot()
        val composer = rule.onNodeWithTag("composer").getUnclippedBoundsInRoot()
        // Only the composer's own 10dp padding sits between it and the keyboard, not an 80dp bar.
        val gap = root.bottom - keyboard - composer.bottom
        assertTrue("gap above the keyboard is $gap", gap.value in 0f..12f)
        // The transcript lost only the keyboard's height, not the bar's on top of it.
        val transcriptAfter = heightOf("chat-messages")
        assertTrue(
            "transcript $transcriptAfter with the keyboard, $transcriptBefore without",
            transcriptAfter.value >= transcriptBefore.value - keyboard.value + 70f,
        )
    }

    @Test
    @Config(sdk = [35], qualifiers = "w411dp-h914dp-port-xxhdpi")
    fun aFloatingKeyboardThatTakesNoSpaceKeepsTheBottomBar() {
        launch()
        // Visible but with no bottom inset, as a floating or hardware keyboard reports it.
        showKeyboard(0.dp)
        rule.onNodeWithTag("nav-chat").assertIsDisplayed()
    }

    @Test
    @Config(sdk = [35], qualifiers = "w915dp-h411dp-land-xxhdpi")
    fun landscapePhoneKeepsSomeTranscriptWhileTyping() {
        launch()
        // On a Pixel 7 in landscape the keyboard is about 274dp and the status bar about 30dp, which leaves
        // 107dp for the chat. The composer needs about 64dp of it.
        showKeyboard(274.dp, statusBar = 30.dp)
        saveScreenshot("keyboard-screenshots", "landscape-typing", rule.onRoot().captureToImage().asAndroidBitmap())

        rule.onNodeWithTag("composer").assertIsDisplayed()
        val transcript = heightOf("chat-messages")
        assertTrue("transcript is $transcript with the keyboard open", transcript >= MinTranscriptWhileTyping)
        // The rail would be cut off by the keyboard, so it hides too.
        rule.onAllNodesWithTag("nav-settings").assertCountEquals(0)
    }

    @Test
    @Config(sdk = [35], qualifiers = "w411dp-h914dp-port-xxhdpi")
    fun theCursorStaysInTheDraftAcrossARecreation() {
        val restoration = StateRestorationTester(rule)
        restoration.setContent {
            // The view model outlives the recreation, so the draft text lives outside the restored tree.
            var draft by remember { draftHolder }
            HermesTheme {
                ChatScreen(
                    state = ChatUiState(draftPrompt = draft),
                    onDraftChange = { draft = it },
                    onSendPrompt = {},
                    onSelectQuickPrompt = {},
                    onCancelTurn = {},
                    onRetryLast = {},
                    onRespondApproval = { _, _ -> },
                    onToggleApprovalDetails = {},
                    onNewChat = {},
                    onOpenSetup = {},
                )
            }
        }
        val field = rule.onNode(hasSetTextAction())
        field.performTextInput("Draft that survives rotation")
        field.performTextInputSelection(TextRange(6))
        rule.waitForIdle()

        restoration.emulateSavedInstanceStateRestore()

        val selection = rule.onNode(hasSetTextAction()).fetchSemanticsNode().config[SemanticsProperties.TextSelectionRange]
        assertEquals(TextRange(6), selection)
        assertEquals("Draft that survives rotation", draftHolder.value)
    }

    private val draftHolder = mutableStateOf("")

    private companion object {
        /** About one and a half lines of chat text: what is left on a Pixel 7 in landscape beside the composer. */
        val MinTranscriptWhileTyping = 36.dp
    }
}
