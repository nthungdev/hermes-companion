package com.hermes.mobile.ui.tasks

import android.content.Context
import android.provider.Settings
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.core.tween
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.hermes.mobile.ui.activity.ActivityState
import com.hermes.mobile.ui.activity.RequestKey
import com.hermes.mobile.ui.theme.HermesStatusKind
import com.hermes.mobile.ui.theme.HermesTheme
import com.hermes.mobile.ui.theme.hermesFocusRing
import com.hermes.watch.protocol.ConnectionState

/** Display category for the single-slot in-app alert banner (`view=alert`). */
enum class InAppAlertKind(val label: String) {
    APPROVAL_NEEDED("Approval needed"),
    REPLY_READY("Reply ready"),
    TURN_FAILED("Update failed"),
}

/**
 * Immutable payload for the single-slot in-app alert banner.
 * Tapping an alert routes to the source chat or approval review screen.
 * It never authorizes an approval directly from the banner.
 */
@Immutable
data class InAppAlert(
    val id: String,
    val kind: InAppAlertKind,
    val profileId: String,
    val sessionId: String,
    val sessionTitle: String,
    val requestKey: RequestKey? = null,
    val turnId: String? = null,
    val summary: String? = null,
) {
    val bannerText: String
        get() = "${kind.label} · ${sessionTitle.ifBlank { summary.orEmpty().ifBlank { "Open chat" } }}"
}

/**
 * Checks whether [alert] is still valid to display or open as an actionable approval request.
 * Returns `false` when cancelled, withdrawn, decided on another client, disconnected, HTTP-only,
 * reconciling, or mismatched on profile, session, turn, or request ID.
 */
fun isAlertFresh(
    alert: InAppAlert,
    activityState: ActivityState,
    activeProfileId: String?,
    connectionState: ConnectionState?,
): Boolean {
    if (activeProfileId == null || alert.profileId != activeProfileId) return false
    if (alert.kind != InAppAlertKind.APPROVAL_NEEDED) {
        return true
    }
    val key = alert.requestKey ?: return false
    if (key.profileId != activeProfileId || key.sessionId != alert.sessionId) return false
    val connected = connectionState as? ConnectionState.Connected ?: return false
    if (!connected.approvalsSupported) return false
    val matching = activityState.items.firstOrNull { item ->
        item.profileId == activeProfileId &&
            item.sessionId == alert.sessionId &&
            item.approval?.key == key &&
            (alert.turnId == null || item.turnId == alert.turnId)
    } ?: return false
    val approval = matching.approval ?: return false
    return approval.actionable
}

/**
 * Derives the single-slot in-app alert for an actionable approval outside the currently visible chat.
 * Disabling [inAppAlertsEnabled] suppresses only this banner; foreground service and Android
 * notifications remain unaffected.
 */
fun deriveApprovalAlert(
    activityState: ActivityState,
    activeProfileId: String?,
    connectionState: ConnectionState?,
    inAppAlertsEnabled: Boolean,
    visibleChatSessionId: String? = null,
    dismissedAlertIds: Set<String> = emptySet(),
    sessionMetadata: Map<SessionMetadataKey, TaskSessionMetadata> = emptyMap(),
): InAppAlert? {
    if (!inAppAlertsEnabled || activeProfileId == null) return null
    val connected = connectionState as? ConnectionState.Connected ?: return null
    if (!connected.approvalsSupported) return null

    val candidate = activityState.items
        .asSequence()
        .filter { item ->
            val approval = item.approval ?: return@filter false
            item.profileId == activeProfileId &&
                approval.key.profileId == activeProfileId &&
                approval.key.sessionId == item.sessionId &&
                approval.actionable &&
                (visibleChatSessionId == null || item.sessionId != visibleChatSessionId)
        }
        .sortedByDescending { it.order }
        .firstOrNull()
        ?: return null

    val approval = candidate.approval ?: return null
    val alertId = "approval:${approval.key.profileId}/${approval.key.sessionId}/${approval.key.requestId}"
    if (alertId in dismissedAlertIds) return null

    val title = sessionMetadata[SessionMetadataKey(candidate.profileId, candidate.sessionId)]
        ?.title
        ?.takeIf { it.isNotBlank() }
        ?: approval.summary.ifBlank { approval.toolName }

    return InAppAlert(
        id = alertId,
        kind = InAppAlertKind.APPROVAL_NEEDED,
        profileId = candidate.profileId,
        sessionId = candidate.sessionId,
        sessionTitle = title,
        requestKey = approval.key,
        turnId = candidate.turnId,
        summary = approval.summary,
    )
}

/**
 * Single-slot in-app alert banner matching `design/preview/frames/alert.png`.
 * Suppressed completely when [inAppAlertsEnabled] is false or when [alert] is null.
 * Opening an alert checks freshness via [onOpen] before routing through D's single decision path.
 */
@Composable
fun InAppAlertBanner(
    alert: InAppAlert?,
    onOpen: (InAppAlert) -> Unit,
    onDismiss: (InAppAlert) -> Unit,
    modifier: Modifier = Modifier,
    inAppAlertsEnabled: Boolean = true,
    reduceMotion: Boolean = false,
) {
    val roles = HermesTheme.roles
    val context = LocalContext.current
    val effectiveReduceMotion = reduceMotion || remember(context) { isTasksSystemReduceMotionEnabled(context) }
    val visible = inAppAlertsEnabled && alert != null

    val enter: EnterTransition = if (effectiveReduceMotion) {
        EnterTransition.None
    } else {
        fadeIn(animationSpec = tween(roles.motion.feedbackMs)) +
            expandVertically(animationSpec = tween(roles.motion.feedbackMs))
    }
    val exit: ExitTransition = if (effectiveReduceMotion) {
        ExitTransition.None
    } else {
        fadeOut(animationSpec = tween(roles.motion.feedbackMs)) +
            shrinkVertically(animationSpec = tween(roles.motion.feedbackMs))
    }

    AnimatedVisibility(
        visible = visible,
        enter = enter,
        exit = exit,
        modifier = modifier,
    ) {
        val currentAlert = alert ?: return@AnimatedVisibility
        val dotColor = when (currentAlert.kind) {
            InAppAlertKind.APPROVAL_NEEDED -> roles.status.colorFor(HermesStatusKind.NeedsInput)
            InAppAlertKind.REPLY_READY -> roles.status.colorFor(HermesStatusKind.ReadyForReview)
            InAppAlertKind.TURN_FAILED -> roles.status.colorFor(HermesStatusKind.Error)
        }
        val interactionSource = remember { MutableInteractionSource() }
        val focused by interactionSource.collectIsFocusedAsState()
        val dismissInteraction = remember { MutableInteractionSource() }
        val dismissFocused by dismissInteraction.collectIsFocusedAsState()

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(roles.selectedFill)
                .heightIn(min = roles.controls.target)
                .padding(start = roles.spacing.lg, end = roles.spacing.xs)
                .testTag("in-app-alert-banner"),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(roles.spacing.sm),
        ) {
            Row(
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = roles.controls.target)
                    .hermesFocusRing(
                        focused = focused,
                        color = roles.focusRing,
                        shape = RectangleShape,
                    )
                    .clickable(
                        interactionSource = interactionSource,
                        indication = LocalIndication.current,
                        role = Role.Button,
                        onClickLabel = "Open ${currentAlert.kind.label.lowercase()}",
                        onClick = { onOpen(currentAlert) },
                    )
                    .semantics {
                        liveRegion = LiveRegionMode.Polite
                        contentDescription = "${currentAlert.bannerText}. Open conversation"
                        role = Role.Button
                    }
                    .testTag("in-app-alert-open"),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(roles.spacing.sm),
            ) {
                Box(
                    modifier = Modifier
                        .size(8.dp)
                        .background(dotColor, CircleShape),
                )
                Text(
                    text = currentAlert.bannerText,
                    style = roles.typography.label,
                    color = roles.onSelectedFill,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            IconButton(
                onClick = { onDismiss(currentAlert) },
                interactionSource = dismissInteraction,
                modifier = Modifier
                    .size(roles.controls.target)
                    .hermesFocusRing(
                        focused = dismissFocused,
                        color = roles.focusRing,
                        shape = CircleShape,
                    )
                    .testTag("in-app-alert-dismiss"),
            ) {
                Icon(
                    imageVector = Icons.Rounded.Close,
                    contentDescription = "Dismiss notification",
                    tint = roles.selectedSupporting,
                    modifier = Modifier.size(18.dp),
                )
            }
        }
    }
}

/**
 * Convenience host K can mount above the workspace top bar or chat pane.
 * Re-validates freshness against [activityState], [activeProfileId], and [connectionState]
 * before rendering or routing an alert tap.
 */
@Composable
fun InAppAlertHost(
    alert: InAppAlert?,
    activityState: ActivityState,
    activeProfileId: String?,
    connectionState: ConnectionState?,
    onOpenSession: (profileId: String, sessionId: String) -> Unit,
    onReviewRequest: (profileId: String, sessionId: String, requestId: String) -> Unit,
    onDismiss: (InAppAlert) -> Unit,
    modifier: Modifier = Modifier,
    inAppAlertsEnabled: Boolean = true,
    reduceMotion: Boolean = false,
) {
    val freshAlert = alert?.takeIf {
        isAlertFresh(
            alert = it,
            activityState = activityState,
            activeProfileId = activeProfileId,
            connectionState = connectionState,
        )
    }
    InAppAlertBanner(
        alert = freshAlert,
        inAppAlertsEnabled = inAppAlertsEnabled,
        reduceMotion = reduceMotion,
        onOpen = { tapped ->
            if (!isAlertFresh(tapped, activityState, activeProfileId, connectionState)) {
                onDismiss(tapped)
                return@InAppAlertBanner
            }
            val requestKey = tapped.requestKey
            if (tapped.kind == InAppAlertKind.APPROVAL_NEEDED && requestKey != null) {
                onReviewRequest(requestKey.profileId, requestKey.sessionId, requestKey.requestId)
            } else {
                onOpenSession(tapped.profileId, tapped.sessionId)
            }
        },
        onDismiss = onDismiss,
        modifier = modifier,
    )
}

internal fun isTasksSystemReduceMotionEnabled(context: Context): Boolean =
    runCatching {
        Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
    }.getOrDefault(false)
