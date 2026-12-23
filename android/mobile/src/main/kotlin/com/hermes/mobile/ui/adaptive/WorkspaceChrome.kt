package com.hermes.mobile.ui.adaptive

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.hermes.mobile.ui.MobileDestination
import com.hermes.mobile.ui.statusIconColor
import com.hermes.mobile.ui.theme.HermesTheme
import com.hermes.mobile.ui.theme.LocalHermesDarkTheme
import com.hermes.mobile.ui.theme.actionButtonColors
import com.hermes.mobile.ui.word
import com.hermes.watch.protocol.ApprovalRequest
import com.hermes.watch.protocol.ConnectionState

/**
 * Single pill segmented control switching between Chat and Tasks.
 * Selected state uses a tonal fill without a left stripe and preserves a visible keyboard focus ring.
 */
@Composable
fun WorkspaceNavigationPill(
    selected: MobileDestination,
    actionableCount: Int,
    onSelect: (MobileDestination) -> Unit,
    modifier: Modifier = Modifier,
) {
    val safeCount = actionableCount.coerceAtLeast(0)
    val needsYou = HermesTheme.statusColors.needsYou
    val badgeBg = needsYou.fill
    val badgeFg = needsYou.text
    val pillShape = RoundedCornerShape(24.dp)
    val segmentShape = RoundedCornerShape(20.dp)

    Surface(
        modifier = modifier
            .selectableGroup()
            .testTag("workspace-nav-pill"),
        shape = pillShape,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Row(
            modifier = Modifier.padding(4.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            MobileDestination.entries.forEach { destination ->
                val isSelected = selected == destination
                val showBadge = destination == MobileDestination.TASKS && safeCount > 0
                val interactionSource = remember { MutableInteractionSource() }
                val focused by interactionSource.collectIsFocusedAsState()
                val a11yLabel = if (showBadge) {
                    "${destination.label}, $safeCount needing action"
                } else {
                    destination.label
                }
                val bg = if (isSelected) {
                    MaterialTheme.colorScheme.secondaryContainer
                } else {
                    MaterialTheme.colorScheme.surfaceContainerHigh
                }
                val fg = if (isSelected) {
                    MaterialTheme.colorScheme.onSecondaryContainer
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                }
                val focusBorder = if (focused) {
                    BorderStroke(2.dp, MaterialTheme.colorScheme.primary)
                } else {
                    null
                }
                val segmentModifier = Modifier
                    .weight(1f)
                    .heightIn(min = 48.dp)
                    .testTag("nav-${destination.name.lowercase()}")
                    .clip(segmentShape)
                    .background(bg, segmentShape)
                    .then(if (focusBorder != null) Modifier.border(focusBorder, segmentShape) else Modifier)
                    .semantics(mergeDescendants = true) { contentDescription = a11yLabel }
                    .selectable(
                        selected = isSelected,
                        interactionSource = interactionSource,
                        indication = LocalIndication.current,
                        role = Role.Tab,
                        onClick = { onSelect(destination) },
                    )
                    .padding(horizontal = 8.dp, vertical = 6.dp)

                Row(
                    modifier = segmentModifier,
                    horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterHorizontally),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        imageVector = if (isSelected) destination.selectedIcon else destination.icon,
                        contentDescription = null,
                        tint = fg,
                        modifier = Modifier.size(18.dp),
                    )
                    Text(
                        text = destination.label,
                        style = MaterialTheme.typography.labelLarge,
                        color = fg,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    if (showBadge) {
                        Box(
                            modifier = Modifier
                                .sizeIn(minWidth = 20.dp, minHeight = 20.dp)
                                .background(badgeBg, CircleShape)
                                .padding(horizontal = 5.dp)
                                .testTag("tasks-badge"),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = if (safeCount > 99) "99+" else safeCount.toString(),
                                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                                color = badgeFg,
                                maxLines = 1,
                            )
                        }
                    }
                }
            }
        }
    }
}

/**
 * Circular avatar button that opens Settings/Setup. Uses a semantic icon placeholder with no
 * bundled avatar artwork asset.
 */
@Composable
fun AvatarSettingsButton(
    connectionState: ConnectionState,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    profileName: String? = null,
) {
    val interactionSource = remember { MutableInteractionSource() }
    val focused by interactionSource.collectIsFocusedAsState()
    val dark = LocalHermesDarkTheme.current
    val dotColor = statusIconColor(
        word = connectionState.word(),
        status = HermesTheme.statusColors,
        dark = dark,
        fallback = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    val a11yLabel = if (profileName.isNullOrBlank()) {
        "Settings"
    } else {
        "Settings, $profileName"
    }
    Box(
        modifier = modifier
            .sizeIn(minWidth = 48.dp, minHeight = 48.dp)
            .testTag("nav-settings")
            .clip(CircleShape)
            .semantics(mergeDescendants = true) { contentDescription = a11yLabel }
            .clickable(
                interactionSource = interactionSource,
                indication = LocalIndication.current,
                role = Role.Button,
                onClick = onClick,
            ),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .size(36.dp)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.surfaceContainerHigh, CircleShape)
                .border(
                    width = if (focused) 2.dp else 1.dp,
                    color = if (focused) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant,
                    shape = CircleShape,
                ),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = Icons.Outlined.Person,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.size(20.dp),
            )
        }
        Box(
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(end = 6.dp, bottom = 6.dp)
                .size(10.dp)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.surfaceContainerLow, CircleShape)
                .padding(1.5.dp)
                .background(dotColor, CircleShape),
        )
    }
}

/**
 * Compact and tabletop top workspace bar: history drawer button, centered Chat/Tasks pill,
 * and trailing circular avatar button for Settings.
 */
@Composable
fun WorkspaceTopBar(
    selected: MobileDestination,
    actionableCount: Int,
    profileName: String?,
    connectionState: ConnectionState,
    onOpenHistory: () -> Unit,
    onSelect: (MobileDestination) -> Unit,
    onOpenSettings: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier.fillMaxWidth().testTag("workspace-top-bar"),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        Column {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                IconButton(
                    onClick = onOpenHistory,
                    modifier = Modifier
                        .sizeIn(minWidth = 48.dp, minHeight = 48.dp)
                        .testTag("nav-history"),
                ) {
                    Icon(
                        imageVector = Icons.Filled.Menu,
                        contentDescription = "Open history",
                        tint = MaterialTheme.colorScheme.onSurface,
                    )
                }
                Box(
                    modifier = Modifier.weight(1f),
                    contentAlignment = Alignment.Center,
                ) {
                    WorkspaceNavigationPill(
                        selected = selected,
                        actionableCount = actionableCount,
                        onSelect = onSelect,
                        modifier = Modifier.widthIn(max = 280.dp),
                    )
                }
                AvatarSettingsButton(
                    profileName = profileName,
                    connectionState = connectionState,
                    onClick = onOpenSettings,
                )
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        }
    }
}

/**
 * Header inside the unfolded/tablet left sidebar: agent identity with status dot, circular avatar
 * button to open Settings, and the single Chat/Tasks segmented pill directly below.
 */
@Composable
fun WorkspaceSidebarHeader(
    profileName: String?,
    connectionState: ConnectionState,
    isDemoMode: Boolean,
    selected: MobileDestination,
    actionableCount: Int,
    onSelect: (MobileDestination) -> Unit,
    onOpenSettings: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val word = connectionState.word()
    val statusText = when {
        isDemoMode -> "Demo · ${word.label}"
        !profileName.isNullOrBlank() -> "$profileName · ${word.label}"
        else -> word.label
    }
    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surfaceContainerLow)
            .padding(horizontal = 12.dp, vertical = 12.dp)
            .testTag("workspace-sidebar-header"),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            AvatarSettingsButton(
                profileName = profileName,
                connectionState = connectionState,
                onClick = onOpenSettings,
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Hermes",
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = statusText,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        WorkspaceNavigationPill(
            selected = selected,
            actionableCount = actionableCount,
            onSelect = onSelect,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

/** Footer CTA inside the history drawer or sidebar that starts a new chat draft. */
@Composable
fun WorkspaceNewChatButton(
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        Column {
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            Button(
                onClick = onClick,
                enabled = enabled,
                colors = actionButtonColors(),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 12.dp)
                    .heightIn(min = 48.dp)
                    .testTag("workspace-new-chat"),
            ) {
                Icon(
                    imageVector = Icons.Filled.Add,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(Modifier.size(8.dp))
                Text("New chat")
            }
        }
    }
}

/** Header for the compact history drawer sheet. */
@Composable
fun HistoryDrawerHeader(
    profileName: String?,
    onOpenSettings: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surfaceContainerLow),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "History",
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                if (!profileName.isNullOrBlank()) {
                    Text(
                        text = profileName,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            IconButton(
                onClick = onOpenSettings,
                modifier = Modifier
                    .sizeIn(minWidth = 48.dp, minHeight = 48.dp)
                    .testTag("drawer-settings"),
            ) {
                Icon(
                    imageVector = Icons.Outlined.Settings,
                    contentDescription = "Open settings",
                    tint = MaterialTheme.colorScheme.onSurface,
                )
            }
            IconButton(
                onClick = onClose,
                modifier = Modifier
                    .sizeIn(minWidth = 48.dp, minHeight = 48.dp)
                    .testTag("drawer-close"),
            ) {
                Icon(
                    imageVector = Icons.Filled.Close,
                    contentDescription = "Close history",
                    tint = MaterialTheme.colorScheme.onSurface,
                )
            }
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
    }
}

/** Slim back bar rendered above Settings so users can always return to their active tab. */
@Composable
fun SettingsBackBar(
    returnDestination: MobileDestination,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier.fillMaxWidth().testTag("settings-back-bar"),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        Column {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                IconButton(
                    onClick = onBack,
                    modifier = Modifier
                        .sizeIn(minWidth = 48.dp, minHeight = 48.dp)
                        .testTag("settings-back"),
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = "Back to ${returnDestination.label}",
                        tint = MaterialTheme.colorScheme.onSurface,
                    )
                }
                Text(
                    text = "Back to ${returnDestination.label}",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        }
    }
}

/**
 * Placeholder Tasks destination for assignment B until G connects D's shared activity state.
 * Displays the current [actionableCount] (default 0) and, when a live [pendingApproval] exists on
 * the active session, links back to Chat using the exact (profileId, sessionId, requestId) identity.
 */
@Composable
fun TasksPlaceholderScreen(
    actionableCount: Int = 0,
    profileLabel: String? = null,
    profileId: String? = null,
    sessionId: String? = null,
    pendingApproval: ApprovalRequest? = null,
    onReviewRequest: (profileId: String, sessionId: String, requestId: String) -> Unit = { _, _, _ -> },
    modifier: Modifier = Modifier,
) {
    val safeCount = actionableCount.coerceAtLeast(0)
    val dark = LocalHermesDarkTheme.current
    val needsYouAccent = if (dark) {
        HermesTheme.statusColors.needsYou.fill
    } else {
        HermesTheme.statusColors.needsYou.text
    }
    val spacing = HermesTheme.spacing
    val summaryText = when (safeCount) {
        0 -> "0 items need action"
        1 -> "1 item needs action"
        else -> "$safeCount items need action"
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .testTag("tasks-placeholder"),
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .readableWidth(ReadableWidth.Form)
                .padding(horizontal = spacing.xl, vertical = spacing.xl),
            verticalArrangement = Arrangement.spacedBy(spacing.lg),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(spacing.xs)) {
                if (!profileLabel.isNullOrBlank()) {
                    Text(
                        text = profileLabel.uppercase(),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Text(
                    text = "Task activity",
                    style = MaterialTheme.typography.headlineMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.semantics { heading() },
                )
                Text(
                    text = summaryText,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.testTag("tasks-actionable-summary"),
                )
            }

            if (pendingApproval != null && !profileId.isNullOrBlank() && !sessionId.isNullOrBlank()) {
                Text(
                    text = "NEEDS INPUT",
                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                    color = needsYouAccent,
                )
                Card(
                    modifier = Modifier.fillMaxWidth().testTag("tasks-pending-request-card"),
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.surfaceContainer,
                    ),
                ) {
                    Column(
                        modifier = Modifier.padding(spacing.lg),
                        verticalArrangement = Arrangement.spacedBy(spacing.sm),
                    ) {
                        Text(
                            text = "Approval needed: ${pendingApproval.toolName}",
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        Text(
                            text = pendingApproval.summary,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Text(
                            text = "Request ${pendingApproval.requestId}",
                            style = HermesTheme.code,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.testTag("tasks-pending-request-id"),
                        )
                        Button(
                            onClick = { onReviewRequest(profileId, sessionId, pendingApproval.requestId) },
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("tasks-review-request"),
                        ) {
                            Text("Review in Chat")
                            Spacer(Modifier.size(6.dp))
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.ArrowForward,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    }
                }
            } else {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.surfaceContainer,
                    ),
                ) {
                    Column(
                        modifier = Modifier.padding(spacing.lg),
                        verticalArrangement = Arrangement.spacedBy(spacing.xs),
                    ) {
                        Text(
                            text = "All caught up",
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        Text(
                            text = "Items needing input, active work, and completed reviews will appear here.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }
}
