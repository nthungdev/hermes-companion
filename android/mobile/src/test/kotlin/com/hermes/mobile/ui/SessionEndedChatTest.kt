package com.hermes.mobile.ui

import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.hermes.mobile.data.GatewayProfile
import com.hermes.mobile.testing.saveScreenshot
import com.hermes.mobile.ui.chat.ChatAuthor
import com.hermes.mobile.ui.chat.ChatMessage
import com.hermes.mobile.ui.chat.ChatScreen
import com.hermes.mobile.ui.chat.ChatUiState
import com.hermes.mobile.ui.theme.HermesTheme
import com.hermes.watch.protocol.ConnectionState
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w412dp-h892dp-xhdpi")
class SessionEndedChatTest {
    @get:Rule val rule = createComposeRule()

    @Test
    fun endedSessionOffersSettingsInsteadOfRetry() {
        val failure = ConnectionState.Failed("Signed out: the gateway session expired. Sign in again", authRequired = true)
        val prompt = "What is on my calendar today?"
        var opened = false
        rule.setContent {
            HermesTheme {
                ChatScreen(
                    state = ChatUiState(
                        messages = listOf(ChatMessage("1", ChatAuthor.USER, prompt)),
                        connectionState = failure,
                        errorMessage = "The gateway is disconnected",
                        lastFailedPrompt = prompt,
                        offline = true,
                    ),
                    profileStatus = ProfileStatus(
                        listOf(GatewayProfile(id = "home", name = "Home", gatewayUrl = "https://home.example")),
                        "home", failure,
                    ),
                    onDraftChange = {},
                    onSendPrompt = {},
                    onSelectQuickPrompt = {},
                    onCancelTurn = {},
                    onRetryLast = {},
                    onRespondApproval = { _, _ -> },
                    onToggleApprovalDetails = {},
                    onNewChat = {},
                    onOpenSetup = { opened = true },
                )
            }
        }
        saveScreenshot("ended-chat", "chat", rule.onRoot().captureToImage().asAndroidBitmap())
        rule.onNodeWithText("Home · Session ended").assertExists()
        rule.onNodeWithText("Retry").assertDoesNotExist()
        rule.onNodeWithText("Sign in").performClick()
        assertTrue(opened)
    }
}
