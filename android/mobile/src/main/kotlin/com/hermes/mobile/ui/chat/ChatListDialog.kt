package com.hermes.mobile.ui.chat

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.hermes.mobile.ui.theme.HermesRoles

/**
 * A titled list the composer's Add-to-chat menu opens. [tag] names the surface, and `-close` and
 * `-list` are appended for its two controls.
 */
@Composable
internal fun ChatListDialog(
    title: String,
    description: String,
    closeLabel: String,
    tag: String,
    roles: HermesRoles,
    onDismiss: () -> Unit,
    content: LazyListScope.() -> Unit,
) {
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(
            modifier = Modifier
                .padding(roles.spacing.lg)
                .widthIn(max = 480.dp)
                .fillMaxWidth()
                .testTag(tag),
            shape = RoundedCornerShape(roles.radii.sheet),
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
        ) {
            Column(modifier = Modifier.padding(vertical = roles.spacing.md)) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = roles.spacing.xl, end = roles.spacing.sm),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = title,
                        style = roles.typography.title,
                        color = roles.text,
                        modifier = Modifier
                            .weight(1f)
                            .semantics { heading() },
                    )
                    IconButton(
                        onClick = onDismiss,
                        modifier = Modifier
                            .sizeIn(minWidth = roles.controls.target, minHeight = roles.controls.target)
                            .testTag("$tag-close"),
                    ) {
                        Icon(Icons.Filled.Close, contentDescription = closeLabel, tint = roles.secondary)
                    }
                }
                // Everything under the title scrolls, so large text on a short screen hides nothing.
                LazyColumn(
                    modifier = Modifier
                        .weight(1f, fill = false)
                        .fillMaxWidth()
                        .testTag("$tag-list"),
                ) {
                    item {
                        Text(
                            text = description,
                            style = roles.typography.label.copy(fontWeight = FontWeight.Normal),
                            color = roles.secondary,
                            modifier = Modifier.padding(horizontal = roles.spacing.xl, vertical = roles.spacing.xs),
                        )
                    }
                    content()
                }
            }
        }
    }
}

@Composable
internal fun LoadingNote(text: String, tag: String, roles: HermesRoles, reduceMotion: Boolean) {
    Row(
        modifier = Modifier.padding(horizontal = roles.spacing.xl, vertical = roles.spacing.md),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(roles.spacing.md),
    ) {
        if (!reduceMotion) {
            CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp, color = roles.focusRing)
        }
        Note(text, roles, tag)
    }
}

/** A failed read with its retry. */
@Composable
internal fun RetryNote(text: String, noteTag: String, retryTag: String, roles: HermesRoles, onRetry: () -> Unit) {
    Column(
        modifier = Modifier.padding(horizontal = roles.spacing.xl, vertical = roles.spacing.sm),
        verticalArrangement = Arrangement.spacedBy(roles.spacing.sm),
    ) {
        Note(text, roles, noteTag)
        OutlinedButton(
            onClick = onRetry,
            modifier = Modifier
                .heightIn(min = roles.controls.target)
                .testTag(retryTag),
        ) {
            Text("Try again", style = roles.typography.label, color = roles.text)
        }
    }
}

@Composable
internal fun PaddedNote(text: String, roles: HermesRoles, tag: String) =
    Note(text, roles, tag, Modifier.padding(horizontal = roles.spacing.xl, vertical = roles.spacing.md))

@Composable
private fun Note(text: String, roles: HermesRoles, tag: String, modifier: Modifier = Modifier) {
    Text(
        text = text,
        style = roles.typography.body,
        color = roles.text,
        modifier = modifier
            .semantics { liveRegion = LiveRegionMode.Polite }
            .testTag(tag),
    )
}
