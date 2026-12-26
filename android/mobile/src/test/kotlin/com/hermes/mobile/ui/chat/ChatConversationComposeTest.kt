package com.hermes.mobile.ui.chat

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextInputSelection
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.unit.Density
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.hermes.mobile.data.GatewayProfile
import com.hermes.mobile.testing.saveScreenshot
import com.hermes.mobile.ui.DraftKey
import com.hermes.mobile.ui.ProfileStatus
import com.hermes.mobile.ui.activity.ActivityCategory
import com.hermes.mobile.ui.activity.ActivityState
import com.hermes.mobile.ui.activity.DecisionBlock
import com.hermes.mobile.ui.activity.FakePhoneActivity
import com.hermes.mobile.ui.activity.RequestKey
import com.hermes.mobile.ui.activity.RequestStatus
import com.hermes.mobile.ui.activity.ToolOutcome
import com.hermes.mobile.ui.theme.AppearanceSettings
import com.hermes.mobile.ui.theme.ChatTextSize
import com.hermes.mobile.ui.theme.HermesTheme
import com.hermes.mobile.ui.theme.LocalHermesRoles
import com.hermes.mobile.ui.theme.ThemeMode
import com.hermes.watch.protocol.ApprovalDecision
import com.hermes.watch.protocol.ConnectionState
import com.hermes.watch.protocol.RuntimeInfo
import com.hermes.watch.protocol.ToolStatus
import com.hermes.watch.protocol.TransportMode
import com.hermes.watch.protocol.TurnPhase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-xxhdpi")
class ChatConversationComposeTest {
    @get:Rule
    val rule = createComposeRule()

    private val connectedWs = ConnectionState.Connected(
        mode = TransportMode.WEBSOCKET_RPC,
        runtime = RuntimeInfo(),
        approvalsSupported = true,
    )

    private fun renderChat(
        state: ChatUiState,
        settings: AppearanceSettings = AppearanceSettings(mode = ThemeMode.DARK),
        draftKey: DraftKey? = null,
        projectContext: ChatProjectContext? = null,
        activityState: ActivityState? = null,
        onDecideActivity: ((RequestKey, ApprovalDecision) -> Unit)? = null,
        briefMetadata: BriefMetadata? = null,
        briefArtwork: BriefArtwork = BriefArtwork.SUNRISE,
        attachmentsByMessageId: Map<String, List<ChatAttachment>> = emptyMap(),
        stagedAttachments: List<ChatAttachment> = emptyList(),
        onRemoveStagedAttachment: (String) -> Unit = {},
        addToChatOptions: List<AddToChatOption> = emptyList(),
        voiceMessageIds: Set<String> = emptySet(),
        reduceMotion: Boolean = false,
        onDraftChange: (String) -> Unit = {},
        onSendPrompt: () -> Unit = {},
        onCancelTurn: () -> Unit = {},
        onToggleApprovalDetails: () -> Unit = {},
        onToggleReadAloud: (ChatMessage) -> Unit = {},
        onDismissVoiceError: () -> Unit = {},
        fontScale: Float = 1f,
    ) {
        rule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(baseDensity.density, fontScale)) {
                HermesTheme(settings = settings) {
                    ChatScreen(
                        state = state,
                        onDraftChange = onDraftChange,
                        onSendPrompt = onSendPrompt,
                        onSelectQuickPrompt = {},
                        onCancelTurn = onCancelTurn,
                        onRetryLast = {},
                        onRespondApproval = { _, _ -> },
                        onToggleApprovalDetails = onToggleApprovalDetails,
                        onNewChat = {},
                        onOpenSetup = {},
                        onToggleReadAloud = onToggleReadAloud,
                        onDismissVoiceError = onDismissVoiceError,
                        draftKey = draftKey,
                        projectContext = projectContext,
                        activityState = activityState,
                        onDecideActivity = onDecideActivity,
                        briefMetadata = briefMetadata,
                        briefArtwork = briefArtwork,
                        attachmentsByMessageId = attachmentsByMessageId,
                        stagedAttachments = stagedAttachments,
                        onRemoveStagedAttachment = onRemoveStagedAttachment,
                        addToChatOptions = addToChatOptions,
                        voiceMessageIds = voiceMessageIds,
                        reduceMotion = reduceMotion,
                    )
                }
            }
        }
    }

    @Test
    fun newChatShowsPortraitQuickPromptsAndProjectSlot() {
        renderChat(
            state = ChatUiState(
                quickPrompts = listOf("What is on my calendar?", "Summarize recent fixes"),
                connectionState = connectedWs,
            ),
            projectContext = ChatProjectContext(label = "Gateway default", isDefault = true),
            settings = AppearanceSettings(mode = ThemeMode.LIGHT),
        )
        rule.onNodeWithTag("new-chat-portrait").assertIsDisplayed()
        rule.onNodeWithTag("project-context-bar").assertIsDisplayed()
        rule.onNodeWithText("Ask Hermes anything").assertIsDisplayed()
        rule.onNodeWithText("What is on my calendar?").assertIsDisplayed()
        saveScreenshot("assignment-e", "new-chat-light", rule.onRoot().captureToImage().asAndroidBitmap())
    }

    @Test
    fun newChatDarkAndPureBlackRender() {
        renderChat(
            state = ChatUiState(
                quickPrompts = listOf("Summarize recent fixes"),
                connectionState = connectedWs,
            ),
            settings = AppearanceSettings(mode = ThemeMode.DARK, pureBlack = true),
        )
        rule.onNodeWithTag("new-chat-portrait").assertIsDisplayed()
        saveScreenshot("assignment-e", "new-chat-pure-black", rule.onRoot().captureToImage().asAndroidBitmap())
    }

    @Test
    fun verifiedBriefShowsArtworkAndLinksOnlyExistingRequest() {
        val requestKey = RequestKey(profileId = "home", sessionId = "brief-1", requestId = "req-1")
        val approval = FakePhoneActivity.approval(requestKey, toolName = "calendar.update", status = RequestStatus.OPEN)
        val activity = FakePhoneActivity.stateOf(FakePhoneActivity.item(approval))
        renderChat(
            state = ChatUiState(
                sessionId = "brief-1",
                sessionTitle = "Morning brief",
                connectionState = connectedWs,
                approvalDetailsExpanded = false,
            ),
            activityState = activity,
            onDecideActivity = { _, _ -> },
            briefMetadata = BriefMetadata(
                dateLabel = "Monday, June 8",
                greetingName = "Alex",
                summaryTitle = "Your morning brief",
                summaryLead = "Two meetings overlap this afternoon. Everyone is free at 3:30.",
                linkedRequestKey = requestKey,
                originVerified = true,
            ),
            briefArtwork = BriefArtwork.SUNRISE,
            settings = AppearanceSettings(mode = ThemeMode.DARK),
        )
        rule.onNodeWithTag("brief-section").assertIsDisplayed()
        rule.onNodeWithTag("brief-artwork-sunrise").assertIsDisplayed()
        rule.onNodeWithTag("brief-review-link").assertIsDisplayed()
        rule.onNodeWithTag("observed-approval-card").assertIsDisplayed()
        saveScreenshot("assignment-e", "brief-midnight", rule.onRoot().captureToImage().asAndroidBitmap())
    }

    @Test
    fun unverifiedRoutineOriginRendersOrdinaryMessageWithoutBriefArtwork() {
        renderChat(
            state = ChatUiState(
                sessionId = "chat-9",
                sessionTitle = "Morning brief",
                messages = listOf(
                    ChatMessage("m1", ChatAuthor.HERMES, "Morning brief notes from an ordinary chat."),
                ),
                connectionState = connectedWs,
            ),
            briefMetadata = BriefMetadata(
                dateLabel = "Monday, June 8",
                greetingName = "Alex",
                summaryTitle = "Morning brief",
                summaryLead = "Should not show as a verified brief.",
                originVerified = false,
            ),
        )
        rule.onAllNodesWithTag("brief-section").assertCountEquals(0)
        rule.onAllNodesWithTag("brief-artwork-sunrise").assertCountEquals(0)
        rule.onNodeWithText("Morning brief notes from an ordinary chat.").assertIsDisplayed()
    }

    @Test
    fun toolActivityShowsCompletedChecksIndependentlyFromInterruptedReplyAndInlineFile() {
        val tools = listOf(
            ToolStatus("t1", "read_file", "reconnect.log", ToolStatus.State.RUNNING),
            ToolStatus("t1", "read_file", "Last event 48", ToolStatus.State.SUCCEEDED),
            ToolStatus("t2", "check_replay", "Resumed at 52", ToolStatus.State.SUCCEEDED),
        )
        val file = ChatAttachment(
            id = "f1",
            name = "reconnect.log",
            mimeType = "text/plain",
            previewText = "09:15:02  received  48\n09:15:03  offline\n09:15:11  resumed   52",
            byteSize = 68,
        )
        renderChat(
            state = ChatUiState(
                sessionId = "s-act",
                sessionTitle = "Gateway reconnect",
                messages = listOf(
                    ChatMessage("u1", ChatAuthor.USER, "Why did the watch lose my reply when Wi-Fi dropped?"),
                    ChatMessage(
                        id = "h1",
                        author = ChatAuthor.HERMES,
                        text = "## A gap in the replay\n\nThe watch reconnected after event 48.",
                        tools = tools,
                        interrupted = true,
                    ),
                ),
                connectionState = connectedWs,
            ),
            attachmentsByMessageId = mapOf("h1" to listOf(file)),
            reduceMotion = true,
        )
        rule.onNodeWithTag("tool-activity-trace", useUnmergedTree = true).assertIsDisplayed()
        rule.onNodeWithText("2 checks passed", useUnmergedTree = true).assertIsDisplayed()
        rule.onNodeWithTag("reply-interrupted-badge", useUnmergedTree = true).assertIsDisplayed()
        rule.onNodeWithTag("inline-file-f1").assertIsDisplayed()
        rule.onNodeWithText("reconnect.log").assertIsDisplayed()
        rule.onNodeWithText("2 checks passed", useUnmergedTree = true).performClick()
        rule.onNodeWithText("check_replay · Resumed at 52", useUnmergedTree = true).assertIsDisplayed()
        saveScreenshot("assignment-e", "activity-interrupted-midnight", rule.onRoot().captureToImage().asAndroidBitmap())
    }

    @Test
    fun observedApprovalSeparatesDecisionFromOutcomeAndTogglesRawRequest() {
        val key = RequestKey("home", "s-1", "req-42")
        val decidedApproval = FakePhoneActivity.approval(
            key = key,
            toolName = "calendar.update",
            status = RequestStatus.DECIDED,
            decision = ApprovalDecision.ALLOW_ONCE,
        )
        val activity = FakePhoneActivity.stateOf(
            FakePhoneActivity.item(decidedApproval, category = ActivityCategory.WORKING, toolOutcome = ToolOutcome.NONE),
        )
        var expanded by mutableStateOf(false)
        rule.setContent {
            HermesTheme(settings = AppearanceSettings(mode = ThemeMode.DARK)) {
                ChatScreen(
                    state = ChatUiState(
                        sessionId = "s-1",
                        messages = listOf(ChatMessage("u1", ChatAuthor.USER, "Move my standup")),
                        approvalDetailsExpanded = expanded,
                        connectionState = connectedWs,
                    ),
                    activityState = activity,
                    onDecideActivity = { _, _ -> },
                    onDraftChange = {},
                    onSendPrompt = {},
                    onSelectQuickPrompt = {},
                    onCancelTurn = {},
                    onRetryLast = {},
                    onRespondApproval = { _, _ -> },
                    onToggleApprovalDetails = { expanded = !expanded },
                    onNewChat = {},
                    onOpenSetup = {},
                )
            }
        }
        rule.onNodeWithText("Permission recorded. Waiting for tool result.").assertIsDisplayed()
        rule.onAllNodesWithText("Tool execution confirmed.").assertCountEquals(0)
        rule.onAllNodesWithTag("approval-allow-once").assertCountEquals(0)

        rule.onNodeWithTag("approval-details-toggle").performClick()
        rule.onNodeWithTag("approval-raw-request").assertIsDisplayed()
        rule.onNodeWithText("request_id: req-42", substring = true).assertIsDisplayed()
    }

    @Test
    fun observedApprovalHidesButtonsWhenOfflineHttpOrWithdrawn() {
        val offlineKey = RequestKey("home", "s-1", "req-off")
        val offlineApproval = FakePhoneActivity.approval(offlineKey, block = DecisionBlock.OFFLINE)
        renderChat(
            state = ChatUiState(sessionId = "s-1", connectionState = ConnectionState.Disconnected),
            activityState = FakePhoneActivity.stateOf(FakePhoneActivity.item(offlineApproval)),
            onDecideActivity = { _, _ -> },
        )
        rule.onAllNodesWithTag("approval-allow-once").assertCountEquals(0)
        rule.onNodeWithText("Reconnect to review", substring = true).assertIsDisplayed()
    }

    @Test
    fun observedApprovalShowsOnlyTheAnswersTheGatewayOffers() {
        var decisions by mutableStateOf(setOf(ApprovalDecision.ALLOW_ONCE, ApprovalDecision.DECLINE))
        rule.setContent {
            HermesTheme(settings = AppearanceSettings(mode = ThemeMode.DARK)) {
                ObservedApprovalCard(
                    approval = FakePhoneActivity.approval(RequestKey("home", "s-1", "req-1"), decisions = decisions),
                    toolOutcome = ToolOutcome.NONE,
                    detailsExpanded = false,
                    roles = LocalHermesRoles.current,
                    onDecide = { _, _ -> },
                    onToggleDetails = {},
                )
            }
        }
        rule.onNodeWithTag("approval-allow-once").assertIsDisplayed()
        rule.onAllNodesWithTag("approval-always-allow").assertCountEquals(0)

        decisions = setOf(ApprovalDecision.DECLINE)
        rule.onAllNodesWithTag("approval-allow-once").assertCountEquals(0)
        rule.onNodeWithTag("approval-decline").assertIsDisplayed()
        rule.onNodeWithText(DECLINE_ONLY_NOTE).assertIsDisplayed()
    }

    @Test
    fun addToChatMenuExposesOnlyCallerVerifiedOptions() {
        var invoked = false
        renderChat(
            state = ChatUiState(
                quickPrompts = listOf("Summarize today"),
                connectionState = connectedWs,
            ),
            addToChatOptions = listOf(
                AddToChatOption(id = "verified-opt", label = "Attach notes", onSelect = { invoked = true }),
            ),
        )
        rule.onNodeWithTag("composer-add-button").performClick()
        rule.onNodeWithTag("add-to-chat-menu").assertIsDisplayed()
        rule.onNodeWithText("Attach notes").assertIsDisplayed()
        // Appears once in the empty-state quick prompt pills and once inside the Add-to-chat menu.
        rule.onAllNodesWithText("Summarize today").assertCountEquals(2)
        rule.onAllNodesWithText("Attach sample image").assertCountEquals(0)
        rule.onNodeWithText("Attach notes").performClick()
        assertTrue(invoked)
    }

    @Test
    fun stagedAttachmentCanBeRemovedBeforeSend() {
        var removedId: String? = null
        renderChat(
            state = ChatUiState(connectionState = connectedWs),
            stagedAttachments = listOf(ChatAttachment(id = "st-1", name = "agenda.txt")),
            onRemoveStagedAttachment = { removedId = it },
        )
        rule.onNodeWithTag("staged-attachments").assertIsDisplayed()
        rule.onNodeWithContentDescription("Remove agenda.txt").performClick()
        assertEquals("st-1", removedId)
    }

    @Test
    fun voiceListeningDeniedMicSpeechPlaybackAndCollapsibleTranscript() {
        var spokeId: String? = null
        var dismissed = false
        renderChat(
            state = ChatUiState(
                sessionId = "s-v",
                messages = listOf(
                    ChatMessage("u-voice", ChatAuthor.USER, "Find a short walk before lunch."),
                    ChatMessage("h1", ChatAuthor.HERMES, "Try the lake loop east trail."),
                ),
                isListening = true,
                partialTranscript = "Where do I start",
                voiceError = "Microphone permission denied. Type a message or use system voice input.",
                voiceFallbackAvailable = true,
                connectionState = connectedWs,
            ),
            voiceMessageIds = setOf("u-voice"),
            onToggleReadAloud = { spokeId = it.id },
            onDismissVoiceError = { dismissed = true },
            reduceMotion = true,
        )
        rule.onNodeWithTag("voice-listening-banner").assertIsDisplayed()
        rule.onNodeWithText("Where do I start").assertIsDisplayed()
        rule.onNodeWithTag("voice-error-banner").assertIsDisplayed()
        rule.onNodeWithText("System voice").assertIsDisplayed()
        rule.onNodeWithTag("voice-message-u-voice", useUnmergedTree = true).assertIsDisplayed()
        rule.onAllNodesWithText("Find a short walk before lunch.", useUnmergedTree = true).assertCountEquals(0)
        rule.onNodeWithText("Voice message", useUnmergedTree = true).performClick()
        rule.onNodeWithText("Find a short walk before lunch.", useUnmergedTree = true).assertIsDisplayed()

        rule.onNodeWithContentDescription("Read message aloud").performClick()
        assertEquals("h1", spokeId)

        rule.onNodeWithContentDescription("Dismiss voice error").performClick()
        assertTrue(dismissed)
    }

    @Test
    fun readAloudControlHasSingleAccessibilityLabelNode() {
        var speakingId by mutableStateOf<String?>(null)
        rule.setContent {
            HermesTheme(settings = AppearanceSettings(mode = ThemeMode.DARK)) {
                ChatScreen(
                    state = ChatUiState(
                        sessionId = "s-a11y",
                        messages = listOf(ChatMessage("h1", ChatAuthor.HERMES, "Ready to help.")),
                        speakingMessageId = speakingId,
                        connectionState = connectedWs,
                    ),
                    onDraftChange = {},
                    onSendPrompt = {},
                    onSelectQuickPrompt = {},
                    onCancelTurn = {},
                    onRetryLast = {},
                    onRespondApproval = { _, _ -> },
                    onToggleApprovalDetails = {},
                    onNewChat = {},
                    onOpenSetup = {},
                    onToggleReadAloud = {},
                )
            }
        }
        rule.waitForIdle()
        rule.onAllNodesWithContentDescription("Read message aloud", useUnmergedTree = true).assertCountEquals(1)
        rule.onAllNodesWithContentDescription("Read message aloud").assertCountEquals(1)

        rule.runOnIdle { speakingId = "h1" }
        rule.waitForIdle()
        rule.onAllNodesWithContentDescription("Stop reading aloud", useUnmergedTree = true).assertCountEquals(1)
        rule.onAllNodesWithContentDescription("Stop reading aloud").assertCountEquals(1)
        rule.onAllNodesWithContentDescription("Read message aloud", useUnmergedTree = true).assertCountEquals(0)
    }

    @Test
    fun switchingChatsPreservesDraftPerProfileAndSessionKey() {
        var activeKey by mutableStateOf(DraftKey.forSession("profile-a", "s1"))
        var currentDraft by mutableStateOf("")
        var sessionId by mutableStateOf("s1")
        rule.setContent {
            HermesTheme {
                ChatScreen(
                    state = ChatUiState(
                        sessionId = sessionId,
                        draftPrompt = currentDraft,
                        connectionState = connectedWs,
                    ),
                    draftKey = activeKey,
                    profileStatus = ProfileStatus(
                        profiles = listOf(
                            GatewayProfile("profile-a", "Alpha", "https://a.example"),
                            GatewayProfile("profile-b", "Beta", "https://b.example"),
                        ),
                        activeProfileId = activeKey.profileId,
                        connectionState = connectedWs,
                    ),
                    onDraftChange = { currentDraft = it },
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
        field.performTextInput("Draft for alpha s1")
        rule.waitForIdle()
        assertEquals("Draft for alpha s1", currentDraft)

        // Switch to session s2 in profile-a (simulates ChatViewModel clearing draftPrompt on openSession).
        rule.runOnIdle {
            currentDraft = ""
            sessionId = "s2"
            activeKey = DraftKey.forSession("profile-a", "s2")
        }
        rule.waitForIdle()
        assertEquals("", currentDraft)
        field.performTextInput("Draft for alpha s2")
        rule.waitForIdle()

        // Switch to profile-b session s1: must NOT leak profile-a's draft.
        rule.runOnIdle {
            currentDraft = ""
            sessionId = "s1"
            activeKey = DraftKey.forSession("profile-b", "s1")
        }
        rule.waitForIdle()
        assertEquals("", currentDraft)

        // Switch back to profile-a session s1: restores exact unsent draft.
        rule.runOnIdle {
            currentDraft = ""
            sessionId = "s1"
            activeKey = DraftKey.forSession("profile-a", "s1")
        }
        rule.waitForIdle()
        assertEquals("Draft for alpha s1", currentDraft)
        rule.onNode(hasSetTextAction() and hasText("Draft for alpha s1")).assertIsDisplayed()
    }

    @Test
    fun settingsRoundTripPreservesScrollSelectionAndDisablesActiveFlag() {
        val messages = (1..24).map { idx ->
            ChatMessage("m-$idx", if (idx % 2 == 0) ChatAuthor.HERMES else ChatAuthor.USER, "Message line number $idx with enough text to scroll.")
        }
        var settingsOpen by mutableStateOf(false)
        var draft by mutableStateOf("")
        val activeEvents = mutableListOf<Boolean>()
        rule.setContent {
            HermesTheme {
                Column {
                    Button(onClick = { settingsOpen = !settingsOpen }) {
                        Text(if (settingsOpen) "Close settings" else "Open settings")
                    }
                    if (settingsOpen) {
                        Text("Settings placeholder")
                    } else {
                        ChatScreen(
                            state = ChatUiState(
                                sessionId = "s-scroll",
                                messages = messages,
                                draftPrompt = draft,
                                connectionState = connectedWs,
                            ),
                            draftKey = DraftKey.forSession("home", "s-scroll"),
                            onDraftChange = { draft = it },
                            onSendPrompt = {},
                            onSelectQuickPrompt = {},
                            onCancelTurn = {},
                            onRetryLast = {},
                            onRespondApproval = { _, _ -> },
                            onToggleApprovalDetails = {},
                            onNewChat = {},
                            onOpenSetup = {},
                            onChatActiveChange = { activeEvents += it },
                        )
                    }
                }
            }
        }
        rule.waitForIdle()
        assertTrue(activeEvents.last())

        // Scroll up to item 2 and place cursor at index 5 in composer draft.
        rule.onNode(hasScrollToIndexAction()).performScrollToIndex(2)
        val field = rule.onNode(hasSetTextAction())
        field.performTextInput("Keep cursor here")
        field.performTextInputSelection(TextRange(5))
        rule.waitForIdle()

        // Open Settings: ChatScreen is disposed and onChatActiveChange(false) runs.
        rule.onNodeWithText("Open settings").performClick()
        rule.waitForIdle()
        rule.onNodeWithText("Settings placeholder").assertIsDisplayed()
        assertFalse(activeEvents.last())

        // Close Settings: draft, cursor selection, and scrolled-up item remain intact.
        rule.onNodeWithText("Close settings").performClick()
        rule.waitForIdle()
        assertTrue(activeEvents.last())
        assertEquals("Keep cursor here", draft)
        val restoredSelection = rule.onNode(hasSetTextAction()).fetchSemanticsNode().config[SemanticsProperties.TextSelectionRange]
        assertEquals(TextRange(5), restoredSelection)
        rule.onNodeWithText("Message line number 3 with enough text to scroll.").assertIsDisplayed()
    }

    @Test
    fun loadingErrorScaledTextAndReducedMotionStatesRenderCleanly() {
        renderChat(
            state = ChatUiState(
                loadingSession = true,
                connectionState = ConnectionState.Disconnected,
            ),
            reduceMotion = true,
            fontScale = 1.5f,
            settings = AppearanceSettings(mode = ThemeMode.LIGHT, chatTextSize = ChatTextSize.LARGE),
        )
        rule.onNodeWithTag("chat-loading").assertIsDisplayed()
        rule.onNodeWithText("Loading transcript...").assertIsDisplayed()
        rule.onNodeWithText("LOADING").assertIsDisplayed()
    }

    @Test
    fun liveTurnShowsCancelButtonAndMarkdownStreaming() {
        var cancelled = false
        renderChat(
            state = ChatUiState(
                sessionId = "s-live",
                messages = listOf(ChatMessage("u1", ChatAuthor.USER, "Explain replay")),
                liveTurn = LiveTurnUi(
                    turnId = "t1",
                    phase = TurnPhase.RESPONDING,
                    statusLine = "Streaming answer",
                    streamingText = "**Replay** resumes after event 48.",
                ),
                connectionState = connectedWs,
            ),
            onCancelTurn = { cancelled = true },
            reduceMotion = true,
        )
        rule.onNodeWithTag("live-turn-card").assertIsDisplayed()
        rule.onNodeWithText("RESPONDING").assertIsDisplayed()
        rule.onNodeWithTag("composer-stop-button").performClick()
        assertTrue(cancelled)
    }
}
