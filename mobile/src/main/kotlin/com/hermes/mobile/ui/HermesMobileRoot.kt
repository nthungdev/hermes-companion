package com.hermes.mobile.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Chat
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Watch
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.hermes.mobile.auth.NativeSignInActivity
import com.hermes.mobile.sync.IncomingPhoneHandoff
import com.hermes.mobile.config.SharedDraft
import com.hermes.mobile.launch.PendingLaunch
import com.hermes.mobile.launch.LaunchRequests
import com.hermes.mobile.notifications.NotificationChat
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import com.hermes.mobile.data.AppearanceRepository
import com.hermes.mobile.ui.settings.AppearanceScreen
import com.hermes.mobile.ui.theme.LocalAppearanceSettings
import com.hermes.mobile.ui.chat.ChatScreen
import com.hermes.mobile.ui.chat.ChatViewModel
import com.hermes.mobile.ui.qr.QrScannerScreen
import com.hermes.mobile.ui.sessions.SessionsScreen
import com.hermes.mobile.ui.sessions.SessionsViewModel

enum class MobileTab(val label: String) {
    CHAT("Chat"),
    SESSIONS("Sessions"),
    WATCH("Watch"),
}

@Composable
internal fun HermesMobileRoot(
    companionViewModel: CompanionViewModel,
    chatViewModel: ChatViewModel,
    sessionsViewModel: SessionsViewModel,
    appearance: AppearanceRepository? = null,
    incomingConfigureUri: String?,
    onIncomingConfigureHandled: () -> Unit,
    incomingHandoffRequested: Boolean = false,
    onIncomingHandoffRequestedHandled: () -> Unit = {},
    pendingHandoff: IncomingPhoneHandoff? = null,
    onPendingHandoffHandled: (Long) -> Unit = {},
    incomingSharedDraft: SharedDraft? = null,
    onIncomingSharedDraftHandled: () -> Unit = {},
    notificationChat: NotificationChat?,
    onNotificationChatHandled: () -> Unit,
    launch: PendingLaunch? = null,
    onLaunchHandled: () -> Unit = {},
    onFirstSend: () -> Unit,
) {
    val context = LocalContext.current
    var selectedTab by rememberSaveable { mutableStateOf(MobileTab.CHAT) }
    var showQrScanner by rememberSaveable { mutableStateOf(false) }
    var showAppearance by rememberSaveable { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    var chatOpenCount by remember { mutableIntStateOf(0) }
    // One-shot requests for the chat screen. It resets each to 0 after acting, so a tab switch does not repeat them.
    var composerFocusRequest by remember { mutableIntStateOf(0) }
    var voiceStartRequest by remember { mutableIntStateOf(0) }

    val companionState by companionViewModel.state.collectAsStateWithLifecycle()
    val chatState by chatViewModel.state.collectAsStateWithLifecycle()
    val sessionsState by sessionsViewModel.state.collectAsStateWithLifecycle()

    LaunchedEffect(incomingConfigureUri) {
        if (!incomingConfigureUri.isNullOrBlank()) {
            companionViewModel.importQrLink(incomingConfigureUri)
            showQrScanner = false
            selectedTab = MobileTab.WATCH
            onIncomingConfigureHandled()
        }
    }

    LaunchedEffect(incomingHandoffRequested) {
        if (incomingHandoffRequested) {
            showQrScanner = false
            selectedTab = MobileTab.CHAT
            onIncomingHandoffRequestedHandled()
        }
    }

    LaunchedEffect(pendingHandoff) {
        val handoff = pendingHandoff ?: return@LaunchedEffect
        showQrScanner = false
        selectedTab = MobileTab.CHAT
        chatViewModel.handleIncomingHandoff(handoff.sessionId, handoff.profileId)
        onPendingHandoffHandled(handoff.id)
    }

    LaunchedEffect(incomingSharedDraft) {
        val draft = incomingSharedDraft ?: return@LaunchedEffect
        chatViewModel.applySharedDraft(draft)
        showQrScanner = false
        selectedTab = MobileTab.CHAT
        chatOpenCount++
        onIncomingSharedDraftHandled()
    }

    LaunchedEffect(notificationChat, chatState.isTurnActive, chatState.loadingSession) {
        val target = notificationChat ?: return@LaunchedEffect
        val opened = chatViewModel.openNotification(target.destination)
        if (!opened && (chatState.isTurnActive || chatState.loadingSession)) return@LaunchedEffect
        showQrScanner = false
        selectedTab = MobileTab.CHAT
        chatOpenCount++
        onNotificationChatHandled()
    }

    // Drop a request that the chat could not apply in time, such as while the first profile loads.
    // Keyed on the id-carrying launch, so a replacement, even an equal request, restarts its own timeout.
    LaunchedEffect(launch) {
        if (launch == null) return@LaunchedEffect
        delay(LaunchRequests.READY_TIMEOUT_MS)
        onLaunchHandled()
    }

    LaunchedEffect(launch, chatState.loadingSession) {
        val request = launch?.request ?: return@LaunchedEffect
        val outcome = chatViewModel.applyLaunchRequest(request) ?: return@LaunchedEffect
        showQrScanner = false
        selectedTab = MobileTab.CHAT
        chatOpenCount++
        if (outcome.focusComposer) composerFocusRequest++
        if (outcome.startVoice) voiceStartRequest++
        if (outcome.sentPrompt) onFirstSend()
        onLaunchHandled()
    }

    fun send(prompt: String? = null) {
        if (chatViewModel.canSendPrompt(prompt)) {
            chatViewModel.sendPrompt(prompt)
            onFirstSend()
        }
    }

    if (showQrScanner) {
        Scaffold { padding ->
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding),
            ) {
                QrScannerScreen(
                    errorMessage = companionState.qrError,
                    onImportRawLink = { raw ->
                        val ok = companionViewModel.importQrLink(raw)
                        if (ok) {
                            showQrScanner = false
                            selectedTab = MobileTab.WATCH
                        }
                        ok
                    },
                    onBack = {
                        companionViewModel.clearQrError()
                        showQrScanner = false
                    },
                )
            }
        }
        return
    }

    if (showAppearance && appearance != null) {
        // Start from the settings the theme already uses, so the controls never flash the defaults.
        val settings by appearance.settings.collectAsStateWithLifecycle(initialValue = LocalAppearanceSettings.current)
        BackHandler { showAppearance = false }
        Scaffold { padding ->
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding),
            ) {
                AppearanceScreen(
                    settings = settings,
                    onModeChange = { scope.launch { appearance.setMode(it) } },
                    onColorsChange = { scope.launch { appearance.setColors(it) } },
                    onPureBlackChange = { scope.launch { appearance.setPureBlack(it) } },
                    onChatTextSizeChange = { scope.launch { appearance.setChatTextSize(it) } },
                    onBack = { showAppearance = false },
                )
            }
        }
        return
    }

    Scaffold(
        // Targeting API 36 ignores adjustResize, so lift the composer above the keyboard it just focused.
        modifier = Modifier.imePadding(),
        bottomBar = {
            NavigationBar {
                NavigationBarItem(
                    selected = selectedTab == MobileTab.CHAT,
                    onClick = { selectedTab = MobileTab.CHAT },
                    icon = { Icon(Icons.AutoMirrored.Filled.Chat, contentDescription = null) },
                    label = { Text(MobileTab.CHAT.label) },
                )
                NavigationBarItem(
                    selected = selectedTab == MobileTab.SESSIONS,
                    onClick = {
                        selectedTab = MobileTab.SESSIONS
                        sessionsViewModel.refresh()
                    },
                    icon = { Icon(Icons.Filled.History, contentDescription = null) },
                    label = { Text(MobileTab.SESSIONS.label) },
                )
                NavigationBarItem(
                    selected = selectedTab == MobileTab.WATCH,
                    onClick = { selectedTab = MobileTab.WATCH },
                    icon = { Icon(Icons.Filled.Watch, contentDescription = null) },
                    label = { Text(MobileTab.WATCH.label) },
                )
            }
        },
    ) { padding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
        ) {
            when (selectedTab) {
                MobileTab.CHAT -> ChatScreen(
                    state = chatState,
                    chatOpenCount = chatOpenCount,
                    onDraftChange = chatViewModel::onDraftChange,
                    onSendPrompt = { send() },
                    onSelectQuickPrompt = { send(it) },
                    onCancelTurn = chatViewModel::cancelTurn,
                    onRetryLast = { chatState.lastFailedPrompt?.let { send(it) } },
                    onRespondApproval = chatViewModel::respondToApproval,
                    onToggleApprovalDetails = chatViewModel::toggleApprovalDetails,
                    onNewChat = chatViewModel::newChat,
                    onRetrySync = chatViewModel::retrySync,
                    onOpenSetup = { selectedTab = MobileTab.WATCH },
                    onContinueOnWatch = chatViewModel::continueOnWatch,
                    onDismissHandoffMessage = chatViewModel::clearHandoffMessage,
                    onConfirmProfileSwitch = chatViewModel::confirmProfileSwitchAndOpen,
                    onOpenHandoffOnCurrentProfile = chatViewModel::openHandoffOnCurrentProfile,
                    onDismissHandoffPrompt = chatViewModel::dismissHandoffPrompt,
                    onToggleReadAloud = chatViewModel::toggleReadAloud,
                    onStopSpeaking = chatViewModel::stopSpeaking,
                    onSetAutoReadReplies = chatViewModel::setAutoReadReplies,
                    onStartVoiceInput = chatViewModel::startVoiceInput,
                    onStopVoiceInput = { chatViewModel.stopVoiceInput(cancel = false) },
                    onVoicePermissionDenied = chatViewModel::onVoicePermissionDenied,
                    onSystemVoiceResult = chatViewModel::onSystemVoiceResult,
                    onDismissVoiceError = chatViewModel::dismissVoiceError,
                    onDismissSharedDraftNotice = chatViewModel::dismissSharedDraftNotice,
                    onChatActiveChange = chatViewModel::setChatActive,
                    composerFocusRequest = composerFocusRequest,
                    onComposerFocusHandled = { composerFocusRequest = 0 },
                    voiceStartRequest = voiceStartRequest,
                    onVoiceStartHandled = { voiceStartRequest = 0 },
                )
                MobileTab.SESSIONS -> SessionsScreen(
                    state = sessionsState,
                    onRefresh = sessionsViewModel::refresh,
                    onSelectSession = { session -> sessionsViewModel.openTranscript(session, sessionsState.profile) },
                    onCloseTranscript = sessionsViewModel::closeTranscript,
                    onReloadTranscript = sessionsViewModel::reloadSelectedTranscript,
                    canContinueInChat = !chatState.isTurnActive,
                    onContinueInChat = { session ->
                        sessionsViewModel.closeTranscript()
                        chatViewModel.openSession(session, sessionsState.profile)
                        selectedTab = MobileTab.CHAT
                    },
                    onOpenSetup = { selectedTab = MobileTab.WATCH },
                )
                MobileTab.WATCH -> CompanionScreen(
                    state = companionState,
                    onProfileNameChange = companionViewModel::onProfileNameChange,
                    onUrlChange = companionViewModel::onUrlChange,
                    onTokenChange = companionViewModel::onTokenChange,
                    onModelChange = companionViewModel::onModelChange,
                    onTicketEndpointChange = companionViewModel::onTicketEndpointChange,
                    onSelectProfile = companionViewModel::selectProfile,
                    onNewProfile = companionViewModel::startNewProfile,
                    onSaveProfile = companionViewModel::saveProfileOnly,
                    onDeleteProfile = companionViewModel::deleteProfile,
                    onDemoModeChange = companionViewModel::setDemoMode,
                    onAutoReadRepliesChange = companionViewModel::setAutoReadReplies,
                    onLoadModels = companionViewModel::loadRuntimeModels,
                    onNewQuickPromptChange = companionViewModel::onNewQuickPromptChange,
                    onAddQuickPrompt = companionViewModel::addQuickPrompt,
                    onRemoveQuickPrompt = companionViewModel::removeQuickPrompt,
                    onResetQuickPrompts = companionViewModel::resetQuickPrompts,
                    onSyncQuickPrompts = { companionViewModel.syncQuickPromptsToWatch() },
                    onOpenQrScanner = {
                        companionViewModel.clearQrError()
                        showQrScanner = true
                    },
                    onTestConnection = companionViewModel::testConnection,
                    onRefreshWatches = companionViewModel::refreshWatches,
                    onSyncToWatch = { companionViewModel.syncToWatch() },
                    onSignInWithHermes = {
                        companionViewModel.signInWithHermes { profileId ->
                            context.startActivity(NativeSignInActivity.intent(context, profileId))
                        }
                    },
                    onSignOutOfHermes = companionViewModel::signOutOfHermes,
                    onOpenAppearance = { showAppearance = true },
                )
            }
        }
    }
}
