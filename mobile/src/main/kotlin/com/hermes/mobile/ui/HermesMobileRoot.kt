package com.hermes.mobile.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.adaptive.ExperimentalMaterial3AdaptiveApi
import androidx.compose.material3.adaptive.layout.AnimatedPane
import androidx.compose.material3.adaptive.layout.ListDetailPaneScaffold
import androidx.compose.material3.adaptive.layout.ListDetailPaneScaffoldDefaults
import androidx.compose.material3.adaptive.layout.ListDetailPaneScaffoldRole
import androidx.compose.material3.adaptive.layout.ThreePaneScaffoldDestinationItem
import androidx.compose.material3.adaptive.layout.calculateThreePaneScaffoldValue
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.unit.dp
import com.hermes.mobile.ui.adaptive.Postures
import com.hermes.mobile.ui.adaptive.chatPanesDirective
import com.hermes.mobile.ui.adaptive.chatPanesFit
import com.hermes.mobile.ui.sessions.TranscriptViewerScreen
import com.hermes.mobile.ui.sessions.TranscriptViewerState
import com.hermes.watch.protocol.SessionSummary
import androidx.compose.material3.adaptive.WindowAdaptiveInfo
import androidx.compose.material3.adaptive.currentWindowAdaptiveInfoV2
import androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteScaffold
import androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteType
import androidx.compose.ui.platform.testTag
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
import androidx.compose.ui.platform.LocalDensity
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
import com.hermes.mobile.ui.adaptive.navigationTypeFor
import com.hermes.mobile.ui.adaptive.navigationTypeWhileTyping
import com.hermes.mobile.ui.adaptive.tag
import com.hermes.mobile.ui.settings.AppearanceScreen
import com.hermes.mobile.ui.settings.SettingsScreen
import com.hermes.mobile.ui.theme.LocalAppearanceSettings
import com.hermes.mobile.ui.chat.ChatScreen
import com.hermes.mobile.ui.chat.ChatViewModel
import com.hermes.mobile.ui.qr.QrScannerScreen
import com.hermes.mobile.ui.sessions.SessionsScreen
import com.hermes.mobile.ui.sessions.SessionsViewModel

/** Pages inside the Settings destination. The navigation stays visible on each. */
private enum class SettingsPage { ROOT, APPEARANCE, QR_SCANNER }

/** The sessions list next to the chat. */
private val SessionsPaneWidth = 360.dp

@OptIn(ExperimentalMaterial3AdaptiveApi::class)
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
    windowAdaptiveInfo: WindowAdaptiveInfo = currentWindowAdaptiveInfoV2(),
    shortcuts: ShortcutRegistry? = null,
) {
    val context = LocalContext.current
    var selectedTab by rememberSaveable { mutableStateOf(MobileDestination.CHAT) }
    var settingsPage by rememberSaveable { mutableStateOf(SettingsPage.ROOT) }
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
            settingsPage = SettingsPage.ROOT
            selectedTab = MobileDestination.SETTINGS
            onIncomingConfigureHandled()
        }
    }

    LaunchedEffect(incomingHandoffRequested) {
        if (incomingHandoffRequested) {
            settingsPage = SettingsPage.ROOT
            selectedTab = MobileDestination.CHAT
            onIncomingHandoffRequestedHandled()
        }
    }

    LaunchedEffect(pendingHandoff) {
        val handoff = pendingHandoff ?: return@LaunchedEffect
        settingsPage = SettingsPage.ROOT
        selectedTab = MobileDestination.CHAT
        chatViewModel.handleIncomingHandoff(handoff.sessionId, handoff.profileId)
        onPendingHandoffHandled(handoff.id)
    }

    LaunchedEffect(incomingSharedDraft) {
        val draft = incomingSharedDraft ?: return@LaunchedEffect
        chatViewModel.applySharedDraft(draft)
        settingsPage = SettingsPage.ROOT
        selectedTab = MobileDestination.CHAT
        chatOpenCount++
        onIncomingSharedDraftHandled()
    }

    LaunchedEffect(notificationChat, chatState.isTurnActive, chatState.loadingSession) {
        val target = notificationChat ?: return@LaunchedEffect
        val opened = chatViewModel.openNotification(target.destination)
        if (!opened && (chatState.isTurnActive || chatState.loadingSession)) return@LaunchedEffect
        settingsPage = SettingsPage.ROOT
        selectedTab = MobileDestination.CHAT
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
        settingsPage = SettingsPage.ROOT
        selectedTab = MobileDestination.CHAT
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

    fun select(destination: MobileDestination) {
        if (destination == MobileDestination.SESSIONS) sessionsViewModel.refresh()
        // Selecting Settings again goes back to its first page.
        if (destination == MobileDestination.SETTINGS && selectedTab == destination) settingsPage = SettingsPage.ROOT
        selectedTab = destination
    }

    fun openSettings() {
        settingsPage = SettingsPage.ROOT
        selectedTab = MobileDestination.SETTINGS
    }

    val profileStatus = ProfileStatus(
        profiles = companionState.profiles,
        activeProfileId = companionState.activeProfileId,
        connectionState = chatState.connectionState,
        demoMode = chatState.isDemoMode,
        switchingBlocked = chatState.isTurnActive,
    )
    val selectProfile: (String) -> Unit = { profileId ->
        if (companionState.demoMode) companionViewModel.setDemoMode(false)
        companionViewModel.selectProfile(profileId)
    }

    val paneDirective = chatPanesDirective(windowAdaptiveInfo)
    // Two panes on screen now. In tabletop the scaffold stays but shows one pane.
    val twoPanes = paneDirective.maxHorizontalPartitions > 1
    val paneScaffold = chatPanesFit(windowAdaptiveInfo)

    // The list sits next to the chat, so a new or finished chat shows up in it without a manual refresh.
    LaunchedEffect(twoPanes, chatState.sessionId, chatState.isTurnActive) {
        if (twoPanes && !chatState.isTurnActive) sessionsViewModel.refresh()
    }

    fun continueInChat(session: SessionSummary) {
        sessionsViewModel.closeTranscript()
        chatViewModel.openSession(session, sessionsState.profile)
        selectedTab = MobileDestination.CHAT
    }

    // Next to the chat, a tap opens the session in the chat pane. While a reply runs the chat cannot switch,
    // so the read-only transcript opens there instead, with Continue enabled once the reply ends.
    fun openFromList(session: SessionSummary) {
        if (chatState.isTurnActive) {
            sessionsViewModel.openTranscript(session, sessionsState.profile)
        } else {
            continueInChat(session)
        }
    }

    fun handleShortcut(shortcut: MobileShortcut): Boolean = when (shortcut) {
        // Each shortcut reports handled only when it acted, so an unused key keeps its normal meaning.
        MobileShortcut.NEW_CHAT -> if (chatState.isTurnActive) {
            false
        } else {
            sessionsViewModel.closeTranscript()
            chatViewModel.newChat()
            selectedTab = MobileDestination.CHAT
            composerFocusRequest++
            true
        }
        MobileShortcut.CANCEL_TURN -> if (chatState.isTurnActive) {
            chatViewModel.cancelTurn()
            true
        } else {
            false
        }
    }

    DisposableEffect(shortcuts) {
        shortcuts?.handler = ::handleShortcut
        onDispose { shortcuts?.handler = null }
    }

    val chatPane: @Composable () -> Unit = {
        ChatScreen(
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
                onOpenSetup = ::openSettings,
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
                profileStatus = profileStatus,
                onSelectProfile = selectProfile,
                onManageProfiles = ::openSettings,
                tabletopHinge = Postures.tabletopHinge(windowAdaptiveInfo),
            )
    }
    val sessionsPane: @Composable () -> Unit = {
        SessionsScreen(
                state = sessionsState,
                onRefresh = sessionsViewModel::refresh,
                onSelectSession = if (twoPanes) ::openFromList else { session ->
                    sessionsViewModel.openTranscript(session, sessionsState.profile)
                },
                onCloseTranscript = sessionsViewModel::closeTranscript,
                onReloadTranscript = sessionsViewModel::reloadSelectedTranscript,
                canContinueInChat = !chatState.isTurnActive,
                onContinueInChat = ::continueInChat,
                onOpenSetup = ::openSettings,
                // Next to the chat, the chat pane already shows the profile chip.
            profileStatus = if (twoPanes) null else profileStatus,
                onSelectProfile = selectProfile,
                onManageProfiles = ::openSettings,
                showTranscript = !twoPanes,
                selectedSessionId = if (twoPanes) chatState.sessionId else null,
            )
    }

    // Next to the list, Back closes a read-only transcript and shows the chat again.
    BackHandler(
        enabled = twoPanes && selectedTab != MobileDestination.SETTINGS && sessionsState.selectedSession != null,
    ) { sessionsViewModel.closeTranscript() }

    BackHandler(enabled = selectedTab == MobileDestination.SETTINGS && settingsPage != SettingsPage.ROOT) {
        if (settingsPage == SettingsPage.QR_SCANNER) companionViewModel.clearQrError()
        settingsPage = SettingsPage.ROOT
    }

    val navigationType = navigationTypeFor(windowAdaptiveInfo)
    // While the keyboard is open a phone hides its navigation, so the chat keeps the height.
    // A floating keyboard or a hardware one takes no bottom space, so only a docked keyboard counts.
    val keyboardOpen = WindowInsets.ime.getBottom(LocalDensity.current) > 0
    val shownNavigation = navigationTypeWhileTyping(navigationType, windowAdaptiveInfo, keyboardOpen)
    // The bar takes the bottom inset itself; the rail and drawer leave it to the content.
    val contentInsets = if (shownNavigation == NavigationSuiteType.NavigationBar) {
        WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal)
    } else {
        WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.End + WindowInsetsSides.Bottom)
    }

    NavigationSuiteScaffold(
        // Targeting API 36 ignores adjustResize, so lift the composer above the keyboard it just focused.
        modifier = Modifier
            .imePadding()
            .testTag(navigationType.tag)
            .onPreviewKeyEvent { event ->
                event.type == KeyEventType.KeyDown && MobileShortcuts.match(event)?.let(::handleShortcut) == true
            },
        layoutType = shownNavigation,
        navigationSuiteItems = {
            MobileDestination.entries.forEach { destination ->
                val selected = selectedTab == destination
                item(
                    selected = selected,
                    onClick = { select(destination) },
                    icon = {
                        Icon(if (selected) destination.selectedIcon else destination.icon, contentDescription = null)
                    },
                    label = { Text(destination.label) },
                    modifier = Modifier.testTag("nav-${destination.name.lowercase()}"),
                )
            }
        },
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .windowInsetsPadding(contentInsets),
        ) {
            when (selectedTab) {
                MobileDestination.CHAT, MobileDestination.SESSIONS -> if (paneScaffold) {
                    // Sessions and Chat side by side. The destination only decides which pane a phone shows.
                    val role = if (selectedTab == MobileDestination.SESSIONS) {
                        ListDetailPaneScaffoldRole.List
                    } else {
                        ListDetailPaneScaffoldRole.Detail
                    }
                    ListDetailPaneScaffold(
                        directive = paneDirective,
                        value = calculateThreePaneScaffoldValue(
                            maxHorizontalPartitions = paneDirective.maxHorizontalPartitions,
                            adaptStrategies = ListDetailPaneScaffoldDefaults.adaptStrategies(),
                            currentDestination = ThreePaneScaffoldDestinationItem<Nothing>(role),
                        ),
                        listPane = {
                            AnimatedPane(modifier = Modifier.preferredWidth(SessionsPaneWidth).testTag("pane-list")) {
                                sessionsPane()
                            }
                        },
                        detailPane = {
                            AnimatedPane(modifier = Modifier.testTag("pane-detail")) {
                                // With one pane, as in tabletop, the transcript stays in the Sessions list pane.
                                val transcriptSession = sessionsState.selectedSession?.takeIf { twoPanes }
                                if (transcriptSession != null) {
                                    TranscriptViewerScreen(
                                        session = transcriptSession,
                                        transcriptState = sessionsState.transcriptState ?: TranscriptViewerState.Loading,
                                        onBack = sessionsViewModel::closeTranscript,
                                        onRetry = sessionsViewModel::reloadSelectedTranscript,
                                        onContinueInChat = { continueInChat(transcriptSession) },
                                        canContinueInChat = !chatState.isTurnActive,
                                    )
                                } else {
                                    chatPane()
                                }
                            }
                        },
                    )
                } else if (selectedTab == MobileDestination.CHAT) {
                    chatPane()
                } else {
                    sessionsPane()
                }
                MobileDestination.SETTINGS -> when (settingsPage) {
                    SettingsPage.QR_SCANNER -> QrScannerScreen(
                        errorMessage = companionState.qrError,
                        onImportRawLink = { raw ->
                            val ok = companionViewModel.importQrLink(raw)
                            if (ok) settingsPage = SettingsPage.ROOT
                            ok
                        },
                        onBack = {
                            companionViewModel.clearQrError()
                            settingsPage = SettingsPage.ROOT
                        },
                    )
                    SettingsPage.APPEARANCE -> if (appearance != null) {
                        // Start from the settings the theme already uses, so the controls never flash the defaults.
                        val settings by appearance.settings.collectAsStateWithLifecycle(
                            initialValue = LocalAppearanceSettings.current,
                        )
                        AppearanceScreen(
                            settings = settings,
                            onModeChange = { scope.launch { appearance.setMode(it) } },
                            onColorsChange = { scope.launch { appearance.setColors(it) } },
                            onPureBlackChange = { scope.launch { appearance.setPureBlack(it) } },
                            onChatTextSizeChange = { scope.launch { appearance.setChatTextSize(it) } },
                            onBack = { settingsPage = SettingsPage.ROOT },
                        )
                    } else {
                        LaunchedEffect(Unit) { settingsPage = SettingsPage.ROOT }
                    }
                    SettingsPage.ROOT -> SettingsScreen(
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
                            settingsPage = SettingsPage.QR_SCANNER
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
                        onOpenAppearance = { settingsPage = SettingsPage.APPEARANCE },
                    )
                }
            }
        }
    }
}
