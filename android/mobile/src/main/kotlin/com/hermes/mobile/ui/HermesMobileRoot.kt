package com.hermes.mobile.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.VerticalDivider
import androidx.compose.material3.adaptive.ExperimentalMaterial3AdaptiveApi
import androidx.compose.material3.adaptive.WindowAdaptiveInfo
import androidx.compose.material3.adaptive.currentWindowAdaptiveInfoV2
import androidx.compose.material3.adaptive.layout.AnimatedPane
import androidx.compose.material3.adaptive.layout.ListDetailPaneScaffold
import androidx.compose.material3.adaptive.layout.ListDetailPaneScaffoldDefaults
import androidx.compose.material3.adaptive.layout.ListDetailPaneScaffoldRole
import androidx.compose.material3.adaptive.layout.ThreePaneScaffoldDestinationItem
import androidx.compose.material3.adaptive.layout.calculateThreePaneScaffoldValue
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.movableContentOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusTarget
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.hermes.mobile.auth.NativeSignInActivity
import com.hermes.mobile.config.SharedDraft
import com.hermes.mobile.data.AppearanceRepository
import com.hermes.mobile.launch.LaunchRequests
import com.hermes.mobile.launch.PendingLaunch
import com.hermes.mobile.notifications.NotificationApprovalTarget
import com.hermes.mobile.notifications.NotificationChat
import com.hermes.mobile.sync.IncomingPhoneHandoff
import com.hermes.mobile.ui.activity.RequestKey
import com.hermes.mobile.ui.adaptive.HistoryDrawerHeader
import com.hermes.mobile.ui.adaptive.Postures
import com.hermes.mobile.ui.adaptive.SettingsBackBar
import com.hermes.mobile.ui.adaptive.WorkspaceNavPlacement
import com.hermes.mobile.ui.adaptive.WorkspaceNewChatButton
import com.hermes.mobile.ui.adaptive.WorkspaceSidebarHeader
import com.hermes.mobile.ui.adaptive.WorkspaceTopBar
import com.hermes.mobile.ui.adaptive.chatPanesDirective
import com.hermes.mobile.ui.adaptive.tag
import com.hermes.mobile.ui.adaptive.workspaceNavPlacementFor
import com.hermes.mobile.ui.chat.ChatProjectContext
import com.hermes.mobile.ui.chat.ChatScreen
import com.hermes.mobile.ui.chat.ChatViewModel
import com.hermes.mobile.ui.chat.allowsStaging
import com.hermes.mobile.ui.chat.attachmentOptions
import com.hermes.mobile.ui.chat.connectorOptions
import com.hermes.mobile.ui.chat.rememberAttachmentPicker
import com.hermes.mobile.ui.chat.skillOptions
import com.hermes.mobile.ui.qr.QrScannerScreen
import com.hermes.mobile.ui.sessions.SessionsScreen
import com.hermes.mobile.ui.sessions.SessionsViewModel
import com.hermes.mobile.ui.sessions.TranscriptViewerScreen
import com.hermes.mobile.ui.sessions.TranscriptViewerState
import com.hermes.mobile.ui.settings.AppearanceScreen
import com.hermes.mobile.ui.settings.SettingsScreen
import com.hermes.mobile.ui.tasks.InAppAlertHost
import com.hermes.mobile.ui.tasks.MergingActivityFeed
import com.hermes.mobile.ui.tasks.RoutinesSection
import com.hermes.mobile.ui.tasks.RoutinesViewModel
import com.hermes.mobile.ui.tasks.SessionMetadataKey
import com.hermes.mobile.ui.tasks.TaskSessionMetadata
import com.hermes.mobile.ui.tasks.TasksLoadState
import com.hermes.mobile.ui.tasks.TasksRoute
import com.hermes.mobile.ui.tasks.actionableBadgeCount
import com.hermes.mobile.ui.tasks.deriveApprovalAlert
import com.hermes.mobile.ui.theme.LocalAppearanceSettings
import com.hermes.watch.protocol.SessionSummary
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

/** The history sidebar width next to Chat or Tasks on unfolded and tablet layouts. */
private val SidebarPaneWidth = 320.dp

@OptIn(ExperimentalMaterial3AdaptiveApi::class)
@Composable
internal fun HermesMobileRoot(
    companionViewModel: CompanionViewModel,
    chatViewModel: ChatViewModel,
    sessionsViewModel: SessionsViewModel,
    appearance: AppearanceRepository? = null,
    routinesViewModel: RoutinesViewModel? = null,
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
    notificationApprovalTarget: NotificationApprovalTarget? = null,
    onNotificationApprovalTargetHandled: () -> Unit = {},
    launch: PendingLaunch? = null,
    onLaunchHandled: () -> Unit = {},
    onFirstSend: () -> Unit,
    windowAdaptiveInfo: WindowAdaptiveInfo = currentWindowAdaptiveInfoV2(),
    shortcuts: ShortcutRegistry? = null,
    actionableCount: Int? = null,
    workspaceCallbacks: WorkspaceCallbacks? = null,
    tasksContent: (
        @Composable (
            actionableCount: Int,
            onReviewRequest: (profileId: String, sessionId: String, requestId: String) -> Unit,
        ) -> Unit
    )? = null,
) {
    val context = LocalContext.current
    val focusManager = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    var selectedTab by rememberSaveable { mutableStateOf(MobileDestination.CHAT) }
    var settingsOpen by rememberSaveable { mutableStateOf(false) }
    var settingsPage by rememberSaveable { mutableStateOf(SettingsPage.ROOT) }
    var activeDraftKey by rememberSaveable(stateSaver = DraftKey.Saver) { mutableStateOf<DraftKey?>(null) }
    var pendingRequestRef by rememberSaveable(stateSaver = PendingRequestRef.Saver) {
        mutableStateOf<PendingRequestRef?>(null)
    }
    var lastSyncedProfileId by rememberSaveable { mutableStateOf<String?>(null) }
    var lastSyncedSessionId by rememberSaveable { mutableStateOf<String?>(null) }
    val drawerState = rememberDrawerState(DrawerValue.Closed)
    val scope = rememberCoroutineScope()
    var chatOpenCount by remember { mutableIntStateOf(0) }
    // One-shot requests for the chat screen. It resets each to 0 after acting, so a tab switch does not repeat them.
    var composerFocusRequest by remember { mutableIntStateOf(0) }
    var voiceStartRequest by remember { mutableIntStateOf(0) }

    val companionState by companionViewModel.state.collectAsStateWithLifecycle()
    val chatState by chatViewModel.state.collectAsStateWithLifecycle()
    val sessionsState by sessionsViewModel.state.collectAsStateWithLifecycle()
    val activityState by chatViewModel.activity.state.collectAsStateWithLifecycle()
    val preferenceBindings = remember(companionState.devicePreferences, companionViewModel) {
        companionViewModel.devicePreferenceBindings()
    }
    var dismissedAlertIds by remember { mutableStateOf(emptySet<String>()) }

    val activeProfileId = resolveWorkspaceProfileId(
        activeProfileId = companionState.activeProfileId,
        demoMode = companionState.demoMode,
    )
    val activityProfileId = resolveActivityProfileId(
        activeProfileId = companionState.activeProfileId,
        demoMode = companionState.demoMode,
    )
    val effectiveActionableCount = actionableCount ?: actionableBadgeCount(activityState, activityProfileId)
    val activeProfileName = if (chatState.isDemoMode || companionState.demoMode) {
        "Demo"
    } else {
        companionState.profiles.firstOrNull { it.id == companionState.activeProfileId }?.name
    }

    LaunchedEffect(activityProfileId) {
        dismissedAlertIds = emptySet()
    }

    val sessionMetadataMap = remember(
        sessionsState.sessions,
        sessionsState.archivedSessions,
        sessionsState.sessionMetadata,
        sessionsState.projects,
        activityProfileId,
    ) {
        val projectNamesById = sessionsState.projects.associate { it.id to it.name }
        (sessionsState.sessions + sessionsState.archivedSessions).associate { summary ->
            val meta = sessionsState.sessionMetadata[summary.id]
            SessionMetadataKey(activityProfileId, summary.id) to TaskSessionMetadata(
                profileId = activityProfileId,
                sessionId = summary.id,
                title = summary.title,
                projectLabel = meta?.projectId?.let { projectNamesById[it] },
            )
        }
    }
    val sessionMetadataFlow = remember { MutableStateFlow(sessionMetadataMap) }
    LaunchedEffect(sessionMetadataMap) {
        sessionMetadataFlow.value = sessionMetadataMap
    }
    val latestActivityProfileId by rememberUpdatedState(activityProfileId)
    val activityFeed = remember(chatViewModel) {
        MergingActivityFeed(
            sources = listOf(chatViewModel.activity),
            activeProfileId = { latestActivityProfileId },
            sessionMetadata = sessionMetadataFlow,
        )
    }
    LaunchedEffect(activityFeed) {
        activityFeed.combinedFlow().collect {}
    }
    LaunchedEffect(activityFeed, activityProfileId) {
        activityFeed.refresh()
    }

    val approvalAlert = remember(
        activityState,
        activityProfileId,
        chatState.connectionState,
        preferenceBindings.forTasks.inAppAlertsEnabled,
        settingsOpen,
        selectedTab,
        chatState.sessionId,
        dismissedAlertIds,
        sessionMetadataMap,
    ) {
        deriveApprovalAlert(
            activityState = activityState,
            activeProfileId = activityProfileId,
            connectionState = chatState.connectionState,
            inAppAlertsEnabled = preferenceBindings.forTasks.inAppAlertsEnabled,
            visibleChatSessionId = if (!settingsOpen && selectedTab == MobileDestination.CHAT) chatState.sessionId else null,
            dismissedAlertIds = dismissedAlertIds,
            sessionMetadata = sessionMetadataMap,
        )
    }

    // Reconcile draft keys and pending request routing identities against actual profile/session changes
    // without clobbering a newly started scoped draft or a cross-profile reviewRequest awaiting handoff.
    LaunchedEffect(activeProfileId, chatState.sessionId) {
        val update = reconcileWorkspaceRouting(
            currentDraftKey = activeDraftKey,
            currentPendingRequest = pendingRequestRef,
            lastSyncedProfileId = lastSyncedProfileId,
            lastSyncedSessionId = lastSyncedSessionId,
            activeProfileId = activeProfileId,
            activeSessionId = chatState.sessionId,
        )
        activeDraftKey = update.draftKey
        pendingRequestRef = update.pendingRequestRef
        lastSyncedProfileId = update.lastSyncedProfileId
        lastSyncedSessionId = update.lastSyncedSessionId
    }

    LaunchedEffect(activeDraftKey?.sessionId, activeDraftKey?.projectId) {
        sessionsViewModel.setActiveScopedDraftProject(
            if (activeDraftKey?.sessionId == null) activeDraftKey?.projectId else null,
        )
    }

    fun closeDrawer() {
        if (drawerState.isOpen) {
            scope.launch { drawerState.close() }
        }
    }

    fun openDrawer() {
        focusManager.clearFocus(force = true)
        keyboard?.hide()
        sessionsViewModel.refresh()
        scope.launch { drawerState.open() }
    }

    LaunchedEffect(drawerState.targetValue) {
        if (drawerState.targetValue == DrawerValue.Open) {
            focusManager.clearFocus(force = true)
            keyboard?.hide()
        }
    }

    fun openSettings() {
        closeDrawer()
        companionViewModel.onSettingsOpened()
        settingsPage = SettingsPage.ROOT
        settingsOpen = true
    }

    LaunchedEffect(settingsOpen) {
        if (settingsOpen) companionViewModel.onSettingsOpened()
    }

    fun closeSettings() {
        if (settingsPage == SettingsPage.QR_SCANNER) companionViewModel.clearQrError()
        settingsPage = SettingsPage.ROOT
        settingsOpen = false
    }

    fun navigateToChat() {
        closeDrawer()
        settingsPage = SettingsPage.ROOT
        settingsOpen = false
        selectedTab = MobileDestination.CHAT
    }

    fun selectDestination(destination: MobileDestination) {
        closeDrawer()
        settingsOpen = false
        selectedTab = destination
    }

    fun openSessionByRoute(profileId: String, sessionId: String) {
        if (profileId.isBlank() || sessionId.isBlank()) return
        val liveCompanion = companionViewModel.state.value
        val liveChat = chatViewModel.state.value
        val liveSessions = sessionsViewModel.state.value
        val liveProfileId = resolveWorkspaceProfileId(
            activeProfileId = liveCompanion.activeProfileId,
            demoMode = liveCompanion.demoMode,
        )
        val liveActivityProfileId = resolveActivityProfileId(
            activeProfileId = liveCompanion.activeProfileId,
            demoMode = liveCompanion.demoMode,
        )
        workspaceCallbacks?.openSession?.invoke(profileId, sessionId)
        closeDrawer()
        settingsPage = SettingsPage.ROOT
        settingsOpen = false
        selectedTab = MobileDestination.CHAT
        if (profileId != liveProfileId && profileId != liveActivityProfileId && !liveCompanion.demoMode) {
            chatViewModel.handleIncomingHandoff(sessionId, profileId)
            return
        }
        if (liveChat.isTurnActive) {
            liveSessions.sessions.firstOrNull { it.id == sessionId }?.let { session ->
                sessionsViewModel.openTranscript(session, liveSessions.profile)
            }
            return
        }
        activeDraftKey = DraftKey.forSession(profileId, sessionId)
        sessionsViewModel.closeTranscript()
        val existing = liveSessions.sessions.firstOrNull { it.id == sessionId }
        if (existing != null) {
            chatViewModel.openSession(existing, liveSessions.profile)
        } else {
            chatViewModel.openSessionById(sessionId)
        }
        chatOpenCount++
    }

    fun startScopedDraft(profileId: String, projectId: String?) {
        if (profileId.isBlank()) return
        val liveCompanion = companionViewModel.state.value
        val liveChat = chatViewModel.state.value
        val liveProfileId = resolveWorkspaceProfileId(
            activeProfileId = liveCompanion.activeProfileId,
            demoMode = liveCompanion.demoMode,
        )
        workspaceCallbacks?.startScopedDraft?.invoke(profileId, projectId)
        if (liveChat.isTurnActive) return
        activeDraftKey = DraftKey.forNewDraft(profileId = profileId, projectId = projectId)
        lastSyncedProfileId = liveProfileId
        lastSyncedSessionId = liveChat.sessionId?.takeIf { it.isNotBlank() }
        pendingRequestRef = null
        sessionsViewModel.closeTranscript()
        chatViewModel.newChat()
        navigateToChat()
        composerFocusRequest++
    }

    fun reviewRequest(profileId: String, sessionId: String, requestId: String) {
        if (profileId.isBlank() || sessionId.isBlank() || requestId.isBlank()) return
        val liveCompanion = companionViewModel.state.value
        val liveChat = chatViewModel.state.value
        val liveSessions = sessionsViewModel.state.value
        val liveProfileId = resolveWorkspaceProfileId(
            activeProfileId = liveCompanion.activeProfileId,
            demoMode = liveCompanion.demoMode,
        )
        val liveActivityProfileId = resolveActivityProfileId(
            activeProfileId = liveCompanion.activeProfileId,
            demoMode = liveCompanion.demoMode,
        )
        pendingRequestRef = PendingRequestRef(profileId = profileId, sessionId = sessionId, requestId = requestId)
        workspaceCallbacks?.reviewRequest?.invoke(profileId, sessionId, requestId)
        closeDrawer()
        settingsPage = SettingsPage.ROOT
        settingsOpen = false
        selectedTab = MobileDestination.CHAT
        if (profileId != liveProfileId && profileId != liveActivityProfileId && !liveCompanion.demoMode) {
            chatViewModel.handleIncomingHandoff(sessionId, profileId)
            return
        }
        if (liveChat.sessionId != sessionId && !liveChat.isTurnActive) {
            activeDraftKey = DraftKey.forSession(profileId, sessionId)
            val existing = liveSessions.sessions.firstOrNull { it.id == sessionId }
            if (existing != null) {
                chatViewModel.openSession(existing, liveSessions.profile)
            } else {
                chatViewModel.openSessionById(sessionId)
            }
        }
        chatOpenCount++
    }

    LaunchedEffect(incomingConfigureUri) {
        if (!incomingConfigureUri.isNullOrBlank()) {
            companionViewModel.importQrLink(incomingConfigureUri)
            openSettings()
            onIncomingConfigureHandled()
        }
    }

    LaunchedEffect(incomingHandoffRequested) {
        if (incomingHandoffRequested) {
            navigateToChat()
            onIncomingHandoffRequestedHandled()
        }
    }

    LaunchedEffect(pendingHandoff) {
        val handoff = pendingHandoff ?: return@LaunchedEffect
        navigateToChat()
        chatViewModel.handleIncomingHandoff(handoff.sessionId, handoff.profileId)
        onPendingHandoffHandled(handoff.id)
    }

    LaunchedEffect(incomingSharedDraft) {
        val draft = incomingSharedDraft ?: return@LaunchedEffect
        chatViewModel.applySharedDraft(draft)
        activeDraftKey = DraftKey.forNewDraft(activeProfileId)
        navigateToChat()
        chatOpenCount++
        onIncomingSharedDraftHandled()
    }

    LaunchedEffect(notificationApprovalTarget) {
        val target = notificationApprovalTarget ?: return@LaunchedEffect
        val liveActivity = chatViewModel.activity.state.value
        val matchesLive = liveActivity.pending.any { it.key == target.requestKey && it.actionable }
        if (matchesLive) {
            reviewRequest(
                target.requestKey.profileId,
                target.requestKey.sessionId,
                target.requestKey.requestId,
            )
        } else {
            openSessionByRoute(target.requestKey.profileId, target.requestKey.sessionId)
        }
        onNotificationApprovalTargetHandled()
    }

    LaunchedEffect(notificationChat, chatState.isTurnActive, chatState.loadingSession) {
        val target = notificationChat ?: return@LaunchedEffect
        val opened = chatViewModel.openNotification(target.destination)
        if (!opened && (chatState.isTurnActive || chatState.loadingSession)) return@LaunchedEffect
        target.destination?.let { dest ->
            activeDraftKey = DraftKey.forSession(activeProfileId, dest.sessionId)
        }
        navigateToChat()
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
        navigateToChat()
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
    val keyboardOpen = WindowInsets.ime.getBottom(LocalDensity.current) > 0
    val navPlacement = workspaceNavPlacementFor(windowAdaptiveInfo, keyboardOpen)
    // The keyboard only hides navigation. If it changed the pane count, the focused text field would move in the
    // tree, and its new input session would open a keyboard the user just closed.
    val showingTwoPanes = paneDirective.maxHorizontalPartitions > 1

    val activeChatProjectContext = remember(
        chatState.sessionId,
        activeDraftKey,
        sessionsState.capabilities,
        sessionsState.projects,
        sessionsState.sessionMetadata,
        sessionsState.sessions,
        sessionsState.archivedSessions,
        sessionsState.lostProjectAccess,
        showingTwoPanes,
    ) {
        val sessionId = chatState.sessionId
        when {
            !sessionId.isNullOrBlank() -> {
                val info = sessionsState.projectContextFor(sessionId)
                if (!sessionsState.capabilities.listProjects && info.projectName.isNullOrBlank() && !info.archived) {
                    null
                } else {
                    val label = if (info.archived) "${info.displayLabel} · Archived" else info.displayLabel
                    val summary = (sessionsState.sessions + sessionsState.archivedSessions)
                        .firstOrNull { it.id == sessionId }
                    ChatProjectContext(
                        label = label,
                        isDefault = info.isGatewayDefault,
                        onClick = summary?.let { target ->
                            {
                                sessionsViewModel.openDetails(target)
                                if (!showingTwoPanes && !drawerState.isOpen) openDrawer()
                            }
                        },
                    )
                }
            }
            !activeDraftKey?.projectId.isNullOrBlank() -> {
                val draftProjectId = activeDraftKey!!.projectId!!
                val project = sessionsState.projects.firstOrNull { it.id == draftProjectId }
                val label = when {
                    sessionsState.lostProjectAccess -> "Project access unavailable"
                    project != null -> project.name
                    else -> "Selected project"
                }
                ChatProjectContext(
                    label = label,
                    isDefault = false,
                )
            }
            sessionsState.capabilities.listProjects -> ChatProjectContext(
                label = "Gateway default",
                isDefault = true,
            )
            else -> null
        }
    }

    // Close the compact history drawer automatically when unfolding into two panes.
    LaunchedEffect(showingTwoPanes) {
        if (showingTwoPanes && drawerState.isOpen) {
            drawerState.snapTo(DrawerValue.Closed)
        }
    }

    // The list sits next to the chat, so a new or finished chat shows up in it without a manual refresh.
    LaunchedEffect(showingTwoPanes, chatState.sessionId, chatState.isTurnActive) {
        if (showingTwoPanes && !chatState.isTurnActive) sessionsViewModel.refresh()
    }

    fun continueInChat(session: SessionSummary) {
        openSessionByRoute(activeProfileId, session.id)
    }

    // Next to the chat, a tap opens the session in the chat pane. While a reply runs the chat cannot switch,
    // so the read-only transcript opens there instead, with Continue enabled once the reply ends.
    fun openFromList(session: SessionSummary) {
        closeDrawer()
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
            startScopedDraft(activeProfileId, projectId = null)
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

    val attachmentsState by chatViewModel.attachments.state.collectAsStateWithLifecycle()
    val pickAttachment = rememberAttachmentPicker(chatViewModel.attachments)
    val skillsState by chatViewModel.skills.state.collectAsStateWithLifecycle()
    val attachOptions = if (allowsStaging(chatState.sessionId, activeDraftKey)) {
        attachmentOptions(attachmentsState, pickAttachment)
    } else {
        emptyList()
    }
    val connectorsState by chatViewModel.connectors.state.collectAsStateWithLifecycle()
    val addToChatOptions = attachOptions +
        skillOptions(skillsState, chatViewModel.skills::open) +
        connectorOptions(connectorsState, chatViewModel.connectors::open)

    val chatContent: @Composable () -> Unit = {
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
            onNewChat = { startScopedDraft(activeProfileId, projectId = null) },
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
            draftKey = activeDraftKey,
            projectContext = activeChatProjectContext,
            activityState = activityState,
            onDecideActivity = { key, decision ->
                scope.launch { chatViewModel.activity.decide(key, decision) }
            },
            briefMetadata = null,
            briefArtwork = preferenceBindings.forChat.briefArtwork,
            attachmentsByMessageId = chatState.messageAttachments,
            stagedAttachments = attachmentsState.items.map { it.toChatAttachment() },
            onRemoveStagedAttachment = chatViewModel.attachments::remove,
            stagingInProgress = attachmentsState.uploading,
            attachmentError = attachmentsState.error,
            onDismissAttachmentError = chatViewModel.attachments::dismissError,
            addToChatOptions = addToChatOptions,
            skills = skillsState,
            onRetrySkills = chatViewModel.skills::retry,
            onDismissSkills = chatViewModel.skills::close,
            connectors = connectorsState,
            onRetryConnectors = chatViewModel.connectors::retry,
            onDismissConnectors = chatViewModel.connectors::close,
            voiceMessageIds = emptySet(),
            reduceMotion = preferenceBindings.forChat.reduceMotion,
        )
    }
    val latestChatContent by rememberUpdatedState(chatContent)
    val movableChatPane = remember { movableContentOf { latestChatContent() } }

    val sessionsPane: @Composable (inDrawer: Boolean) -> Unit = { inDrawer ->
        SessionsScreen(
            state = sessionsState,
            onRefresh = sessionsViewModel::refresh,
            onSelectSession = if (showingTwoPanes && !inDrawer) {
                ::openFromList
            } else { session ->
                sessionsViewModel.openTranscript(session, sessionsState.profile)
            },
            onCloseTranscript = sessionsViewModel::closeTranscript,
            onReloadTranscript = sessionsViewModel::reloadSelectedTranscript,
            canContinueInChat = !chatState.isTurnActive,
            onContinueInChat = ::continueInChat,
            onOpenSetup = ::openSettings,
            // Next to the chat, the chat pane already shows the profile chip.
            profileStatus = if (showingTwoPanes && !inDrawer) null else profileStatus,
            onSelectProfile = selectProfile,
            onManageProfiles = ::openSettings,
            showTranscript = !showingTwoPanes || inDrawer,
            selectedSessionId = if (showingTwoPanes && !inDrawer) chatState.sessionId else null,
            onSearchQueryChange = sessionsViewModel::onSearchQueryChange,
            onSelectProject = sessionsViewModel::selectProject,
            onRetryProjects = sessionsViewModel::refreshProjects,
            onToggleArchivedView = sessionsViewModel::toggleArchivedView,
            onOpenDetails = sessionsViewModel::openDetails,
            onCloseDetails = sessionsViewModel::closeDetails,
            onShowProjectChats = { projectId ->
                sessionsViewModel.selectProject(projectId)
                if (!showingTwoPanes && !drawerState.isOpen) openDrawer()
            },
            onRenameSession = { sessionId, title -> sessionsViewModel.renameSession(sessionId, title) },
            onSetSessionArchived = { sessionId, archived ->
                sessionsViewModel.setSessionArchived(
                    sessionId = sessionId,
                    archived = archived,
                    isTurnActive = chatState.isTurnActive,
                )
            },
            onDismissMutationState = sessionsViewModel::dismissMutationState,
            onStartScopedDraft = { target ->
                startScopedDraft(activeProfileId, projectId = target.projectId)
            },
            reduceMotion = preferenceBindings.forChat.reduceMotion,
            isTurnActive = chatState.isTurnActive,
        )
    }

    val latestReviewRequest by rememberUpdatedState(::reviewRequest)
    val stableOnReviewRequest: (String, String, String) -> Unit = remember {
        { profileId, sessionId, requestId -> latestReviewRequest(profileId, sessionId, requestId) }
    }
    val workspaceSaveableStateHolder = rememberSaveableStateHolder()
    val tasksLoadState = if (
        !companionState.demoMode &&
        companionState.activeProfileId.isNullOrBlank() &&
        companionState.profiles.isEmpty()
    ) {
        TasksLoadState.UNAVAILABLE
    } else {
        TasksLoadState.READY
    }
    val routinesState = routinesViewModel?.state?.collectAsStateWithLifecycle()
    val selectedProfileId = (
        companionState.profiles.firstOrNull { it.id == companionState.activeProfileId }
            ?: companionState.profiles.firstOrNull()
        )?.id
    // Routines show only while the live connection of the selected profile offers them.
    val routines = routinesState?.value?.takeIf {
        !companionState.demoMode && it.access != null && it.access.profile.profileId == selectedProfileId
    }
    val routinesContent: (@Composable () -> Unit)? = if (routines == null || routinesViewModel == null) {
        null
    } else {
        {
            RoutinesSection(
                state = routines,
                onPause = routinesViewModel::pause,
                onResume = routinesViewModel::resume,
                onRequestRemove = routinesViewModel::requestRemove,
                onConfirmRemove = routinesViewModel::confirmRemove,
                onCancelRemove = routinesViewModel::cancelRemove,
                onRetry = routinesViewModel::refresh,
                reduceMotion = preferenceBindings.forTasks.reduceMotion,
            )
        }
    }
    // A notification or shortcut can leave chat under a list, which must not reappear later.
    LaunchedEffect(selectedTab, settingsOpen) {
        if (settingsOpen || selectedTab != MobileDestination.CHAT) {
            chatViewModel.skills.close()
            chatViewModel.connectors.close()
        }
    }

    // Read the list again when Tasks opens. Leaving drops an unconfirmed removal.
    val tasksVisible = !settingsOpen && selectedTab == MobileDestination.TASKS
    LaunchedEffect(routinesViewModel, tasksVisible) {
        if (tasksVisible) routinesViewModel?.refresh() else routinesViewModel?.cancelRemove()
    }
    val tasksPane: @Composable () -> Unit = {
        workspaceSaveableStateHolder.SaveableStateProvider("workspace-tasks") {
            if (tasksContent != null) {
                tasksContent(effectiveActionableCount, stableOnReviewRequest)
            } else {
                TasksRoute(
                    activity = activityFeed,
                    activeProfileId = activityProfileId,
                    profileLabel = activeProfileName,
                    loadState = tasksLoadState,
                    connectionState = chatState.connectionState,
                    onRetry = chatViewModel::retrySync,
                    onOpenSession = ::openSessionByRoute,
                    onReviewRequest = stableOnReviewRequest,
                    routinesContent = routinesContent,
                    inAppAlertsEnabled = preferenceBindings.forTasks.inAppAlertsEnabled,
                    activeAlert = null,
                    reduceMotion = preferenceBindings.forTasks.reduceMotion,
                )
            }
        }
    }
    val latestTasksPane by rememberUpdatedState(tasksPane)
    val movableTasksPane = remember { movableContentOf { latestTasksPane() } }

    // Back handlers are ordered from lowest priority (broadest) to highest priority (most specific).
    BackHandler(enabled = !settingsOpen && selectedTab == MobileDestination.TASKS) {
        selectedTab = MobileDestination.CHAT
    }
    BackHandler(
        enabled = showingTwoPanes && !settingsOpen && sessionsState.selectedSession != null,
    ) {
        sessionsViewModel.closeTranscript()
    }
    BackHandler(enabled = !settingsOpen && !showingTwoPanes && drawerState.isOpen) {
        closeDrawer()
    }
    BackHandler(enabled = settingsOpen && settingsPage == SettingsPage.ROOT) {
        closeSettings()
    }
    BackHandler(enabled = settingsOpen && settingsPage != SettingsPage.ROOT) {
        if (settingsPage == SettingsPage.QR_SCANNER) companionViewModel.clearQrError()
        settingsPage = SettingsPage.ROOT
    }

    val workspaceDetail: @Composable () -> Unit = {
        val transcriptSession = sessionsState.selectedSession?.takeIf { showingTwoPanes }
        when {
            selectedTab == MobileDestination.TASKS -> movableTasksPane()
            transcriptSession != null -> TranscriptViewerScreen(
                session = transcriptSession,
                transcriptState = sessionsState.transcriptState ?: TranscriptViewerState.Loading,
                onBack = sessionsViewModel::closeTranscript,
                onRetry = sessionsViewModel::reloadSelectedTranscript,
                onContinueInChat = { continueInChat(transcriptSession) },
                canContinueInChat = !chatState.isTurnActive,
            )
            else -> movableChatPane()
        }
    }

    val workspaceBody: @Composable () -> Unit = {
        val showTopBar = navPlacement == WorkspaceNavPlacement.TOP_BAR
        Column(modifier = Modifier.fillMaxSize()) {
            InAppAlertHost(
                alert = approvalAlert,
                activityState = activityState,
                activeProfileId = activityProfileId,
                connectionState = chatState.connectionState,
                onOpenSession = ::openSessionByRoute,
                onReviewRequest = ::reviewRequest,
                onDismiss = { dismissed -> dismissedAlertIds = dismissedAlertIds + dismissed.id },
                inAppAlertsEnabled = preferenceBindings.forTasks.inAppAlertsEnabled,
                reduceMotion = preferenceBindings.forTasks.reduceMotion,
            )
            if (showTopBar) {
                WorkspaceTopBar(
                    selected = selectedTab,
                    actionableCount = effectiveActionableCount,
                    profileName = activeProfileName,
                    connectionState = chatState.connectionState,
                    onOpenHistory = ::openDrawer,
                    onSelect = ::selectDestination,
                    onOpenSettings = ::openSettings,
                )
            }
            Box(modifier = Modifier.weight(1f).fillMaxSize()) {
                // Phones use the scaffold too, with one pane, so unfolding never moves the chat in the tree.
                val role = ListDetailPaneScaffoldRole.Detail
                ListDetailPaneScaffold(
                    directive = paneDirective,
                    value = calculateThreePaneScaffoldValue(
                        maxHorizontalPartitions = paneDirective.maxHorizontalPartitions,
                        adaptStrategies = ListDetailPaneScaffoldDefaults.adaptStrategies(),
                        currentDestination = ThreePaneScaffoldDestinationItem<Nothing>(role),
                    ),
                    listPane = {
                        AnimatedPane(
                            modifier = Modifier
                                .preferredWidth(SidebarPaneWidth)
                                .testTag("pane-list"),
                        ) {
                            Row(modifier = Modifier.fillMaxSize()) {
                                Column(modifier = Modifier.weight(1f).fillMaxSize()) {
                                    if (navPlacement == WorkspaceNavPlacement.SIDEBAR) {
                                        WorkspaceSidebarHeader(
                                            profileName = activeProfileName,
                                            connectionState = chatState.connectionState,
                                            isDemoMode = chatState.isDemoMode,
                                            selected = selectedTab,
                                            actionableCount = effectiveActionableCount,
                                            onSelect = ::selectDestination,
                                            onOpenSettings = ::openSettings,
                                        )
                                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                                    }
                                    Box(modifier = Modifier.weight(1f).fillMaxSize()) {
                                        sessionsPane(false)
                                    }
                                    if (navPlacement != WorkspaceNavPlacement.HIDDEN) {
                                        WorkspaceNewChatButton(
                                            enabled = !chatState.isTurnActive,
                                            onClick = { startScopedDraft(activeProfileId, projectId = null) },
                                        )
                                    }
                                }
                                VerticalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                            }
                        }
                    },
                    detailPane = {
                        AnimatedPane(modifier = Modifier.testTag("pane-detail")) {
                            workspaceDetail()
                        }
                    },
                )
            }
        }
    }

    val safeInsets = if (settingsOpen) {
        WindowInsets.safeDrawing
    } else {
        WindowInsets.safeDrawing.only(
            WindowInsetsSides.Top + WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom,
        )
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .imePadding()
            .windowInsetsPadding(safeInsets)
            .testTag(navPlacement.tag)
            .onPreviewKeyEvent { event ->
                event.type == KeyEventType.KeyDown && MobileShortcuts.match(event)?.let(::handleShortcut) == true
            },
    ) {
        // Disposing ChatScreen while Settings is open is intentional so DisposableEffect calls
        // onChatActiveChange(false) and avoids suppressing reply notifications or trapping IME focus.
        // Draft text survives via ChatViewModel; local scroll/selection persistence inside ChatScreen.kt
        // is tracked under Linear OMA-184 (Assignment E).
        if (settingsOpen) {
            when (settingsPage) {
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
                        devicePreferences = preferenceBindings.preferences,
                        onBriefArtworkChange = preferenceBindings.onBriefArtworkChange,
                        onReduceMotionChange = preferenceBindings.onReduceMotionChange,
                        onInAppAlertsEnabledChange = preferenceBindings.onInAppAlertsEnabledChange,
                    )
                } else {
                    LaunchedEffect(Unit) { settingsPage = SettingsPage.ROOT }
                }
                SettingsPage.ROOT -> Column(modifier = Modifier.fillMaxSize()) {
                    SettingsBackBar(
                        returnDestination = selectedTab,
                        onBack = ::closeSettings,
                    )
                    Box(modifier = Modifier.weight(1f).fillMaxSize()) {
                        SettingsScreen(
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
                            onSelectWatch = companionViewModel::selectWatch,
                            devicePreferences = preferenceBindings.preferences,
                            onBriefArtworkChange = preferenceBindings.onBriefArtworkChange,
                            onReduceMotionChange = preferenceBindings.onReduceMotionChange,
                            onInAppAlertsEnabledChange = preferenceBindings.onInAppAlertsEnabledChange,
                        )
                    }
                }
            }
        } else {
            // The drawer wraps two-pane layouts too, always closed there. A wrapper that came and went with the
            // pane count would move the focused composer and drop its focus on a posture change.
            val drawerContentVisible = drawerState.currentValue == DrawerValue.Open ||
                drawerState.targetValue == DrawerValue.Open ||
                drawerState.isAnimationRunning
            ModalNavigationDrawer(
                drawerState = drawerState,
                gesturesEnabled = navPlacement == WorkspaceNavPlacement.TOP_BAR,
                drawerContent = {
                    ModalDrawerSheet(
                        modifier = Modifier
                            .widthIn(max = SidebarPaneWidth)
                            .focusTarget()
                            .testTag("history-drawer"),
                        windowInsets = WindowInsets(0),
                    ) {
                        if (drawerContentVisible) {
                            Column(modifier = Modifier.fillMaxSize()) {
                                HistoryDrawerHeader(
                                    profileName = activeProfileName,
                                    onOpenSettings = ::openSettings,
                                    onClose = ::closeDrawer,
                                )
                                Box(modifier = Modifier.weight(1f).fillMaxSize()) {
                                    sessionsPane(true)
                                }
                                WorkspaceNewChatButton(
                                    enabled = !chatState.isTurnActive,
                                    onClick = { startScopedDraft(activeProfileId, projectId = null) },
                                )
                            }
                        }
                    }
                },
                content = workspaceBody,
            )
        }
    }
}
