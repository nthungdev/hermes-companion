package com.hermes.mobile.ui.chat

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.SelectAll
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.hermes.mobile.ui.theme.HermesTheme
import com.hermes.mobile.ui.theme.forChat
import com.hermes.mobile.ui.theme.hermesFocusRing
import com.hermes.mobile.ui.markdown.HermesMarkdownText

internal object MessageSystemActions {
    fun copyText(context: Context, label: String, text: String): Boolean {
        val manager = context.getSystemService(ClipboardManager::class.java) ?: return false
        manager.setPrimaryClip(ClipData.newPlainText(label, text))
        return true
    }

    fun shareText(context: Context, text: String): Boolean {
        val sendIntent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, text)
        }
        val chooser = Intent.createChooser(sendIntent, null)
        return runCatching {
            context.startActivity(chooser)
            true
        }.getOrDefault(false)
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun RichMessageBubble(
    authorLabel: String,
    isUser: Boolean,
    text: String,
    isSpeaking: Boolean = false,
    onCopy: () -> Unit,
    onCopyCode: (String) -> Unit,
    onShare: () -> Unit,
    onSelectText: () -> Unit,
    onToggleReadAloud: (() -> Unit)? = null,
    onLinkBlocked: (String) -> Unit,
    headerExtra: @Composable () -> Unit = {},
    footerExtra: @Composable () -> Unit = {},
    reduceMotion: Boolean = false,
    voiceTranscriptId: String? = null,
) {
    val haptics = LocalHapticFeedback.current
    val roles = HermesTheme.roles
    var menuExpanded by remember { mutableStateOf(false) }
    val openMenu = remember { { menuExpanded = true } }
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val focused by interaction.collectIsFocusedAsState()
    val bubbleShape = remember(roles.radii.panel) { RoundedCornerShape(roles.radii.panel) }

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = if (isUser) Arrangement.End else Arrangement.Start,
    ) {
        Surface(
            color = if (isUser) {
                roles.selectedFill
            } else {
                roles.panel
            },
            contentColor = if (isUser) {
                roles.onSelectedFill
            } else {
                roles.text
            },
            shape = bubbleShape,
            // A mouse pointer outlines the message it is over, so the right-click target is clear.
            border = when {
                hovered -> BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
                !isUser -> BorderStroke(1.dp, roles.separator)
                else -> null
            },
            modifier = Modifier
                .widthIn(max = 360.dp)
                .testTag("message-bubble")
                .hermesFocusRing(focused = focused, color = roles.focusRing, shape = bubbleShape)
                .hoverable(interaction)
                .onSecondaryClick(openMenu)
                .combinedClickable(
                    interactionSource = interaction,
                    indication = LocalIndication.current,
                    onClick = {},
                    onLongClick = {
                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                        menuExpanded = true
                    },
                ),
        ) {
            Column(modifier = Modifier.padding(start = 12.dp, end = 6.dp, top = 6.dp, bottom = 12.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = authorLabel,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f),
                    )
                    if (onToggleReadAloud != null) {
                        val readLabel = if (isSpeaking) "Stop reading aloud" else "Read message aloud"
                        IconButton(
                            onClick = onToggleReadAloud,
                            modifier = Modifier
                                .sizeIn(minWidth = 48.dp, minHeight = 48.dp)
                                .semantics { contentDescription = readLabel },
                        ) {
                            Icon(
                                imageVector = if (isSpeaking) Icons.Filled.Stop else Icons.AutoMirrored.Filled.VolumeUp,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                                tint = if (isSpeaking) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                },
                            )
                        }
                    }
                    Box {
                        IconButton(
                            onClick = openMenu,
                            modifier = Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Filled.MoreVert,
                                contentDescription = "Message actions",
                                modifier = Modifier.size(18.dp),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        if (menuExpanded) {
                            MessageActionMenu(
                                expanded = true,
                                onDismiss = { menuExpanded = false },
                                onCopy = onCopy,
                                onShare = onShare,
                                onSelectText = onSelectText,
                                onToggleReadAloud = onToggleReadAloud,
                                isSpeaking = isSpeaking,
                            )
                        }
                    }
                }
                headerExtra()
                val bodyContent: @Composable () -> Unit = {
                    if (isUser) {
                        Text(
                            text = text,
                            style = MaterialTheme.typography.bodyMedium.forChat(),
                            modifier = Modifier.padding(end = 6.dp),
                        )
                    } else {
                        HermesMarkdownText(
                            markdown = text,
                            streaming = false,
                            reduceMotion = reduceMotion,
                            onCopyCode = onCopyCode,
                            onLinkBlocked = onLinkBlocked,
                            modifier = Modifier.padding(end = 6.dp),
                        )
                    }
                }
                if (voiceTranscriptId != null) {
                    CollapsibleVoiceTranscript(
                        messageId = voiceTranscriptId,
                        roles = roles,
                        content = bodyContent,
                    )
                } else {
                    bodyContent()
                }
                footerExtra()
            }
        }
    }
}

@Composable
internal fun MessageActionMenu(
    expanded: Boolean,
    onDismiss: () -> Unit,
    onCopy: () -> Unit,
    onShare: () -> Unit,
    onSelectText: () -> Unit,
    onToggleReadAloud: (() -> Unit)? = null,
    isSpeaking: Boolean = false,
) {
    DropdownMenu(
        expanded = expanded,
        onDismissRequest = onDismiss,
    ) {
        DropdownMenuItem(
            text = { Text("Copy") },
            leadingIcon = { Icon(Icons.Filled.ContentCopy, contentDescription = null) },
            onClick = {
                onDismiss()
                onCopy()
            },
        )
        DropdownMenuItem(
            text = { Text("Share") },
            leadingIcon = { Icon(Icons.Filled.Share, contentDescription = null) },
            onClick = {
                onDismiss()
                onShare()
            },
        )
        DropdownMenuItem(
            text = { Text("Select text") },
            leadingIcon = { Icon(Icons.Filled.SelectAll, contentDescription = null) },
            onClick = {
                onDismiss()
                onSelectText()
            },
        )
        if (onToggleReadAloud != null) {
            DropdownMenuItem(
                text = { Text(if (isSpeaking) "Stop reading" else "Read aloud") },
                leadingIcon = {
                    Icon(
                        imageVector = if (isSpeaking) Icons.Filled.Stop else Icons.AutoMirrored.Filled.VolumeUp,
                        contentDescription = null,
                    )
                },
                onClick = {
                    onDismiss()
                    onToggleReadAloud()
                },
            )
        }
    }
}

@Composable
internal fun SelectMessageTextDialog(
    text: String,
    onCopyAll: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Select text") },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 360.dp)
                    .verticalScroll(rememberScrollState()),
            ) {
                SelectionContainer {
                    Text(
                        text = text,
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
            }
        },
        confirmButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(
                    onClick = {
                        onCopyAll()
                        onDismiss()
                    },
                ) {
                    Text("Copy all")
                }
                TextButton(onClick = onDismiss) {
                    Text("Close")
                }
            }
        },
    )
}

/** Opens a context menu on a mouse right-click (secondary button), like a long press does on touch. */
internal fun Modifier.onSecondaryClick(onClick: () -> Unit): Modifier = pointerInput(onClick) {
    awaitEachGesture {
        val event = awaitPointerEvent(PointerEventPass.Initial)
        if (event.type == PointerEventType.Press && event.buttons.isSecondaryPressed) {
            event.changes.forEach { it.consume() }
            onClick()
        }
    }
}
