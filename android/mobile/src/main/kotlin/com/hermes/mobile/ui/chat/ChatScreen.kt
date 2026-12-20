package com.hermes.mobile.ui.chat

import android.Manifest
import android.app.Activity
import android.content.pm.PackageManager
import android.speech.RecognizerIntent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.draganddrop.dragAndDropTarget
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.draganddrop.DragAndDropEvent
import androidx.compose.ui.draganddrop.DragAndDropTarget
import androidx.compose.ui.draganddrop.mimeTypes
import androidx.compose.ui.draganddrop.toAndroidDragEvent
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import com.hermes.mobile.data.MobileGatewayManager
import com.hermes.mobile.ui.MobileShortcuts
import com.hermes.mobile.ui.adaptive.ReadableWidth
import com.hermes.mobile.ui.adaptive.readableWidth
import com.hermes.mobile.ui.appendDroppedText
import com.hermes.mobile.ui.droppedText
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MicOff
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Watch
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalView
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.withFrameNanos
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.setValue
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.hermes.mobile.ui.theme.HermesTheme
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.hermes.mobile.ui.CachedHistoryNotice
import com.hermes.mobile.ui.ProfileStatus
import com.hermes.mobile.ui.ProfileTitle
import com.hermes.mobile.ui.markdown.HermesMarkdownText
import com.hermes.mobile.voice.AndroidMobileSpeechInput
import com.hermes.watch.protocol.ApprovalDecision
import com.hermes.watch.protocol.ApprovalRequest
import com.hermes.watch.protocol.ConnectionState
import com.hermes.watch.protocol.ToolStatus
import com.hermes.watch.protocol.TransportMode
import com.hermes.watch.protocol.TurnPhase
import kotlinx.coroutines.delay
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
) {
    val context = LocalContext.current
    val sessionEnded = (state.connectionState as? ConnectionState.Failed)?.authRequired == true
    val lifecycleOwner = LocalLifecycleOwner.current
    val listState = rememberLazyListState()
    val snackbarHostState = remember { SnackbarHostState() }
    val uiScope = rememberCoroutineScope()
    var topMenuExpanded by remember { mutableStateOf(false) }
    var selectingText by remember { mutableStateOf<String?>(null) }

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
    var dropHovering by remember { mutableStateOf(false) }
    val currentDraft by rememberUpdatedState(state.draftPrompt)
    val currentOnDraftChange by rememberUpdatedState(onDraftChange)
    val dropTarget = remember(context) {
        object : DragAndDropTarget {
            override fun onDrop(event: DragAndDropEvent): Boolean {
                dropHovering = false
                val text = droppedText(event.toAndroidDragEvent().clipData, context) ?: return false
                currentOnDraftChange(appendDroppedText(currentDraft, text))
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
        // The keyboard only opens once the window has focus, which is not yet true when a shortcut resumes the app.
        snapshotFlow { windowInfo.isWindowFocused }.first { it }
        runCatching { composerFocus.requestFocus() }
        if (voiceStartRequest == 0) keyboard?.show()
        onComposerFocusHandled()
    }
    LaunchedEffect(voiceStartRequest) {
        if (voiceStartRequest == 0) return@LaunchedEffect
        // Voice input replaces the keyboard, so hide it while the recognizer listens.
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

    LaunchedEffect(chatOpenCount, state.messages.size, state.liveTurn?.pendingApproval) {
        val liveItems = when {
            state.liveTurn?.pendingApproval != null -> 2
            state.liveTurn != null -> 1
            else -> 0
        }
        val total = state.messages.size + liveItems
        if (total > 0) {
            listState.animateScrollToItem(total - 1)
        }
    }

    LaunchedEffect(state.liveTurn?.streamingText) {
        val streaming = state.liveTurn?.streamingText ?: return@LaunchedEffect
        if (streaming.isEmpty()) return@LaunchedEffect
        val liveItems = if (state.liveTurn.pendingApproval != null) 2 else 1
        val total = state.messages.size + liveItems
        val lastVisible = listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
        if (total > 0 && lastVisible >= (total - 3).coerceAtLeast(0)) {
            delay(150L)
            listState.scrollToItem(total - 1)
        }
    }

    selectingText?.let { text ->
        SelectMessageTextDialog(
            text = text,
            onCopyAll = { copyMessageText("Hermes message", text) },
            onDismiss = { selectingText = null },
        )
    }

    // The draft text comes from the view model, as with a String text field. The composer only keeps the cursor
    // and selection, and saves them, so a rotation does not move the cursor to the start.
    var draftField by rememberSaveable(stateSaver = TextFieldValue.Saver) {
        mutableStateOf(TextFieldValue(state.draftPrompt, TextRange(state.draftPrompt.length)))
    }
    val shownDraft = draftField.copy(text = state.draftPrompt)

    // The chat column's height, so the title and the composer padding can give way to the transcript while
    // the keyboard leaves only a short strip, as on a landscape phone.
    var chatHeightPx by remember { mutableIntStateOf(0) }
    val keyboardOpen = WindowInsets.ime.getBottom(LocalDensity.current) > 0
    val shortWhileTyping = keyboardOpen &&
        chatHeightPx > 0 &&
        with(LocalDensity.current) { chatHeightPx.toDp() } < ShortChatHeight

    // Whether the reader was at the end of the conversation before the keyboard opened. Read only while it is
    // closed, because the list keeps its top in place as the keyboard slides in.
    var atEndBeforeKeyboard by remember { mutableStateOf(true) }
    LaunchedEffect(keyboardOpen) {
        if (!keyboardOpen) snapshotFlow { !listState.canScrollForward }.collect { atEndBeforeKeyboard = it }
    }

    // That strip should then show where the conversation ends, not the top of the last reply. It runs again
    // while the keyboard slides in, and leaves a reader who had scrolled up where they were.
    LaunchedEffect(shortWhileTyping, chatHeightPx) {
        if (!shortWhileTyping || !atEndBeforeKeyboard) return@LaunchedEffect
        withFrameNanos { } // Let the shorter layout land first.
        val last = listState.layoutInfo.totalItemsCount - 1
        if (last >= 0) {
            listState.scrollToItem(last)
            listState.scrollBy(100_000f) // Stops at the end of the last item.
        }
    }

    val upperPart: @Composable ColumnScope.() -> Unit = {
        // A landscape phone with the keyboard open has little height left: the title goes first.
        if (!shortWhileTyping) {
            TopAppBar(
                windowInsets = WindowInsets(0),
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
                        ) {
                            Icon(Icons.Filled.Watch, contentDescription = "Continue on watch")
                        }
                    }
                    IconButton(
                        onClick = onNewChat,
                        enabled = !state.isTurnActive,
                        modifier = Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp),
                    ) {
                        Icon(Icons.Filled.Add, contentDescription = "New chat")
                    }
                    Box {
                        IconButton(
                            onClick = { topMenuExpanded = true },
                            modifier = Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp),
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
        }

        state.handoffMessage?.let { notice ->
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 6.dp),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 12.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = notice,
                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.weight(1f),
                    )
                    IconButton(onClick = onDismissHandoffMessage) {
                        Icon(Icons.Filled.Close, contentDescription = "Dismiss watch handoff notice")
                    }
                }
            }
        }

        if (state.showingCached || (state.offline && !sessionEnded)) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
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
            // Keep message lines at a readable length on wide panes; the list still scrolls edge to edge.
            val sidePadding = maxOf(16.dp, (maxWidth - ReadableWidth.Chat) / 2)
            if (state.loadingSession) {
                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center,
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        CircularProgressIndicator()
                        Text("Loading transcript...", style = MaterialTheme.typography.bodyMedium)
                    }
                }
            } else if (state.messages.isEmpty() && state.liveTurn == null) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(16.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Text(
                            "Ask Hermes anything",
                            style = MaterialTheme.typography.headlineSmall,
                        )
                        Text(
                            if (state.isDemoMode) {
                                "Demo mode is active. Send a prompt to see streaming, tools, and approvals."
                            } else {
                                "Responses stream live. Tool approvals appear here in WebSocket mode."
                            },
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        if (state.connectionState is ConnectionState.Failed && !sessionEnded ||
                            (state.connectionState is ConnectionState.Disconnected && !state.isDemoMode)
                        ) {
                            OutlinedButton(onClick = onOpenSetup) {
                                Text("Configure gateway")
                            }
                        }
                        if (state.quickPrompts.isNotEmpty()) {
                            Spacer(Modifier.height(4.dp))
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                state.quickPrompts.forEach { prompt ->
                                    AssistChip(
                                        onClick = { onSelectQuickPrompt(prompt) },
                                        label = { Text(prompt) },
                                    )
                                }
                            }
                        }
                    }
                }
            } else {
                LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(horizontal = sidePadding, vertical = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    items(state.messages, key = { it.id }) { msg ->
                        MessageBubble(
                            message = msg,
                            isSpeaking = state.speakingMessageId == msg.id,
                            onCopy = { copyMessageText("Hermes message", msg.text) },
                            onCopyCode = { code -> copyMessageText("Code snippet", code) },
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
                                onCopyCode = { code -> copyMessageText("Code snippet", code) },
                                onLinkBlocked = { showNotice("Only http and https links can open in the browser") },
                            )
                        }
                        live.pendingApproval?.let { approval ->
                            item(key = "pending-approval") {
                                ApprovalCard(
                                    approval = approval,
                                    responding = state.respondingApproval,
                                    detailsExpanded = state.approvalDetailsExpanded,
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
                        .padding(horizontal = 16.dp, vertical = 4.dp),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 12.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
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
                            modifier = Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp),
                        ) {
                            Icon(Icons.Filled.Close, contentDescription = "Dismiss shared text notice")
                        }
                    }
                }
            }

            if (state.isListening) {
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 4.dp),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                        Text(
                            text = state.partialTranscript?.takeIf { it.isNotBlank() } ?: "Listening...",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier.weight(1f),
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        TextButton(onClick = onStopVoiceInput) {
                            Text("Stop")
                        }
                    }
                }
            }

            state.voiceError?.let { voiceErr ->
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 4.dp),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 12.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text(
                            text = voiceErr,
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.weight(1f),
                        )
                        if (state.voiceFallbackAvailable) {
                            TextButton(
                                onClick = {
                                    runCatching {
                                        systemVoiceLauncher.launch(AndroidMobileSpeechInput.recognizerIntent(context))
                                    }.onFailure {
                                        showNotice("System voice input is unavailable")
                                    }
                                },
                            ) {
                                Text("System voice")
                            }
                        }
                        IconButton(
                            onClick = onDismissVoiceError,
                            modifier = Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp),
                        ) {
                            Icon(Icons.Filled.Close, contentDescription = "Dismiss voice error")
                        }
                    }
                }
            }

            val message = if (sessionEnded) MobileGatewayManager.SESSION_ENDED.reason else state.errorMessage
            message?.let { error ->
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 6.dp),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 8.dp),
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
                            TextButton(onClick = onOpenSetup) { Text("Sign in") }
                        } else if (state.lastFailedPrompt != null) {
                            TextButton(onClick = onRetryLast) {
                                Icon(Icons.Filled.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.size(4.dp))
                                Text("Retry")
                            }
                        }
                    }
                }
            }

        }
        Row(
            modifier = Modifier
                .readableWidth(ReadableWidth.Chat)
                .dragAndDropTarget(
                    shouldStartDragAndDrop = { event ->
                        !state.isTurnActive && event.mimeTypes().any { it.startsWith("text/") }
                    },
                    target = dropTarget,
                )
                .background(
                    if (dropHovering) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent,
                    MaterialTheme.shapes.medium,
                )
                .padding(horizontal = 12.dp, vertical = if (shortWhileTyping) 4.dp else 10.dp)
                .testTag("composer"),
            verticalAlignment = Alignment.Bottom,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            IconButton(
                onClick = {
                    if (state.isListening) {
                        onStopVoiceInput()
                    } else {
                        startVoice()
                    }
                },
                enabled = !state.isTurnActive && !state.loadingSession,
                modifier = Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp),
            ) {
                Icon(
                    imageVector = if (state.isListening) Icons.Filled.MicOff else Icons.Filled.Mic,
                    contentDescription = if (state.isListening) "Stop voice input" else "Voice input",
                    tint = if (state.isListening) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                )
            }
            OutlinedTextField(
                value = shownDraft,
                onValueChange = { value ->
                    val changed = value.text != draftField.text
                    draftField = value
                    if (changed) onDraftChange(value.text)
                },
                placeholder = { Text("Message Hermes...") },
                maxLines = 4,
                enabled = !state.isTurnActive,
                modifier = Modifier
                    .weight(1f)
                    .focusRequester(composerFocus)
                    .onPreviewKeyEvent { event ->
                        // A hardware Enter sends; Shift+Enter adds a line. Soft keyboards insert newlines as text.
                        if (event.type == KeyEventType.KeyDown && MobileShortcuts.isSend(event)) {
                            if (state.draftPrompt.isNotBlank() && !state.isTurnActive) onSendPrompt()
                            true
                        } else {
                            false
                        }
                    },
            )
            if (state.isTurnActive) {
                Button(
                    onClick = onCancelTurn,
                    modifier = Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp),
                ) {
                    Icon(Icons.Filled.Stop, contentDescription = "Cancel turn")
                }
            } else {
                Button(
                    onClick = onSendPrompt,
                    enabled = state.draftPrompt.isNotBlank(),
                    modifier = Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp),
                ) {
                    Icon(Icons.AutoMirrored.Filled.Send, contentDescription = "Send prompt")
                }
            }
        }
    }

    var chatBoundsInWindow by remember { mutableStateOf<Rect?>(null) }
    val density = LocalDensity.current
    Column(
        modifier = Modifier
            .fillMaxSize()
            .onGloballyPositioned {
                chatBoundsInWindow = it.boundsInWindow()
                chatHeightPx = it.size.height
            },
    ) {
        val bounds = chatBoundsInWindow
        val hinge = tabletopHinge
        val tabletop = hinge != null && bounds != null && hinge.top > bounds.top && hinge.bottom < bounds.bottom
        // One tree for both layouts, so a fold or unfold keeps the composer's focus and the list's state.
        // Tabletop: the conversation stays on the upright half, the composer on the half lying flat.
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .then(
                    if (tabletop) {
                        Modifier
                            .height(with(density) { (hinge!!.top - bounds!!.top).toDp() })
                            .testTag("chat-above-hinge")
                    } else {
                        Modifier.weight(1f)
                    },
                ),
            content = upperPart,
        )
        Spacer(Modifier.height(if (tabletop) with(density) { hinge!!.height.toDp() } else 0.dp))
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .then(if (tabletop) Modifier.weight(1f).testTag("chat-below-hinge") else Modifier),
            content = lowerPart,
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
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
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
private fun MessageBubble(
    message: ChatMessage,
    isSpeaking: Boolean,
    onCopy: () -> Unit,
    onCopyCode: (String) -> Unit,
    onShare: () -> Unit,
    onSelectText: () -> Unit,
    onToggleReadAloud: (() -> Unit)?,
    onLinkBlocked: (String) -> Unit,
) {
    val isUser = message.author == ChatAuthor.USER
    RichMessageBubble(
        authorLabel = when {
            message.interrupted -> "Hermes · Interrupted"
            isUser -> "You"
            else -> "Hermes"
        },
        isUser = isUser,
        text = message.text,
        isSpeaking = isSpeaking,
        onCopy = onCopy,
        onCopyCode = onCopyCode,
        onShare = onShare,
        onSelectText = onSelectText,
        onToggleReadAloud = onToggleReadAloud,
        onLinkBlocked = onLinkBlocked,
        headerExtra = {
            if (message.tools.isNotEmpty()) {
                ToolStatusList(message.tools, modifier = Modifier.padding(end = 6.dp, bottom = 6.dp))
            }
        },
    )
}

@Composable
private fun LiveTurnCard(
    sessionEnded: Boolean,
    live: LiveTurnUi,
    onCopyCode: (String) -> Unit,
    onLinkBlocked: (String) -> Unit,
) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (!sessionEnded) {
                    CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                }
                val phaseLabel = when (live.phase) {
                    TurnPhase.THINKING -> "Thinking"
                    TurnPhase.RUNNING_TOOL -> "Running tool"
                    TurnPhase.AWAITING_APPROVAL -> "Awaiting approval"
                    TurnPhase.RESPONDING -> "Responding"
                    TurnPhase.COMPLETED -> "Completed"
                    TurnPhase.FAILED -> "Failed"
                    TurnPhase.CANCELLED -> "Cancelled"
                }
                Text(if (live.interrupted) "Interrupted" else phaseLabel, style = MaterialTheme.typography.labelLarge)
            }
            live.statusLine?.let { status ->
                Text(
                    text = status,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (live.tools.isNotEmpty()) {
                ToolStatusList(live.tools)
            }
            if (live.streamingText.isNotEmpty()) {
                HermesMarkdownText(
                    markdown = live.streamingText,
                    streaming = true,
                    onCopyCode = onCopyCode,
                    onLinkBlocked = onLinkBlocked,
                )
            }
        }
    }
}

@Composable
private fun ToolStatusList(tools: List<ToolStatus>, modifier: Modifier = Modifier) {
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        tools.forEach { tool ->
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                val icon = when (tool.state) {
                    ToolStatus.State.RUNNING -> Icons.Filled.Build
                    ToolStatus.State.SUCCEEDED -> Icons.Filled.CheckCircle
                    ToolStatus.State.FAILED -> Icons.Filled.ErrorOutline
                }
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    modifier = Modifier.size(14.dp),
                    tint = when (tool.state) {
                        ToolStatus.State.RUNNING -> MaterialTheme.colorScheme.primary
                        ToolStatus.State.SUCCEEDED -> MaterialTheme.colorScheme.secondary
                        ToolStatus.State.FAILED -> MaterialTheme.colorScheme.error
                    },
                )
                Text(
                    text = listOfNotNull(tool.toolName, tool.summary).joinToString(": "),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ApprovalCard(
    approval: ApprovalRequest,
    responding: Boolean,
    detailsExpanded: Boolean,
    onRespond: (String, ApprovalDecision) -> Unit,
    onToggleDetails: () -> Unit,
) {
    Card(
        colors = CardDefaults.cardColors(
            containerColor = if (approval.actionable) {
                MaterialTheme.colorScheme.tertiaryContainer
            } else {
                MaterialTheme.colorScheme.surfaceContainerHighest
            },
        ),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(
                    imageVector = if (approval.actionable) Icons.Filled.Security else Icons.Filled.Info,
                    contentDescription = null,
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = if (approval.actionable) "Approval needed: ${approval.toolName}" else "Tool notice (HTTP/SSE): ${approval.toolName}",
                        style = MaterialTheme.typography.titleSmall,
                    )
                    Text(
                        text = approval.summary,
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }

            if (!approval.actionable) {
                Text(
                    text = "Read-only in HTTP/SSE mode. Connect over WebSocket RPC to approve or decline interactively.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            TextButton(onClick = onToggleDetails) {
                Text(if (detailsExpanded) "Hide details" else "Show details")
            }

            if (detailsExpanded) {
                Surface(
                    color = MaterialTheme.colorScheme.surface,
                    shape = RoundedCornerShape(8.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text = approval.argumentsJson,
                        style = HermesTheme.code,
                        modifier = Modifier.padding(10.dp),
                    )
                }
            }

            if (approval.actionable) {
                val requestId = approval.requestId
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Button(
                        onClick = { onRespond(requestId, ApprovalDecision.ALLOW_ONCE) },
                        enabled = !responding,
                    ) {
                        Text("Allow once")
                    }
                    OutlinedButton(
                        onClick = { onRespond(requestId, ApprovalDecision.ALWAYS_ALLOW_SESSION) },
                        enabled = !responding,
                    ) {
                        Text("Always allow")
                    }
                    OutlinedButton(
                        onClick = { onRespond(requestId, ApprovalDecision.DECLINE) },
                        enabled = !responding,
                    ) {
                        Icon(Icons.Filled.Close, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.size(4.dp))
                        Text("Decline")
                    }
                }
            }
        }
    }
}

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
