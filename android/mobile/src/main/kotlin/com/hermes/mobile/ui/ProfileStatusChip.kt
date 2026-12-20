package com.hermes.mobile.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CloudDone
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.hermes.mobile.data.GatewayProfile
import com.hermes.mobile.ui.theme.HermesStatusColors
import com.hermes.mobile.ui.theme.HermesTheme
import com.hermes.mobile.ui.theme.LocalHermesDarkTheme
import com.hermes.watch.protocol.ConnectionState

/** What the top bar knows about the active profile and its connection. */
data class ProfileStatus(
    val profiles: List<GatewayProfile> = emptyList(),
    val activeProfileId: String? = null,
    val connectionState: ConnectionState = ConnectionState.Disconnected,
    val demoMode: Boolean = false,
    /** Switching profiles reconnects, so it waits for the running turn to end. */
    val switchingBlocked: Boolean = false,
) {
    val activeProfileName: String?
        get() = if (demoMode) "Demo" else profiles.firstOrNull { it.id == activeProfileId }?.name
}

internal enum class ConnectionWord(val label: String) {
    CONNECTED("Connected"),
    CONNECTING("Connecting"),
    RECONNECTING("Reconnecting"),
    OFFLINE("Not connected"),
    FAILED("Connection failed"),
    SESSION_ENDED("Session ended"),
}

internal fun ConnectionState.word(): ConnectionWord = when (this) {
    is ConnectionState.Connected -> ConnectionWord.CONNECTED
    ConnectionState.Connecting -> ConnectionWord.CONNECTING
    is ConnectionState.Reconnecting -> ConnectionWord.RECONNECTING
    ConnectionState.Disconnected -> ConnectionWord.OFFLINE
    is ConnectionState.Failed -> if (authRequired) ConnectionWord.SESSION_ENDED else ConnectionWord.FAILED
}

/**
 * The title block of a top bar: the screen title, and below it a chip with the active profile and the
 * connection state as an icon and a word. The whole block is one button that opens the profile switcher,
 * so the touch target is the full title area, not the 24dp chip.
 */
@Composable
fun ProfileTitle(
    title: String,
    status: ProfileStatus,
    onSelectProfile: (String) -> Unit,
    onManageProfiles: () -> Unit,
    detail: String? = null,
) {
    var menuOpen by rememberSaveable { mutableStateOf(false) }
    val word = status.connectionState.word()
    val profileName = status.activeProfileName ?: "No profile"
    Box {
        Column(
            modifier = Modifier
                .clickable(onClickLabel = "Switch profile", role = Role.Button) { menuOpen = true }
                .semantics(mergeDescendants = true) {
                    contentDescription = "$title. Profile $profileName, ${word.label}"
                }
                .testTag("profile-status"),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(text = title, maxLines = 1, overflow = TextOverflow.Ellipsis)
            StatusChip(profileName = profileName, word = word)
        }
        DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
            Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp).widthIn(max = 280.dp)) {
                Text(word.label, style = MaterialTheme.typography.titleSmall)
                detail?.let {
                    Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (status.demoMode && status.profiles.isNotEmpty()) {
                    Text(
                        "Picking a profile turns off Demo mode.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (status.switchingBlocked && status.profiles.size > 1) {
                    Text(
                        "Stop or finish the reply to switch profiles.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            HorizontalDivider()
            status.profiles.forEach { profile ->
                val active = !status.demoMode && profile.id == status.activeProfileId
                DropdownMenuItem(
                    text = { Text(profile.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    leadingIcon = {
                        if (active) Icon(Icons.Filled.Check, contentDescription = "Active") else Box(Modifier.size(24.dp))
                    },
                    enabled = !status.switchingBlocked || active,
                    onClick = {
                        menuOpen = false
                        if (!active) onSelectProfile(profile.id)
                    },
                )
            }
            DropdownMenuItem(
                text = { Text("Manage profiles") },
                leadingIcon = { Icon(Icons.Filled.Settings, contentDescription = null) },
                onClick = {
                    menuOpen = false
                    onManageProfiles()
                },
            )
        }
    }
}

@Composable
private fun StatusChip(profileName: String, word: ConnectionWord) {
    val (icon, tint) = word.iconAndColor()
    Surface(
        shape = MaterialTheme.shapes.small,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
    ) {
        Row(
            modifier = Modifier.padding(start = 6.dp, end = 2.dp, top = 2.dp, bottom = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(14.dp))
            Text(
                text = "$profileName · ${word.label}",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.widthIn(max = 220.dp),
            )
            Icon(
                Icons.Filled.ArrowDropDown,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(18.dp),
            )
        }
    }
}

internal fun statusIconColor(word: ConnectionWord, status: HermesStatusColors, dark: Boolean, fallback: Color): Color {
    // In dark mode, status.*.text is near-black (meant for status.*.fill backgrounds) while fill is the
    // bright accent suitable for drawing directly on surfaceContainerHigh.
    return when (word) {
        ConnectionWord.CONNECTED -> if (dark) status.done.fill else status.done.text
        ConnectionWord.CONNECTING, ConnectionWord.RECONNECTING -> if (dark) status.running.fill else status.running.text
        ConnectionWord.OFFLINE -> fallback
        ConnectionWord.FAILED, ConnectionWord.SESSION_ENDED -> if (dark) status.failed.fill else status.failed.text
    }
}

@Composable
private fun ConnectionWord.iconAndColor(): Pair<ImageVector, Color> {
    val icon = when (this) {
        ConnectionWord.CONNECTED -> Icons.Filled.CloudDone
        ConnectionWord.CONNECTING, ConnectionWord.RECONNECTING -> Icons.Filled.Sync
        ConnectionWord.OFFLINE -> Icons.Filled.CloudOff
        ConnectionWord.FAILED, ConnectionWord.SESSION_ENDED -> Icons.Filled.ErrorOutline
    }
    val tint = statusIconColor(
        word = this,
        status = HermesTheme.statusColors,
        dark = LocalHermesDarkTheme.current,
        fallback = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    return icon to tint
}
