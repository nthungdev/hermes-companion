package com.hermes.watch.ui.home

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Settings
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.wear.compose.material3.Button
import androidx.wear.compose.material3.ButtonDefaults
import androidx.wear.compose.material3.FilledTonalButton
import androidx.wear.compose.material3.Icon
import androidx.wear.compose.material3.OutlinedButton
import androidx.wear.compose.material3.Text
import androidx.wear.compose.material3.lazy.transformedHeight
import com.hermes.watch.R
import com.hermes.watch.ui.common.ConnectionBadge
import com.hermes.watch.ui.common.ScreenList
import com.hermes.watch.ui.common.rememberSurfaceTransformation
import com.hermes.watch.ui.common.roundSafeItem
import com.hermes.watch.ui.common.widened
import com.hermes.watch.ui.theme.HermesPortrait
import com.hermes.watch.ui.theme.HermesStatusKind
import com.hermes.watch.ui.theme.HermesStatusLabel
import com.hermes.watch.ui.theme.HermesTheme

object HomeTags {
    const val STATUS = "home_status"
    const val STATUS_PILL = "home_status_pill"
    const val GREETING = "home_greeting"
    const val PORTRAIT = "home_portrait"
    const val NEW_SESSION = "home_new_session"
    const val PROMPTS = "home_prompts"
    const val REQUEST_ACTION = "home_request_action"
    const val RECENT = "home_recent"
    const val SETTINGS = "home_settings"
}

/**
 * Watch home (`view=wrist`). Stays dark using Assignment A's [HermesTheme.roles].
 * Starts with the Hermes greeting, Speak, Quick prompts, and a pending request or
 * recent decision when present. Keeps standalone Recent sessions and Settings reachable.
 */
@Composable
fun HomeScreen(
    state: HomeUiState,
    onNewSession: () -> Unit,
    onRecentSessions: () -> Unit,
    onQuickPrompts: () -> Unit,
    onSettings: () -> Unit,
    onStatusClick: () -> Unit,
    onReviewRequest: (sessionId: String?) -> Unit = {},
) {
    val roles = HermesTheme.roles
    val buttonPadding = ButtonDefaults.ContentPadding.widened(roles.spacing.xs)
    ScreenList { spec ->
        item(key = "status", contentType = "status") {
            StatusChip(state.badge, onStatusClick)
        }
        item(key = "greeting", contentType = "greeting") {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(roles.spacing.xs),
                modifier = Modifier.roundSafeItem(this, spec),
            ) {
                HermesPortrait(
                    faded = true,
                    contentDescription = null,
                    modifier = Modifier
                        .size(44.dp)
                        .testTag(HomeTags.PORTRAIT),
                )
                Text(
                    text = "How can I help?",
                    style = roles.typography.reading.copy(fontWeight = FontWeight.SemiBold),
                    color = roles.text,
                    textAlign = TextAlign.Center,
                    maxLines = 2,
                    modifier = Modifier
                        .semantics { heading() }
                        .testTag(HomeTags.GREETING),
                )
            }
        }
        item(key = "new_session", contentType = "button") {
            Button(
                onClick = onNewSession,
                colors = ButtonDefaults.buttonColors(
                    containerColor = roles.action,
                    contentColor = roles.onAction,
                    iconColor = roles.onAction,
                ),
                contentPadding = buttonPadding,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = roles.controls.primary)
                    .transformedHeight(this, spec)
                    .testTag(HomeTags.NEW_SESSION),
                transformation = rememberSurfaceTransformation(spec),
                icon = { Icon(painterResource(R.drawable.ic_mic), contentDescription = null) },
                label = {
                    Text(
                        "Speak",
                        style = roles.typography.label.copy(fontWeight = FontWeight.SemiBold),
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
            )
        }
        item(key = "prompts", contentType = "tonal_button") {
            FilledTonalButton(
                onClick = onQuickPrompts,
                colors = ButtonDefaults.filledTonalButtonColors(
                    containerColor = roles.panel,
                    contentColor = roles.text,
                    iconColor = roles.secondary,
                ),
                contentPadding = buttonPadding,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = roles.controls.primary)
                    .transformedHeight(this, spec)
                    .testTag(HomeTags.PROMPTS),
                transformation = rememberSurfaceTransformation(spec),
                icon = { Icon(Icons.Filled.Edit, contentDescription = null) },
                label = {
                    Text(
                        "Quick prompts",
                        style = roles.typography.label,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
            )
        }
        state.requestSummary?.let { summary ->
            item(key = "request_summary", contentType = "tonal_button") {
                val (statusKind, statusLabel, actionLabel) = when (summary) {
                    is HomeRequestSummary.Pending -> Triple(
                        if (summary.actionable) HermesStatusKind.NeedsInput else HermesStatusKind.OnHold,
                        if (summary.actionable) "Needs input" else "Read only",
                        "Review request",
                    )
                    is HomeRequestSummary.Resolved -> Triple(
                        summary.outcome.statusKind,
                        summary.outcome.badgeLabel,
                        "View decision",
                    )
                }
                FilledTonalButton(
                    onClick = { onReviewRequest(summary.sessionId) },
                    colors = ButtonDefaults.filledTonalButtonColors(
                        containerColor = roles.panel,
                        contentColor = roles.text,
                        iconColor = roles.status.colorFor(statusKind),
                    ),
                    contentPadding = buttonPadding,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = roles.controls.primary)
                        .transformedHeight(this, spec)
                        .testTag(HomeTags.REQUEST_ACTION),
                    transformation = rememberSurfaceTransformation(spec),
                    icon = { Icon(Icons.Filled.Info, contentDescription = null) },
                    secondaryLabel = {
                        HermesStatusLabel(status = statusKind, text = statusLabel)
                    },
                    label = {
                        Text(
                            actionLabel,
                            style = roles.typography.label,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    },
                )
            }
        }
        item(key = "recent", contentType = "tonal_button") {
            FilledTonalButton(
                onClick = onRecentSessions,
                colors = ButtonDefaults.filledTonalButtonColors(
                    containerColor = roles.panel,
                    contentColor = roles.text,
                    iconColor = roles.secondary,
                ),
                contentPadding = buttonPadding,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = roles.controls.primary)
                    .transformedHeight(this, spec)
                    .testTag(HomeTags.RECENT),
                transformation = rememberSurfaceTransformation(spec),
                icon = { Icon(Icons.AutoMirrored.Filled.List, contentDescription = null) },
                label = {
                    Text(
                        "Recent sessions",
                        style = roles.typography.label,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
            )
        }
        item(key = "settings", contentType = "outlined_button") {
            OutlinedButton(
                onClick = onSettings,
                contentPadding = buttonPadding,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = roles.controls.primary)
                    .transformedHeight(this, spec)
                    .testTag(HomeTags.SETTINGS),
                transformation = rememberSurfaceTransformation(spec),
                icon = { Icon(Icons.Filled.Settings, contentDescription = null) },
                label = {
                    Text(
                        "Settings",
                        style = roles.typography.label,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
            )
        }
    }
}

/**
 * Connection status pill inside a minimum 48 dp touch target. Labels stay on one line so the pill
 * clears the time text on a round screen. Tapping retries the connection or opens setup.
 */
@Composable
private fun StatusChip(badge: ConnectionBadge, onClick: () -> Unit) {
    val roles = HermesTheme.roles
    val statusColor = when (badge) {
        ConnectionBadge.WebSocket -> roles.status.readyForReview
        ConnectionBadge.HttpApprovalsOff -> roles.status.needsInput
        is ConnectionBadge.Offline, is ConnectionBadge.Unsupported, ConnectionBadge.NotConfigured ->
            roles.status.error
        ConnectionBadge.Connecting -> roles.secondary
    }
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .widthIn(min = 120.dp, max = 148.dp)
                .heightIn(min = roles.controls.target)
                .clip(RoundedCornerShape(50))
                .clickable(
                    onClickLabel = if (badge is ConnectionBadge.NotConfigured) "Open settings" else "Retry connection",
                    role = Role.Button,
                    onClick = onClick,
                )
                .testTag(HomeTags.STATUS_PILL),
        ) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .clip(RoundedCornerShape(50))
                    .background(roles.panel)
                    .padding(horizontal = roles.spacing.md, vertical = 6.dp),
            ) {
                Text(
                    badge.label,
                    style = roles.typography.label.copy(fontSize = 12.sp, fontWeight = FontWeight.Medium),
                    color = statusColor,
                    textAlign = TextAlign.Center,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.testTag(HomeTags.STATUS),
                )
            }
        }
    }
}
