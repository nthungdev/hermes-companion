package com.hermes.mobile.ui.sessions

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Archive
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DriveFileRenameOutline
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Unarchive
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.hermes.mobile.ui.theme.HermesStatusKind
import com.hermes.mobile.ui.theme.HermesStatusLabel
import com.hermes.mobile.ui.theme.HermesTheme
import com.hermes.mobile.ui.theme.hermesFocusRing
import com.hermes.watch.protocol.GatewayProject
import com.hermes.watch.protocol.SessionSummary

/** Inset search field matching the preview lookup bar, searching loaded content within the active profile. */
@Composable
internal fun SessionSearchBar(
    query: String,
    onQueryChange: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val roles = HermesTheme.roles
    val interactionSource = remember { MutableInteractionSource() }
    val focused by interactionSource.collectIsFocusedAsState()
    val shape = RoundedCornerShape(roles.radii.row)

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = roles.controls.target)
            .hermesFocusRing(focused = focused, color = roles.focusRing, shape = shape)
            .testTag("sessions-search-container"),
        shape = shape,
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(1.dp, if (focused) roles.focusRing else MaterialTheme.colorScheme.outlineVariant),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = roles.spacing.md, end = roles.spacing.xs),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(roles.spacing.sm),
        ) {
            Icon(
                imageVector = Icons.Filled.Search,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(18.dp),
            )
            Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                if (query.isEmpty()) {
                    Text(
                        text = "Search loaded chats",
                        style = roles.typography.label,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                BasicTextField(
                    value = query,
                    onValueChange = onQueryChange,
                    singleLine = true,
                    textStyle = roles.typography.label.copy(color = MaterialTheme.colorScheme.onSurface),
                    cursorBrush = SolidColor(roles.focusRing),
                    interactionSource = interactionSource,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = roles.controls.target)
                        .padding(vertical = roles.spacing.md)
                        .semantics { contentDescription = "Search chats" }
                        .testTag("sessions-search-input"),
                )
            }
            if (query.isNotEmpty()) {
                IconButton(
                    onClick = { onQueryChange("") },
                    modifier = Modifier
                        .sizeIn(minWidth = roles.controls.target, minHeight = roles.controls.target)
                        .testTag("sessions-search-clear"),
                ) {
                    Icon(
                        imageVector = Icons.Filled.Close,
                        contentDescription = "Clear search",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
        }
    }
}

/**
 * Project filter dropdown showing "All projects" (gateway defaults) plus available non-archived projects.
 * Remains usable when scoped session creation is unavailable and displays the history-only notice clearly.
 */
@Composable
internal fun ProjectFilterRow(
    projects: List<GatewayProject>,
    selectedProjectId: String?,
    projectsLoading: Boolean,
    projectsError: String?,
    historyOnlyNotice: Boolean,
    onSelectProject: (String?) -> Unit,
    onRetryProjects: () -> Unit,
    reduceMotion: Boolean,
    modifier: Modifier = Modifier,
) {
    val roles = HermesTheme.roles
    var menuExpanded by rememberSaveable { mutableStateOf(false) }
    val selectedLabel = selectedProjectId?.let { id ->
        projects.firstOrNull { it.id == id }?.name ?: "Selected project"
    } ?: "All projects"
    val interactionSource = remember { MutableInteractionSource() }
    val focused by interactionSource.collectIsFocusedAsState()
    val shape = RoundedCornerShape(roles.radii.small)

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(roles.spacing.xs),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = "Project",
                style = roles.typography.label,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Box {
                Surface(
                    shape = shape,
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    border = BorderStroke(
                        1.dp,
                        if (focused) roles.focusRing else MaterialTheme.colorScheme.outlineVariant,
                    ),
                    modifier = Modifier
                        .widthIn(min = 120.dp, max = 240.dp)
                        .heightIn(min = roles.controls.target)
                        .hermesFocusRing(focused = focused, color = roles.focusRing, shape = shape)
                        .clip(shape)
                        .clickable(
                            interactionSource = interactionSource,
                            indication = LocalIndication.current,
                            role = Role.DropdownList,
                            onClick = { menuExpanded = true },
                        )
                        .semantics(mergeDescendants = true) {
                            contentDescription = "Project filter, $selectedLabel"
                        }
                        .testTag("project-filter-button"),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = roles.spacing.md, vertical = roles.spacing.sm),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(roles.spacing.xs),
                    ) {
                        Text(
                            text = selectedLabel,
                            style = roles.typography.label,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                        if (projectsLoading) {
                            CircularProgressIndicator(
                                strokeWidth = 2.dp,
                                modifier = Modifier.size(16.dp),
                            )
                        } else {
                            Icon(
                                imageVector = Icons.Filled.ArrowDropDown,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(20.dp),
                            )
                        }
                    }
                }
                DropdownMenu(
                    expanded = menuExpanded,
                    onDismissRequest = { menuExpanded = false },
                    modifier = Modifier.testTag("project-filter-menu"),
                ) {
                    DropdownMenuItem(
                        text = {
                            Column {
                                Text("All projects", style = roles.typography.label)
                                Text(
                                    "New chats use gateway default",
                                    style = roles.typography.metadata,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        },
                        leadingIcon = {
                            if (selectedProjectId == null) {
                                Icon(Icons.Filled.Check, contentDescription = "Selected")
                            } else {
                                Spacer(Modifier.size(24.dp))
                            }
                        },
                        onClick = {
                            menuExpanded = false
                            onSelectProject(null)
                        },
                        modifier = Modifier.testTag("project-option-all"),
                    )
                    if (projects.isNotEmpty()) {
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    }
                    projects.forEach { project ->
                        val isSelected = selectedProjectId == project.id
                        DropdownMenuItem(
                            text = {
                                Text(
                                    text = project.name,
                                    style = roles.typography.label,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            },
                            leadingIcon = {
                                if (isSelected) {
                                    Icon(Icons.Filled.Check, contentDescription = "Selected")
                                } else {
                                    Spacer(Modifier.size(24.dp))
                                }
                            },
                            onClick = {
                                menuExpanded = false
                                onSelectProject(project.id)
                            },
                            modifier = Modifier.testTag("project-option-${project.id}"),
                        )
                    }
                }
            }
        }

        AnimatedVisibility(
            visible = historyOnlyNotice,
            enter = if (reduceMotion) EnterTransition.None else fadeIn(tween(roles.motion.feedbackMs)),
            exit = if (reduceMotion) ExitTransition.None else fadeOut(tween(roles.motion.feedbackMs)),
        ) {
            Text(
                text = "History only. New chats use the gateway default.",
                style = roles.typography.metadata,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.testTag("project-history-only-hint"),
            )
        }

        if (!projectsError.isNullOrBlank()) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(roles.spacing.sm),
            ) {
                Text(
                    text = projectsError,
                    style = roles.typography.metadata,
                    color = roles.status.error,
                    modifier = Modifier.weight(1f),
                )
                TextButton(
                    onClick = onRetryProjects,
                    modifier = Modifier.heightIn(min = roles.controls.target),
                ) {
                    Text("Retry")
                }
            }
        }
    }
}

/** Clearly separates live remote results from cached local history and offline fallback. */
@Composable
internal fun HistorySourceBanner(
    source: SessionListSource,
    loading: Boolean,
    errorMessage: String?,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val roles = HermesTheme.roles
    val statusKind = when (source) {
        SessionListSource.LIVE -> HermesStatusKind.ReadyForReview
        SessionListSource.CACHED -> HermesStatusKind.Working
        SessionListSource.OFFLINE_CACHED -> HermesStatusKind.OnHold
    }
    val labelText = when (source) {
        SessionListSource.LIVE -> "Live"
        SessionListSource.CACHED -> if (loading) "Cached · Updating" else "Cached"
        SessionListSource.OFFLINE_CACHED -> "Offline · Cached history"
    }

    Row(
        modifier = modifier
            .fillMaxWidth()
            .testTag("sessions-source-banner"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(roles.spacing.sm),
    ) {
        // The label wraps in the space Retry leaves, so Retry keeps its full width at large text sizes.
        HermesStatusLabel(status = statusKind, text = labelText, modifier = Modifier.weight(1f))
        if (source == SessionListSource.OFFLINE_CACHED || !errorMessage.isNullOrBlank()) {
            TextButton(
                onClick = onRetry,
                enabled = !loading,
                modifier = Modifier
                    .heightIn(min = roles.controls.target)
                    .testTag("sessions-source-retry"),
            ) {
                Text("Retry")
            }
        }
    }
}

/** Preserves visibility of a scoped draft when project access disappears on refresh or reconnect. */
@Composable
internal fun LostProjectAccessNotice(
    onSwitchToAllProjects: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val roles = HermesTheme.roles
    Surface(
        modifier = modifier
            .fillMaxWidth()
            .testTag("lost-project-access-notice"),
        shape = RoundedCornerShape(roles.radii.row),
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(1.dp, roles.status.needsInput.copy(alpha = 0.6f)),
    ) {
        Column(
            modifier = Modifier.padding(roles.spacing.md),
            verticalArrangement = Arrangement.spacedBy(roles.spacing.xs),
        ) {
            HermesStatusLabel(status = HermesStatusKind.NeedsInput, text = "Project access lost")
            Text(
                text = "Your scoped draft is preserved. Restore project access or switch to All projects for a separate chat.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            TextButton(
                onClick = onSwitchToAllProjects,
                modifier = Modifier
                    .heightIn(min = roles.controls.target)
                    .testTag("lost-project-access-all-projects"),
            ) {
                Text("Show all projects")
            }
        }
    }
}

/**
 * Toggle for chats archived on this device during this profile's use.
 * Never promises a full remote archive browser.
 */
@Composable
internal fun LocalArchiveToggle(
    archivedOnly: Boolean,
    archivedCount: Int,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val roles = HermesTheme.roles
    Column(
        modifier = modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(roles.spacing.xs),
    ) {
        TextButton(
            onClick = onToggle,
            modifier = Modifier
                .heightIn(min = roles.controls.target)
                .testTag("local-archive-toggle"),
        ) {
            Icon(
                imageVector = if (archivedOnly) Icons.Filled.Unarchive else Icons.Filled.Archive,
                contentDescription = null,
                modifier = Modifier.size(18.dp),
            )
            Spacer(Modifier.size(roles.spacing.sm))
            Text(
                text = if (archivedOnly) {
                    "Back to chats"
                } else {
                    "Archived on this device ($archivedCount)"
                },
            )
        }
        if (archivedOnly) {
            Text(
                text = "Only chats archived from this device are listed here.",
                style = roles.typography.metadata,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.testTag("local-archive-note"),
            )
        }
    }
}

/** Inline mutation confirmation, conflict, or failure banner inside the history pane. */
@Composable
internal fun MutationStatusBanner(
    mutationState: SessionMutationState,
    onRefresh: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val roles = HermesTheme.roles
    if (mutationState is SessionMutationState.Idle) return

    val (kind, message, showRefresh) = when (mutationState) {
        is SessionMutationState.InProgress -> Triple(HermesStatusKind.Working, mutationState.label, false)
        is SessionMutationState.Conflict -> Triple(HermesStatusKind.NeedsInput, mutationState.message, true)
        is SessionMutationState.Error -> Triple(HermesStatusKind.Error, mutationState.message, false)
        is SessionMutationState.Confirmed -> Triple(HermesStatusKind.ReadyForReview, mutationState.message, false)
        SessionMutationState.Idle -> return
    }

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .testTag("session-mutation-banner"),
        shape = RoundedCornerShape(roles.radii.row),
        color = MaterialTheme.colorScheme.surfaceContainer,
    ) {
        Column(
            modifier = Modifier.padding(roles.spacing.md),
            verticalArrangement = Arrangement.spacedBy(roles.spacing.xs),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                HermesStatusLabel(status = kind)
                if (mutationState !is SessionMutationState.InProgress) {
                    IconButton(
                        onClick = onDismiss,
                        modifier = Modifier
                            .sizeIn(minWidth = roles.controls.target, minHeight = roles.controls.target)
                            .testTag("session-mutation-dismiss"),
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Close,
                            contentDescription = "Dismiss status",
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }
            }
            Text(
                text = message,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurface,
            )
            if (showRefresh) {
                OutlinedButton(
                    onClick = onRefresh,
                    modifier = Modifier
                        .heightIn(min = roles.controls.target)
                        .testTag("session-mutation-refresh"),
                ) {
                    Text("Refresh history")
                }
            }
        }
    }
}

/**
 * Chat details sheet matching `design/preview/workspace.html?view=details`.
 * Shows project metadata and hides unsupported actions cleanly.
 */
@Composable
internal fun ChatDetailsDialog(
    session: SessionSummary,
    contextInfo: SessionProjectContextInfo,
    profileLabel: String?,
    capabilities: SessionProjectCapabilities,
    mutationState: SessionMutationState,
    isTurnActive: Boolean,
    isRenaming: Boolean,
    onShowProjectChats: (String) -> Unit,
    onRenameRequest: () -> Unit,
    onRenameSave: (String) -> Unit,
    onRenameCancel: () -> Unit,
    onToggleArchive: (Boolean) -> Unit,
    onRefreshHistory: () -> Unit,
    onDismiss: () -> Unit,
) {
    val roles = HermesTheme.roles
    val busyForSession = mutationState is SessionMutationState.InProgress && mutationState.sessionId == session.id
    val conflictForSession = mutationState as? SessionMutationState.Conflict
    val errorForSession = mutationState as? SessionMutationState.Error
    val title = session.title?.takeIf { it.isNotBlank() } ?: "Session ${session.id.take(8)}"
    val initialTitle = session.title.orEmpty()
    var draftTitle by rememberSaveable(session.id, initialTitle, isRenaming) { mutableStateOf(initialTitle) }
    val trimmedDraft = draftTitle.trim()
    val canSaveRename = trimmedDraft.isNotEmpty() && trimmedDraft != initialTitle.trim()

    val rootTag = if (isRenaming) "rename-chat-dialog" else "chat-details-dialog"
    Dialog(
        onDismissRequest = if (isRenaming) onRenameCancel else onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = roles.spacing.xl)
                .widthIn(max = 400.dp)
                .testTag(rootTag),
            shape = RoundedCornerShape(roles.radii.sheet),
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(roles.spacing.xl),
                verticalArrangement = Arrangement.spacedBy(roles.spacing.lg),
            ) {
                if (isRenaming) {
                    Text(
                        text = "Rename chat",
                        style = roles.typography.title,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.semantics { heading() },
                    )
                    val inputInteraction = remember { MutableInteractionSource() }
                    val inputFocused by inputInteraction.collectIsFocusedAsState()
                    val inputShape = RoundedCornerShape(roles.radii.small)
                    Column(verticalArrangement = Arrangement.spacedBy(roles.spacing.xs)) {
                        Text(
                            text = "Chat title",
                            style = roles.typography.label,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Surface(
                            shape = inputShape,
                            color = MaterialTheme.colorScheme.surfaceContainer,
                            border = BorderStroke(
                                1.dp,
                                if (inputFocused) roles.focusRing else MaterialTheme.colorScheme.outlineVariant,
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = roles.controls.primary)
                                .hermesFocusRing(focused = inputFocused, color = roles.focusRing, shape = inputShape),
                        ) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = roles.spacing.md, vertical = roles.spacing.md),
                                contentAlignment = Alignment.CenterStart,
                            ) {
                                BasicTextField(
                                    value = draftTitle,
                                    onValueChange = { draftTitle = it },
                                    singleLine = true,
                                    textStyle = roles.typography.body.copy(color = MaterialTheme.colorScheme.onSurface),
                                    cursorBrush = SolidColor(roles.focusRing),
                                    interactionSource = inputInteraction,
                                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                                    keyboardActions = KeyboardActions(onDone = { if (canSaveRename) onRenameSave(trimmedDraft) }),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .semantics { contentDescription = "Chat title" }
                                        .testTag("rename-chat-input"),
                                )
                            }
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(roles.spacing.sm, Alignment.End),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        TextButton(
                            onClick = onRenameCancel,
                            modifier = Modifier
                                .heightIn(min = roles.controls.target)
                                .testTag("rename-chat-cancel"),
                        ) {
                            Text("Cancel")
                        }
                        Button(
                            onClick = { if (canSaveRename) onRenameSave(trimmedDraft) },
                            enabled = canSaveRename,
                            modifier = Modifier
                                .heightIn(min = roles.controls.target)
                                .testTag("rename-chat-save"),
                        ) {
                            Text("Save title")
                        }
                    }
                } else {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = title,
                            style = roles.typography.title,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier
                                .weight(1f)
                                .semantics { heading() },
                        )
                        IconButton(
                            onClick = onDismiss,
                            modifier = Modifier
                                .sizeIn(minWidth = roles.controls.target, minHeight = roles.controls.target)
                                .testTag("chat-details-close"),
                        ) {
                            Icon(Icons.Filled.Close, contentDescription = "Close details")
                        }
                    }
                    Column(verticalArrangement = Arrangement.spacedBy(roles.spacing.xs)) {
                        Text(
                            text = profileLabel?.takeIf { it.isNotBlank() } ?: "Gateway",
                            style = roles.typography.label,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Text(
                            text = contextInfo.displayLabel,
                            style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                            color = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.testTag("chat-details-project"),
                        )
                        contextInfo.primaryFolder?.takeIf { it.isNotBlank() }?.let { folder ->
                            Text(
                                text = folder,
                                style = HermesTheme.code,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.testTag("chat-details-folder"),
                            )
                        }
                        contextInfo.revision?.let { revision ->
                            Text(
                                text = "Revision $revision",
                                style = roles.typography.metadata,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.testTag("chat-details-revision"),
                            )
                        }
                        if (contextInfo.archived) {
                            HermesStatusLabel(status = HermesStatusKind.OnHold, text = "Archived on this device")
                        }
                    }

                    if (conflictForSession?.sessionId == session.id) {
                        Surface(
                            shape = RoundedCornerShape(roles.radii.small),
                            color = MaterialTheme.colorScheme.surfaceContainer,
                            modifier = Modifier.fillMaxWidth().testTag("chat-details-conflict"),
                        ) {
                            Column(
                                modifier = Modifier.padding(roles.spacing.md),
                                verticalArrangement = Arrangement.spacedBy(roles.spacing.xs),
                            ) {
                                HermesStatusLabel(status = HermesStatusKind.NeedsInput, text = "Revision conflict")
                                Text(
                                    text = conflictForSession.message,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurface,
                                )
                                TextButton(
                                    onClick = onRefreshHistory,
                                    modifier = Modifier.heightIn(min = roles.controls.target),
                                ) {
                                    Text("Refresh history")
                                }
                            }
                        }
                    } else if (errorForSession?.sessionId == session.id) {
                        Text(
                            text = errorForSession.message,
                            style = MaterialTheme.typography.bodySmall,
                            color = roles.status.error,
                            modifier = Modifier.testTag("chat-details-error"),
                        )
                    }

                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                    if (capabilities.filteringAvailable && !contextInfo.projectId.isNullOrBlank()) {
                        DetailsActionRow(
                            icon = Icons.Filled.FolderOpen,
                            label = "Show project chats",
                            enabled = !busyForSession,
                            testTag = "details-show-project-chats",
                            onClick = { onShowProjectChats(contextInfo.projectId) },
                        )
                    }

                    when {
                        isTurnActive -> {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(roles.spacing.sm),
                                modifier = Modifier.testTag("details-turn-busy-note"),
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.Info,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(18.dp),
                                )
                                Text(
                                    text = "Finish the current turn before managing this chat.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                        busyForSession -> {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(roles.spacing.sm),
                            ) {
                                CircularProgressIndicator(strokeWidth = 2.dp, modifier = Modifier.size(18.dp))
                                Text(
                                    text = mutationState.label,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                        else -> {
                            if (!contextInfo.archived && capabilities.renameSession) {
                                DetailsActionRow(
                                    icon = Icons.Filled.DriveFileRenameOutline,
                                    label = "Rename chat",
                                    enabled = true,
                                    testTag = "details-rename-chat",
                                    onClick = onRenameRequest,
                                )
                            }
                            if (capabilities.archiveSession) {
                                val nextArchived = !contextInfo.archived
                                DetailsActionRow(
                                    icon = if (nextArchived) Icons.Filled.Archive else Icons.Filled.Unarchive,
                                    label = if (nextArchived) "Archive chat" else "Restore chat",
                                    enabled = true,
                                    testTag = if (nextArchived) "details-archive-chat" else "details-restore-chat",
                                    onClick = { onToggleArchive(nextArchived) },
                                )
                            }
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End,
                    ) {
                        TextButton(
                            onClick = onDismiss,
                            modifier = Modifier.heightIn(min = roles.controls.target),
                        ) {
                            Text("Done")
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DetailsActionRow(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    enabled: Boolean,
    testTag: String,
    onClick: () -> Unit,
) {
    val roles = HermesTheme.roles
    val interactionSource = remember { MutableInteractionSource() }
    val focused by interactionSource.collectIsFocusedAsState()
    val shape = RoundedCornerShape(roles.radii.small)

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = roles.controls.target)
            .testTag(testTag)
            .clip(shape)
            .hermesFocusRing(focused = focused, color = roles.focusRing, shape = shape)
            .clickable(
                enabled = enabled,
                interactionSource = interactionSource,
                indication = LocalIndication.current,
                role = Role.Button,
                onClick = onClick,
            )
            .padding(horizontal = roles.spacing.sm, vertical = roles.spacing.sm),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(roles.spacing.md),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = if (enabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(20.dp),
        )
        Text(
            text = label,
            style = roles.typography.label,
            color = if (enabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
