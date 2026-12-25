package com.hermes.watch.ui.approval

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Done
import androidx.compose.material.icons.filled.Info
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.wear.compose.material3.Button
import androidx.wear.compose.material3.ButtonDefaults
import androidx.wear.compose.material3.Card
import androidx.wear.compose.material3.CardDefaults
import androidx.wear.compose.material3.FilledTonalButton
import androidx.wear.compose.material3.Icon
import androidx.wear.compose.material3.MaterialTheme
import androidx.wear.compose.material3.OutlinedButton
import androidx.wear.compose.material3.Text
import androidx.wear.compose.material3.lazy.transformedHeight
import com.hermes.watch.R
import com.hermes.watch.protocol.ApprovalDecision
import com.hermes.watch.protocol.ApprovalRequest
import com.hermes.watch.ui.common.ScreenList
import com.hermes.watch.ui.common.rememberSurfaceTransformation
import com.hermes.watch.ui.common.roundSafeHorizontalPadding
import com.hermes.watch.ui.common.roundSafeItem
import com.hermes.watch.ui.common.widened
import com.hermes.watch.ui.conversation.continueOnPhoneItems
import com.hermes.watch.ui.theme.HermesStatusKind
import com.hermes.watch.ui.theme.HermesStatusLabel
import com.hermes.watch.ui.theme.HermesTheme

object ApprovalTags {
    const val STATUS = "approval_status"
    const val TOOL = "approval_tool"
    const val SUMMARY = "approval_summary"
    const val PAIRED_ROW = "approval_paired_row"
    const val ALLOW_ONCE = "approval_allow_once"
    const val ALWAYS = "approval_always"
    const val DECLINE = "approval_decline"
    const val DECLINE_ONLY = "approval_decline_only"
    const val DETAILS = "approval_details"
    const val READ_ONLY_BADGE = "approval_read_only"
    const val DISMISS = "approval_dismiss"
    const val VOICE = "approval_voice"
    const val EXPIRED_BADGE = "approval_expired"
    const val ARGUMENTS = "approval_arguments"
    const val CONTINUE_ON_PHONE = "approval_continue_on_phone"
    const val HANDOFF_STATUS = "approval_handoff_status"
    const val OUTCOME_CARD = "approval_outcome_card"
}

/**
 * Tool approval review (`view=watchReview`).
 * Paired Decline / Allow once actions share the row equally; stacked labeled buttons fill the
 * available width. Stale, disconnected, withdrawn, mismatched, and HTTP read-only requests
 * withhold decision buttons and display their exact reason.
 */
@Composable
fun ApprovalScreen(
    request: ApprovalRequest,
    detailsExpanded: Boolean,
    listeningForAnswer: Boolean,
    statusLine: String?,
    onDecision: (requestId: String, decision: ApprovalDecision) -> Unit,
    onToggleDetails: () -> Unit,
    onAnswerByVoice: (requestId: String) -> Unit,
    onDismiss: () -> Unit,
    expired: Boolean = false,
    staleReason: ApprovalStaleReason? = null,
    onCancelVoice: () -> Unit = {},
    showContinueOnPhone: Boolean = false,
    continuingOnPhone: Boolean = false,
    handoffStatus: String? = null,
    handoffSucceeded: Boolean = false,
    onContinueOnPhone: () -> Unit = {},
) {
    val roles = HermesTheme.roles
    val buttonPadding = ButtonDefaults.ContentPadding.widened(roles.spacing.xs)
    val pairedPadding = PaddingValues(horizontal = 8.dp, vertical = roles.spacing.sm)
    // Every answer names the request this card rendered, so a replaced card never receives it.
    val requestId = request.requestId
    val canAllow = ApprovalDecision.ALLOW_ONCE in request.decisions
    val canAlwaysAllow = canAllow && ApprovalDecision.ALWAYS_ALLOW_SESSION in request.decisions
    val resolvedStale = when {
        staleReason != null -> staleReason
        expired -> ApprovalStaleReason.EXPIRED
        !request.actionable -> ApprovalStaleReason.HTTP_UNAVAILABLE
        else -> null
    }
    val statusKind = when (resolvedStale) {
        null -> HermesStatusKind.NeedsInput
        ApprovalStaleReason.EXPIRED, ApprovalStaleReason.MISMATCHED_CONTEXT -> HermesStatusKind.Error
        ApprovalStaleReason.DISCONNECTED,
        ApprovalStaleReason.WITHDRAWN,
        ApprovalStaleReason.ALREADY_RESOLVED,
        ApprovalStaleReason.HTTP_UNAVAILABLE,
        -> HermesStatusKind.OnHold
    }
    val statusLabel = resolvedStale?.badgeText ?: "Needs input"

    ScreenList { spec ->
        item(key = "status", contentType = "status") {
            Row(
                horizontalArrangement = Arrangement.Center,
                modifier = Modifier.roundSafeItem(this, spec).testTag(ApprovalTags.STATUS),
            ) {
                HermesStatusLabel(status = statusKind, text = statusLabel)
            }
        }
        item(key = "tool", contentType = "heading") {
            Text(
                request.toolName,
                style = roles.typography.reading.copy(fontWeight = FontWeight.SemiBold),
                color = roles.text,
                textAlign = TextAlign.Center,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .roundSafeItem(this, spec)
                    .semantics { heading() }
                    .testTag(ApprovalTags.TOOL),
            )
        }
        item(key = "summary", contentType = "summary") {
            Text(
                request.summary,
                style = roles.typography.label,
                color = roles.secondary,
                textAlign = TextAlign.Center,
                // Several lines list what an allow covers, such as scheduled jobs. Never cut those.
                maxLines = if ('\n' in request.summary) Int.MAX_VALUE else 4,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.roundSafeItem(this, spec).testTag(ApprovalTags.SUMMARY),
            )
        }
        if (resolvedStale != null) {
            val isHttpReadOnly = resolvedStale == ApprovalStaleReason.HTTP_UNAVAILABLE
            item(key = "stale_badge", contentType = "badge_card") {
                Card(
                    onClick = {},
                    enabled = false,
                    colors = CardDefaults.cardColors(
                        containerColor = if (statusKind == HermesStatusKind.Error) {
                            MaterialTheme.colorScheme.errorContainer
                        } else {
                            roles.panel
                        },
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .transformedHeight(this, spec)
                        .testTag(if (isHttpReadOnly) ApprovalTags.READ_ONLY_BADGE else ApprovalTags.EXPIRED_BADGE),
                    transformation = rememberSurfaceTransformation(spec),
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(roles.spacing.xs),
                        modifier = Modifier.fillMaxWidth().roundSafeHorizontalPadding(),
                    ) {
                        Text(
                            resolvedStale.badgeText,
                            color = roles.status.colorFor(statusKind),
                            style = roles.typography.label.copy(fontWeight = FontWeight.SemiBold),
                            textAlign = TextAlign.Center,
                        )
                        Text(
                            resolvedStale.detailText,
                            color = roles.secondary,
                            style = roles.typography.label.copy(fontSize = 12.sp, fontWeight = FontWeight.Normal),
                            textAlign = TextAlign.Center,
                        )
                    }
                }
            }
            item(key = "dismiss_stale", contentType = "button") {
                Button(
                    onClick = onDismiss,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = roles.panel,
                        contentColor = roles.text,
                        iconColor = roles.text,
                    ),
                    contentPadding = buttonPadding,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = roles.controls.primary)
                        .transformedHeight(this, spec)
                        .testTag(ApprovalTags.DISMISS),
                    transformation = rememberSurfaceTransformation(spec),
                    icon = { Icon(Icons.Filled.Done, contentDescription = null) },
                    label = { Text("Dismiss", style = roles.typography.label) },
                )
            }
        } else {
            if (!canAllow) {
                item(key = "decline_only", contentType = "summary") {
                    Text(
                        "This watch can't show what this would allow. Decline it, or review it in Hermes.",
                        style = roles.typography.label.copy(fontSize = 12.sp, fontWeight = FontWeight.Normal),
                        color = roles.text,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.roundSafeItem(this, spec).testTag(ApprovalTags.DECLINE_ONLY),
                    )
                }
            }
            item(key = "paired_decisions", contentType = "paired_row") {
                val scope = this
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(IntrinsicSize.Min)
                        .transformedHeight(scope, spec)
                        .graphicsLayer {
                            with(scope) {
                                val progress = scrollProgress
                                with(spec) {
                                    applyContainerTransformation(progress)
                                    applyContentTransformation(progress)
                                }
                            }
                        }
                        .testTag(ApprovalTags.PAIRED_ROW),
                    horizontalArrangement = Arrangement.spacedBy(roles.spacing.sm),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    FilledTonalButton(
                        onClick = { onDecision(requestId, ApprovalDecision.DECLINE) },
                        colors = ButtonDefaults.filledTonalButtonColors(
                            containerColor = MaterialTheme.colorScheme.errorContainer,
                            contentColor = MaterialTheme.colorScheme.onErrorContainer,
                        ),
                        contentPadding = pairedPadding,
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .heightIn(min = roles.controls.primary)
                            .testTag(ApprovalTags.DECLINE),
                        label = {
                            Text(
                                "Decline",
                                style = roles.typography.label.copy(fontSize = 13.sp, fontWeight = FontWeight.SemiBold),
                                textAlign = TextAlign.Center,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.fillMaxWidth(),
                            )
                        },
                    )
                    if (canAllow) {
                        Button(
                            onClick = { onDecision(requestId, ApprovalDecision.ALLOW_ONCE) },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = roles.action,
                                contentColor = roles.onAction,
                            ),
                            contentPadding = pairedPadding,
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxHeight()
                                .heightIn(min = roles.controls.primary)
                                .testTag(ApprovalTags.ALLOW_ONCE),
                            label = {
                                Text(
                                    "Allow once",
                                    style = roles.typography.label.copy(fontSize = 13.sp, fontWeight = FontWeight.SemiBold),
                                    textAlign = TextAlign.Center,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.fillMaxWidth(),
                                )
                            },
                        )
                    }
                }
            }
            if (canAlwaysAllow) {
                item(key = "always_allow", contentType = "tonal_button") {
                    FilledTonalButton(
                        onClick = { onDecision(requestId, ApprovalDecision.ALWAYS_ALLOW_SESSION) },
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
                            .testTag(ApprovalTags.ALWAYS),
                        transformation = rememberSurfaceTransformation(spec),
                        icon = { Icon(Icons.Filled.Done, contentDescription = null) },
                        label = {
                            Text(
                                "Always allow",
                                style = roles.typography.label,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        },
                    )
                }
            }
            if (canAllow) {
                item(key = "voice", contentType = "outlined_button") {
                    if (listeningForAnswer) {
                        OutlinedButton(
                            onClick = onCancelVoice,
                            contentPadding = buttonPadding,
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = roles.controls.primary)
                                .transformedHeight(this, spec)
                                .testTag(ApprovalTags.VOICE),
                            transformation = rememberSurfaceTransformation(spec),
                            icon = { Icon(Icons.Filled.Close, contentDescription = null) },
                            secondaryLabel = { Text("Listening…", style = roles.typography.metadata, maxLines = 1) },
                            label = { Text("Cancel voice", style = roles.typography.label, maxLines = 1) },
                        )
                    } else {
                        OutlinedButton(
                            onClick = { onAnswerByVoice(requestId) },
                            contentPadding = buttonPadding,
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = roles.controls.primary)
                                .transformedHeight(this, spec)
                                .testTag(ApprovalTags.VOICE),
                            transformation = rememberSurfaceTransformation(spec),
                            icon = { Icon(painterResource(R.drawable.ic_mic), contentDescription = null) },
                            secondaryLabel = { Text(if (canAlwaysAllow) "Yes, always, or no" else "Yes or no", style = roles.typography.metadata, maxLines = 1) },
                            label = { Text("Answer by voice", style = roles.typography.label, maxLines = 2) },
                        )
                    }
                }
            }
        }
        statusLine?.takeIf { resolvedStale == null || it != resolvedStale.badgeText }?.let { line ->
            item(key = "status_line", contentType = "status_line") {
                Text(
                    line,
                    style = roles.typography.label.copy(fontSize = 12.sp, fontWeight = FontWeight.Normal),
                    color = roles.secondary,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.roundSafeItem(this, spec),
                )
            }
        }
        item(key = "details_toggle", contentType = "outlined_button") {
            OutlinedButton(
                onClick = onToggleDetails,
                contentPadding = buttonPadding,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = roles.controls.primary)
                    .transformedHeight(this, spec)
                    .testTag(ApprovalTags.DETAILS),
                transformation = rememberSurfaceTransformation(spec),
                icon = { Icon(Icons.Filled.Info, contentDescription = null) },
                label = {
                    Text(
                        if (detailsExpanded) "Hide details" else "Details",
                        style = roles.typography.label,
                        maxLines = 2,
                    )
                },
            )
        }
        if (detailsExpanded) {
            item(key = "arguments", contentType = "arguments_card") {
                Card(
                    onClick = {},
                    enabled = false,
                    colors = CardDefaults.cardColors(containerColor = roles.panel),
                    modifier = Modifier
                        .fillMaxWidth()
                        .transformedHeight(this, spec)
                        .testTag(ApprovalTags.ARGUMENTS),
                    transformation = rememberSurfaceTransformation(spec),
                ) {
                    Column(
                        verticalArrangement = Arrangement.spacedBy(roles.spacing.xs),
                        modifier = Modifier.fillMaxWidth().roundSafeHorizontalPadding(),
                    ) {
                        Text(
                            request.argumentsJson,
                            style = roles.typography.code,
                            color = roles.text,
                        )
                    }
                }
            }
        }
        if (showContinueOnPhone) {
            continueOnPhoneItems(
                spec = spec,
                continuingOnPhone = continuingOnPhone,
                handoffStatus = handoffStatus,
                handoffSucceeded = handoffSucceeded,
                onContinueOnPhone = onContinueOnPhone,
                buttonTag = ApprovalTags.CONTINUE_ON_PHONE,
                statusTag = ApprovalTags.HANDOFF_STATUS,
            )
        }
    }
}

/**
 * Displays a permission decision separately from any subsequent tool execution result.
 */
@Composable
fun ApprovalOutcomeCard(
    outcome: ApprovalOutcome,
    modifier: Modifier = Modifier,
) {
    val roles = HermesTheme.roles
    Card(
        onClick = {},
        enabled = false,
        colors = CardDefaults.cardColors(containerColor = roles.panel),
        modifier = modifier
            .fillMaxWidth()
            .testTag(ApprovalTags.OUTCOME_CARD),
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(roles.spacing.xs),
            modifier = Modifier.fillMaxWidth().roundSafeHorizontalPadding(),
        ) {
            HermesStatusLabel(status = outcome.statusKind, text = outcome.badgeLabel)
            Text(
                outcome.headline,
                style = roles.typography.label.copy(fontWeight = FontWeight.SemiBold),
                color = roles.text,
                textAlign = TextAlign.Center,
            )
            Text(
                outcome.detail,
                style = roles.typography.label.copy(fontSize = 12.sp, fontWeight = FontWeight.Normal),
                color = roles.secondary,
                textAlign = TextAlign.Center,
            )
        }
    }
}
