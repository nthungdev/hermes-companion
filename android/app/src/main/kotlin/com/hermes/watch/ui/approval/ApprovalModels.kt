package com.hermes.watch.ui.approval

import androidx.compose.runtime.Immutable
import com.hermes.watch.protocol.ApprovalDecision
import com.hermes.watch.ui.theme.HermesStatusKind

/** Why a previously received approval request can no longer be answered. */
enum class ApprovalStaleReason(val badgeText: String, val detailText: String) {
    DISCONNECTED(
        badgeText = "Disconnected",
        detailText = "Reconnect and confirm the request before deciding.",
    ),
    WITHDRAWN(
        badgeText = "Request withdrawn",
        detailText = "This request is no longer waiting for a decision.",
    ),
    ALREADY_RESOLVED(
        badgeText = "Already resolved",
        detailText = "Decided on another device.",
    ),
    MISMATCHED_CONTEXT(
        badgeText = "Session mismatch",
        detailText = "Request does not match the open session.",
    ),
    EXPIRED(
        badgeText = "Approval expired",
        detailText = "The gateway no longer tracks this request.",
    ),
    HTTP_UNAVAILABLE(
        badgeText = "Approvals unavailable in HTTP mode",
        detailText = "Read-only view. No action can be sent from here.",
    ),
}

/**
 * Separates the user's permission decision from the tool's subsequent execution result.
 * Granting permission ([AllowedWaitingForResult]) never implies tool success until
 * [ToolResultReceived] arrives from a confirmed tool completion event.
 */
@Immutable
sealed interface ApprovalOutcome {
    val requestId: String
    val toolName: String
    val statusKind: HermesStatusKind
    val badgeLabel: String
    val headline: String
    val detail: String

    data class AllowedWaitingForResult(
        override val requestId: String,
        override val toolName: String,
        val decision: ApprovalDecision,
        val summary: String? = null,
    ) : ApprovalOutcome {
        override val statusKind: HermesStatusKind = HermesStatusKind.Working
        override val badgeLabel: String = when (decision) {
            ApprovalDecision.ALWAYS_ALLOW_SESSION -> "Always allowed"
            else -> "Allowed once"
        }
        override val headline: String = "Waiting for result"
        override val detail: String = "Permission granted. $toolName has not confirmed a result yet."
    }

    data class Declined(
        override val requestId: String,
        override val toolName: String,
        val summary: String? = null,
    ) : ApprovalOutcome {
        override val statusKind: HermesStatusKind = HermesStatusKind.OnHold
        override val badgeLabel: String = "Declined"
        override val headline: String = "No action taken"
        override val detail: String = summary?.takeIf { it.isNotBlank() }
            ?: "$toolName was skipped."
    }

    data class ToolResultReceived(
        override val requestId: String,
        override val toolName: String,
        val decision: ApprovalDecision,
        val succeeded: Boolean,
        val summary: String? = null,
    ) : ApprovalOutcome {
        override val statusKind: HermesStatusKind =
            if (succeeded) HermesStatusKind.ReadyForReview else HermesStatusKind.Error
        override val badgeLabel: String =
            if (succeeded) "Result confirmed" else "Tool failed"
        override val headline: String =
            if (succeeded) "$toolName finished" else "Permission granted, tool failed"
        override val detail: String = summary?.takeIf { it.isNotBlank() }
            ?: if (succeeded) "Execution confirmed." else "The tool reported an error."
    }
}
