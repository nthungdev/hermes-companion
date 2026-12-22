package com.hermes.mobile.ui.chat

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.Icon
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
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.hermes.mobile.ui.theme.HermesRoles
import com.hermes.mobile.ui.theme.hermesFocusRing
import com.hermes.watch.protocol.ToolStatus

/**
 * Collapsible tool check trace for a single turn.
 * Matches starts and completions by `callId` via [reconcileTurnTools] and always displays completed
 * checks independently of whether the reply was later interrupted.
 */
@Composable
internal fun ToolActivityTrace(
    tools: List<ToolStatus>,
    roles: HermesRoles,
    reduceMotion: Boolean,
    modifier: Modifier = Modifier,
    initiallyExpanded: Boolean = false,
) {
    val steps = remember(tools) { reconcileTurnTools(tools) }
    if (steps.isEmpty()) return

    var expanded by rememberSaveable { mutableStateOf(initiallyExpanded) }
    val summaryText = buildToolTraceSummary(steps)
    val runningCount = steps.count { it.state == ToolStatus.State.RUNNING }
    val failedCount = steps.count { it.state == ToolStatus.State.FAILED }
    val statusColor = when {
        failedCount > 0 -> roles.status.error
        runningCount > 0 -> roles.status.working
        else -> roles.status.readyForReview
    }
    val headerIcon = when {
        failedCount > 0 -> Icons.Filled.ErrorOutline
        runningCount > 0 -> Icons.Filled.Build
        else -> Icons.Filled.Check
    }
    val shape = RoundedCornerShape(roles.radii.small)
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()

    Column(modifier = modifier.fillMaxWidth().testTag("tool-activity-trace")) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = roles.controls.target)
                .clip(shape)
                .hermesFocusRing(focused = focused, color = roles.focusRing, shape = shape)
                .semantics(mergeDescendants = true) {
                    stateDescription = if (expanded) "Expanded" else "Collapsed"
                    contentDescription = "$summaryText. Tap to ${if (expanded) "hide" else "show"} tool checks"
                }
                .clickable(
                    interactionSource = interaction,
                    indication = null,
                    role = Role.Button,
                    onClick = { expanded = !expanded },
                )
                .padding(horizontal = roles.spacing.xs, vertical = roles.spacing.xs),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(roles.spacing.sm),
        ) {
            Icon(
                imageVector = headerIcon,
                contentDescription = null,
                tint = statusColor,
                modifier = Modifier.size(16.dp),
            )
            Text(
                text = summaryText,
                style = roles.typography.label,
                color = roles.secondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Icon(
                imageVector = if (expanded) Icons.Filled.KeyboardArrowUp else Icons.Filled.KeyboardArrowDown,
                contentDescription = null,
                tint = roles.secondary,
                modifier = Modifier.size(18.dp),
            )
        }

        if (reduceMotion) {
            if (expanded) ToolActivityStepList(steps = steps, roles = roles)
        } else {
            AnimatedVisibility(
                visible = expanded,
                enter = fadeIn() + expandVertically(),
                exit = fadeOut() + shrinkVertically(),
            ) {
                ToolActivityStepList(steps = steps, roles = roles)
            }
        }
    }
}

@Composable
private fun ToolActivityStepList(
    steps: List<ToolActivityStep>,
    roles: HermesRoles,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = roles.spacing.lg, end = roles.spacing.xs, bottom = roles.spacing.sm),
        verticalArrangement = Arrangement.spacedBy(roles.spacing.sm),
    ) {
        steps.forEach { step ->
            val dotColor = when (step.state) {
                ToolStatus.State.RUNNING -> roles.status.working
                ToolStatus.State.SUCCEEDED -> roles.status.readyForReview
                ToolStatus.State.FAILED -> roles.status.error
            }
            val stateLabel = when (step.state) {
                ToolStatus.State.RUNNING -> "Running"
                ToolStatus.State.SUCCEEDED -> "Passed"
                ToolStatus.State.FAILED -> "Failed"
            }
            val labelText = listOfNotNull(step.toolName, step.summary).joinToString(" · ")
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .semantics(mergeDescendants = true) {},
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(roles.spacing.sm),
            ) {
                Box(
                    modifier = Modifier
                        .size(6.dp)
                        .background(dotColor, CircleShape),
                )
                Text(
                    text = labelText,
                    style = roles.typography.label,
                    color = roles.secondary,
                    modifier = Modifier.weight(1f),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = stateLabel,
                    style = roles.typography.metadata,
                    color = dotColor,
                )
            }
        }
    }
}

/** Independent status label displayed beneath a partial reply when a turn is interrupted. */
@Composable
internal fun ReplyInterruptedBadge(
    roles: HermesRoles,
    modifier: Modifier = Modifier,
) {
    Text(
        text = "REPLY INTERRUPTED",
        style = roles.typography.metadata,
        color = roles.status.onHold,
        modifier = modifier
            .padding(top = roles.spacing.sm, bottom = roles.spacing.xs)
            .testTag("reply-interrupted-badge"),
    )
}

internal fun buildToolTraceSummary(steps: List<ToolActivityStep>): String {
    val passed = steps.count { it.state == ToolStatus.State.SUCCEEDED }
    val failed = steps.count { it.state == ToolStatus.State.FAILED }
    val running = steps.count { it.state == ToolStatus.State.RUNNING }
    return when {
        running > 0 && passed > 0 -> "$passed passed · $running running"
        running > 0 -> if (running == 1) "1 check running" else "$running checks running"
        failed > 0 && passed > 0 -> "$passed passed · $failed failed"
        failed > 0 -> if (failed == 1) "1 check failed" else "$failed checks failed"
        passed == 1 -> "1 check passed"
        else -> "$passed checks passed"
    }
}
