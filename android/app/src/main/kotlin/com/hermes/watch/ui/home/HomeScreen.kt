package com.hermes.watch.ui.home

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.Settings
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.wear.compose.material3.Button
import androidx.wear.compose.material3.FilledTonalButton
import androidx.wear.compose.material3.Icon
import androidx.wear.compose.material3.MaterialTheme
import androidx.wear.compose.material3.OutlinedButton
import androidx.wear.compose.material3.Text
import androidx.wear.compose.material3.lazy.transformedHeight
import com.hermes.watch.R
import com.hermes.watch.ui.common.ConnectionBadge
import com.hermes.watch.ui.common.ScreenList
import com.hermes.watch.ui.common.rememberSurfaceTransformation

object HomeTags {
    const val STATUS = "home_status"
    const val STATUS_PILL = "home_status_pill"
    const val NEW_SESSION = "home_new_session"
    const val RECENT = "home_recent"
    const val PROMPTS = "home_prompts"
    const val SETTINGS = "home_settings"
}

@Composable
fun HomeScreen(
    state: HomeUiState,
    onNewSession: () -> Unit,
    onRecentSessions: () -> Unit,
    onQuickPrompts: () -> Unit,
    onSettings: () -> Unit,
    onStatusClick: () -> Unit,
) {
    ScreenList { spec ->
        item(key = "status", contentType = "status") {
            StatusChip(state.badge, onStatusClick)
        }
        item(key = "new_session", contentType = "button") {
            Button(
                onClick = onNewSession,
                modifier = Modifier.fillMaxWidth().transformedHeight(this, spec).testTag(HomeTags.NEW_SESSION),
                transformation = rememberSurfaceTransformation(spec),
                icon = { Icon(painterResource(R.drawable.ic_mic), contentDescription = null) },
                secondaryLabel = { Text("Tap and speak", maxLines = 1) },
                label = { Text("New session", maxLines = 1) },
            )
        }
        item(key = "recent", contentType = "tonal_button") {
            FilledTonalButton(
                onClick = onRecentSessions,
                modifier = Modifier.fillMaxWidth().transformedHeight(this, spec).testTag(HomeTags.RECENT),
                transformation = rememberSurfaceTransformation(spec),
                icon = { Icon(Icons.AutoMirrored.Filled.List, contentDescription = null) },
                label = { Text("Recent sessions", maxLines = 1) },
            )
        }
        item(key = "prompts", contentType = "tonal_button") {
            FilledTonalButton(
                onClick = onQuickPrompts,
                modifier = Modifier.fillMaxWidth().transformedHeight(this, spec).testTag(HomeTags.PROMPTS),
                transformation = rememberSurfaceTransformation(spec),
                icon = { Icon(Icons.Filled.Edit, contentDescription = null) },
                label = { Text("Quick prompts", maxLines = 1) },
            )
        }
        item(key = "settings", contentType = "outlined_button") {
            OutlinedButton(
                onClick = onSettings,
                modifier = Modifier.fillMaxWidth().transformedHeight(this, spec).testTag(HomeTags.SETTINGS),
                transformation = rememberSurfaceTransformation(spec),
                icon = { Icon(Icons.Filled.Settings, contentDescription = null) },
                label = { Text("Settings", maxLines = 1) },
            )
        }
    }
}

/**
 * Connection status pill. Labels stay on one line so the pill clears the time text on a real
 * round screen, where the list opens centered on its second item. Tapping retries the connection (or opens setup).
 */
@Composable
private fun StatusChip(badge: ConnectionBadge, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val (container, content) = when (badge) {
        ConnectionBadge.WebSocket -> colors.tertiaryContainer to colors.onTertiaryContainer
        ConnectionBadge.HttpApprovalsOff -> colors.secondaryContainer to colors.onSecondaryContainer
        is ConnectionBadge.Offline, is ConnectionBadge.Unsupported, ConnectionBadge.NotConfigured ->
            colors.errorContainer to colors.onErrorContainer
        ConnectionBadge.Connecting -> colors.surfaceContainerHigh to colors.onSurface
    }
    Box(contentAlignment = Alignment.Center, modifier = Modifier.fillMaxWidth()) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .widthIn(max = 156.dp)
                .clip(RoundedCornerShape(50))
                .background(container)
                .clickable(
                    onClickLabel = if (badge is ConnectionBadge.NotConfigured) "Open settings" else "Retry connection",
                    role = Role.Button,
                    onClick = onClick,
                )
                .testTag(HomeTags.STATUS_PILL)
                .padding(horizontal = 12.dp, vertical = 6.dp),
        ) {
            Text(
                badge.label,
                style = MaterialTheme.typography.labelSmall,
                color = content,
                textAlign = TextAlign.Center,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.testTag(HomeTags.STATUS),
            )
        }
    }
}
