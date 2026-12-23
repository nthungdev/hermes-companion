package com.hermes.mobile.ui.tasks

import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.hermes.mobile.ui.theme.HermesRoles
import com.hermes.mobile.ui.theme.HermesStatusKind
import com.hermes.mobile.ui.theme.HermesStatusLabel
import com.hermes.mobile.ui.theme.HermesTheme
import com.hermes.mobile.ui.theme.hermesFocusRing
import com.hermes.watch.protocol.GatewayRoutine
import com.hermes.watch.protocol.RoutineStatus
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException
import java.time.format.FormatStyle

/**
 * The body of Tasks' Routines section. Compose it only while [RoutinesUiState.access] is set. Rows use
 * what the gateway lists: no chat link, artwork or meaning is read from a job's name. There is no edit
 * control, because the gateway cannot change a schedule in place. Nothing here animates except the
 * loading spinner, which [reduceMotion] removes.
 */
@Composable
fun RoutinesSection(
    state: RoutinesUiState,
    onPause: (jobId: String) -> Unit,
    onResume: (jobId: String) -> Unit,
    onRequestRemove: (jobId: String) -> Unit,
    onConfirmRemove: () -> Unit,
    onCancelRemove: () -> Unit,
    onRetry: () -> Unit,
    reduceMotion: Boolean = false,
    zone: ZoneId = ZoneId.systemDefault(),
) {
    val roles = HermesTheme.roles
    val context = LocalContext.current
    val still = reduceMotion || remember(context) { isTasksSystemReduceMotionEnabled(context) }
    // Rows start closed again for another connection, even when its job IDs repeat.
    var openJobId by rememberSaveable(state.access?.profile?.profileId, state.access?.connection) {
        mutableStateOf<String?>(null)
    }

    Column(
        modifier = Modifier.fillMaxWidth().testTag("routines-section"),
        verticalArrangement = Arrangement.spacedBy(roles.spacing.xs),
    ) {
        if (state.notice != null) RoutineNote(state.notice, roles, "routines-notice")
        if (state.stale) {
            RoutineNote("Couldn't refresh routines. This list may be out of date.", roles, "routines-stale")
            RoutineButton("Retry", "Retry loading routines", "routines-stale-retry", roles, onClick = onRetry)
        }
        when (state.phase) {
            RoutinesPhase.LOADING -> TasksLoadingCard(
                roles = roles,
                reduceMotion = still,
                title = "Loading routines",
                body = "Reading the schedules of this gateway profile.",
                tag = "routines-loading",
            )
            RoutinesPhase.ERROR -> TasksMessageCard(
                statusKind = HermesStatusKind.Error,
                statusText = "Error",
                title = "Could not load routines",
                body = "Check your gateway connection and try again.",
                actionLabel = "Retry",
                onAction = onRetry,
                roles = roles,
                tag = "routines-error",
            )
            RoutinesPhase.DENIED -> TasksMessageCard(
                statusKind = HermesStatusKind.OnHold,
                statusText = "Not allowed",
                title = "Routines are not allowed",
                body = "This sign-in can't view scheduled routines.",
                actionLabel = null,
                onAction = null,
                roles = roles,
                tag = "routines-denied",
            )
            RoutinesPhase.UNAVAILABLE -> TasksMessageCard(
                statusKind = HermesStatusKind.OnHold,
                statusText = "Unavailable",
                title = "Routines are unavailable",
                body = "This gateway can't list scheduled routines.",
                actionLabel = null,
                onAction = null,
                roles = roles,
                tag = "routines-unavailable",
            )
            RoutinesPhase.LOADED -> if (state.routines.isEmpty()) {
                TasksMessageCard(
                    statusKind = HermesStatusKind.OnHold,
                    statusText = "Quiet",
                    title = "No scheduled routines",
                    body = "Jobs scheduled for this gateway profile appear here.",
                    actionLabel = null,
                    onAction = null,
                    roles = roles,
                    tag = "routines-empty",
                )
            } else {
                state.routines.forEach { routine ->
                    RoutineRow(
                        routine = routine,
                        state = state,
                        open = openJobId == routine.jobId,
                        onToggleOpen = { openJobId = routine.jobId.takeIf { it != openJobId } },
                        onPause = onPause,
                        onResume = onResume,
                        onRemove = onRequestRemove,
                        zone = zone,
                        roles = roles,
                    )
                    HorizontalDivider(color = roles.separator)
                }
            }
        }
    }

    state.removal?.let { RemoveRoutineDialog(it, roles, onConfirmRemove, onCancelRemove) }
}

@Composable
private fun RoutineNote(text: String, roles: HermesRoles, tag: String) {
    Text(
        text = text,
        style = roles.typography.label,
        color = roles.status.colorFor(HermesStatusKind.Error),
        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }.testTag(tag),
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun RoutineRow(
    routine: GatewayRoutine,
    state: RoutinesUiState,
    open: Boolean,
    onToggleOpen: () -> Unit,
    onPause: (String) -> Unit,
    onResume: (String) -> Unit,
    onRemove: (String) -> Unit,
    zone: ZoneId,
    roles: HermesRoles,
) {
    val interactionSource = remember { MutableInteractionSource() }
    val focused by interactionSource.collectIsFocusedAsState()
    val pending = state.pending[routine.jobId]
    val statusText = when {
        pending == RoutineAction.PAUSE -> "Pausing"
        pending == RoutineAction.RESUME -> "Resuming"
        pending == RoutineAction.REMOVE -> "Removing"
        routine.status == RoutineStatus.PAUSED -> "Paused"
        routine.status == RoutineStatus.COMPLETED -> "Completed"
        routine.status == RoutineStatus.ERROR -> "Error"
        else -> null
    }
    val statusKind = when {
        pending != null -> HermesStatusKind.Working
        routine.status == RoutineStatus.ERROR -> HermesStatusKind.Error
        else -> HermesStatusKind.OnHold
    }
    // A paused or finished job has no upcoming run, whatever time the gateway last stored.
    val nextRun = routine.nextRunAt
        ?.takeIf { routine.enabled && routine.status != RoutineStatus.COMPLETED }
        ?.let { formatNextRun(it, zone) }
        ?.let { "Next run $it" }
    val details = listOfNotNull(routine.schedule, nextRun)
    val spoken = listOfNotNull(routine.name, statusText, routine.schedule?.let { "Schedule $it" }, nextRun)
        .joinToString(". ")

    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = roles.controls.target)
                .hermesFocusRing(focused, roles.focusRing, RoundedCornerShape(roles.radii.row))
                .clickable(
                    interactionSource = interactionSource,
                    indication = LocalIndication.current,
                    role = Role.Button,
                    onClickLabel = if (open) "Hide routine actions" else "Show routine actions",
                    onClick = onToggleOpen,
                )
                .padding(vertical = roles.spacing.md)
                .semantics(mergeDescendants = true) {
                    contentDescription = spoken
                    stateDescription = if (open) "Expanded" else "Collapsed"
                }
                .testTag("routine-row-${routine.jobId}"),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(roles.spacing.md),
        ) {
            Icon(Icons.Rounded.Schedule, contentDescription = null, tint = roles.secondary, modifier = Modifier.size(20.dp))
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(roles.spacing.xs)) {
                Text(
                    text = routine.name,
                    style = roles.typography.body.copy(fontWeight = FontWeight.SemiBold),
                    color = roles.text,
                )
                if (statusText != null) HermesStatusLabel(status = statusKind, text = statusText, roles = roles)
                details.forEach {
                    Text(
                        text = it,
                        style = roles.typography.label.copy(fontWeight = FontWeight.Normal),
                        color = roles.secondary,
                    )
                }
            }
            Icon(
                imageVector = if (open) Icons.Rounded.KeyboardArrowUp else Icons.Rounded.KeyboardArrowDown,
                contentDescription = null,
                tint = roles.secondary,
                modifier = Modifier.size(20.dp),
            )
        }
        if (open) {
            FlowRow(
                modifier = Modifier.padding(start = 32.dp, bottom = roles.spacing.md),
                horizontalArrangement = Arrangement.spacedBy(roles.spacing.sm),
                verticalArrangement = Arrangement.spacedBy(roles.spacing.xs),
            ) {
                val action = if (routine.enabled) RoutineAction.PAUSE else RoutineAction.RESUME
                if (routine.status != RoutineStatus.COMPLETED && state.allows(action)) {
                    val label = if (action == RoutineAction.PAUSE) "Pause" else "Resume"
                    RoutineButton(label, "$label ${routine.name}", "routine-${label.lowercase()}-${routine.jobId}", roles, pending == null) {
                        if (action == RoutineAction.PAUSE) onPause(routine.jobId) else onResume(routine.jobId)
                    }
                }
                if (state.allows(RoutineAction.REMOVE)) {
                    RoutineButton("Remove", "Remove ${routine.name}", "routine-remove-${routine.jobId}", roles, pending == null) {
                        onRemove(routine.jobId)
                    }
                }
                if (!state.allows(action) && !state.allows(RoutineAction.REMOVE)) {
                    Text(
                        text = "View only on this gateway.",
                        style = roles.typography.label.copy(fontWeight = FontWeight.Normal),
                        color = roles.secondary,
                    )
                }
            }
        }
    }
}

@Composable
private fun RoutineButton(
    label: String,
    description: String,
    tag: String,
    roles: HermesRoles,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    OutlinedButton(
        onClick = onClick,
        enabled = enabled,
        colors = ButtonDefaults.outlinedButtonColors(contentColor = roles.text),
        modifier = Modifier
            .heightIn(min = roles.controls.target)
            .semantics { contentDescription = description }
            .testTag(tag),
    ) {
        Text(text = label, style = roles.typography.label)
    }
}

@Composable
private fun RemoveRoutineDialog(
    routine: GatewayRoutine,
    roles: HermesRoles,
    onConfirm: () -> Unit,
    onCancel: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onCancel,
        containerColor = roles.panel,
        titleContentColor = roles.text,
        textContentColor = roles.text,
        modifier = Modifier.testTag("routine-remove-dialog"),
        title = { Text("Remove ${routine.name}?", style = roles.typography.title) },
        text = {
            Text(
                text = "This deletes the schedule from the gateway and can't be undone. Existing chats stay.",
                style = roles.typography.body,
                modifier = Modifier.verticalScroll(rememberScrollState()),
            )
        },
        confirmButton = {
            TextButton(
                onClick = onConfirm,
                colors = ButtonDefaults.textButtonColors(contentColor = roles.status.colorFor(HermesStatusKind.Error)),
                modifier = Modifier.heightIn(min = roles.controls.target).testTag("routine-remove-confirm"),
            ) {
                Text("Remove routine", style = roles.typography.label)
            }
        },
        dismissButton = {
            TextButton(
                onClick = onCancel,
                colors = ButtonDefaults.textButtonColors(contentColor = roles.secondary),
                modifier = Modifier.heightIn(min = roles.controls.target).testTag("routine-remove-cancel"),
            ) {
                Text("Cancel", style = roles.typography.label)
            }
        },
    )
}

/** The gateway's ISO time in the device's zone, or null when it cannot be read. */
internal fun formatNextRun(value: String, zone: ZoneId): String? {
    val instant = try {
        OffsetDateTime.parse(value).atZoneSameInstant(zone)
    } catch (e: DateTimeParseException) {
        try {
            LocalDateTime.parse(value).atZone(zone)
        } catch (e: DateTimeParseException) {
            return null
        }
    }
    return DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM, FormatStyle.SHORT).format(instant)
}
