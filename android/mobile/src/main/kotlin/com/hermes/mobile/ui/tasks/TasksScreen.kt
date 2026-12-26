package com.hermes.mobile.ui.tasks

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.core.tween
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.hermes.mobile.ui.activity.ActivityState
import com.hermes.mobile.ui.activity.DecisionBlock
import com.hermes.mobile.ui.activity.DecisionResult
import com.hermes.mobile.ui.activity.ObservedApproval
import com.hermes.mobile.ui.activity.PhoneActivity
import com.hermes.mobile.ui.activity.RequestKey
import com.hermes.mobile.ui.activity.RequestStatus
import com.hermes.mobile.ui.activity.ToolOutcome
import com.hermes.mobile.ui.chat.DECLINE_ONLY_NOTE
import com.hermes.mobile.ui.activity.UnavailableReason
import com.hermes.mobile.ui.adaptive.ReadableWidth
import com.hermes.mobile.ui.adaptive.readableWidth
import com.hermes.mobile.ui.theme.HermesRoles
import com.hermes.mobile.ui.theme.HermesStatusKind
import com.hermes.mobile.ui.theme.HermesStatusLabel
import com.hermes.mobile.ui.theme.HermesTheme
import com.hermes.mobile.ui.theme.hermesFocusRing
import com.hermes.watch.protocol.ApprovalDecision
import com.hermes.watch.protocol.ConnectionState
import com.hermes.watch.protocol.TransportMode
import kotlinx.coroutines.launch

/**
 * Convenience route connecting [TasksScreen] directly to D's [PhoneActivity] or an [ActivityFeed].
 * Safe optional defaults allow Assignment K to drop this into `HermesMobileRoot`'s `tasksContent` slot.
 */
@Composable
fun TasksRoute(
    activity: PhoneActivity,
    activeProfileId: String?,
    modifier: Modifier = Modifier,
    profileLabel: String? = null,
    loadState: TasksLoadState = TasksLoadState.READY,
    errorMessage: String? = null,
    unavailableMessage: String? = null,
    connectionState: ConnectionState? = null,
    onRetry: (() -> Unit)? = null,
    onOpenSession: (profileId: String, sessionId: String) -> Unit = { _, _ -> },
    onReviewRequest: (profileId: String, sessionId: String, requestId: String) -> Unit = { _, _, _ -> },
    routinesContent: (@Composable () -> Unit)? = null,
    inAppAlertsEnabled: Boolean = true,
    activeAlert: InAppAlert? = null,
    onOpenAlert: ((InAppAlert) -> Unit)? = null,
    onDismissAlert: ((InAppAlert) -> Unit)? = null,
    reduceMotion: Boolean = false,
) {
    val activityState by activity.state.collectAsStateWithLifecycle()
    val metadata = if (activity is ActivityFeed) {
        val value by activity.sessionMetadata.collectAsStateWithLifecycle()
        value
    } else {
        emptyMap()
    }
    TasksScreen(
        activityState = activityState,
        activeProfileId = activeProfileId,
        modifier = modifier,
        profileLabel = profileLabel,
        loadState = loadState,
        errorMessage = errorMessage,
        unavailableMessage = unavailableMessage,
        connectionState = connectionState,
        sessionMetadata = metadata,
        onRetry = onRetry,
        onOpenSession = onOpenSession,
        onReviewRequest = onReviewRequest,
        onDecide = activity::decide,
        routinesContent = routinesContent,
        inAppAlertsEnabled = inAppAlertsEnabled,
        activeAlert = activeAlert,
        onOpenAlert = onOpenAlert,
        onDismissAlert = onDismissAlert,
        reduceMotion = reduceMotion,
    )
}

/**
 * Tasks screen displaying client-observed activity for the selected gateway.
 *
 * Groups rows strictly in order: Needs input, Working, Ready for review, On hold.
 * Never claims to list every background job or every device's approvals.
 * When [onDecide] is supplied, tapping an approval opens an in-place review dialog backed by the
 * live [activityState] and routes decisions exclusively through [onDecide].
 */
@Composable
fun TasksScreen(
    activityState: ActivityState,
    activeProfileId: String?,
    modifier: Modifier = Modifier,
    profileLabel: String? = null,
    loadState: TasksLoadState = TasksLoadState.READY,
    errorMessage: String? = null,
    unavailableMessage: String? = null,
    connectionState: ConnectionState? = null,
    sessionMetadata: Map<SessionMetadataKey, TaskSessionMetadata> = emptyMap(),
    onRetry: (() -> Unit)? = null,
    onOpenSession: (profileId: String, sessionId: String) -> Unit = { _, _ -> },
    onReviewRequest: (profileId: String, sessionId: String, requestId: String) -> Unit = { _, _, _ -> },
    onDecide: (suspend (RequestKey, ApprovalDecision) -> DecisionResult)? = null,
    routinesContent: (@Composable () -> Unit)? = null,
    inAppAlertsEnabled: Boolean = true,
    activeAlert: InAppAlert? = null,
    onOpenAlert: ((InAppAlert) -> Unit)? = null,
    onDismissAlert: ((InAppAlert) -> Unit)? = null,
    reduceMotion: Boolean = false,
) {
    val roles = HermesTheme.roles
    val context = LocalContext.current
    val effectiveReduceMotion = reduceMotion || remember(context) { isTasksSystemReduceMotionEnabled(context) }
    val groups = remember(activityState, activeProfileId, sessionMetadata) {
        buildTaskGroups(
            state = activityState,
            activeProfileId = activeProfileId,
            metadata = sessionMetadata,
        )
    }
    val actionableCount = remember(activityState, activeProfileId) {
        actionableBadgeCount(activityState, activeProfileId)
    }

    var reviewedKey by rememberSaveable { mutableStateOf<List<String>?>(null) }
    var decisionNotice by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()

    val freshAlert = remember(activeAlert, activityState, activeProfileId, connectionState, inAppAlertsEnabled) {
        if (!inAppAlertsEnabled) null else activeAlert?.takeIf {
            isAlertFresh(it, activityState, activeProfileId, connectionState)
        }
    }

    // Clear any open review dialog when switching profiles.
    val reviewedRequestKey = reviewedKey
        ?.takeIf { it.size == 3 && (activeProfileId == null || it[0] == activeProfileId) }
        ?.let { RequestKey(it[0], it[1], it[2]) }
    val reviewedActivity = reviewedRequestKey?.let { key ->
        activityState.items.firstOrNull { it.approval?.key == key }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(roles.background)
            .testTag("tasks-screen"),
    ) {
        InAppAlertBanner(
            alert = freshAlert,
            inAppAlertsEnabled = inAppAlertsEnabled,
            reduceMotion = effectiveReduceMotion,
            onOpen = { tapped ->
                if (!isAlertFresh(tapped, activityState, activeProfileId, connectionState)) {
                    onDismissAlert?.invoke(tapped)
                    return@InAppAlertBanner
                }
                if (onOpenAlert != null) {
                    onOpenAlert(tapped)
                } else {
                    val key = tapped.requestKey
                    if (tapped.kind == InAppAlertKind.APPROVAL_NEEDED && key != null) {
                        if (onDecide != null) {
                            decisionNotice = null
                            reviewedKey = listOf(key.profileId, key.sessionId, key.requestId)
                        } else {
                            onReviewRequest(key.profileId, key.sessionId, key.requestId)
                        }
                    } else {
                        onOpenSession(tapped.profileId, tapped.sessionId)
                    }
                }
            },
            onDismiss = { dismissed -> onDismissAlert?.invoke(dismissed) },
        )

        LazyColumn(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .readableWidth(ReadableWidth.Form)
                .testTag("tasks-list"),
            contentPadding = PaddingValues(
                horizontal = roles.spacing.xl,
                vertical = roles.spacing.xl,
            ),
            verticalArrangement = Arrangement.spacedBy(roles.spacing.xs),
        ) {
            item(key = "header") {
                TasksHeader(
                    profileLabel = profileLabel,
                    actionableCount = actionableCount,
                    connectionState = connectionState,
                    roles = roles,
                )
            }

            when (loadState) {
                TasksLoadState.LOADING -> item(key = "loading") {
                    TasksLoadingCard(roles = roles, reduceMotion = effectiveReduceMotion)
                }
                TasksLoadState.ERROR -> item(key = "error") {
                    TasksMessageCard(
                        statusKind = HermesStatusKind.Error,
                        statusText = "Error",
                        title = "Could not load task activity",
                        body = errorMessage?.takeIf { it.isNotBlank() }
                            ?: "Check your gateway connection and try again.",
                        actionLabel = if (onRetry != null) "Retry" else null,
                        onAction = onRetry,
                        roles = roles,
                        tag = "tasks-error-state",
                    )
                }
                TasksLoadState.UNAVAILABLE -> item(key = "unavailable") {
                    TasksMessageCard(
                        statusKind = HermesStatusKind.OnHold,
                        statusText = "Unavailable",
                        title = "Task activity unavailable",
                        body = unavailableMessage?.takeIf { it.isNotBlank() }
                            ?: "Connect a gateway profile to observe turns and approval requests.",
                        actionLabel = if (onRetry != null) "Retry" else null,
                        onAction = onRetry,
                        roles = roles,
                        tag = "tasks-unavailable-state",
                    )
                }
                TasksLoadState.READY -> if (groups.isEmpty()) {
                    item(key = "empty") {
                        TasksMessageCard(
                            statusKind = HermesStatusKind.OnHold,
                            statusText = "Quiet",
                            title = "No active tasks observed",
                            body = "Activity seen by this device for the selected gateway appears here.",
                            actionLabel = null,
                            onAction = null,
                            roles = roles,
                            tag = "tasks-empty-state",
                        )
                    }
                } else {
                    groups.forEach { group ->
                        item(key = "group-${group.category.name}") {
                            Spacer(modifier = Modifier.height(roles.spacing.lg))
                            HermesStatusLabel(
                                status = group.statusKind,
                                text = "${group.label} · ${group.items.size}",
                                roles = roles,
                                modifier = Modifier
                                    .semantics { heading() }
                                    .padding(bottom = roles.spacing.xs)
                                    .testTag("tasks-group-${group.category.name}"),
                            )
                        }
                        items(
                            items = group.items,
                            key = { "row-${it.activity.id}" },
                        ) { row ->
                            TaskActivityRow(
                                row = row,
                                roles = roles,
                                onClick = {
                                    val approval = row.activity.approval
                                    if (approval != null) {
                                        if (onDecide != null) {
                                            decisionNotice = null
                                            reviewedKey = listOf(
                                                approval.key.profileId,
                                                approval.key.sessionId,
                                                approval.key.requestId,
                                            )
                                        } else {
                                            onReviewRequest(
                                                approval.key.profileId,
                                                approval.key.sessionId,
                                                approval.key.requestId,
                                            )
                                        }
                                    } else {
                                        onOpenSession(row.activity.profileId, row.activity.sessionId)
                                    }
                                },
                            )
                            HorizontalDivider(color = roles.separator)
                        }
                    }
                }
            }

            if (routinesContent != null) {
                item(key = "routines-slot") {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = roles.spacing.xl)
                            .testTag("tasks-routines-slot"),
                        verticalArrangement = Arrangement.spacedBy(roles.spacing.md),
                    ) {
                        Text(
                            text = "Routines",
                            style = roles.typography.title,
                            color = roles.text,
                            modifier = Modifier.semantics { heading() },
                        )
                        routinesContent()
                    }
                }
            }
        }
    }

    if (reviewedRequestKey != null && onDecide != null) {
        TaskApprovalReviewDialog(
            requestKey = reviewedRequestKey,
            approval = reviewedActivity?.approval,
            toolOutcome = reviewedActivity?.toolOutcome ?: ToolOutcome.NONE,
            notice = decisionNotice,
            roles = roles,
            reduceMotion = effectiveReduceMotion,
            onDecide = { decision ->
                scope.launch {
                    val result = onDecide(reviewedRequestKey, decision)
                    decisionNotice = when (result) {
                        DecisionResult.Sent -> "Decision sent. Waiting for tool result."
                        DecisionResult.AlreadyResolved -> "Already resolved. No new decision was sent."
                        DecisionResult.Stale -> "This request is no longer current."
                        is DecisionResult.Unavailable -> when (result.reason) {
                            UnavailableReason.OFFLINE -> "Disconnected. Reconnect before answering."
                            UnavailableReason.HTTP_ONLY -> "Read-only connection. Approvals are unavailable over HTTP."
                            UnavailableReason.SEND_FAILED -> result.message ?: "Could not send decision."
                        }
                    }
                }
            },
            onOpenChat = {
                reviewedKey = null
                decisionNotice = null
                onReviewRequest(
                    reviewedRequestKey.profileId,
                    reviewedRequestKey.sessionId,
                    reviewedRequestKey.requestId,
                )
            },
            onDismiss = {
                reviewedKey = null
                decisionNotice = null
            },
        )
    }
}

@Composable
private fun TasksHeader(
    profileLabel: String?,
    actionableCount: Int,
    connectionState: ConnectionState?,
    roles: HermesRoles,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = roles.spacing.sm),
        verticalArrangement = Arrangement.spacedBy(roles.spacing.xs),
    ) {
        if (!profileLabel.isNullOrBlank()) {
            Text(
                text = profileLabel.uppercase(),
                style = roles.typography.metadata,
                color = roles.secondary,
                modifier = Modifier.testTag("tasks-profile-label"),
            )
        }
        Text(
            text = "Task activity",
            style = roles.typography.greeting,
            color = roles.text,
            modifier = Modifier
                .semantics { heading() }
                .testTag("tasks-heading"),
        )
        Text(
            text = buildScopeSummary(actionableCount),
            style = roles.typography.label,
            color = roles.secondary,
            modifier = Modifier.testTag("tasks-scope-summary"),
        )
        val connectionNote = connectionBannerText(connectionState)
        if (connectionNote != null) {
            Spacer(modifier = Modifier.height(roles.spacing.sm))
            Surface(
                color = roles.panel,
                shape = RoundedCornerShape(roles.radii.row),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("tasks-connection-note"),
            ) {
                Text(
                    text = connectionNote,
                    style = roles.typography.label,
                    color = roles.status.colorFor(HermesStatusKind.OnHold),
                    modifier = Modifier.padding(horizontal = roles.spacing.md, vertical = roles.spacing.sm),
                )
            }
        }
    }
}

private fun buildScopeSummary(actionableCount: Int): String {
    val countLabel = when (actionableCount) {
        0 -> "No actionable requests"
        1 -> "1 actionable request"
        else -> "$actionableCount actionable requests"
    }
    return "$countLabel · Observed by this device"
}

private fun connectionBannerText(connectionState: ConnectionState?): String? = when (connectionState) {
    null -> null
    is ConnectionState.Connected -> if (connectionState.mode == TransportMode.HTTP_SSE || !connectionState.approvalsSupported) {
        "Read-only connection. Approvals are unavailable until WebSocket RPC reconnects."
    } else {
        null
    }
    ConnectionState.Disconnected, is ConnectionState.Failed ->
        "Offline. Approval actions are paused until you reconnect."
    ConnectionState.Connecting, is ConnectionState.Reconnecting ->
        "Reconnecting. Checking open requests before enabling actions."
}

@Composable
private fun TaskActivityRow(
    row: TaskRowItem,
    roles: HermesRoles,
    onClick: () -> Unit,
) {
    val interactionSource = remember { MutableInteractionSource() }
    val focused by interactionSource.collectIsFocusedAsState()
    val a11yLabel = "${row.title}. ${row.statusLabel}. ${row.subtitle}"
    val shape = RoundedCornerShape(roles.radii.row)

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = roles.controls.target)
            .hermesFocusRing(focused = focused, color = roles.focusRing, shape = shape)
            .clickable(
                interactionSource = interactionSource,
                indication = LocalIndication.current,
                role = Role.Button,
                onClickLabel = if (row.activity.approval != null) "Review request" else "Open chat",
                onClick = onClick,
            )
            .padding(vertical = roles.spacing.md)
            .semantics(mergeDescendants = true) {
                contentDescription = a11yLabel
            }
            .testTag("task-row-${row.activity.id}"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(roles.spacing.md),
    ) {
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(roles.spacing.xs),
        ) {
            Text(
                text = row.title,
                style = roles.typography.body.copy(fontWeight = FontWeight.SemiBold),
                color = roles.text,
            )
            Text(
                text = row.subtitle,
                style = roles.typography.label.copy(fontWeight = FontWeight.Normal),
                color = roles.secondary,
            )
        }
        Icon(
            imageVector = Icons.AutoMirrored.Rounded.ArrowForward,
            contentDescription = null,
            tint = if (row.isActionableApproval) {
                roles.status.colorFor(HermesStatusKind.NeedsInput)
            } else {
                roles.secondary
            },
            modifier = Modifier.size(20.dp),
        )
    }
}

@Composable
internal fun TasksLoadingCard(
    roles: HermesRoles,
    reduceMotion: Boolean,
    title: String = "Loading task activity",
    body: String = "Syncing turns and open requests observed by this device.",
    tag: String = "tasks-loading-state",
) {
    Surface(
        color = roles.panel,
        shape = RoundedCornerShape(roles.radii.panel),
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = roles.spacing.lg)
            .semantics { liveRegion = LiveRegionMode.Polite }
            .testTag(tag),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(roles.spacing.lg),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(roles.spacing.md),
        ) {
            if (!reduceMotion) {
                CircularProgressIndicator(
                    modifier = Modifier.size(20.dp),
                    color = roles.action,
                    strokeWidth = 2.dp,
                )
            }
            Column(verticalArrangement = Arrangement.spacedBy(roles.spacing.xs)) {
                Text(
                    text = title,
                    style = roles.typography.body.copy(fontWeight = FontWeight.Medium),
                    color = roles.text,
                )
                Text(
                    text = body,
                    style = roles.typography.label.copy(fontWeight = FontWeight.Normal),
                    color = roles.secondary,
                )
            }
        }
    }
}

@Composable
internal fun TasksMessageCard(
    statusKind: HermesStatusKind,
    statusText: String,
    title: String,
    body: String,
    actionLabel: String?,
    onAction: (() -> Unit)?,
    roles: HermesRoles,
    tag: String,
) {
    Surface(
        color = roles.panel,
        shape = RoundedCornerShape(roles.radii.panel),
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = roles.spacing.lg)
            .testTag(tag),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(roles.spacing.lg),
            verticalArrangement = Arrangement.spacedBy(roles.spacing.sm),
        ) {
            HermesStatusLabel(status = statusKind, text = statusText, roles = roles)
            Text(
                text = title,
                style = roles.typography.body.copy(fontWeight = FontWeight.SemiBold),
                color = roles.text,
            )
            Text(
                text = body,
                style = roles.typography.label.copy(fontWeight = FontWeight.Normal),
                color = roles.secondary,
            )
            if (actionLabel != null && onAction != null) {
                Button(
                    onClick = onAction,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = roles.action,
                        contentColor = roles.onAction,
                    ),
                    modifier = Modifier
                        .heightIn(min = roles.controls.target)
                        .testTag("$tag-action"),
                ) {
                    Text(text = actionLabel, style = roles.typography.label)
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TaskApprovalReviewDialog(
    requestKey: RequestKey,
    approval: ObservedApproval?,
    toolOutcome: ToolOutcome,
    notice: String?,
    roles: HermesRoles,
    reduceMotion: Boolean,
    onDecide: (ApprovalDecision) -> Unit,
    onOpenChat: () -> Unit,
    onDismiss: () -> Unit,
) {
    var detailsExpanded by rememberSaveable(requestKey) { mutableStateOf(false) }
    val statusKind = when {
        approval == null -> HermesStatusKind.OnHold
        approval.status == RequestStatus.OPEN && approval.block != null -> HermesStatusKind.OnHold
        approval.status == RequestStatus.OPEN && approval.sending -> HermesStatusKind.Working
        approval.status == RequestStatus.OPEN -> HermesStatusKind.NeedsInput
        approval.status == RequestStatus.DECIDED && approval.decision == ApprovalDecision.DECLINE -> HermesStatusKind.OnHold
        approval.status == RequestStatus.DECIDED && toolOutcome == ToolOutcome.SUCCEEDED -> HermesStatusKind.ReadyForReview
        approval.status == RequestStatus.DECIDED && toolOutcome in setOf(ToolOutcome.FAILED, ToolOutcome.UNKNOWN) ->
            HermesStatusKind.Error
        approval.status == RequestStatus.DECIDED -> HermesStatusKind.Working
        else -> HermesStatusKind.OnHold
    }
    val statusLabel = when {
        approval == null -> "No longer current"
        approval.status == RequestStatus.OPEN && approval.block == DecisionBlock.OFFLINE -> "Disconnected"
        approval.status == RequestStatus.OPEN && approval.block == DecisionBlock.HTTP_ONLY -> "Read-only (HTTP)"
        approval.status == RequestStatus.OPEN && approval.block == DecisionBlock.RECONCILING -> "Checking state"
        approval.status == RequestStatus.OPEN && approval.sending -> "Sending decision"
        approval.status == RequestStatus.OPEN -> "Needs input"
        approval.status == RequestStatus.DECIDED && approval.decision == ApprovalDecision.ALLOW_ONCE -> "Allowed once"
        approval.status == RequestStatus.DECIDED && approval.decision == ApprovalDecision.ALWAYS_ALLOW_SESSION -> "Always allowed"
        approval.status == RequestStatus.DECIDED && approval.decision == ApprovalDecision.DECLINE -> "Declined"
        approval.status == RequestStatus.WITHDRAWN -> "Withdrawn"
        approval.status == RequestStatus.CANCELLED -> "Cancelled"
        else -> "Resolved"
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = roles.panel,
        titleContentColor = roles.text,
        textContentColor = roles.text,
        modifier = Modifier.testTag("task-approval-dialog"),
        title = {
            Column(verticalArrangement = Arrangement.spacedBy(roles.spacing.xs)) {
                HermesStatusLabel(status = statusKind, text = statusLabel, roles = roles)
                Text(
                    text = approval?.summary?.ifBlank { approval.toolName } ?: "Approval unavailable",
                    style = roles.typography.title,
                    color = roles.text,
                )
            }
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(roles.spacing.sm),
            ) {
                if (approval == null) {
                    Text(
                        text = "This request is no longer active for the selected profile or connection. No action can be authorized from here.",
                        style = roles.typography.label.copy(fontWeight = FontWeight.Normal),
                        color = roles.secondary,
                    )
                } else {
                    Text(
                        text = approval.toolName,
                        style = roles.typography.metadata,
                        color = roles.secondary,
                    )
                    Text(
                        text = "Request ${approval.key.requestId}",
                        style = roles.typography.code,
                        color = roles.secondary,
                    )
                    val outcomeNote = reviewOutcomeNote(approval, toolOutcome)
                    if (outcomeNote != null) {
                        Text(
                            text = outcomeNote,
                            style = roles.typography.label.copy(fontWeight = FontWeight.Normal),
                            color = if (toolOutcome == ToolOutcome.FAILED || toolOutcome == ToolOutcome.UNKNOWN) {
                                roles.status.colorFor(HermesStatusKind.Error)
                            } else {
                                roles.secondary
                            },
                            modifier = Modifier.testTag("task-approval-outcome-note"),
                        )
                    }
                    TextButton(
                        onClick = { detailsExpanded = !detailsExpanded },
                        modifier = Modifier
                            .heightIn(min = roles.controls.target)
                            .testTag("task-approval-toggle-details"),
                    ) {
                        Text(text = "Request details", style = roles.typography.label, color = roles.secondary)
                        Icon(
                            imageVector = if (detailsExpanded) Icons.Rounded.KeyboardArrowUp else Icons.Rounded.KeyboardArrowDown,
                            contentDescription = null,
                            tint = roles.secondary,
                        )
                    }
                    val enter: EnterTransition = if (reduceMotion) {
                        EnterTransition.None
                    } else {
                        fadeIn(animationSpec = tween(roles.motion.feedbackMs))
                    }
                    val exit: ExitTransition = if (reduceMotion) {
                        ExitTransition.None
                    } else {
                        fadeOut(animationSpec = tween(roles.motion.feedbackMs))
                    }
                    AnimatedVisibility(visible = detailsExpanded, enter = enter, exit = exit) {
                        Surface(
                            color = roles.background,
                            shape = RoundedCornerShape(roles.radii.small),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("task-approval-raw-args"),
                        ) {
                            Text(
                                text = approval.argumentsJson.ifBlank { "{}" },
                                style = roles.typography.code,
                                color = roles.text,
                                modifier = Modifier
                                    .horizontalScroll(rememberScrollState())
                                    .padding(roles.spacing.md),
                            )
                        }
                    }
                }
                if (!notice.isNullOrBlank()) {
                    Text(
                        text = notice,
                        style = roles.typography.label,
                        color = roles.secondary,
                        modifier = Modifier
                            .semantics { liveRegion = LiveRegionMode.Polite }
                            .testTag("task-approval-notice"),
                    )
                }
            }
        },
        confirmButton = {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(roles.spacing.sm),
                verticalArrangement = Arrangement.spacedBy(roles.spacing.xs),
            ) {
                if (approval?.actionable == true) {
                    OutlinedButton(
                        onClick = { onDecide(ApprovalDecision.DECLINE) },
                        modifier = Modifier
                            .heightIn(min = roles.controls.target)
                            .testTag("task-approval-decline"),
                    ) {
                        Text(text = "Decline", style = roles.typography.label)
                    }
                    if (ApprovalDecision.ALLOW_ONCE in approval.decisions) {
                        Button(
                            onClick = { onDecide(ApprovalDecision.ALLOW_ONCE) },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = roles.action,
                                contentColor = roles.onAction,
                            ),
                            modifier = Modifier
                                .heightIn(min = roles.controls.target)
                                .testTag("task-approval-allow-once"),
                        ) {
                            Text(text = "Allow once", style = roles.typography.label)
                        }
                    }
                }
                TextButton(
                    onClick = onOpenChat,
                    modifier = Modifier
                        .heightIn(min = roles.controls.target)
                        .testTag("task-approval-open-chat"),
                ) {
                    Text(text = "Open chat", style = roles.typography.label, color = roles.secondary)
                }
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier
                    .heightIn(min = roles.controls.target)
                    .testTag("task-approval-close"),
            ) {
                Text(text = "Close", style = roles.typography.label, color = roles.secondary)
            }
        },
    )
}

private fun reviewOutcomeNote(approval: ObservedApproval, outcome: ToolOutcome): String? = when {
    approval.status == RequestStatus.OPEN && approval.block == DecisionBlock.OFFLINE ->
        "Reconnect before answering this request."
    approval.status == RequestStatus.OPEN && approval.block == DecisionBlock.HTTP_ONLY ->
        "Read-only in HTTP mode. Connect over WebSocket RPC to answer."
    approval.status == RequestStatus.OPEN && approval.block == DecisionBlock.RECONCILING ->
        "Waiting for the gateway to confirm whether this request is still open."
    approval.status == RequestStatus.OPEN && ApprovalDecision.ALLOW_ONCE !in approval.decisions -> DECLINE_ONLY_NOTE
    approval.status == RequestStatus.WITHDRAWN ->
        "Withdrawn without a decision from this device. Retained for inspection."
    approval.status == RequestStatus.CANCELLED ->
        "The turn ended before a decision was submitted."
    approval.status == RequestStatus.DECIDED && approval.decision != ApprovalDecision.DECLINE -> when (outcome) {
        ToolOutcome.SUCCEEDED -> "Tool execution confirmed."
        ToolOutcome.FAILED -> "Tool failed after permission was granted."
        ToolOutcome.UNKNOWN -> "Result unknown. Check history before retrying."
        ToolOutcome.NONE -> "Permission recorded. Waiting for tool result."
    }
    else -> null
}
