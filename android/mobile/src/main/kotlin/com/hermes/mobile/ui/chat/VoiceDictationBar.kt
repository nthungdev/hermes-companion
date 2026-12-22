package com.hermes.mobile.ui.chat

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.hermes.mobile.ui.theme.HermesRoles

/** Banner displayed while microphone dictation is active. Dictated text stays editable in the composer before send. */
@Composable
internal fun VoiceListeningBanner(
    partialTranscript: String?,
    roles: HermesRoles,
    reduceMotion: Boolean,
    onStop: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        color = roles.selectedFill,
        shape = RoundedCornerShape(roles.radii.row),
        border = BorderStroke(1.dp, roles.focusRing.copy(alpha = 0.45f)),
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = roles.spacing.lg, vertical = roles.spacing.xs)
            .testTag("voice-listening-banner"),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = roles.spacing.md, end = roles.spacing.xs, top = roles.spacing.xs, bottom = roles.spacing.xs),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(roles.spacing.sm),
        ) {
            if (reduceMotion) {
                Box(
                    modifier = Modifier
                        .size(10.dp)
                        .background(roles.action, CircleShape),
                )
            } else {
                CircularProgressIndicator(
                    modifier = Modifier.size(16.dp),
                    strokeWidth = 2.dp,
                    color = roles.focusRing,
                )
            }
            Text(
                text = partialTranscript?.takeIf { it.isNotBlank() } ?: "Listening... Transcript stays editable.",
                style = roles.typography.label,
                color = roles.onSelectedFill,
                modifier = Modifier.weight(1f),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            TextButton(
                onClick = onStop,
                modifier = Modifier.heightIn(min = roles.controls.target),
            ) {
                Text("Stop", color = roles.onSelectedFill)
            }
        }
    }
}

/** Error and denied-microphone banner offering system voice fallback when present. */
@Composable
internal fun VoiceErrorBanner(
    errorText: String,
    fallbackAvailable: Boolean,
    roles: HermesRoles,
    onUseSystemVoice: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        color = roles.panel,
        shape = RoundedCornerShape(roles.radii.row),
        border = BorderStroke(1.dp, roles.status.error.copy(alpha = 0.55f)),
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = roles.spacing.lg, vertical = roles.spacing.xs)
            .testTag("voice-error-banner"),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = roles.spacing.md, end = roles.spacing.xs, top = roles.spacing.xs, bottom = roles.spacing.xs),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(roles.spacing.xs),
        ) {
            Text(
                text = errorText,
                style = roles.typography.label,
                color = roles.text,
                modifier = Modifier.weight(1f),
            )
            if (fallbackAvailable) {
                TextButton(
                    onClick = onUseSystemVoice,
                    modifier = Modifier.heightIn(min = roles.controls.target),
                ) {
                    Text("System voice", color = roles.secondary)
                }
            }
            IconButton(
                onClick = onDismiss,
                modifier = Modifier.sizeIn(minWidth = roles.controls.target, minHeight = roles.controls.target),
            ) {
                Icon(
                    imageVector = Icons.Filled.Close,
                    contentDescription = "Dismiss voice error",
                    tint = roles.secondary,
                )
            }
        }
    }
}

/**
 * Collapsible transcript header for messages originated via voice input, matching `view=voice`.
 */
@Composable
internal fun CollapsibleVoiceTranscript(
    messageId: String,
    roles: HermesRoles,
    initiallyExpanded: Boolean = false,
    content: @Composable () -> Unit,
) {
    var expanded by rememberSaveable(messageId) { mutableStateOf(initiallyExpanded) }
    val shape = RoundedCornerShape(roles.radii.small)
    Column(modifier = Modifier.fillMaxWidth().testTag("voice-message-$messageId")) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = roles.controls.target)
                .clip(shape)
                .semantics(mergeDescendants = true) {
                    stateDescription = if (expanded) "Expanded" else "Collapsed"
                    contentDescription = "Voice message transcript. Tap to ${if (expanded) "hide" else "show"}"
                }
                .clickable(role = Role.Button, onClick = { expanded = !expanded })
                .padding(horizontal = roles.spacing.xs),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(roles.spacing.sm),
        ) {
            Icon(
                imageVector = Icons.Filled.Mic,
                contentDescription = null,
                tint = roles.secondary,
                modifier = Modifier.size(16.dp),
            )
            Text(
                text = "Voice message",
                style = roles.typography.label,
                color = roles.secondary,
                modifier = Modifier.weight(1f),
            )
            Icon(
                imageVector = if (expanded) Icons.Filled.KeyboardArrowUp else Icons.Filled.KeyboardArrowDown,
                contentDescription = null,
                tint = roles.secondary,
                modifier = Modifier.size(18.dp),
            )
        }
        if (expanded) {
            content()
        }
    }
}
