package com.hermes.mobile.ui.chat

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Security
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.hermes.mobile.ui.activity.DecisionBlock
import com.hermes.mobile.ui.activity.ObservedApproval
import com.hermes.mobile.ui.activity.RequestKey
import com.hermes.mobile.ui.activity.RequestStatus
import com.hermes.mobile.ui.activity.ToolOutcome
import com.hermes.mobile.ui.theme.HermesRoles
import com.hermes.mobile.ui.theme.HermesStatusKind
import com.hermes.mobile.ui.theme.HermesStatusLabel
import com.hermes.mobile.ui.theme.hermesFocusRing
import com.hermes.watch.protocol.ApprovalDecision
import com.hermes.watch.protocol.ApprovalRequest

/**
 * Approval card backed by D's immutable [ObservedApproval] and single decision callback.
 * Keeps permission decisions strictly separate from tool execution results and supports
 * on-demand raw request inspection without logging request contents.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ObservedApprovalCard(
    approval: ObservedApproval,
    toolOutcome: ToolOutcome,
    detailsExpanded: Boolean,
    roles: HermesRoles,
    onDecide: (RequestKey, ApprovalDecision) -> Unit,
    onToggleDetails: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val statusKind = when (approval.status) {
        RequestStatus.OPEN -> when (approval.block) {
            DecisionBlock.OFFLINE, DecisionBlock.RECONCILING -> HermesStatusKind.OnHold
            DecisionBlock.HTTP_ONLY -> HermesStatusKind.OnHold
            null -> if (approval.sending) HermesStatusKind.Working else HermesStatusKind.NeedsInput
        }
        RequestStatus.DECIDED -> when (toolOutcome) {
            ToolOutcome.SUCCEEDED -> HermesStatusKind.ReadyForReview
            ToolOutcome.FAILED, ToolOutcome.UNKNOWN -> HermesStatusKind.Error
            ToolOutcome.NONE -> if (approval.decision == ApprovalDecision.DECLINE) {
                HermesStatusKind.OnHold
            } else {
                HermesStatusKind.Working
            }
        }
        RequestStatus.WITHDRAWN, RequestStatus.CANCELLED -> HermesStatusKind.OnHold
    }
    val statusText = when (approval.status) {
        RequestStatus.OPEN -> when (approval.block) {
            DecisionBlock.OFFLINE -> "Disconnected"
            DecisionBlock.HTTP_ONLY -> "Read-only (HTTP)"
            DecisionBlock.RECONCILING -> "Checking state"
            null -> if (approval.sending) "Sending decision" else "Approval needed"
        }
        RequestStatus.DECIDED -> when (approval.decision) {
            ApprovalDecision.ALLOW_ONCE -> "Allowed once"
            ApprovalDecision.ALWAYS_ALLOW_SESSION -> "Always allowed"
            ApprovalDecision.DECLINE -> "Declined"
            null -> "Decided"
        }
        RequestStatus.WITHDRAWN -> "Withdrawn"
        RequestStatus.CANCELLED -> "Cancelled"
    }

    val outcomeNote = when {
        approval.status == RequestStatus.OPEN && approval.block == DecisionBlock.OFFLINE ->
            "Reconnect to review and reconcile this request before answering."
        approval.status == RequestStatus.OPEN && approval.block == DecisionBlock.HTTP_ONLY ->
            "Read-only in HTTP/SSE mode. Connect over WebSocket RPC to approve or decline interactively."
        approval.status == RequestStatus.OPEN && approval.block == DecisionBlock.RECONCILING ->
            "Waiting for the gateway to confirm whether this request is still open."
        approval.status == RequestStatus.OPEN && ApprovalDecision.ALLOW_ONCE !in approval.decisions ->
            DECLINE_ONLY_NOTE
        approval.status == RequestStatus.WITHDRAWN ->
            "This request was closed without a decision from this device. It remains here for inspection."
        approval.status == RequestStatus.CANCELLED ->
            "The turn ended before a decision was submitted."
        approval.status == RequestStatus.DECIDED && approval.decision != ApprovalDecision.DECLINE -> when (toolOutcome) {
            ToolOutcome.SUCCEEDED -> "Tool execution confirmed."
            ToolOutcome.FAILED -> "Tool failed after permission was granted."
            ToolOutcome.UNKNOWN -> "Outcome unknown. Check history before retrying."
            ToolOutcome.NONE -> "Permission recorded. Waiting for tool result."
        }
        else -> null
    }

    ApprovalCardShell(
        title = if (approval.actionable) {
            "Approval needed: ${approval.toolName}"
        } else {
            approval.toolName
        },
        summary = approval.summary,
        statusKind = statusKind,
        statusText = statusText,
        note = outcomeNote,
        actionable = approval.actionable,
        decisions = approval.decisions,
        sending = approval.sending,
        detailsExpanded = detailsExpanded,
        rawRequestText = formatRawRequest(
            requestId = approval.key.requestId,
            turnId = approval.turnId,
            toolName = approval.toolName,
            argumentsJson = approval.argumentsJson,
        ),
        roles = roles,
        onToggleDetails = onToggleDetails,
        onRespond = { decision -> onDecide(approval.key, decision) },
        modifier = modifier.testTag("observed-approval-card"),
    )
}

/**
 * Fallback approval card for callers that have not yet wired D's `ActivityState`.
 * Preserves the exact labels expected by existing tests and `HermesMobileRoot`.
 */
@Composable
internal fun LegacyApprovalCard(
    approval: ApprovalRequest,
    responding: Boolean,
    detailsExpanded: Boolean,
    roles: HermesRoles,
    onRespond: (String, ApprovalDecision) -> Unit,
    onToggleDetails: () -> Unit,
    modifier: Modifier = Modifier,
) {
    ApprovalCardShell(
        title = if (approval.actionable) {
            "Approval needed: ${approval.toolName}"
        } else {
            "Tool notice (HTTP/SSE): ${approval.toolName}"
        },
        summary = approval.summary,
        statusKind = if (approval.actionable) HermesStatusKind.NeedsInput else HermesStatusKind.OnHold,
        statusText = if (approval.actionable) "Approval needed" else "Read-only (HTTP)",
        note = if (!approval.actionable) {
            "Read-only in HTTP/SSE mode. Connect over WebSocket RPC to approve or decline interactively."
        } else {
            DECLINE_ONLY_NOTE.takeIf { ApprovalDecision.ALLOW_ONCE !in approval.decisions }
        },
        actionable = approval.actionable,
        decisions = approval.decisions,
        sending = responding,
        detailsExpanded = detailsExpanded,
        rawRequestText = formatRawRequest(
            requestId = approval.requestId,
            turnId = approval.turnId,
            toolName = approval.toolName,
            argumentsJson = approval.argumentsJson,
        ),
        roles = roles,
        onToggleDetails = onToggleDetails,
        onRespond = { decision -> onRespond(approval.requestId, decision) },
        modifier = modifier.testTag("approval-card"),
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ApprovalCardShell(
    title: String,
    summary: String,
    statusKind: HermesStatusKind,
    statusText: String,
    note: String?,
    actionable: Boolean,
    decisions: Set<ApprovalDecision>,
    sending: Boolean,
    detailsExpanded: Boolean,
    rawRequestText: String,
    roles: HermesRoles,
    onToggleDetails: () -> Unit,
    onRespond: (ApprovalDecision) -> Unit,
    modifier: Modifier = Modifier,
) {
    val spacing = roles.spacing
    val shape = RoundedCornerShape(roles.radii.panel)
    val toggleInteraction = remember { MutableInteractionSource() }
    val toggleFocused by toggleInteraction.collectIsFocusedAsState()

    Surface(
        color = roles.panel,
        shape = shape,
        border = BorderStroke(1.dp, if (actionable) roles.status.needsInput.copy(alpha = 0.55f) else roles.separator),
        modifier = modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(spacing.lg),
            verticalArrangement = Arrangement.spacedBy(spacing.sm),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth(),
            ) {
                HermesStatusLabel(status = statusKind, text = statusText, roles = roles)
                Icon(
                    imageVector = if (actionable) Icons.Filled.Security else Icons.Filled.Info,
                    contentDescription = null,
                    tint = roles.status.colorFor(statusKind),
                    modifier = Modifier.size(18.dp),
                )
            }

            Text(
                text = title,
                style = roles.typography.title.copy(fontSize = roles.typography.largeReading.fontSize),
                color = roles.text,
            )
            Text(
                text = summary,
                style = roles.typography.body,
                color = roles.secondary,
            )

            note?.let {
                Text(
                    text = it,
                    style = roles.typography.label,
                    color = roles.secondary,
                )
            }

            TextButton(
                onClick = onToggleDetails,
                interactionSource = toggleInteraction,
                modifier = Modifier
                    .heightIn(min = roles.controls.target)
                    .hermesFocusRing(
                        focused = toggleFocused,
                        color = roles.focusRing,
                        shape = RoundedCornerShape(roles.radii.small),
                    )
                    .testTag("approval-details-toggle"),
            ) {
                Text(
                    text = if (detailsExpanded) "Hide details" else "Show details",
                    style = roles.typography.label,
                    color = roles.secondary,
                )
                Spacer(Modifier.size(spacing.xs))
                Icon(
                    imageVector = if (detailsExpanded) Icons.Filled.KeyboardArrowUp else Icons.Filled.KeyboardArrowDown,
                    contentDescription = null,
                    tint = roles.secondary,
                    modifier = Modifier.size(18.dp),
                )
            }

            if (detailsExpanded) {
                Surface(
                    color = roles.background,
                    shape = RoundedCornerShape(roles.radii.small),
                    border = BorderStroke(1.dp, roles.separator),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("approval-raw-request"),
                ) {
                    Column(
                        modifier = Modifier.padding(spacing.md),
                        verticalArrangement = Arrangement.spacedBy(spacing.xs),
                    ) {
                        Text(
                            text = "RAW REQUEST · LOCAL INSPECTION",
                            style = roles.typography.metadata,
                            color = roles.secondary,
                        )
                        Box(modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())) {
                            Text(
                                text = rawRequestText,
                                style = roles.typography.code,
                                color = roles.text,
                            )
                        }
                    }
                }
            }

            if (actionable) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(spacing.sm),
                    verticalArrangement = Arrangement.spacedBy(spacing.sm),
                ) {
                    if (ApprovalDecision.ALLOW_ONCE in decisions) {
                        Button(
                            onClick = { onRespond(ApprovalDecision.ALLOW_ONCE) },
                            enabled = !sending,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = roles.action,
                                contentColor = roles.onAction,
                            ),
                            modifier = Modifier
                                .heightIn(min = roles.controls.target)
                                .testTag("approval-allow-once"),
                        ) {
                            Text("Allow once")
                        }
                    }
                    if (ApprovalDecision.ALWAYS_ALLOW_SESSION in decisions) {
                        OutlinedButton(
                            onClick = { onRespond(ApprovalDecision.ALWAYS_ALLOW_SESSION) },
                            enabled = !sending,
                            modifier = Modifier
                                .heightIn(min = roles.controls.target)
                                .testTag("approval-always-allow"),
                        ) {
                            Text("Always allow")
                        }
                    }
                    OutlinedButton(
                        onClick = { onRespond(ApprovalDecision.DECLINE) },
                        enabled = !sending,
                        modifier = Modifier
                            .heightIn(min = roles.controls.target)
                            .testTag("approval-decline"),
                    ) {
                        Icon(Icons.Filled.Close, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.size(spacing.xs))
                        Text("Decline")
                    }
                }
            }
        }
    }
}

/** Shown when the gateway asks for something this app cannot describe, so an allow is not offered. */
internal const val DECLINE_ONLY_NOTE = "This app can't show what this request would allow, so you can only decline it here."

private fun formatRawRequest(
    requestId: String,
    turnId: String?,
    toolName: String,
    argumentsJson: String,
): String = buildString {
    appendLine("request_id: $requestId")
    if (!turnId.isNullOrBlank()) appendLine("turn_id: $turnId")
    appendLine("tool_name: $toolName")
    appendLine("arguments:")
    append(argumentsJson.ifBlank { "{}" })
}
