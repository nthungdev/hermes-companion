package com.hermes.mobile.ui

import com.hermes.mobile.ui.theme.HermesTheme
import android.os.Looper
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.printToString
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.hermes.mobile.data.DemoHermesGatewayClient
import com.hermes.mobile.data.MobileGatewayManager
import com.hermes.mobile.testing.FakeMobileConfigStore
import com.hermes.mobile.testing.FakeRawGatewayClient
import com.hermes.mobile.testing.FakeWatchSync
import com.hermes.mobile.ui.chat.ChatViewModel
import com.hermes.mobile.ui.sessions.SessionsViewModel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import java.time.Duration

@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], qualifiers = "w411dp-h915dp")
class MobileFlowsComposeTest {
    @get:Rule
    val rule = createComposeRule()

    private val gatewayScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    @After
    fun tearDown() {
        gatewayScope.cancel()
    }

    private fun launchApp(
        initialDemoMode: Boolean = false,
        incomingConfigureUri: String? = null,
        onIncomingConfigureHandled: () -> Unit = {},
    ): FakeMobileConfigStore {
        val configStore = FakeMobileConfigStore(initialDemoMode = initialDemoMode)
        val realClient = FakeRawGatewayClient()
        val demoClient = DemoHermesGatewayClient(scope = gatewayScope, stepDelayMs = 15L)
        val gateway = MobileGatewayManager(
            configStore = configStore,
            realClient = realClient,
            demoClient = demoClient,
            scope = gatewayScope,
        )
        val companionVm = CompanionViewModel(
            configStore = configStore,
            gatewayClient = realClient,
            watchSync = FakeWatchSync(),
            gateway = gateway,
        )
        val chatVm = ChatViewModel(gateway = gateway, configStore = configStore)
        val sessionsVm = SessionsViewModel(gateway = gateway)

        rule.setContent {
            HermesTheme {
                HermesMobileRoot(
                    companionViewModel = companionVm,
                    chatViewModel = chatVm,
                    sessionsViewModel = sessionsVm,
                    incomingConfigureUri = incomingConfigureUri,
                    onIncomingConfigureHandled = onIncomingConfigureHandled,
                    notificationChat = null,
                    onNotificationChatHandled = {},
                    onFirstSend = {},
                )
            }
        }
        rule.waitForIdle()
        return configStore
    }

    private fun waitForText(text: String, substring: Boolean = false, timeoutMillis: Long = 5_000) {
        try {
            rule.waitUntil(timeoutMillis = timeoutMillis) {
                Shadows.shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(20))
                rule.onAllNodesWithText(text, substring = substring).fetchSemanticsNodes().isNotEmpty()
            }
        } catch (t: Throwable) {
            throw AssertionError("Timed out waiting for '$text'. Tree:\n${rule.onRoot().printToString()}", t)
        }
    }

    /**
     * Waits until a scrollable list holds at least [minRows] items. A lazy list only composes the
     * rows in view, so this checks loaded state without depending on the current scroll position.
     */
    private fun waitForListRows(minRows: Int, timeoutMillis: Long = 5_000) {
        val listWithRows = hasScrollToIndexAction() and SemanticsMatcher("has at least $minRows rows") { node ->
            val info = node.config.getOrNull(SemanticsProperties.CollectionInfo)
            info != null && info.rowCount >= minRows
        }
        try {
            rule.waitUntil(timeoutMillis = timeoutMillis) {
                Shadows.shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(20))
                rule.onAllNodes(listWithRows).fetchSemanticsNodes().isNotEmpty()
            }
        } catch (t: Throwable) {
            throw AssertionError("Timed out waiting for a list with $minRows rows. Tree:\n${rule.onRoot().printToString()}", t)
        }
    }

    @Test
    fun setupScreen_validatesUrlsAndTicketOrigin_andSavesValidHttpsConfig() {
        val configStore = launchApp(initialDemoMode = false)

        rule.onNodeWithTag("nav-settings").performClick()
        rule.onNodeWithTag("settings-screen").assertIsDisplayed()

        // Empty URL fails validation.
        rule.onNodeWithText("Save").performScrollTo().performClick()
        rule.onNodeWithText("Enter your Hermes gateway URL").performScrollTo().assertIsDisplayed()

        // Public HTTP host is rejected.
        rule.onNodeWithText("Gateway URL").performScrollTo().performTextInput("http://example.com")
        rule.onNodeWithText("Save").performScrollTo().performClick()
        rule.onNodeWithText("Use https for public hosts (http is allowed only on LAN or Tailscale)")
            .performScrollTo()
            .assertIsDisplayed()

        // Off-origin ticket endpoint is rejected.
        rule.onNodeWithText("Gateway URL").performScrollTo().performTextReplacement("https://hermes.example.com")
        rule.onNodeWithText("Model & ticket settings").performScrollTo().performClick()
        rule.onNodeWithText("Ticket endpoint").performScrollTo().performTextInput("https://evil.example.com/ticket")
        rule.onNodeWithText("Save").performScrollTo().performClick()
        rule.onNodeWithText("Ticket endpoint must stay on the gateway origin")
            .performScrollTo()
            .assertIsDisplayed()

        // Valid HTTPS URL + same-origin ticket path + token saves cleanly.
        rule.onNodeWithText("Ticket endpoint").performScrollTo().performTextReplacement("/api/auth/ws-ticket")
        rule.onNodeWithText("API Token").performScrollTo().performTextInput("hermes-secret-token")
        rule.onNodeWithText("Save").performScrollTo().performClick()

        rule.onNodeWithText("Saved profile \"hermes.example.com\"").performScrollTo().assertIsDisplayed()
        assertEquals("https://hermes.example.com", configStore.savedConfig.gatewayUrl)
        assertEquals("/api/auth/ws-ticket", configStore.savedConfig.ticketEndpoint)
        assertEquals("hermes-secret-token", runBlocking { configStore.readToken() })
    }

    @Test
    fun setupScreen_rejectsMalformedInputsAndSavesPrivateLanHttp() {
        val configStore = launchApp(initialDemoMode = false)

        rule.onNodeWithTag("nav-settings").performClick()
        rule.onNodeWithTag("settings-screen").assertIsDisplayed()

        // Missing scheme is rejected.
        rule.onNodeWithText("Gateway URL").performScrollTo().performTextInput("hermes.example.com")
        rule.onNodeWithText("Save").performScrollTo().performClick()
        rule.onNodeWithText("URL needs http:// or https://").performScrollTo().assertIsDisplayed()

        // Non-http/https scheme is rejected.
        rule.onNodeWithText("Gateway URL").performScrollTo().performTextReplacement("ftp://hermes.example.com")
        rule.onNodeWithText("Save").performScrollTo().performClick()
        rule.onNodeWithText("Only http and https are supported").performScrollTo().assertIsDisplayed()

        // Userinfo in URL is rejected.
        rule.onNodeWithText("Gateway URL").performScrollTo().performTextReplacement("https://user:pass@hermes.example.com")
        rule.onNodeWithText("Save").performScrollTo().performClick()
        rule.onNodeWithText("Put the token in the token field, not in the URL").performScrollTo().assertIsDisplayed()

        // Query string in base URL is rejected.
        rule.onNodeWithText("Gateway URL").performScrollTo().performTextReplacement("https://hermes.example.com?token=abc")
        rule.onNodeWithText("Save").performScrollTo().performClick()
        rule.onNodeWithText("Base URL must not have a query or fragment").performScrollTo().assertIsDisplayed()

        // Protocol-relative ticket endpoint is rejected.
        rule.onNodeWithText("Gateway URL").performScrollTo().performTextReplacement("http://192.168.1.50:8643")
        rule.onNodeWithText("Model & ticket settings").performScrollTo().performClick()
        rule.onNodeWithText("Ticket endpoint").performScrollTo().performTextInput("//evil.com/ticket")
        rule.onNodeWithText("Save").performScrollTo().performClick()
        rule.onNodeWithText("Ticket endpoint must stay on the gateway origin").performScrollTo().assertIsDisplayed()

        // Invalid token with whitespace is rejected.
        rule.onNodeWithText("Ticket endpoint").performScrollTo().performTextReplacement("")
        rule.onNodeWithText("API Token").performScrollTo().performTextInput("bad token")
        rule.onNodeWithText("Save").performScrollTo().performClick()
        rule.onNodeWithText("Token has unsupported characters").performScrollTo().assertIsDisplayed()

        // Private LAN HTTP with valid token saves cleanly.
        rule.onNodeWithText("API Token").performScrollTo().performTextReplacement("lan-token")
        rule.onNodeWithText("Save").performScrollTo().performClick()

        rule.onNodeWithText("Saved profile \"192.168.1.50\"").performScrollTo().assertIsDisplayed()
        assertEquals("http://192.168.1.50:8643", configStore.savedConfig.gatewayUrl)
        assertEquals("lan-token", runBlocking { configStore.readToken() })
    }

    @Test
    fun qrImportScreen_validatesLinksAndPrefillsSetupForm() {
        val configStore = launchApp(initialDemoMode = false)

        rule.onNodeWithTag("nav-settings").performClick()
        rule.onNodeWithText("Scan QR").performClick()
        rule.onNodeWithText("Scan setup QR").assertIsDisplayed()

        // Wrong scheme stays on QR screen and surfaces error.
        rule.onNodeWithText("Configure link").performScrollTo().performTextInput("https://example.com")
        rule.onNodeWithText("Review gateway").performScrollTo().performClick()
        rule.onNodeWithText("Not a hermes-watch://configure link").performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("Scan setup QR").assertIsDisplayed()

        // Public HTTP URL inside QR link is rejected.
        rule.onNodeWithText("Configure link").performScrollTo()
            .performTextReplacement("hermes-watch://configure?url=http%3A%2F%2Fexample.com")
        rule.onNodeWithText("Review gateway").performScrollTo().performClick()
        rule.onNodeWithText("Use https for public hosts (http is allowed only on LAN or Tailscale)")
            .performScrollTo()
            .assertIsDisplayed()

        // Cross-origin ticket endpoint inside QR link is rejected.
        rule.onNodeWithText("Configure link").performScrollTo()
            .performTextReplacement(
                "hermes-watch://configure?url=https%3A%2F%2Fhermes.example.com&ticket_endpoint=https%3A%2F%2Fevil.example%2Ft",
            )
        rule.onNodeWithText("Review gateway").performScrollTo().performClick()
        rule.onNodeWithText("Ticket endpoint must stay on the gateway origin").performScrollTo().assertIsDisplayed()

        // Valid QR link opens host confirmation first, then navigates back to Settings and prefills fields.
        rule.onNodeWithText("Configure link").performScrollTo()
            .performTextReplacement(
                "hermes-watch://configure?url=https%3A%2F%2Fqr.example.com&token=qr-secret&model=gpt-5-mini&ticket_endpoint=%2Fapi%2Fauth%2Fws-ticket",
            )
        rule.onNodeWithText("Review gateway").performScrollTo().performClick()
        rule.onNodeWithTag("qr-confirmation-card").assertIsDisplayed()
        rule.onNodeWithText("qr.example.com").assertIsDisplayed()
        rule.onNodeWithText("Gateway token · Hidden").assertIsDisplayed()
        rule.onNodeWithTag("qr-confirm-save").performScrollTo().performClick()

        rule.onNodeWithTag("settings-screen").assertIsDisplayed()
        rule.onNodeWithText("Imported qr.example.com. Tap Sync to Watch to push without typing.")
            .performScrollTo()
            .assertIsDisplayed()

        rule.onNodeWithText("Save").performScrollTo().performClick()
        rule.onNodeWithText("Saved profile \"qr.example.com\"").performScrollTo().assertIsDisplayed()
        assertEquals("https://qr.example.com", configStore.savedConfig.gatewayUrl)
        assertEquals("/api/auth/ws-ticket", configStore.savedConfig.ticketEndpoint)
        assertEquals("gpt-5-mini", configStore.savedConfig.modelOverride)
        assertEquals("qr-secret", runBlocking { configStore.readToken() })
    }

    @Test
    fun incomingConfigureDeepLink_navigatesToSetupAndPrefills() {
        var handled = false
        launchApp(
            initialDemoMode = false,
            incomingConfigureUri = "hermes-watch://configure?url=https%3A%2F%2Fdeeplink.example.com&token=dl-token",
            onIncomingConfigureHandled = { handled = true },
        )

        rule.onNodeWithTag("settings-screen").assertIsDisplayed()
        rule.onNodeWithText("Imported deeplink.example.com. Tap Sync to Watch to push without typing.")
            .performScrollTo()
            .assertIsDisplayed()
        assertEquals(true, handled)
    }

    @Test
    fun chatSendAndApproveInDemoMode_streamsCompletion() {
        launchApp(initialDemoMode = false)

        // Demo mode is the first switch in Settings, before Auto-read replies.
        rule.onNodeWithTag("nav-settings").performClick()
        rule.onAllNodes(isToggleable())[0].performClick()
        rule.onNodeWithTag("settings-back").performClick()

        waitForText("Demo mode is active", substring = true)

        rule.onNodeWithText("Message Hermes...").performTextInput("Check container status")
        rule.onNodeWithContentDescription("Send prompt").performClick()

        // Appears in both the session title bar and the user message bubble.
        rule.onAllNodesWithText("Check container status").assertCountEquals(2)

        waitForText("Approval needed: terminal")

        // Toggle details card and approve once.
        rule.onNodeWithText("Show details").performScrollTo().performClick()
        rule.onNodeWithText("nas.local", substring = true).performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("Hide details").performScrollTo().performClick()
        rule.onNodeWithText("Show details").performScrollTo().assertIsDisplayed()

        rule.onNodeWithText("Allow once").performScrollTo().performClick()

        waitForText("All six containers are healthy", substring = true)
        rule.onNodeWithText("All six containers are healthy", substring = true).performScrollTo().assertIsDisplayed()
        rule.onAllNodesWithText("Approval needed: terminal").assertCountEquals(0)
    }

    @Test
    fun chatApprovalAlwaysAllowInDemoMode_streamsCompletion() {
        launchApp(initialDemoMode = true)

        waitForText("Check homelab")
        rule.onNodeWithText("Check homelab").performClick()

        waitForText("Approval needed: terminal")
        rule.onNodeWithText("Always allow").performScrollTo().performClick()

        waitForText("All six containers are healthy", substring = true)
        rule.onNodeWithText("All six containers are healthy", substring = true).performScrollTo().assertIsDisplayed()
        rule.onAllNodesWithText("Approval needed: terminal").assertCountEquals(0)
    }

    @Test
    fun chatApprovalDenyInDemoMode_skipsTerminalCommand() {
        launchApp(initialDemoMode = true)

        waitForText("Status check")
        rule.onNodeWithText("Status check").performClick()

        waitForText("Approval needed: terminal")
        rule.onNodeWithText("Decline").performScrollTo().performClick()

        waitForText("Skipped the terminal check as requested", substring = true)
        rule.onNodeWithText("Skipped the terminal check as requested", substring = true).performScrollTo().assertIsDisplayed()
        rule.onAllNodesWithText("Approval needed: terminal").assertCountEquals(0)
    }

    @Test
    fun sessionsListInDemoMode_opensTranscriptAndContinuesInChat() {
        launchApp(initialDemoMode = true)

        rule.onNodeWithTag("nav-history").performClick()

        waitForText("Homelab check")
        rule.onNodeWithText("Homelab check").assertIsDisplayed()
        rule.onNodeWithText("Inbox summary").assertIsDisplayed()
        rule.onNodeWithText("Release rollout").assertIsDisplayed()

        rule.onNodeWithText("Homelab check").performClick()

        waitForText("Are the homelab containers running?")
        rule.onNodeWithText("Showing most recent messages in chronological order.").assertIsDisplayed()
        // The list starts with the history notice and the user's prompt.
        rule.onNode(hasScrollToIndexAction()).performScrollToIndex(2)
        waitForText("Homelab status", substring = true)
        rule.onNodeWithText("Homelab status", substring = true).assertIsDisplayed()

        // Navigating back returns to the sessions list.
        rule.onNodeWithContentDescription("Back to sessions").performClick()
        rule.onNodeWithText("Recent sessions").assertIsDisplayed()

        rule.onNodeWithText("Homelab check").performClick()
        waitForText("Are the homelab containers running?")
        rule.onNodeWithText("Continue").performClick()

        // Chat scrolls to its newest message when history loads, which can take the user's prompt
        // out of composition before a text wait sees it. Wait for the loaded rows and the scroll to
        // settle, then scroll to each message explicitly.
        waitForText("Message Hermes...")
        waitForListRows(minRows = 4)
        rule.waitForIdle()
        rule.onNode(hasScrollToIndexAction()).performScrollToNode(hasText("Are the homelab containers running?"))
        rule.onNodeWithText("Are the homelab containers running?").assertIsDisplayed()
        rule.onNode(hasScrollToIndexAction()).performScrollToIndex(3)
        waitForText("61% capacity", substring = true)
        rule.onNodeWithText("61% capacity", substring = true).assertIsDisplayed()
        rule.onNodeWithText("Homelab check").assertIsDisplayed()
        rule.onNodeWithText("Message Hermes...").assertIsDisplayed()
    }
}
