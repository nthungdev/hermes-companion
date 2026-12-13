package com.hermes.mobile.ui.chat

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Info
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
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.hermes.watch.protocol.ApprovalDecision
import com.hermes.watch.protocol.ApprovalRequest
import com.hermes.watch.protocol.ConnectionState
import com.hermes.watch.protocol.ToolStatus
import com.hermes.watch.protocol.TransportMode
import com.hermes.watch.protocol.TurnPhase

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
) {
    val listState = rememberLazyListState()
    LaunchedEffect(state.messages.size, state.liveTurn?.streamingText, state.liveTurn?.pendingApproval) {
        val total = state.messages.size + if (state.liveTurn != null) 1 else 0
        if (total > 0) {
            listState.animateScrollToItem(total - 1)
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        TopAppBar(
            windowInsets = WindowInsets(0),
            title = {
                Column {
                    Text(
                        text = state.sessionTitle ?: "Hermes Chat",
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    val subtitle = buildConnectionSubtitle(state.connectionState, state.isDemoMode)
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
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
                IconButton(onClick = onNewChat, enabled = !state.isTurnActive) {
                    Icon(Icons.Filled.Add, contentDescription = "New chat")
                }
            },
        )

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

        if (state.loadingSession) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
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
                    .weight(1f)
                    .fillMaxWidth()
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
                    if (state.connectionState is ConnectionState.Failed ||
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
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                contentPadding = PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                items(state.messages, key = { it.id }) { msg ->
                    MessageBubble(msg)
                }
                state.liveTurn?.let { live ->
                    item(key = "live-turn") {
                        LiveTurnCard(
                            live = live,
                            respondingApproval = state.respondingApproval,
                            approvalDetailsExpanded = state.approvalDetailsExpanded,
                            onRespondApproval = onRespondApproval,
                            onToggleApprovalDetails = onToggleApprovalDetails,
                        )
                    }
                }
            }
        }

        state.errorMessage?.let { error ->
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
                    if (state.lastFailedPrompt != null) {
                        TextButton(onClick = onRetryLast) {
                            Icon(Icons.Filled.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.size(4.dp))
                            Text("Retry")
                        }
                    }
                }
            }
        }

        HorizontalDivider()
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.Bottom,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            OutlinedTextField(
                value = state.draftPrompt,
                onValueChange = onDraftChange,
                placeholder = { Text("Message Hermes...") },
                maxLines = 4,
                enabled = !state.isTurnActive,
                modifier = Modifier.weight(1f),
            )
            if (state.isTurnActive) {
                Button(onClick = onCancelTurn) {
                    Icon(Icons.Filled.Stop, contentDescription = "Cancel turn")
                }
            } else {
                Button(
                    onClick = onSendPrompt,
                    enabled = state.draftPrompt.isNotBlank(),
                ) {
                    Icon(Icons.AutoMirrored.Filled.Send, contentDescription = "Send prompt")
                }
            }
        }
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
private fun MessageBubble(message: ChatMessage) {
    val isUser = message.author == ChatAuthor.USER
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = if (isUser) Arrangement.End else Arrangement.Start,
    ) {
        Surface(
            color = if (isUser) {
                MaterialTheme.colorScheme.primaryContainer
            } else {
                MaterialTheme.colorScheme.surfaceContainerHigh
            },
            shape = RoundedCornerShape(16.dp),
            modifier = Modifier.widthIn(max = 320.dp),
        ) {
            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = if (isUser) "You" else "Hermes",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (message.tools.isNotEmpty()) {
                    ToolStatusList(message.tools)
                }
                Text(
                    text = message.text,
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
        }
    }
}

@Composable
private fun LiveTurnCard(
    live: LiveTurnUi,
    respondingApproval: Boolean,
    approvalDetailsExpanded: Boolean,
    onRespondApproval: (String, ApprovalDecision) -> Unit,
    onToggleApprovalDetails: () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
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
                    CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                    val phaseLabel = when (live.phase) {
                        TurnPhase.THINKING -> "Thinking"
                        TurnPhase.RUNNING_TOOL -> "Running tool"
                        TurnPhase.AWAITING_APPROVAL -> "Awaiting approval"
                        TurnPhase.RESPONDING -> "Responding"
                        TurnPhase.COMPLETED -> "Completed"
                        TurnPhase.FAILED -> "Failed"
                        TurnPhase.CANCELLED -> "Cancelled"
                    }
                    Text(phaseLabel, style = MaterialTheme.typography.labelLarge)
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
                    Text(
                        text = live.streamingText,
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
            }
        }

        live.pendingApproval?.let { approval ->
            ApprovalCard(
                approval = approval,
                responding = respondingApproval,
                detailsExpanded = approvalDetailsExpanded,
                onRespond = onRespondApproval,
                onToggleDetails = onToggleApprovalDetails,
            )
        }
    }
}

@Composable
private fun ToolStatusList(tools: List<ToolStatus>) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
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
                        style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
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

private fun buildConnectionSubtitle(connectionState: ConnectionState, demoMode: Boolean): String {
    val prefix = if (demoMode) "Demo · " else ""
    return prefix + when (connectionState) {
        ConnectionState.Disconnected -> "Not connected"
        ConnectionState.Connecting -> "Connecting..."
        is ConnectionState.Connected -> {
            val modeName = if (connectionState.mode == TransportMode.WEBSOCKET_RPC) "WebSocket RPC" else "HTTP/SSE"
            val approvalNote = if (connectionState.approvalsSupported) "approvals on" else "approvals read-only"
            "$modeName ($approvalNote)"
        }
        is ConnectionState.Reconnecting -> "Reconnecting (attempt ${connectionState.attempt})..."
        is ConnectionState.Failed -> "Connection failed: ${connectionState.reason}"
    }
}
