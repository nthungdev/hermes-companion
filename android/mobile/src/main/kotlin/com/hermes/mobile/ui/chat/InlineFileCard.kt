package com.hermes.mobile.ui.chat

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.HourglassEmpty
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.hermes.mobile.ui.theme.HermesRoles
import com.hermes.mobile.ui.theme.forChat
import com.hermes.mobile.ui.theme.hermesFocusRing

/**
 * Collapsible inline file card rendered beside the message that produced it.
 * Keeps files attached to their source conversation instead of scattering them into a separate tab.
 */
@Composable
internal fun InlineFileCard(
    attachment: ChatAttachment,
    roles: HermesRoles,
    reduceMotion: Boolean,
    onCopyExcerpt: (String) -> Unit,
    modifier: Modifier = Modifier,
    initiallyExpanded: Boolean = true,
) {
    val hasPreview = !attachment.previewText.isNullOrEmpty()
    var expanded by rememberSaveable(attachment.id) { mutableStateOf(initiallyExpanded && hasPreview) }
    val sizeLabel = remember(attachment.byteSize) { formatAttachmentSize(attachment.byteSize) }
    val shape = RoundedCornerShape(roles.radii.panel)
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()

    Surface(
        color = roles.panel,
        shape = shape,
        border = BorderStroke(1.dp, roles.separator),
        modifier = modifier
            .fillMaxWidth()
            .hermesFocusRing(focused = focused, color = roles.focusRing, shape = shape)
            .testTag("inline-file-${attachment.id}"),
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            val headerModifier = Modifier
                .fillMaxWidth()
                .heightIn(min = roles.controls.target)
                .then(
                    if (hasPreview) {
                        Modifier
                            .clip(shape)
                            .semantics(mergeDescendants = true) {
                                stateDescription = if (expanded) "Expanded" else "Collapsed"
                                contentDescription = "${attachment.name}${sizeLabel?.let { ", $it" } ?: ""}. " +
                                    "Tap to ${if (expanded) "collapse" else "expand"}"
                            }
                            .clickable(
                                interactionSource = interaction,
                                indication = null,
                                role = Role.Button,
                                onClick = { expanded = !expanded },
                            )
                    } else {
                        Modifier.semantics(mergeDescendants = true) {}
                    },
                )
                .padding(horizontal = roles.spacing.md, vertical = roles.spacing.sm)

            Row(
                modifier = headerModifier,
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(roles.spacing.sm),
            ) {
                Icon(
                    imageVector = if (attachment.isImage) Icons.Outlined.Image else Icons.Outlined.Description,
                    contentDescription = null,
                    tint = roles.secondary,
                    modifier = Modifier.size(18.dp),
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = attachment.name,
                        style = roles.typography.label,
                        color = roles.text,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    val metaParts = listOfNotNull(
                        sizeLabel,
                        attachment.mimeType?.takeIf { it.isNotBlank() },
                    )
                    if (metaParts.isNotEmpty()) {
                        Text(
                            text = metaParts.joinToString(" · "),
                            style = roles.typography.metadata,
                            color = roles.secondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                if (hasPreview) {
                    Icon(
                        imageVector = if (expanded) Icons.Filled.KeyboardArrowUp else Icons.Filled.KeyboardArrowDown,
                        contentDescription = null,
                        tint = roles.secondary,
                        modifier = Modifier.size(18.dp),
                    )
                }
            }

            if (hasPreview) {
                val preview = attachment.previewText.orEmpty()
                val body: @Composable () -> Unit = {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        HorizontalDivider(color = roles.separator)
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(start = roles.spacing.md, end = roles.spacing.xs, top = roles.spacing.xs, bottom = roles.spacing.sm),
                            verticalAlignment = Alignment.Top,
                            horizontalArrangement = Arrangement.spacedBy(roles.spacing.xs),
                        ) {
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .horizontalScroll(rememberScrollState())
                                    .padding(vertical = roles.spacing.xs),
                            ) {
                                Text(
                                    text = preview,
                                    style = roles.typography.code.forChat(),
                                    color = roles.text,
                                )
                            }
                            IconButton(
                                onClick = { onCopyExcerpt(preview) },
                                modifier = Modifier.sizeIn(
                                    minWidth = roles.controls.target,
                                    minHeight = roles.controls.target,
                                ),
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.ContentCopy,
                                    contentDescription = "Copy contents of ${attachment.name}",
                                    tint = roles.secondary,
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                        }
                    }
                }
                if (reduceMotion) {
                    if (expanded) body()
                } else {
                    AnimatedVisibility(
                        visible = expanded,
                        enter = fadeIn() + expandVertically(),
                        exit = fadeOut() + shrinkVertically(),
                    ) {
                        body()
                    }
                }
            }
        }
    }
}

/** Why a file was not staged, kept beside the composer until dismissed or the next file. */
@Composable
internal fun AttachmentNotice(message: String, roles: HermesRoles, onDismiss: () -> Unit, modifier: Modifier = Modifier) {
    Surface(
        color = MaterialTheme.colorScheme.errorContainer,
        contentColor = MaterialTheme.colorScheme.onErrorContainer,
        shape = RoundedCornerShape(roles.radii.row),
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = roles.spacing.lg, vertical = roles.spacing.xs)
            .testTag("attachment-error"),
    ) {
        Row(
            modifier = Modifier.padding(start = roles.spacing.md, end = roles.spacing.xs),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = message,
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier
                    .weight(1f)
                    .padding(vertical = roles.spacing.sm)
                    .semantics { liveRegion = LiveRegionMode.Polite },
            )
            IconButton(
                onClick = onDismiss,
                modifier = Modifier.sizeIn(minWidth = roles.controls.target, minHeight = roles.controls.target),
            ) {
                Icon(Icons.Filled.Close, contentDescription = "Dismiss attachment error", modifier = Modifier.size(16.dp))
            }
        }
    }
}

/**
 * Staged attachment chips shown above the composer before sending. A chip shows progress until the
 * gateway acknowledges the file, then its type icon.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun StagedAttachmentsRow(
    attachments: List<ChatAttachment>,
    roles: HermesRoles,
    onRemove: (String) -> Unit,
    modifier: Modifier = Modifier,
    reduceMotion: Boolean = false,
) {
    if (attachments.isEmpty()) return
    FlowRow(
        modifier = modifier
            .fillMaxWidth()
            // Ten chips scroll instead of pushing the composer off a short screen.
            .heightIn(max = 172.dp)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = roles.spacing.lg, vertical = roles.spacing.xs)
            .testTag("staged-attachments"),
        horizontalArrangement = Arrangement.spacedBy(roles.spacing.sm),
        verticalArrangement = Arrangement.spacedBy(roles.spacing.xs),
    ) {
        attachments.forEach { item ->
            Surface(
                color = roles.panel,
                shape = RoundedCornerShape(roles.radii.row),
                border = BorderStroke(1.dp, roles.separator),
                modifier = Modifier.testTag("staged-${item.id}"),
            ) {
                Row(
                    modifier = Modifier
                        .heightIn(min = roles.controls.target)
                        .padding(start = roles.spacing.md, end = roles.spacing.xs),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(roles.spacing.sm),
                ) {
                    if (item.uploading && !reduceMotion) {
                        CircularProgressIndicator(
                            color = roles.action,
                            strokeWidth = 2.dp,
                            modifier = Modifier.size(16.dp),
                        )
                    } else {
                        Icon(
                            imageVector = when {
                                item.uploading -> Icons.Outlined.HourglassEmpty
                                item.isImage -> Icons.Outlined.Image
                                else -> Icons.Outlined.Description
                            },
                            contentDescription = null,
                            tint = roles.secondary,
                            modifier = Modifier.size(16.dp),
                        )
                    }
                    Column(
                        modifier = Modifier
                            .weight(1f, fill = false)
                            .padding(vertical = roles.spacing.xs)
                            .semantics(mergeDescendants = true) {},
                    ) {
                        Text(
                            text = item.name,
                            style = roles.typography.label,
                            color = roles.text,
                            maxLines = 1,
                            overflow = TextOverflow.MiddleEllipsis,
                        )
                        val detail = listOfNotNull(
                            "Uploading".takeIf { item.uploading },
                            formatAttachmentSize(item.byteSize),
                        ).joinToString(" · ")
                        if (detail.isNotEmpty()) {
                            Text(text = detail, style = roles.typography.metadata, color = roles.secondary, maxLines = 1)
                        }
                    }
                    IconButton(
                        onClick = { onRemove(item.id) },
                        modifier = Modifier.sizeIn(
                            minWidth = roles.controls.target,
                            minHeight = roles.controls.target,
                        ),
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Close,
                            contentDescription = "Remove ${item.name}",
                            tint = roles.secondary,
                            modifier = Modifier.size(16.dp),
                        )
                    }
                }
            }
        }
    }
}
