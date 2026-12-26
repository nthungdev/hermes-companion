package com.hermes.mobile.ui.sessions

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Chat
import androidx.compose.material.icons.filled.Archive
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.hermes.mobile.ui.CachedHistoryNotice
import com.hermes.mobile.ui.ProfileStatus
import com.hermes.mobile.ui.ProfileTitle
import com.hermes.mobile.ui.chat.MessageSystemActions
import com.hermes.mobile.ui.chat.RichMessageBubble
import com.hermes.mobile.ui.chat.SelectMessageTextDialog
import com.hermes.mobile.ui.theme.HermesStatusKind
import com.hermes.mobile.ui.theme.HermesStatusLabel
import com.hermes.mobile.ui.theme.HermesTheme
import com.hermes.mobile.ui.theme.hermesFocusRing
import com.hermes.mobile.ui.theme.hermesSelectedFill
import com.hermes.watch.protocol.SessionSummary
import com.hermes.watch.protocol.TranscriptMessage
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.coroutines.launch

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
    /** Optional Assignment F callbacks with safe defaults for K integration. */
    onSearchQueryChange: ((String) -> Unit)? = null,
    onSelectProject: ((String?) -> Unit)? = null,
    onRetryProjects: (() -> Unit)? = null,
    onToggleArchivedView: (() -> Unit)? = null,
    onOpenDetails: ((SessionSummary) -> Unit)? = null,
    onCloseDetails: (() -> Unit)? = null,
    onShowProjectChats: ((String) -> Unit)? = null,
    onRenameSession: ((sessionId: String, title: String) -> Unit)? = null,
    onSetSessionArchived: ((sessionId: String, archived: Boolean) -> Unit)? = null,
    onDismissMutationState: (() -> Unit)? = null,
    onStartScopedDraft: ((ScopedDraftTarget) -> Unit)? = null,
    reduceMotion: Boolean = false,
    isTurnActive: Boolean = false,
    showSearchAndFilters: Boolean = (onSearchQueryChange != null || onSelectProject != null),
) {
    val roles = HermesTheme.roles
    var renamingSessionId by rememberSaveable { mutableStateOf<String?>(null) }
    val detailsSession = state.detailsSession
    val activeDetailsTarget = detailsSession?.takeIf { it.id == renamingSessionId }

    if (detailsSession != null) {
        val contextInfo = state.projectContextFor(detailsSession.id)
        ChatDetailsDialog(
            session = detailsSession,
            contextInfo = contextInfo,
            profileLabel = profileStatus?.activeProfileName,
            capabilities = state.capabilities,
            mutationState = state.mutationState,
            isTurnActive = isTurnActive,
            isRenaming = activeDetailsTarget != null,
            onShowProjectChats = { projectId ->
                renamingSessionId = null
                onCloseDetails?.invoke()
                (onShowProjectChats ?: onSelectProject)?.invoke(projectId)
            },
            onRenameRequest = { renamingSessionId = detailsSession.id },
            onRenameSave = { newTitle ->
                renamingSessionId = null
                onRenameSession?.invoke(detailsSession.id, newTitle)
            },
            onRenameCancel = { renamingSessionId = null },
            onToggleArchive = { archived -> onSetSessionArchived?.invoke(detailsSession.id, archived) },
            onRefreshHistory = onRefresh,
            onDismiss = {
                renamingSessionId = null
                onCloseDetails?.invoke()
            },
        )
    }

    val selected = state.selectedSession
    if (selected != null && showTranscript) {
        val projectContext = state.projectContextFor(selected.id)
        TranscriptViewerScreen(
            session = selected,
            transcriptState = state.transcriptState ?: TranscriptViewerState.Loading,
            onBack = onCloseTranscript,
            onRetry = onReloadTranscript,
            onContinueInChat = { onContinueInChat(selected) },
            canContinueInChat = canContinueInChat,
            projectContextLabel = if (state.capabilities.listProjects || projectContext.archived) {
                buildString {
                    append(projectContext.displayLabel)
                    if (projectContext.archived) append(" · Archived")
                }
            } else {
                null
            },
            isArchived = projectContext.archived,
            onOpenDetails = onOpenDetails?.let { open -> { open(selected) } },
        )
        return
    }

    val visibleSessions = state.displayedSessions
    val hasAnyLoaded = state.sessions.isNotEmpty() || state.archivedSessions.isNotEmpty()
    val hasDetailsCapableControls = onOpenDetails != null && (
        state.capabilities.listProjects ||
            state.capabilities.renameSession ||
            state.capabilities.archiveSession ||
            state.archivedSessions.isNotEmpty()
        )
    val isFiltering = state.searchQuery.isNotBlank() || !state.selectedProjectId.isNullOrBlank() || state.archivedOnly

    // History sits between the sidebar header and footer, so it shares their ground.
    Surface(
        modifier = Modifier.fillMaxSize(),
        color = roles.sidebar,
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            TopAppBar(
            windowInsets = WindowInsets(0),
            colors = TopAppBarDefaults.topAppBarColors(containerColor = roles.sidebar),
            title = {
                if (profileStatus != null) {
                    ProfileTitle(
                        title = "Recent sessions",
                        status = profileStatus,
                        onSelectProfile = onSelectProfile,
                        onManageProfiles = onManageProfiles,
                    )
                } else {
                    Text(
                        text = "Recent sessions",
                        modifier = Modifier.semantics { heading() },
                    )
                }
            },
            actions = {
                IconButton(
                    onClick = onRefresh,
                    enabled = !state.loading,
                    modifier = Modifier.sizeIn(minWidth = roles.controls.target, minHeight = roles.controls.target),
                ) {
                    Icon(Icons.Filled.Refresh, contentDescription = "Refresh sessions")
                }
            },
        )

        if (showSearchAndFilters && (hasAnyLoaded || state.capabilities.listProjects || state.searchQuery.isNotBlank())) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = roles.spacing.lg, vertical = roles.spacing.xs),
                verticalArrangement = Arrangement.spacedBy(roles.spacing.sm),
            ) {
                if (onSearchQueryChange != null) {
                    SessionSearchBar(
                        query = state.searchQuery,
                        onQueryChange = onSearchQueryChange,
                    )
                }
                if (state.capabilities.listProjects && onSelectProject != null) {
                    ProjectFilterRow(
                        projects = state.projects,
                        selectedProjectId = state.selectedProjectId,
                        projectsLoading = state.projectsLoading,
                        projectsError = state.projectsError,
                        historyOnlyNotice = state.isProjectFilterHistoryOnly,
                        onSelectProject = onSelectProject,
                        onRetryProjects = onRetryProjects ?: onRefresh,
                        reduceMotion = reduceMotion,
                    )
                }
                if (state.lostProjectAccess) {
                    LostProjectAccessNotice(
                        onSwitchToAllProjects = { onSelectProject?.invoke(null) },
                    )
                }
                if (onStartScopedDraft != null && !isTurnActive && state.selectedProjectId != null && !state.lostProjectAccess) {
                    val target = state.newDraftTarget
                    val ctaLabel = if (!target.usesGatewayDefault && !target.projectName.isNullOrBlank()) {
                        "New chat in ${target.projectName}"
                    } else {
                        "New chat (gateway default)"
                    }
                    OutlinedButton(
                        onClick = { onStartScopedDraft(target) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = roles.controls.target)
                            .testTag("project-scoped-new-chat"),
                    ) {
                        Text(ctaLabel, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
                if (state.mutationState !is SessionMutationState.Idle) {
                    MutationStatusBanner(
                        mutationState = state.mutationState,
                        onRefresh = onRefresh,
                        onDismiss = { onDismissMutationState?.invoke() },
                    )
                }
            }
        }

        when {
            state.loading && !hasAnyLoaded -> {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(roles.spacing.sm),
                    ) {
                        if (!reduceMotion) {
                            CircularProgressIndicator()
                        }
                        Text(
                            text = "Loading sessions...",
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.testTag("sessions-loading"),
                        )
                    }
                }
            }
            state.errorMessage != null && !hasAnyLoaded -> {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(roles.spacing.xl),
                    contentAlignment = Alignment.Center,
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(roles.spacing.md),
                    ) {
                        HermesStatusLabel(status = HermesStatusKind.Error, text = "Unavailable")
                        Text(
                            text = "Sessions unavailable",
                            style = MaterialTheme.typography.titleMedium,
                            modifier = Modifier.semantics { heading() },
                        )
                        Text(
                            text = state.errorMessage,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(roles.spacing.sm)) {
                            Button(
                                onClick = onRefresh,
                                modifier = Modifier.heightIn(min = roles.controls.target),
                            ) {
                                Text("Retry")
                            }
                            OutlinedButton(
                                onClick = onOpenSetup,
                                modifier = Modifier.heightIn(min = roles.controls.target),
                            ) {
                                Text("Settings")
                            }
                        }
                    }
                }
            }
            state.projectFilterUnavailable && visibleSessions.isEmpty() -> {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(roles.spacing.xl)
                        .testTag("project-filter-unavailable"),
                    contentAlignment = Alignment.Center,
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(roles.spacing.sm),
                    ) {
                        HermesStatusLabel(status = HermesStatusKind.OnHold, text = "Unavailable")
                        Text(
                            text = "Project history unavailable",
                            style = MaterialTheme.typography.titleMedium,
                            modifier = Modifier.semantics { heading() },
                        )
                        Text(
                            text = state.projectFilterError
                                ?: "This gateway did not offer project session filtering.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        OutlinedButton(
                            onClick = { onSelectProject?.invoke(null) },
                            modifier = Modifier.heightIn(min = roles.controls.target),
                        ) {
                            Text("Show all projects")
                        }
                    }
                }
            }
            !hasAnyLoaded -> {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(roles.spacing.xl),
                    contentAlignment = Alignment.Center,
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(roles.spacing.md),
                    ) {
                        Text(
                            text = "No sessions yet",
                            style = MaterialTheme.typography.titleMedium,
                            modifier = Modifier.semantics { heading() },
                        )
                        Text(
                            text = "Start a conversation in Chat to see your history here.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        OutlinedButton(
                            onClick = onRefresh,
                            modifier = Modifier.heightIn(min = roles.controls.target),
                        ) {
                            Text("Refresh")
                        }
                    }
                }
            }
            else -> {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(
                        horizontal = roles.spacing.lg,
                        vertical = roles.spacing.sm,
                    ),
                    verticalArrangement = Arrangement.spacedBy(roles.spacing.xs),
                ) {
                    item(key = "sessions-source") {
                        HistorySourceBanner(
                            source = state.sessionSource,
                            loading = state.loading || state.projectFilterLoading,
                            errorMessage = state.errorMessage ?: state.projectFilterError,
                            onRetry = onRefresh,
                        )
                    }
                    state.errorMessage?.takeUnless { state.offline }?.let { error ->
                        item(key = "sessions-error") {
                            Text(
                                text = error,
                                style = roles.typography.metadata,
                                color = roles.status.error,
                            )
                        }
                    }
                    state.projectFilterError?.takeIf { !state.projectFilterUnavailable }?.let { error ->
                        item(key = "project-filter-error") {
                            Text(
                                text = error,
                                style = roles.typography.metadata,
                                color = roles.status.error,
                            )
                        }
                    }
                    if (state.projectFilterLoading) {
                        item(key = "project-filter-loading") {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = roles.spacing.xs),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(roles.spacing.sm),
                            ) {
                                if (!reduceMotion) {
                                    CircularProgressIndicator(strokeWidth = 2.dp, modifier = Modifier.size(16.dp))
                                }
                                Text(
                                    text = "Filtering project history...",
                                    style = roles.typography.metadata,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                    if (visibleSessions.isEmpty()) {
                        item(key = "sessions-empty-filtered") {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = roles.spacing.xl)
                                    .testTag("sessions-empty-filtered"),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(roles.spacing.sm),
                            ) {
                                Text(
                                    text = if (state.archivedOnly) {
                                        "No archived chats in this view."
                                    } else {
                                        "No matching chats."
                                    },
                                    style = MaterialTheme.typography.titleSmall,
                                    color = MaterialTheme.colorScheme.onSurface,
                                )
                                if (isFiltering) {
                                    TextButton(
                                        onClick = {
                                            if (state.searchQuery.isNotBlank()) onSearchQueryChange?.invoke("")
                                            if (state.selectedProjectId != null) onSelectProject?.invoke(null)
                                        },
                                        modifier = Modifier.heightIn(min = roles.controls.target),
                                    ) {
                                        Text("Clear filters")
                                    }
                                }
                            }
                        }
                    } else {
                        items(visibleSessions, key = { it.id }, contentType = { "session" }) { session ->
                            val meta = state.sessionMetadata[session.id]
                            val matchedInMessages = session.id in state.searchMatchedInMessages
                            SessionRow(
                                session = session,
                                selected = session.id == selectedSessionId,
                                archived = meta?.archived == true,
                                matchedInMessages = matchedInMessages,
                                showDetailsAction = hasDetailsCapableControls,
                                reduceMotion = reduceMotion,
                                onClick = { onSelectSession(session) },
                                onOpenDetails = { onOpenDetails?.invoke(session) },
                            )
                        }
                    }
                    if (onToggleArchivedView != null && (state.archivedSessions.isNotEmpty() || state.archivedOnly)) {
                        item(key = "local-archive-toggle") {
                            LocalArchiveToggle(
                                archivedOnly = state.archivedOnly,
                                archivedCount = state.archivedSessions.size,
                                onToggle = onToggleArchivedView,
                                modifier = Modifier.padding(top = roles.spacing.sm),
                            )
                        }
                    }
                }
            }
        }
        }
    }
}

@Composable
private fun SessionRow(
    session: SessionSummary,
    selected: Boolean,
    archived: Boolean,
    matchedInMessages: Boolean,
    showDetailsAction: Boolean,
    reduceMotion: Boolean,
    onClick: () -> Unit,
    onOpenDetails: () -> Unit,
) {
    val roles = HermesTheme.roles
    val selectedColors = HermesTheme.selectedItem
    val interactionSource = remember { MutableInteractionSource() }
    val focused by interactionSource.collectIsFocusedAsState()
    val shape = remember(roles.radii.row) { RoundedCornerShape(roles.radii.row) }
    val targetBg = if (selected) selectedColors.container else MaterialTheme.colorScheme.surfaceContainerLow
    val bg by if (reduceMotion) {
        remember(targetBg) { mutableStateOf(targetBg) }
    } else {
        animateColorAsState(
            targetValue = targetBg,
            animationSpec = tween(roles.motion.feedbackMs),
            label = "session-row-bg",
        )
    }
    val formattedEpoch = remember(session.updatedAtEpochMs) {
        session.updatedAtEpochMs?.let(::formatEpoch)
    }
    val titleColor = if (selected) selectedColors.label else MaterialTheme.colorScheme.onSurface
    val supportingColor = if (selected) selectedColors.supporting else MaterialTheme.colorScheme.onSurfaceVariant
    val title = session.title?.takeIf { it.isNotBlank() } ?: "Session ${session.id.take(8)}"
    val previewLine = when {
        matchedInMessages -> "Matched in messages"
        archived -> session.preview?.takeIf { it.isNotBlank() } ?: "Archived on this device"
        else -> session.preview?.takeIf { it.isNotBlank() }
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 66.dp)
            .clip(shape)
            .hermesSelectedFill(selected = selected, fill = bg, shape = shape)
            .hermesFocusRing(focused = focused, color = roles.focusRing, shape = shape)
            .testTag("session-${session.id}")
            .selectable(
                selected = selected,
                interactionSource = interactionSource,
                indication = androidx.compose.foundation.LocalIndication.current,
                role = Role.Button,
                onClick = onClick,
            )
            .padding(
                start = roles.spacing.md,
                end = if (showDetailsAction) roles.spacing.xs else roles.spacing.md,
                top = roles.spacing.md,
                bottom = roles.spacing.md,
            ),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(roles.spacing.md),
    ) {
        Icon(
            imageVector = if (archived) Icons.Filled.Archive else Icons.AutoMirrored.Filled.Chat,
            contentDescription = null,
            tint = supportingColor,
            modifier = Modifier.size(18.dp),
        )
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(roles.spacing.xs),
        ) {
            val scaledText = LocalDensity.current.fontScale >= 1.3f
            if (scaledText) {
                Text(
                    text = title,
                    style = roles.typography.label.copy(fontWeight = FontWeight.SemiBold),
                    color = titleColor,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                formattedEpoch?.let { ts ->
                    Text(
                        text = ts,
                        style = roles.typography.metadata.copy(fontFeatureSettings = "tnum"),
                        color = supportingColor,
                        maxLines = 1,
                    )
                }
            } else {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = title,
                        style = roles.typography.label.copy(fontWeight = FontWeight.SemiBold),
                        color = titleColor,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    formattedEpoch?.let { ts ->
                        Text(
                            text = ts,
                            style = roles.typography.metadata.copy(fontFeatureSettings = "tnum"),
                            color = supportingColor,
                            maxLines = 1,
                            modifier = Modifier.padding(start = roles.spacing.sm),
                        )
                    }
                }
            }
            if (previewLine != null) {
                Text(
                    text = previewLine,
                    style = MaterialTheme.typography.bodySmall,
                    color = supportingColor,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (showDetailsAction) {
            IconButton(
                onClick = onOpenDetails,
                modifier = Modifier
                    .sizeIn(minWidth = roles.controls.target, minHeight = roles.controls.target)
                    .testTag("session-details-${session.id}"),
            ) {
                Icon(
                    imageVector = Icons.Filled.MoreVert,
                    contentDescription = "Chat details for $title",
                    tint = supportingColor,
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
    projectContextLabel: String? = null,
    isArchived: Boolean = false,
    onOpenDetails: (() -> Unit)? = null,
) {
    val roles = HermesTheme.roles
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

    Surface(
        modifier = Modifier.fillMaxSize(),
        color = MaterialTheme.colorScheme.background,
    ) {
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
                IconButton(
                    onClick = onBack,
                    modifier = Modifier.sizeIn(minWidth = roles.controls.target, minHeight = roles.controls.target),
                ) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back to sessions")
                }
            },
            actions = {
                Button(
                    onClick = onContinueInChat,
                    enabled = canContinueInChat && !isArchived,
                    modifier = Modifier
                        .padding(end = roles.spacing.sm)
                        .heightIn(min = roles.controls.target),
                ) {
                    Icon(Icons.AutoMirrored.Filled.Chat, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.size(6.dp))
                    Text("Continue")
                }
            },
        )

        if (!projectContextLabel.isNullOrBlank() && onOpenDetails != null) {
            Surface(
                onClick = onOpenDetails,
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = roles.controls.target)
                    .semantics { contentDescription = "Chat details, $projectContextLabel" }
                    .testTag("transcript-project-context"),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = roles.spacing.lg, vertical = roles.spacing.sm),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(roles.spacing.xs, Alignment.CenterHorizontally),
                ) {
                    Text(
                        text = projectContextLabel,
                        style = roles.typography.label,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Icon(
                        imageVector = Icons.Filled.KeyboardArrowDown,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
        }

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
                        .padding(roles.spacing.xl),
                    contentAlignment = Alignment.Center,
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(roles.spacing.sm),
                    ) {
                        Text("Transcript unavailable", style = MaterialTheme.typography.titleMedium)
                        Text(
                            "This gateway did not return history for this session. You can still continue chatting in it.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Button(
                            onClick = onContinueInChat,
                            enabled = canContinueInChat && !isArchived,
                            modifier = Modifier.heightIn(min = roles.controls.target),
                        ) {
                            Text("Continue in Chat")
                        }
                    }
                }
            }
            is TranscriptViewerState.Error -> {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(roles.spacing.xl),
                    contentAlignment = Alignment.Center,
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(roles.spacing.sm),
                    ) {
                        Text("Could not load transcript", style = MaterialTheme.typography.titleMedium)
                        Text(
                            transcriptState.message,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Button(
                            onClick = onRetry,
                            modifier = Modifier.heightIn(min = roles.controls.target),
                        ) {
                            Text("Retry")
                        }
                    }
                }
            }
            is TranscriptViewerState.Loaded -> {
                if (transcriptState.offline || transcriptState.cached) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = roles.spacing.lg),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        CachedHistoryNotice(offline = transcriptState.offline)
                        if (transcriptState.offline) {
                            Spacer(Modifier.weight(1f))
                            OutlinedButton(
                                onClick = onRetry,
                                modifier = Modifier.heightIn(min = roles.controls.target),
                            ) { Text("Retry") }
                        }
                    }
                }
                if (transcriptState.messages.isEmpty()) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(roles.spacing.xl),
                        contentAlignment = Alignment.Center,
                    ) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(roles.spacing.sm),
                        ) {
                            Text("No messages in this session", style = MaterialTheme.typography.titleMedium)
                            Button(
                                onClick = onContinueInChat,
                                enabled = canContinueInChat && !isArchived,
                                modifier = Modifier.heightIn(min = roles.controls.target),
                            ) {
                                Text("Open in Chat")
                            }
                        }
                    }
                } else {
                    Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                        LazyColumn(
                            modifier = Modifier.fillMaxSize(),
                            contentPadding = PaddingValues(roles.spacing.lg),
                            verticalArrangement = Arrangement.spacedBy(roles.spacing.sm),
                        ) {
                            if (transcriptState.hasOlderMessages) {
                                item(key = "older-note") {
                                    Text(
                                        text = "Showing most recent messages in chronological order.",
                                        style = roles.typography.metadata,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                            itemsIndexed(
                                items = transcriptState.messages,
                                key = { index, _ -> index },
                                contentType = { _, msg -> msg.speaker },
                            ) { _, msg ->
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
}

private val sessionTimeFormatter: DateTimeFormatter =
    DateTimeFormatter.ofPattern("MMM d, HH:mm", Locale.getDefault())

private fun formatEpoch(epochMs: Long): String =
    sessionTimeFormatter.format(Instant.ofEpochMilli(epochMs).atZone(ZoneId.systemDefault()))
