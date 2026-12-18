package com.hermes.mobile.ui.sessions

import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Chat
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.hermes.watch.protocol.SessionSummary
import com.hermes.mobile.ui.CachedHistoryNotice
import com.hermes.mobile.ui.ProfileStatus
import com.hermes.mobile.ui.ProfileTitle
import com.hermes.mobile.ui.theme.HermesTheme
import com.hermes.mobile.ui.chat.MessageSystemActions
import com.hermes.mobile.ui.chat.RichMessageBubble
import com.hermes.mobile.ui.chat.SelectMessageTextDialog
import com.hermes.watch.protocol.TranscriptMessage
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SessionsScreen(
    state: SessionsUiState,
    onRefresh: () -> Unit,
    onSelectSession: (SessionSummary) -> Unit,
    onCloseTranscript: () -> Unit,
    onReloadTranscript: () -> Unit,
    onContinueInChat: (SessionSummary) -> Unit,
    canContinueInChat: Boolean = true,
    onOpenSetup: () -> Unit,
    profileStatus: ProfileStatus? = null,
    onSelectProfile: (String) -> Unit = {},
    onManageProfiles: () -> Unit = {},
    /** False in the list pane next to Chat: the transcript then opens in the detail pane instead. */
    showTranscript: Boolean = true,
    /** The session open in Chat, highlighted in the list. */
    selectedSessionId: String? = null,
) {
    val selected = state.selectedSession
    if (selected != null && showTranscript) {
        TranscriptViewerScreen(
            session = selected,
            transcriptState = state.transcriptState ?: TranscriptViewerState.Loading,
            onBack = onCloseTranscript,
            onRetry = onReloadTranscript,
            onContinueInChat = { onContinueInChat(selected) },
            canContinueInChat = canContinueInChat,
        )
        return
    }

    Column(modifier = Modifier.fillMaxSize()) {
        TopAppBar(
            windowInsets = WindowInsets(0),
            title = {
                if (profileStatus != null) {
                    ProfileTitle(
                        title = "Recent sessions",
                        status = profileStatus,
                        onSelectProfile = onSelectProfile,
                        onManageProfiles = onManageProfiles,
                    )
                } else {
                    Text("Recent sessions")
                }
            },
            actions = {
                IconButton(onClick = onRefresh, enabled = !state.loading) {
                    Icon(Icons.Filled.Refresh, contentDescription = "Refresh sessions")
                }
            },
        )

        when {
            state.loading && state.sessions.isEmpty() -> {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        CircularProgressIndicator()
                        Text("Loading sessions...", style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
            state.errorMessage != null && state.sessions.isEmpty() -> {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(24.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Text("Sessions unavailable", style = MaterialTheme.typography.titleMedium)
                        Text(
                            state.errorMessage,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(onClick = onRefresh) {
                                Text("Retry")
                            }
                            OutlinedButton(onClick = onOpenSetup) {
                                Text("Settings")
                            }
                        }
                    }
                }
            }
            state.sessions.isEmpty() -> {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(24.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Text("No sessions yet", style = MaterialTheme.typography.titleMedium)
                        Text(
                            "Start a conversation in Chat or switch on Demo mode in Settings.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        OutlinedButton(onClick = onRefresh) {
                            Text("Refresh")
                        }
                    }
                }
            }
            else -> {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    if (state.offline) {
                        item(key = "sessions-offline") { CachedHistoryNotice() }
                    }
                    state.errorMessage?.takeUnless { state.offline }?.let { error ->
                        item(key = "sessions-error") {
                            Text(
                                text = error,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error,
                            )
                        }
                    }
                    items(state.sessions, key = { it.id }) { session ->
                        SessionCard(
                            session = session,
                            selected = session.id == selectedSessionId,
                            onClick = { onSelectSession(session) },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SessionCard(
    session: SessionSummary,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val selectedColors = HermesTheme.selectedItem
    val supporting = if (selected) selectedColors.supporting else MaterialTheme.colorScheme.onSurfaceVariant
    Card(
        colors = if (selected) {
            CardDefaults.cardColors(containerColor = selectedColors.container, contentColor = selectedColors.label)
        } else {
            CardDefaults.cardColors()
        },
        modifier = Modifier
            .fillMaxWidth()
            .testTag("session-${session.id}")
            .selectable(selected = selected, onClick = onClick),
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = session.title?.takeIf { it.isNotBlank() } ?: "Session ${session.id.take(8)}",
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                session.updatedAtEpochMs?.let { ts ->
                    Text(
                        text = formatEpoch(ts),
                        style = MaterialTheme.typography.labelSmall,
                        color = supporting,
                    )
                }
            }
            session.preview?.takeIf { it.isNotBlank() }?.let { preview ->
                Text(
                    text = preview,
                    style = MaterialTheme.typography.bodySmall,
                    color = supporting,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun TranscriptViewerScreen(
    session: SessionSummary,
    transcriptState: TranscriptViewerState,
    onBack: () -> Unit,
    onRetry: () -> Unit,
    onContinueInChat: () -> Unit,
    canContinueInChat: Boolean,
) {
    val context = LocalContext.current
    val snackbarHostState = remember { SnackbarHostState() }
    val uiScope = rememberCoroutineScope()
    var selectingText by remember { mutableStateOf<String?>(null) }

    fun showNotice(message: String) {
        uiScope.launch {
            snackbarHostState.currentSnackbarData?.dismiss()
            snackbarHostState.showSnackbar(message)
        }
    }

    selectingText?.let { text ->
        SelectMessageTextDialog(
            text = text,
            onCopyAll = {
                if (MessageSystemActions.copyText(context, "Hermes message", text)) {
                    showNotice("Copied to clipboard")
                }
            },
            onDismiss = { selectingText = null },
        )
    }

    Column(modifier = Modifier.fillMaxSize()) {
        TopAppBar(
            windowInsets = WindowInsets(0),
            title = {
                Text(
                    text = session.title?.takeIf { it.isNotBlank() } ?: "Transcript",
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            },
            navigationIcon = {
                IconButton(onClick = onBack) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back to sessions")
                }
            },
            actions = {
                Button(
                    onClick = onContinueInChat,
                    enabled = canContinueInChat,
                    modifier = Modifier.padding(end = 8.dp),
                ) {
                    Icon(Icons.AutoMirrored.Filled.Chat, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.size(6.dp))
                    Text("Continue")
                }
            },
        )

        when (transcriptState) {
            TranscriptViewerState.Loading -> {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator()
                }
            }
            TranscriptViewerState.Unavailable -> {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(24.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Text("Transcript unavailable", style = MaterialTheme.typography.titleMedium)
                        Text(
                            "This gateway did not return history for this session. You can still continue chatting in it.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Button(onClick = onContinueInChat, enabled = canContinueInChat) {
                            Text("Continue in Chat")
                        }
                    }
                }
            }
            is TranscriptViewerState.Error -> {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(24.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Text("Could not load transcript", style = MaterialTheme.typography.titleMedium)
                        Text(
                            transcriptState.message,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Button(onClick = onRetry) {
                            Text("Retry")
                        }
                    }
                }
            }
            is TranscriptViewerState.Loaded -> {
                if (transcriptState.offline || transcriptState.cached) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        CachedHistoryNotice(offline = transcriptState.offline)
                        if (transcriptState.offline) {
                            Spacer(Modifier.weight(1f))
                            OutlinedButton(onClick = onRetry) { Text("Retry") }
                        }
                    }
                }
                if (transcriptState.messages.isEmpty()) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(24.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Text("No messages in this session", style = MaterialTheme.typography.titleMedium)
                            Button(onClick = onContinueInChat, enabled = canContinueInChat) {
                                Text("Open in Chat")
                            }
                        }
                    }
                } else {
                    Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                        LazyColumn(
                            modifier = Modifier.fillMaxSize(),
                            contentPadding = PaddingValues(16.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            if (transcriptState.hasOlderMessages) {
                                item(key = "older-note") {
                                    Text(
                                        text = "Showing most recent messages in chronological order.",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                            items(transcriptState.messages.withIndex().toList(), key = { it.index }) { (_, msg) ->
                                val isUser = msg.speaker == TranscriptMessage.Speaker.USER
                                RichMessageBubble(
                                    authorLabel = when {
                                        msg.interrupted -> "Hermes · Interrupted"
                                        isUser -> "You"
                                        else -> "Hermes"
                                    },
                                    isUser = isUser,
                                    text = msg.text,
                                    onCopy = {
                                        if (MessageSystemActions.copyText(context, "Hermes message", msg.text)) {
                                            showNotice("Copied to clipboard")
                                        }
                                    },
                                    onCopyCode = { code ->
                                        if (MessageSystemActions.copyText(context, "Code snippet", code)) {
                                            showNotice("Copied to clipboard")
                                        }
                                    },
                                    onShare = {
                                        if (!MessageSystemActions.shareText(context, msg.text)) {
                                            showNotice("No app available to share text")
                                        }
                                    },
                                    onSelectText = { selectingText = msg.text },
                                    onLinkBlocked = { showNotice("Only http and https links can open in the browser") },
                                )
                            }
                        }
                        SnackbarHost(
                            hostState = snackbarHostState,
                            modifier = Modifier.align(Alignment.BottomCenter),
                        )
                    }
                }
            }
        }
    }
}

private fun formatEpoch(epochMs: Long): String =
    SimpleDateFormat("MMM d, HH:mm", Locale.getDefault()).format(Date(epochMs))
