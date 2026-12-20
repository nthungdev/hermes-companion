package com.hermes.watch.ui.approval

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Done
import androidx.compose.material.icons.filled.Info
import androidx.compose.runtime.Composable
import com.hermes.watch.ui.common.roundSafeHorizontalPadding
import com.hermes.watch.ui.common.roundSafeItem
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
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
import com.hermes.watch.ui.conversation.continueOnPhoneItems

object ApprovalTags {
    const val TOOL = "approval_tool"
    const val SUMMARY = "approval_summary"
    const val ALLOW_ONCE = "approval_allow_once"
    const val ALWAYS = "approval_always"
    const val DECLINE = "approval_decline"
    const val DETAILS = "approval_details"
    const val READ_ONLY_BADGE = "approval_read_only"
    const val DISMISS = "approval_dismiss"
    const val VOICE = "approval_voice"
    const val EXPIRED_BADGE = "approval_expired"
    const val ARGUMENTS = "approval_arguments"
    const val CONTINUE_ON_PHONE = "approval_continue_on_phone"
    const val HANDOFF_STATUS = "approval_handoff_status"
}

/**
 * Tool approval prompt. Decision buttons come first so they are reachable without scrolling;
 * the full JSON arguments sit behind "Show details". Read-only in HTTP mode.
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
    showContinueOnPhone: Boolean = false,
    continuingOnPhone: Boolean = false,
    handoffStatus: String? = null,
    handoffSucceeded: Boolean = false,
    onContinueOnPhone: () -> Unit = {},
) {
    // Every answer names the request this card rendered, so a replaced card never receives it.
    val requestId = request.requestId
    ScreenList { spec ->
        item(key = "tool", contentType = "heading") {
            Text(
                request.toolName,
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.secondary,
                fontWeight = FontWeight.Bold,
                textAlign = TextAlign.Center,
                maxLines = 1,
                modifier = Modifier
                    .roundSafeItem(this, spec)
                    .semantics { heading() }
                    .testTag(ApprovalTags.TOOL),
            )
        }
        item(key = "summary", contentType = "summary") {
            Text(
                request.summary,
                style = MaterialTheme.typography.bodyMedium,
                textAlign = TextAlign.Center,
                maxLines = 3,
                modifier = Modifier.roundSafeItem(this, spec).testTag(ApprovalTags.SUMMARY),
            )
        }
        if (expired) {
            item(key = "expired_badge", contentType = "badge_card") {
                Card(
                    onClick = {},
                    enabled = false,
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer),
                    modifier = Modifier.fillMaxWidth().transformedHeight(this, spec).testTag(ApprovalTags.EXPIRED_BADGE),
                    transformation = rememberSurfaceTransformation(spec),
                ) {
                    Text(
                        "Approval expired",
                        color = MaterialTheme.colorScheme.onErrorContainer,
                        style = MaterialTheme.typography.labelMedium,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
            item(key = "dismiss_expired", contentType = "button") {
                Button(
                    onClick = onDismiss,
                    modifier = Modifier.fillMaxWidth().transformedHeight(this, spec).testTag(ApprovalTags.DISMISS),
                    transformation = rememberSurfaceTransformation(spec),
                    icon = { Icon(Icons.Filled.Done, contentDescription = null) },
                    label = { Text("Dismiss") },
                )
            }
        } else if (!request.actionable) {
            item(key = "read_only_badge", contentType = "badge_card") {
                Card(
                    onClick = {},
                    enabled = false,
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer),
                    modifier = Modifier.fillMaxWidth().transformedHeight(this, spec).testTag(ApprovalTags.READ_ONLY_BADGE),
                    transformation = rememberSurfaceTransformation(spec),
                ) {
                    Text(
                        "Approvals unavailable in HTTP mode",
                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                        style = MaterialTheme.typography.labelMedium,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
            item(key = "dismiss_readonly", contentType = "button") {
                Button(
                    onClick = onDismiss,
                    modifier = Modifier.fillMaxWidth().transformedHeight(this, spec).testTag(ApprovalTags.DISMISS),
                    transformation = rememberSurfaceTransformation(spec),
                    icon = { Icon(Icons.Filled.Done, contentDescription = null) },
                    label = { Text("Dismiss") },
                )
            }
        } else {
            item(key = "allow_once", contentType = "button") {
                Button(
                    onClick = { onDecision(requestId, ApprovalDecision.ALLOW_ONCE) },
                    modifier = Modifier.fillMaxWidth().transformedHeight(this, spec).testTag(ApprovalTags.ALLOW_ONCE),
                    transformation = rememberSurfaceTransformation(spec),
                    icon = { Icon(Icons.Filled.Check, contentDescription = null) },
                    label = { Text("Allow once") },
                )
            }
            item(key = "always_allow", contentType = "tonal_button") {
                FilledTonalButton(
                    onClick = { onDecision(requestId, ApprovalDecision.ALWAYS_ALLOW_SESSION) },
                    modifier = Modifier.fillMaxWidth().transformedHeight(this, spec).testTag(ApprovalTags.ALWAYS),
                    transformation = rememberSurfaceTransformation(spec),
                    icon = { Icon(Icons.Filled.Done, contentDescription = null) },
                    label = { Text("Always allow") },
                )
            }
            item(key = "decline", contentType = "button") {
                Button(
                    onClick = { onDecision(requestId, ApprovalDecision.DECLINE) },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.errorContainer,
                        contentColor = MaterialTheme.colorScheme.onErrorContainer,
                        iconColor = MaterialTheme.colorScheme.onErrorContainer,
                    ),
                    modifier = Modifier.fillMaxWidth().transformedHeight(this, spec).testTag(ApprovalTags.DECLINE),
                    transformation = rememberSurfaceTransformation(spec),
                    icon = { Icon(Icons.Filled.Close, contentDescription = null) },
                    label = { Text("Decline") },
                )
            }
            item(key = "voice", contentType = "outlined_button") {
                OutlinedButton(
                    onClick = { onAnswerByVoice(requestId) },
                    enabled = !listeningForAnswer,
                    modifier = Modifier.fillMaxWidth().transformedHeight(this, spec).testTag(ApprovalTags.VOICE),
                    transformation = rememberSurfaceTransformation(spec),
                    icon = { Icon(painterResource(R.drawable.ic_mic), contentDescription = null) },
                    secondaryLabel = { Text("Yes, always, or no", maxLines = 1) },
                    label = { Text(if (listeningForAnswer) "Listening…" else "Answer by voice", maxLines = 1) },
                )
            }
        }
        statusLine?.let { line ->
            item(key = "status_line", contentType = "status_line") {
                Text(
                    line,
                    style = MaterialTheme.typography.bodySmall,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.roundSafeItem(this, spec),
                )
            }
        }
        item(key = "details_toggle", contentType = "outlined_button") {
            OutlinedButton(
                onClick = onToggleDetails,
                modifier = Modifier.fillMaxWidth().transformedHeight(this, spec).testTag(ApprovalTags.DETAILS),
                transformation = rememberSurfaceTransformation(spec),
                icon = { Icon(Icons.Filled.Info, contentDescription = null) },
                label = { Text(if (detailsExpanded) "Hide details" else "Show details") },
            )
        }
        if (detailsExpanded) {
            // One card per JSON line group would break the code layout, so the arguments sit in one
            // card; the crown scrolls the list through it.
            item(key = "arguments", contentType = "arguments_card") {
                Card(
                    onClick = {},
                    enabled = false,
                    modifier = Modifier.fillMaxWidth().transformedHeight(this, spec).testTag(ApprovalTags.ARGUMENTS),
                    transformation = rememberSurfaceTransformation(spec),
                ) {
                    Text(
                        request.argumentsJson,
                        style = MaterialTheme.typography.bodySmall,
                        fontFamily = FontFamily.Monospace,
                        modifier = Modifier.roundSafeHorizontalPadding(),
                    )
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
