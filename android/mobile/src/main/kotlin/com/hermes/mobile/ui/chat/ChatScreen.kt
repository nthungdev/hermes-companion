package com.hermes.mobile.ui.chat

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.pm.PackageManager
import android.provider.Settings
import android.speech.RecognizerIntent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.draganddrop.dragAndDropTarget
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MicOff
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Watch
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draganddrop.DragAndDropEvent
import androidx.compose.ui.draganddrop.DragAndDropTarget
import androidx.compose.ui.draganddrop.mimeTypes
import androidx.compose.ui.draganddrop.toAndroidDragEvent
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import androidx.lifecycle.viewmodel.compose.viewModel
import com.hermes.mobile.data.MobileGatewayManager
import com.hermes.mobile.ui.CachedHistoryNotice
import com.hermes.mobile.ui.DraftKey
import com.hermes.mobile.ui.MobileShortcuts
import com.hermes.mobile.ui.ProfileStatus
import com.hermes.mobile.ui.ProfileTitle
import com.hermes.mobile.ui.activity.ActivityState
import com.hermes.mobile.ui.activity.ObservedActivity
import com.hermes.mobile.ui.activity.RequestKey
import com.hermes.mobile.ui.activity.RequestStatus
import com.hermes.mobile.ui.adaptive.ReadableWidth
import com.hermes.mobile.ui.adaptive.readableWidth
import com.hermes.mobile.ui.appendDroppedText
import com.hermes.mobile.ui.droppedText
import com.hermes.mobile.ui.markdown.HermesMarkdownText
import com.hermes.mobile.ui.theme.HermesPortrait
import com.hermes.mobile.ui.theme.HermesRoles
import com.hermes.mobile.ui.theme.HermesStatusKind
import com.hermes.mobile.ui.theme.HermesStatusLabel
import com.hermes.mobile.ui.theme.HermesTheme
import com.hermes.mobile.ui.theme.forChat
import com.hermes.mobile.ui.theme.hermesFocusRing
import com.hermes.mobile.voice.AndroidMobileSpeechInput
import com.hermes.watch.protocol.ApprovalDecision
import com.hermes.watch.protocol.ConnectionState
import com.hermes.watch.protocol.TransportMode
import com.hermes.watch.protocol.TurnPhase
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun ChatScreen(
    state: ChatUiState,
    onDraftChange: (String) -> Unit,
    onSendPrompt: () -> Unit,
    onSelectQuickPrompt: (String) -> Unit,
    onCancelTurn: () -> Unit,
    onRetryLast: () -> Unit,
    onRespondApproval: (String, ApprovalDecision) -> Unit,
    onToggleApprovalDetails: () -> Unit,
    onNewChat: () -> Unit,
    onOpenSetup: () -> Unit,
    onContinueOnWatch: () -> Unit = {},
    onDismissHandoffMessage: () -> Unit = {},
    onConfirmProfileSwitch: () -> Unit = {},
    onOpenHandoffOnCurrentProfile: () -> Unit = {},
    onDismissHandoffPrompt: () -> Unit = {},
    onRetrySync: () -> Unit = {},
    chatOpenCount: Int = 0,
    onToggleReadAloud: (ChatMessage) -> Unit = {},
    onStopSpeaking: () -> Unit = {},
    onSetAutoReadReplies: (Boolean) -> Unit = {},
    onStartVoiceInput: () -> Unit = {},
    onStopVoiceInput: () -> Unit = {},
    onVoicePermissionDenied: () -> Unit = {},
    onSystemVoiceResult: (String?) -> Unit = {},
    onDismissVoiceError: () -> Unit = {},
    onDismissSharedDraftNotice: () -> Unit = {},
    onChatActiveChange: (Boolean) -> Unit = {},
    composerFocusRequest: Int = 0,
    onComposerFocusHandled: () -> Unit = {},
    voiceStartRequest: Int = 0,
    onVoiceStartHandled: () -> Unit = {},
    profileStatus: ProfileStatus? = null,
    onSelectProfile: (String) -> Unit = {},
    onManageProfiles: () -> Unit = {},
    /** In tabletop posture, the hinge in window pixels. Messages go above it and the composer below. */
    tabletopHinge: Rect? = null,
    /** Stable key supplied by B/K for profile + session/draft isolation. */
    draftKey: DraftKey? = null,
    /** Read-only project context slot supplied by F through B. */
    projectContext: ChatProjectContext? = null,
    /** Immutable observed activity state from D (ChatViewModel.activity.state). */
    activityState: ActivityState? = null,
    /** Single decision callback from D (ChatViewModel.activity::decide). */
    onDecideActivity: ((RequestKey, ApprovalDecision) -> Unit)? = null,
    /** Verified brief metadata; ignored unless [BriefMetadata.originVerified] is true. */
    briefMetadata: BriefMetadata? = null,
    /** Local device artwork preference for verified brief messages. */
    briefArtwork: BriefArtwork = BriefArtwork.SUNRISE,
    /** Inline files/artifacts keyed by message ID so files stay beside the message that produced them. */
    attachmentsByMessageId: Map<String, List<ChatAttachment>> = emptyMap(),
    /** Staged attachments shown above the composer before send (populated by J when supported). */
    stagedAttachments: List<ChatAttachment> = emptyList(),
    onRemoveStagedAttachment: (String) -> Unit = {},
    /** True while a staged file waits for the gateway. Send is held until it answers. */
    stagingInProgress: Boolean = false,
    /** Why the last file was not staged. */
    attachmentError: String? = null,
    onDismissAttachmentError: () -> Unit = {},
    /** Extension-point options for Assignment J's Add-to-chat menu. Empty by default. */
    addToChatOptions: List<AddToChatOption> = emptyList(),
    /** Skill suggestions, shown while open. Picking one only edits the draft. */
    skills: ComposerSkillsState = ComposerSkillsState(),
    onRetrySkills: () -> Unit = {},
    onDismissSkills: () -> Unit = {},
    /** Read-only connector status of this chat's session, shown while open. */
    connectors: ChatConnectorsState = ChatConnectorsState(),
    onRetryConnectors: () -> Unit = {},
    onDismissConnectors: () -> Unit = {},
    /** Message IDs originated from voice input, rendered with a collapsible transcript header. */
    voiceMessageIds: Set<String> = emptySet(),
    /** Local reduced-motion preference. System animator scale 0 also enables reduced motion. */
    reduceMotion: Boolean = false,
) {
    val context = LocalContext.current
    val roles = HermesTheme.roles
    val effectiveReduceMotion = reduceMotion || remember(context) { isSystemReduceMotionEnabled(context) }
    val sessionEnded = (state.connectionState as? ConnectionState.Failed)?.authRequired == true
    val lifecycleOwner = LocalLifecycleOwner.current
    val snackbarHostState = remember { SnackbarHostState() }
    val uiScope = rememberCoroutineScope()
    var topMenuExpanded by remember { mutableStateOf(false) }
    var selectingText by remember { mutableStateOf<String?>(null) }

    // Activity-scoped local UI cache survives Settings round trips (when ChatScreen is intentionally disposed
    // so onChatActiveChange(false) runs) as well as configuration changes.
    val viewModelStoreOwner = LocalViewModelStoreOwner.current
    val localUiStore = if (viewModelStoreOwner != null) {
        viewModel<ChatLocalUiViewModel>(viewModelStoreOwner = viewModelStoreOwner).store
    } else {
        remember { ChatLocalUiStore() }
    }
    val storageKey = resolveChatStorageKey(
        draftKey = draftKey,
        activeProfileId = profileStatus?.activeProfileId,
        isDemoMode = state.isDemoMode,
        sessionId = state.sessionId,
    )
    val initialSavedEntry = remember(storageKey) { localUiStore.get(storageKey) }
    val listState = rememberLazyListState(
        initialFirstVisibleItemIndex = initialSavedEntry?.scrollIndex ?: 0,
        initialFirstVisibleItemScrollOffset = initialSavedEntry?.scrollOffset ?: 0,
    )

    // Keep composer cursor/selection in both Activity-scoped store (Settings round trip) and rememberSaveable
    // (StateRestorationTester / process recreation).
    var draftField by rememberSaveable(storageKey, stateSaver = TextFieldValue.Saver) {
        val selection = initialSavedEntry?.selectionFor(state.draftPrompt) ?: TextRange(state.draftPrompt.length)
        mutableStateOf(TextFieldValue(state.draftPrompt, selection))
    }
    val shownDraft = draftField.copy(
        text = state.draftPrompt,
        selection = TextRange(
            draftField.selection.start.coerceIn(0, state.draftPrompt.length),
            draftField.selection.end.coerceIn(0, state.draftPrompt.length),
        ),
    )

    val latestDraftText by rememberUpdatedState(state.draftPrompt)
    val latestSelection by rememberUpdatedState(shownDraft.selection)
    val latestOnDraftChange by rememberUpdatedState(onDraftChange)
    val latestTurnActive by rememberUpdatedState(state.isTurnActive)
    var lastHandledKey by remember { mutableStateOf(storageKey) }

    // Persist scroll position when idle (both after user flings settle and after programmatic scrollToItem)
    // and on dispose (e.g., when Settings opens), avoiding per-pixel store copies during active flings.
    // Guard writes with lastHandledKey so switching keys in place never saves the old chat's offset under the new key.
    LaunchedEffect(storageKey, listState) {
        snapshotFlow {
            if (listState.isScrollInProgress) {
                null
            } else {
                listState.firstVisibleItemIndex to listState.firstVisibleItemScrollOffset
            }
        }
            .filterNotNull()
            .distinctUntilChanged()
            .collect { (index, offset) ->
                if (lastHandledKey == storageKey) {
                    localUiStore.saveScroll(storageKey, index, offset)
                }
            }
    }
    DisposableEffect(storageKey, localUiStore, listState) {
        onDispose {
            if (lastHandledKey == storageKey) {
                localUiStore.saveScroll(
                    storageKey,
                    listState.firstVisibleItemIndex,
                    listState.firstVisibleItemScrollOffset,
                )
                localUiStore.saveSelection(storageKey, latestSelection)
            }
        }
    }

    // Restore per-key unsent draft, selection, and scroll position when switching chats in place.
    // Restore draft and mark key handled before any LazyListState scroll so empty chats (no LazyColumn mounted)
    // never block draft restoration.
    LaunchedEffect(storageKey) {
        val entry = localUiStore.get(storageKey)
        if (lastHandledKey != storageKey) {
            if (latestDraftText.isBlank() && !entry?.draftText.isNullOrEmpty() && !latestTurnActive) {
                val restored = entry.draftText
                draftField = TextFieldValue(restored, entry.selectionFor(restored))
                latestOnDraftChange(restored)
            } else {
                draftField = TextFieldValue(
                    latestDraftText,
                    entry?.selectionFor(latestDraftText) ?: TextRange(latestDraftText.length),
                )
            }
            lastHandledKey = storageKey
            if (listState.layoutInfo.totalItemsCount > 0) {
                if (entry != null) {
                    listState.scrollToItem(entry.scrollIndex, entry.scrollOffset)
                } else {
                    listState.scrollToItem(0, 0)
                }
            }
        }
    }

    // Keep externally-supplied draft updates (dictation, shared text) saved per key, and clear on submission.
    LaunchedEffect(storageKey, state.draftPrompt, state.submitting) {
        when {
            state.submitting -> localUiStore.clearDraft(storageKey)
            state.draftPrompt.isNotEmpty() -> localUiStore.saveDraft(storageKey, state.draftPrompt)
        }
    }

    val verifiedBrief = resolveBriefPresentation(briefMetadata)
    val observedApprovalItem: ObservedActivity? = remember(activityState, state.sessionId, state.liveTurn?.turnId) {
        val sessionId = state.sessionId ?: return@remember null
        val items = activityState?.items.orEmpty().filter { it.sessionId == sessionId && it.approval != null }
        items.firstOrNull { it.approval?.status == RequestStatus.OPEN && (state.liveTurn?.turnId == null || it.turnId == state.liveTurn.turnId) }
            ?: items.firstOrNull { it.approval?.status == RequestStatus.OPEN }
            ?: items.maxByOrNull { it.order }
    }
    val useObservedApproval = observedApprovalItem?.approval != null && onDecideActivity != null
    val pendingApprovalKey: String? = if (useObservedApproval) {
        observedApprovalItem.approval.let { "${it.key.requestId}:${it.status}" }
    } else {
        state.liveTurn?.pendingApproval?.requestId
    }
    val hasLinkedBriefRequest = verifiedBrief?.linkedRequestKey != null &&
        activityState?.items?.any { it.approval?.key == verifiedBrief.linkedRequestKey } == true

    fun showNotice(message: String) {
        uiScope.launch {
            snackbarHostState.currentSnackbarData?.dismiss()
            snackbarHostState.showSnackbar(message)
        }
    }

    fun copyMessageText(label: String, text: String) {
        if (MessageSystemActions.copyText(context, label, text)) {
            showNotice("Copied to clipboard")
        }
    }

    fun shareMessageText(text: String) {
        if (!MessageSystemActions.shareText(context, text)) {
            showNotice("No app available to share text")
        }
    }

    fun submitDraft() {
        localUiStore.clearDraft(storageKey)
        onSendPrompt()
    }

    val requestMicPermission = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) { granted ->
        if (granted) onStartVoiceInput() else onVoicePermissionDenied()
    }

    val systemVoiceLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult(),
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            val spoken = result.data
                ?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)
                ?.firstOrNull()
            onSystemVoiceResult(spoken)
        }
    }

    val composerFocus = remember { FocusRequester() }
    val composerInteraction = remember { MutableInteractionSource() }
    val composerFocused by composerInteraction.collectIsFocusedAsState()
    var dropHovering by remember { mutableStateOf(false) }
    val currentDraft by rememberUpdatedState(state.draftPrompt)
    val dropTarget = remember(context, storageKey) {
        object : DragAndDropTarget {
            override fun onDrop(event: DragAndDropEvent): Boolean {
                dropHovering = false
                val text = droppedText(event.toAndroidDragEvent().clipData, context) ?: return false
                val updated = appendDroppedText(currentDraft, text)
                localUiStore.saveDraft(storageKey, updated)
                latestOnDraftChange(updated)
                return true
            }

            override fun onEntered(event: DragAndDropEvent) {
                dropHovering = true
            }

            override fun onExited(event: DragAndDropEvent) {
                dropHovering = false
            }

            override fun onEnded(event: DragAndDropEvent) {
                dropHovering = false
            }
        }
    }
    val keyboard = LocalSoftwareKeyboardController.current
    val windowInfo = LocalWindowInfo.current

    fun startVoice() {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
        ) {
            onStartVoiceInput()
        } else {
            requestMicPermission.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    // Opened from the widget, tile, or a shortcut. The root resets the request after this runs.
    LaunchedEffect(composerFocusRequest) {
        if (composerFocusRequest == 0) return@LaunchedEffect
        snapshotFlow { windowInfo.isWindowFocused }.first { it }
        runCatching { composerFocus.requestFocus() }.let { }
        if (voiceStartRequest == 0) keyboard?.show()
        onComposerFocusHandled()
    }
    LaunchedEffect(voiceStartRequest) {
        if (voiceStartRequest == 0) return@LaunchedEffect
        keyboard?.hide()
        startVoice()
        onVoiceStartHandled()
    }

    DisposableEffect(lifecycleOwner) {
        onChatActiveChange(true)
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> onChatActiveChange(true)
                Lifecycle.Event.ON_STOP -> onChatActiveChange(false)
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            onChatActiveChange(false)
        }
    }

    // Auto-scroll only when a chat is opened, a message arrives, or an approval appears.
    // On a Settings round trip where the snapshot matches, keep the restored scroll position untouched.
    LaunchedEffect(storageKey, chatOpenCount, state.messages.size, pendingApprovalKey) {
        val briefItemCount = if (verifiedBrief != null) 1 else 0
        val hasApprovalCard = useObservedApproval || state.liveTurn?.pendingApproval != null
        val liveItems = when {
            state.liveTurn != null && hasApprovalCard -> 2
            state.liveTurn != null || hasApprovalCard -> 1
            else -> 0
        }
        val total = briefItemCount + state.messages.size + liveItems
        val saved = localUiStore.get(storageKey)
        val snapshotMatches = saved != null &&
            saved.lastChatOpenCount == chatOpenCount &&
            saved.lastMessageCount == state.messages.size &&
            saved.lastPendingApprovalId == pendingApprovalKey
        localUiStore.recordAutoScrollSnapshot(storageKey, chatOpenCount, state.messages.size, pendingApprovalKey)
        if (!snapshotMatches && total > 0) {
            if (effectiveReduceMotion) {
                listState.scrollToItem(total - 1)
            } else {
                listState.animateScrollToItem(total - 1)
            }
        }
    }

    val latestStreamingLength by rememberUpdatedState(state.liveTurn?.streamingText?.length ?: 0)
    val latestMessageCount by rememberUpdatedState(state.messages.size)
    val latestHasBrief by rememberUpdatedState(verifiedBrief != null)
    val latestHasApproval by rememberUpdatedState(useObservedApproval || state.liveTurn?.pendingApproval != null)
    LaunchedEffect(state.liveTurn != null, effectiveReduceMotion) {
        if (state.liveTurn == null) return@LaunchedEffect
        snapshotFlow { latestStreamingLength }
            .filter { it > 0 }
            .conflate()
            .collect {
                val briefItemCount = if (latestHasBrief) 1 else 0
                val liveItems = if (latestHasApproval) 2 else 1
                val total = briefItemCount + latestMessageCount + liveItems
                val lastVisible = listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
                if (total > 0 && lastVisible >= (total - 3).coerceAtLeast(0)) {
                    listState.scrollToItem(total - 1)
                    if (!effectiveReduceMotion) delay(150L)
                }
            }
    }

    selectingText?.let { text ->
        SelectMessageTextDialog(
            text = text,
            onCopyAll = { copyMessageText("Hermes message", text) },
            onDismiss = { selectingText = null },
        )
    }

    var chatHeightPx by remember { mutableIntStateOf(0) }
    val keyboardOpen = WindowInsets.ime.getBottom(LocalDensity.current) > 0
    val shortWhileTyping = keyboardOpen &&
        chatHeightPx > 0 &&
        with(LocalDensity.current) { chatHeightPx.toDp() } < ShortChatHeight

    var atEndBeforeKeyboard by remember { mutableStateOf(true) }
    LaunchedEffect(keyboardOpen) {
        if (!keyboardOpen) snapshotFlow { !listState.canScrollForward }.collect { atEndBeforeKeyboard = it }
    }

    LaunchedEffect(shortWhileTyping, chatHeightPx) {
        if (!shortWhileTyping || !atEndBeforeKeyboard) return@LaunchedEffect
        withFrameNanos { }
        val last = listState.layoutInfo.totalItemsCount - 1
        if (last >= 0) {
            listState.scrollToItem(last)
            listState.scrollBy(100_000f)
        }
    }

    val upperPart: @Composable ColumnScope.() -> Unit = {
        if (!shortWhileTyping) {
            TopAppBar(
                windowInsets = WindowInsets(0),
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = roles.background,
                    scrolledContainerColor = roles.background,
                    titleContentColor = roles.text,
                    actionIconContentColor = roles.text,
                    navigationIconContentColor = roles.text,
                ),
                title = {
                    val title = state.sessionTitle ?: "Hermes Chat"
                    val subtitle = buildConnectionSubtitle(state.connectionState, state.isDemoMode)
                    if (profileStatus != null) {
                        ProfileTitle(
                            title = title,
                            status = profileStatus,
                            onSelectProfile = onSelectProfile,
                            onManageProfiles = onManageProfiles,
                            detail = subtitle,
                        )
                    } else {
                        Column {
                            Text(text = title, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(
                                text = subtitle,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                },
                actions = {
                    if (state.sessionId != null) {
                        IconButton(
                            onClick = onContinueOnWatch,
                            enabled = !state.sendingToWatch && !state.loadingSession,
                            modifier = Modifier.sizeIn(minWidth = roles.controls.target, minHeight = roles.controls.target),
                        ) {
                            Icon(Icons.Filled.Watch, contentDescription = "Continue on watch")
                        }
                    }
                    IconButton(
                        onClick = onNewChat,
                        enabled = !state.isTurnActive,
                        modifier = Modifier.sizeIn(minWidth = roles.controls.target, minHeight = roles.controls.target),
                    ) {
                        Icon(Icons.Filled.Add, contentDescription = "New chat")
                    }
                    Box {
                        IconButton(
                            onClick = { topMenuExpanded = true },
                            modifier = Modifier.sizeIn(minWidth = roles.controls.target, minHeight = roles.controls.target),
                        ) {
                            Icon(Icons.Filled.MoreVert, contentDescription = "Chat options")
                        }
                        DropdownMenu(
                            expanded = topMenuExpanded,
                            onDismissRequest = { topMenuExpanded = false },
                        ) {
                            DropdownMenuItem(
                                text = { Text("Auto-read replies") },
                                leadingIcon = {
                                    Icon(
                                        imageVector = if (state.autoReadReplies) Icons.Filled.Check else Icons.AutoMirrored.Filled.VolumeUp,
                                        contentDescription = null,
                                    )
                                },
                                onClick = {
                                    topMenuExpanded = false
                                    onSetAutoReadReplies(!state.autoReadReplies)
                                },
                            )
                            if (state.speakingMessageId != null) {
                                DropdownMenuItem(
                                    text = { Text("Stop reading aloud") },
                                    leadingIcon = { Icon(Icons.Filled.Stop, contentDescription = null) },
                                    onClick = {
                                        topMenuExpanded = false
                                        onStopSpeaking()
                                    },
                                )
                            }
                        }
                    }
                },
            )
            projectContext?.let { ctx ->
                ProjectContextBar(
                    context = ctx,
                    roles = roles,
                )
            }
        }

        state.handoffMessage?.let { notice ->
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = roles.spacing.lg, vertical = 6.dp),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = roles.spacing.md, end = roles.spacing.xs, top = roles.spacing.xs, bottom = roles.spacing.xs),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = notice,
                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.weight(1f),
                    )
                    IconButton(
                        onClick = onDismissHandoffMessage,
                        modifier = Modifier.sizeIn(minWidth = roles.controls.target, minHeight = roles.controls.target),
                    ) {
                        Icon(Icons.Filled.Close, contentDescription = "Dismiss watch handoff notice")
                    }
                }
            }
        }

        if (state.showingCached || (state.offline && !sessionEnded)) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = roles.spacing.lg),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                CachedHistoryNotice(offline = state.offline && !sessionEnded)
                if (state.offline && !sessionEnded) {
                    Spacer(Modifier.weight(1f))
                    OutlinedButton(onClick = onRetrySync) { Text("Retry") }
                }
            }
        }

        BoxWithConstraints(modifier = Modifier.weight(1f).fillMaxWidth().testTag("chat-messages")) {
            val sidePadding = maxOf(roles.spacing.lg, (maxWidth - ReadableWidth.Chat) / 2)
            if (state.loadingSession) {
                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center,
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(roles.spacing.sm),
                        modifier = Modifier.testTag("chat-loading"),
                    ) {
                        if (!effectiveReduceMotion) {
                            CircularProgressIndicator(color = roles.action)
                        } else {
                            HermesStatusLabel(status = HermesStatusKind.Working, text = "Loading", roles = roles)
                        }
                        Text(
                            "Loading transcript...",
                            style = roles.typography.label,
                            color = roles.secondary,
                        )
                    }
                }
            } else if (state.messages.isEmpty() && state.liveTurn == null && verifiedBrief == null && !useObservedApproval) {
                NewChatEmptyState(
                    isDemoMode = state.isDemoMode,
                    showConfigureButton = (state.connectionState is ConnectionState.Failed && !sessionEnded) ||
                        (state.connectionState is ConnectionState.Disconnected && !state.isDemoMode),
                    quickPrompts = state.quickPrompts,
                    roles = roles,
                    onOpenSetup = onOpenSetup,
                    onSelectQuickPrompt = onSelectQuickPrompt,
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = sidePadding),
                )
            } else {
                LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(horizontal = sidePadding, vertical = roles.spacing.lg),
                    verticalArrangement = Arrangement.spacedBy(roles.spacing.md),
                ) {
                    verifiedBrief?.let { brief ->
                        item(key = "brief-header") {
                            BriefHeaderSection(
                                metadata = brief,
                                artwork = briefArtwork,
                                roles = roles,
                                hasLinkedRequest = hasLinkedBriefRequest,
                                onReviewLinkedRequest = {
                                    uiScope.launch {
                                        val approvalIndex = listState.layoutInfo.totalItemsCount - 1
                                        if (approvalIndex >= 0) {
                                            if (effectiveReduceMotion) {
                                                listState.scrollToItem(approvalIndex)
                                            } else {
                                                listState.animateScrollToItem(approvalIndex)
                                            }
                                        }
                                    }
                                },
                            )
                        }
                    }
                    items(state.messages, key = { it.id }, contentType = { it.author }) { msg ->
                        MessageBubble(
                            message = msg,
                            attachments = attachmentsByMessageId[msg.id].orEmpty(),
                            isSpeaking = state.speakingMessageId == msg.id,
                            isVoiceMessage = msg.id in voiceMessageIds,
                            roles = roles,
                            reduceMotion = effectiveReduceMotion,
                            onCopy = { copyMessageText("Hermes message", msg.text) },
                            onCopyCode = { code -> copyMessageText("Code snippet", code) },
                            onCopyAttachment = { excerpt -> copyMessageText("File excerpt", excerpt) },
                            onShare = { shareMessageText(msg.text) },
                            onSelectText = { selectingText = msg.text },
                            onToggleReadAloud = if (msg.author == ChatAuthor.HERMES) {
                                { onToggleReadAloud(msg) }
                            } else {
                                null
                            },
                            onLinkBlocked = { showNotice("Only http and https links can open in the browser") },
                        )
                    }
                    state.liveTurn?.let { live ->
                        item(key = "live-turn") {
                            LiveTurnCard(
                                sessionEnded = sessionEnded,
                                live = live,
                                roles = roles,
                                reduceMotion = effectiveReduceMotion,
                                onCopyCode = { code -> copyMessageText("Code snippet", code) },
                                onLinkBlocked = { showNotice("Only http and https links can open in the browser") },
                            )
                        }
                    }
                    if (useObservedApproval && observedApprovalItem.approval != null) {
                        item(key = "pending-approval") {
                            ObservedApprovalCard(
                                approval = observedApprovalItem.approval,
                                toolOutcome = observedApprovalItem.toolOutcome,
                                detailsExpanded = state.approvalDetailsExpanded,
                                roles = roles,
                                onDecide = { key, decision -> onDecideActivity.invoke(key, decision) },
                                onToggleDetails = onToggleApprovalDetails,
                            )
                        }
                    } else {
                        state.liveTurn?.pendingApproval?.let { approval ->
                            item(key = "pending-approval") {
                                LegacyApprovalCard(
                                    approval = approval,
                                    responding = state.respondingApproval,
                                    detailsExpanded = state.approvalDetailsExpanded,
                                    roles = roles,
                                    onRespond = onRespondApproval,
                                    onToggleDetails = onToggleApprovalDetails,
                                )
                            }
                        }
                    }
                }
            }

            SnackbarHost(
                hostState = snackbarHostState,
                modifier = Modifier.align(Alignment.BottomCenter),
            )
        }
    }

    val lowerPart: @Composable ColumnScope.() -> Unit = {
        Column(modifier = Modifier.readableWidth(ReadableWidth.Chat)) {
            state.sharedDraftNotice?.let { notice ->
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = roles.spacing.lg, vertical = roles.spacing.xs),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = roles.spacing.md, end = roles.spacing.xs, top = roles.spacing.xs, bottom = roles.spacing.xs),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = notice,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSecondaryContainer,
                            modifier = Modifier.weight(1f),
                        )
                        IconButton(
                            onClick = onDismissSharedDraftNotice,
                            modifier = Modifier.sizeIn(minWidth = roles.controls.target, minHeight = roles.controls.target),
                        ) {
                            Icon(Icons.Filled.Close, contentDescription = "Dismiss shared text notice")
                        }
                    }
                }
            }

            if (state.isListening) {
                VoiceListeningBanner(
                    partialTranscript = state.partialTranscript,
                    roles = roles,
                    reduceMotion = effectiveReduceMotion,
                    onStop = onStopVoiceInput,
                )
            }

            state.voiceError?.let { voiceErr ->
                VoiceErrorBanner(
                    errorText = voiceErr,
                    fallbackAvailable = state.voiceFallbackAvailable,
                    roles = roles,
                    onUseSystemVoice = {
                        runCatching {
                            systemVoiceLauncher.launch(AndroidMobileSpeechInput.recognizerIntent(context))
                        }.onFailure {
                            showNotice("System voice input is unavailable")
                        }
                    },
                    onDismiss = onDismissVoiceError,
                )
            }

            val message = if (sessionEnded) MobileGatewayManager.SESSION_ENDED.reason else state.errorMessage
            message?.let { error ->
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = roles.spacing.lg, vertical = 6.dp)
                        .testTag("chat-error-banner"),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = roles.spacing.md, vertical = roles.spacing.sm),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = error,
                            color = MaterialTheme.colorScheme.onErrorContainer,
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.weight(1f),
                        )
                        if (sessionEnded) {
                            TextButton(
                                onClick = onOpenSetup,
                                modifier = Modifier.heightIn(min = roles.controls.target),
                            ) {
                                Text("Sign in")
                            }
                        } else if (state.lastFailedPrompt != null) {
                            TextButton(
                                onClick = onRetryLast,
                                modifier = Modifier.heightIn(min = roles.controls.target),
                            ) {
                                Icon(Icons.Filled.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.size(roles.spacing.xs))
                                Text("Retry")
                            }
                        }
                    }
                }
            }

            attachmentError?.let { error ->
                AttachmentNotice(message = error, roles = roles, onDismiss = onDismissAttachmentError)
            }

            StagedAttachmentsRow(
                attachments = stagedAttachments,
                roles = roles,
                onRemove = onRemoveStagedAttachment,
                reduceMotion = effectiveReduceMotion,
            )
        }

        val composerShape = RoundedCornerShape(roles.radii.dock)
        Surface(
            color = if (dropHovering) MaterialTheme.colorScheme.secondaryContainer else roles.panel,
            shape = composerShape,
            border = BorderStroke(
                width = if (composerFocused) 1.5.dp else 1.dp,
                color = if (composerFocused) roles.focusRing else roles.separator,
            ),
            modifier = Modifier
                .readableWidth(ReadableWidth.Chat)
                .padding(horizontal = roles.spacing.md, vertical = if (shortWhileTyping) roles.spacing.xs else roles.spacing.sm)
                .dragAndDropTarget(
                    shouldStartDragAndDrop = { event ->
                        !state.isTurnActive && event.mimeTypes().any { it.startsWith("text/") }
                    },
                    target = dropTarget,
                )
                .testTag("composer"),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = roles.spacing.xs, vertical = if (shortWhileTyping) 2.dp else roles.spacing.xs),
                verticalAlignment = Alignment.Bottom,
                horizontalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                AddToChatButton(
                    enabled = !state.isTurnActive && !state.loadingSession,
                    quickPrompts = state.quickPrompts,
                    options = addToChatOptions,
                    roles = roles,
                    onInsertPrompt = { prompt ->
                        val next = appendDroppedText(state.draftPrompt, prompt)
                        draftField = TextFieldValue(next, TextRange(next.length))
                        localUiStore.saveDraft(storageKey, next)
                        localUiStore.saveSelection(storageKey, TextRange(next.length))
                        onDraftChange(next)
                        runCatching { composerFocus.requestFocus() }.let { }
                    },
                )
                OutlinedTextField(
                    value = shownDraft,
                    onValueChange = { value ->
                        val changed = value.text != draftField.text
                        draftField = value
                        localUiStore.saveSelection(storageKey, value.selection)
                        if (changed) {
                            localUiStore.saveDraft(storageKey, value.text)
                            onDraftChange(value.text)
                        }
                    },
                    interactionSource = composerInteraction,
                    placeholder = {
                        Text(
                            "Message Hermes...",
                            color = roles.secondary.copy(alpha = 0.78f),
                        )
                    },
                    maxLines = 4,
                    enabled = !state.isTurnActive,
                    colors = TextFieldDefaults.colors(
                        focusedContainerColor = Color.Transparent,
                        unfocusedContainerColor = Color.Transparent,
                        disabledContainerColor = Color.Transparent,
                        focusedIndicatorColor = Color.Transparent,
                        unfocusedIndicatorColor = Color.Transparent,
                        disabledIndicatorColor = Color.Transparent,
                        focusedTextColor = roles.text,
                        unfocusedTextColor = roles.text,
                        disabledTextColor = roles.secondary,
                        cursorColor = roles.focusRing,
                    ),
                    modifier = Modifier
                        .weight(1f)
                        .focusRequester(composerFocus)
                        .onPreviewKeyEvent { event ->
                            if (event.type == KeyEventType.KeyDown && MobileShortcuts.isSend(event)) {
                                if (state.draftPrompt.isNotBlank() && !state.isTurnActive && !stagingInProgress) submitDraft()
                                true
                            } else {
                                false
                            }
                        },
                )
                IconButton(
                    onClick = {
                        if (state.isListening) onStopVoiceInput() else startVoice()
                    },
                    enabled = !state.isTurnActive && !state.loadingSession,
                    modifier = Modifier
                        .sizeIn(minWidth = roles.controls.target, minHeight = roles.controls.target)
                        .testTag("composer-mic-button"),
                ) {
                    Icon(
                        imageVector = if (state.isListening) Icons.Filled.MicOff else Icons.Filled.Mic,
                        contentDescription = if (state.isListening) "Stop voice input" else "Voice input",
                        tint = if (state.isListening) roles.action else roles.secondary,
                    )
                }
                if (state.isTurnActive) {
                    Button(
                        onClick = onCancelTurn,
                        shape = CircleShape,
                        contentPadding = PaddingValues(0.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = roles.action,
                            contentColor = roles.onAction,
                        ),
                        modifier = Modifier
                            .size(roles.controls.primary)
                            .testTag("composer-stop-button"),
                    ) {
                        Icon(Icons.Filled.Stop, contentDescription = "Cancel turn")
                    }
                } else {
                    Button(
                        onClick = ::submitDraft,
                        enabled = state.draftPrompt.isNotBlank() && !stagingInProgress,
                        shape = CircleShape,
                        contentPadding = PaddingValues(0.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = roles.action,
                            contentColor = roles.onAction,
                        ),
                        modifier = Modifier
                            .size(roles.controls.primary)
                            .testTag("composer-send-button"),
                    ) {
                        Icon(Icons.AutoMirrored.Filled.Send, contentDescription = "Send prompt")
                    }
                }
            }
        }
    }

    var chatBoundsInWindow by remember { mutableStateOf<Rect?>(null) }
    val density = LocalDensity.current
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(roles.background)
            .onGloballyPositioned {
                chatBoundsInWindow = it.boundsInWindow()
                chatHeightPx = it.size.height
            },
    ) {
        val bounds = chatBoundsInWindow
        val hinge = tabletopHinge
        val tabletop = hinge != null && bounds != null && hinge.top > bounds.top && hinge.bottom < bounds.bottom
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .then(
                    if (tabletop) {
                        Modifier
                            .height(with(density) { (hinge.top - bounds.top).toDp() })
                            .testTag("chat-above-hinge")
                    } else {
                        Modifier.weight(1f)
                    },
                ),
            content = upperPart,
        )
        Spacer(Modifier.height(if (tabletop) with(density) { hinge.height.toDp() } else 0.dp))
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .then(if (tabletop) Modifier.weight(1f).testTag("chat-below-hinge") else Modifier),
            content = lowerPart,
        )
    }

    if (skills.open) {
        SkillSuggestionsDialog(
            state = skills,
            roles = roles,
            reduceMotion = effectiveReduceMotion,
            onPick = { skill ->
                // A draft changed from outside the field, such as by dictation, has no cursor of its own.
                val cursor = if (draftField.text == state.draftPrompt) draftField.selection.max else state.draftPrompt.length
                val next = insertSuggestion(state.draftPrompt, cursor, skillSuggestion(skill))
                draftField = next
                localUiStore.saveDraft(storageKey, next.text)
                localUiStore.saveSelection(storageKey, next.selection)
                onDraftChange(next.text)
                onDismissSkills()
                runCatching { composerFocus.requestFocus() }
            },
            onRetry = onRetrySkills,
            onDismiss = onDismissSkills,
        )
    }

    if (connectors.open) {
        ConnectorStatusDialog(
            state = connectors,
            roles = roles,
            reduceMotion = effectiveReduceMotion,
            onRetry = onRetryConnectors,
            onDismiss = onDismissConnectors,
        )
    }

    state.handoffProfilePrompt?.let { prompt ->
        val matching = prompt.matchingProfile
        AlertDialog(
            onDismissRequest = onDismissHandoffPrompt,
            title = {
                val dialogView = LocalView.current
                SideEffect { dialogView.rootView.filterTouchesWhenObscured = true }
                Text(if (prompt.requestedProfileId == null) "Profile unknown" else "Switch gateway profile?")
            },
            text = {
                Text(
                    if (matching != null) {
                        "Your watch sent a session from \"${matching.name}\". Switch to that profile to load the session?"
                    } else if (prompt.requestedProfileId == null) {
                        "Your watch did not say which profile this session belongs to. Open it on ${prompt.activeProfileName?.let { "\"$it\"" } ?: "the active profile"}?"
                    } else {
                        "Your watch sent a session from profile \"${prompt.requestedProfileId}\", which is not saved on this phone."
                    },
                )
            },
            confirmButton = {
                if (matching != null) {
                    Button(onClick = onConfirmProfileSwitch) {
                        Text("Switch & open")
                    }
                } else {
                    Button(onClick = onOpenHandoffOnCurrentProfile) {
                        Text("Open on current")
                    }
                }
            },
            dismissButton = {
                Row(horizontalArrangement = Arrangement.spacedBy(roles.spacing.sm)) {
                    if (matching != null) {
                        TextButton(onClick = onOpenHandoffOnCurrentProfile) {
                            Text("Open on current")
                        }
                    }
                    TextButton(onClick = onDismissHandoffPrompt) {
                        Text("Cancel")
                    }
                }
            },
        )
    }
}

@Composable
private fun ProjectContextBar(
    context: ChatProjectContext,
    roles: HermesRoles,
) {
    val label = listOfNotNull(
        context.label,
        context.timestampLabel?.takeIf { it.isNotBlank() },
    ).joinToString(" · ")
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    val shape = RoundedCornerShape(roles.radii.row)
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = roles.spacing.lg, vertical = 2.dp),
        contentAlignment = Alignment.Center,
    ) {
        val clickModifier = if (context.onClick != null) {
            Modifier
                .clip(shape)
                .hermesFocusRing(focused = focused, color = roles.focusRing, shape = shape)
                .clickable(
                    interactionSource = interaction,
                    indication = null,
                    role = Role.Button,
                    onClick = context.onClick,
                )
        } else {
            Modifier
        }
        Row(
            modifier = clickModifier
                .heightIn(min = 32.dp)
                .padding(horizontal = roles.spacing.sm, vertical = roles.spacing.xs)
                .testTag("project-context-bar"),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(roles.spacing.xs),
        ) {
            Text(
                text = label,
                style = roles.typography.metadata,
                color = roles.secondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (context.onClick != null) {
                Icon(
                    imageVector = Icons.Filled.KeyboardArrowDown,
                    contentDescription = "Inspect project context",
                    tint = roles.secondary,
                    modifier = Modifier.size(16.dp),
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun NewChatEmptyState(
    isDemoMode: Boolean,
    showConfigureButton: Boolean,
    quickPrompts: List<String>,
    roles: HermesRoles,
    onOpenSetup: () -> Unit,
    onSelectQuickPrompt: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .verticalScroll(rememberScrollState())
            .padding(vertical = roles.spacing.xl)
            .testTag("new-chat-empty-state"),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(roles.spacing.md, Alignment.CenterVertically),
    ) {
        HermesPortrait(
            faded = true,
            contentDescription = null,
            roles = roles,
            modifier = Modifier
                .size(168.dp)
                .testTag("new-chat-portrait"),
        )
        Text(
            text = "Ask Hermes anything",
            style = roles.typography.greeting,
            color = roles.text,
            textAlign = TextAlign.Center,
            modifier = Modifier.semantics { heading() },
        )
        Text(
            text = if (isDemoMode) {
                "Demo mode is active. Send a prompt to see streaming, tools, and approvals."
            } else {
                "Responses stream live. Tool approvals appear here in WebSocket mode."
            },
            style = roles.typography.body,
            color = roles.secondary,
            textAlign = TextAlign.Center,
        )
        if (showConfigureButton) {
            OutlinedButton(
                onClick = onOpenSetup,
                modifier = Modifier.heightIn(min = roles.controls.target),
            ) {
                Text("Configure gateway")
            }
        }
        if (quickPrompts.isNotEmpty()) {
            Spacer(Modifier.height(roles.spacing.xs))
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(roles.spacing.sm, Alignment.CenterHorizontally),
                verticalArrangement = Arrangement.spacedBy(roles.spacing.sm),
            ) {
                quickPrompts.forEach { prompt ->
                    QuickPromptPill(
                        label = prompt,
                        roles = roles,
                        onClick = { onSelectQuickPrompt(prompt) },
                    )
                }
            }
        }
    }
}

@Composable
private fun QuickPromptPill(
    label: String,
    roles: HermesRoles,
    onClick: () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    val shape = RoundedCornerShape(roles.radii.sheet)
    OutlinedButton(
        onClick = onClick,
        shape = shape,
        border = BorderStroke(1.dp, roles.separator),
        interactionSource = interaction,
        modifier = Modifier
            .heightIn(min = roles.controls.target)
            .hermesFocusRing(focused = focused, color = roles.focusRing, shape = shape),
    ) {
        Text(
            text = label,
            style = roles.typography.label,
            color = roles.text,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** [text] without the `@file:` lines that [attachments] already show as cards. Copy and share keep them. */
internal fun visiblePromptText(text: String, attachments: List<ChatAttachment>): String {
    val references = attachments.mapNotNull { it.promptReference }
    return if (references.isEmpty()) text else text.removeSuffix("\n\n" + references.joinToString("\n"))
}

@Composable
private fun MessageBubble(
    message: ChatMessage,
    attachments: List<ChatAttachment>,
    isSpeaking: Boolean,
    isVoiceMessage: Boolean,
    roles: HermesRoles,
    reduceMotion: Boolean,
    onCopy: () -> Unit,
    onCopyCode: (String) -> Unit,
    onCopyAttachment: (String) -> Unit,
    onShare: () -> Unit,
    onSelectText: () -> Unit,
    onToggleReadAloud: (() -> Unit)?,
    onLinkBlocked: (String) -> Unit,
) {
    val isUser = message.author == ChatAuthor.USER
    Column(verticalArrangement = Arrangement.spacedBy(roles.spacing.sm)) {
        RichMessageBubble(
            authorLabel = when {
                message.interrupted -> "Hermes · Interrupted"
                isUser -> "You"
                else -> "Hermes"
            },
            isUser = isUser,
            text = visiblePromptText(message.text, attachments),
            isSpeaking = isSpeaking,
            onCopy = onCopy,
            onCopyCode = onCopyCode,
            onShare = onShare,
            onSelectText = onSelectText,
            onToggleReadAloud = onToggleReadAloud,
            onLinkBlocked = onLinkBlocked,
            reduceMotion = reduceMotion,
            voiceTranscriptId = if (isVoiceMessage && isUser) message.id else null,
            headerExtra = {
                if (message.tools.isNotEmpty()) {
                    ToolActivityTrace(
                        tools = message.tools,
                        roles = roles,
                        reduceMotion = reduceMotion,
                        modifier = Modifier.padding(end = 6.dp, bottom = roles.spacing.xs),
                    )
                }
            },
            footerExtra = {
                if (message.interrupted) {
                    ReplyInterruptedBadge(roles = roles)
                }
            },
        )
        attachments.forEach { attachment ->
            InlineFileCard(
                attachment = attachment,
                roles = roles,
                reduceMotion = reduceMotion,
                onCopyExcerpt = onCopyAttachment,
            )
        }
    }
}

@Composable
private fun LiveTurnCard(
    sessionEnded: Boolean,
    live: LiveTurnUi,
    roles: HermesRoles,
    reduceMotion: Boolean,
    onCopyCode: (String) -> Unit,
    onLinkBlocked: (String) -> Unit,
) {
    Surface(
        color = roles.panel,
        shape = RoundedCornerShape(roles.radii.panel),
        border = BorderStroke(1.dp, roles.separator),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("live-turn-card"),
    ) {
        Column(
            modifier = Modifier.padding(roles.spacing.md),
            verticalArrangement = Arrangement.spacedBy(roles.spacing.sm),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(roles.spacing.sm),
            ) {
                if (!sessionEnded && !effectiveLiveStatic(live, reduceMotion)) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(16.dp),
                        strokeWidth = 2.dp,
                        color = roles.status.working,
                    )
                }
                val phaseLabel = when {
                    live.interrupted -> "Interrupted"
                    live.phase == TurnPhase.THINKING -> "Thinking"
                    live.phase == TurnPhase.RUNNING_TOOL -> "Running tool"
                    live.phase == TurnPhase.AWAITING_APPROVAL -> "Awaiting approval"
                    live.phase == TurnPhase.RESPONDING -> "Responding"
                    live.phase == TurnPhase.COMPLETED -> "Completed"
                    live.phase == TurnPhase.FAILED -> "Failed"
                    live.phase == TurnPhase.CANCELLED -> "Cancelled"
                    else -> "Working"
                }
                val kind = when {
                    live.interrupted -> HermesStatusKind.OnHold
                    live.phase == TurnPhase.AWAITING_APPROVAL -> HermesStatusKind.NeedsInput
                    live.phase == TurnPhase.FAILED -> HermesStatusKind.Error
                    else -> HermesStatusKind.Working
                }
                HermesStatusLabel(status = kind, text = phaseLabel, roles = roles)
            }
            live.statusLine?.let { status ->
                Text(
                    text = status,
                    style = roles.typography.label,
                    color = roles.secondary,
                )
            }
            if (live.tools.isNotEmpty()) {
                ToolActivityTrace(
                    tools = live.tools,
                    roles = roles,
                    reduceMotion = reduceMotion,
                    initiallyExpanded = true,
                )
            }
            if (live.streamingText.isNotEmpty()) {
                HermesMarkdownText(
                    markdown = live.streamingText,
                    streaming = true,
                    reduceMotion = reduceMotion,
                    onCopyCode = onCopyCode,
                    onLinkBlocked = onLinkBlocked,
                )
            }
            if (live.interrupted) {
                ReplyInterruptedBadge(roles = roles)
            }
        }
    }
}

private fun effectiveLiveStatic(live: LiveTurnUi, reduceMotion: Boolean): Boolean =
    reduceMotion || live.interrupted

private fun isSystemReduceMotionEnabled(context: Context): Boolean =
    runCatching {
        Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
    }.getOrDefault(false)

internal fun buildConnectionSubtitle(connectionState: ConnectionState, demoMode: Boolean): String {
    val prefix = if (demoMode) "Demo · " else ""
    return prefix + when (connectionState) {
        ConnectionState.Disconnected -> "Not connected"
        ConnectionState.Connecting -> "Connecting..."
        is ConnectionState.Connected -> {
            val modeName = if (connectionState.mode == TransportMode.WEBSOCKET_RPC) "WebSocket RPC" else "HTTP/SSE"
            val approvalNote = if (connectionState.approvalsSupported) "approvals on" else "approvals read-only"
            val versionNote = if (connectionState.warning != null) " · untested gateway version" else ""
            "$modeName ($approvalNote)$versionNote"
        }
        is ConnectionState.Reconnecting -> "Reconnecting (attempt ${connectionState.attempt})..."
        is ConnectionState.Failed -> if (connectionState.authRequired) {
            MobileGatewayManager.SESSION_ENDED.reason
        } else {
            "Connection failed: ${connectionState.reason}"
        }
    }
}

/** Below this chat height with the keyboard open, the title is hidden and the composer padding shrinks. */
private val ShortChatHeight = 320.dp
