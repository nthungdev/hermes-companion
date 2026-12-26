package com.hermes.mobile.ui.activity

import com.hermes.watch.protocol.ApprovalDecision
import kotlinx.coroutines.flow.StateFlow

/**
 * Identity of one approval request. The profile is part of the key so a callback captured before a profile
 * switch can never act on a request of the new profile.
 */
data class RequestKey(val profileId: String, val sessionId: String, val requestId: String) {
    companion object {
        /** Profile id used when the active profile has no persisted id, such as demo mode. */
        const val LOCAL_PROFILE = "local"
    }
}

/** Display groups. They describe what this client observed, not a gateway-side queue. */
enum class ActivityCategory { NEEDS_INPUT, WORKING, READY_FOR_REVIEW, ON_HOLD }

/**
 * Result of the tool behind an approval. [NONE] means the tool has not reported yet or never ran (declined).
 * [UNKNOWN] means the request was allowed but the turn ended or was interrupted before a result was observed.
 * An approval alone never produces [SUCCEEDED].
 */
enum class ToolOutcome { NONE, SUCCEEDED, FAILED, UNKNOWN }

enum class RequestStatus {
    OPEN,

    /** Decided by this client or by another one. [ObservedApproval.decision] says how. */
    DECIDED,

    /** Closed without a decision: expired, resolved elsewhere, or the socket dropped. It reopens only if the gateway repeats it. */
    WITHDRAWN,

    /** The turn was cancelled, failed or completed while the request was open. */
    CANCELLED,
}

/** Why an open request cannot be answered right now. */
enum class DecisionBlock {
    /** The gateway connection is down. */
    OFFLINE,

    /** The connection or the request is read-only, as in HTTP streaming. */
    HTTP_ONLY,

    /** The replay epoch or generation changed, or the stream was interrupted. Wait for the gateway to repeat the request. */
    RECONCILING,
}

data class ObservedApproval(
    val key: RequestKey,
    val turnId: String?,
    val toolName: String,
    val summary: String,
    /** Full arguments for the details view. Never log this. */
    val argumentsJson: String,
    val status: RequestStatus,
    /** The decision that closed the request, or null while it is open or withdrawn. */
    val decision: ApprovalDecision?,
    /** A decision from this client is on its way to the gateway. */
    val sending: Boolean,
    val block: DecisionBlock?,
    /** The answers the gateway offers. A kind of request this app does not know offers only a decline. */
    val decisions: Set<ApprovalDecision> = ApprovalDecision.entries.toSet(),
) {
    val actionable: Boolean get() = status == RequestStatus.OPEN && !sending && block == null
}

data class ObservedActivity(
    /** Stable for the life of one turn. */
    val id: String,
    val profileId: String,
    val sessionId: String,
    val turnId: String?,
    val category: ActivityCategory,
    /** Latest tool summary, or the request summary while one is open. */
    val summary: String?,
    /** The latest approval request of the turn. It stays here after it closes so it remains inspectable. */
    val approval: ObservedApproval?,
    val toolOutcome: ToolOutcome,
    /** Increases with every change, so a larger value is newer. */
    val order: Long,
)

data class ActivityState(
    /** Newest first. */
    val items: List<ObservedActivity> = emptyList(),
    /** Number of requests that can be answered right now. This is the badge count. */
    val actionableCount: Int = 0,
    /** Open requests, including those that cannot be answered right now. */
    val pending: List<ObservedApproval> = emptyList(),
) {
    companion object {
        val EMPTY = ActivityState()
    }
}

enum class UnavailableReason { OFFLINE, HTTP_ONLY, SEND_FAILED }

sealed interface DecisionResult {
    /** The decision reached the gateway. This is not a tool result. */
    data object Sent : DecisionResult

    /** The request is decided or withdrawn, or another call is already sending a decision for it. Nothing was sent. */
    data object AlreadyResolved : DecisionResult

    /** The key does not match a request that is current: unknown, other profile, cancelled, or awaiting reconciliation. Nothing was sent. */
    data object Stale : DecisionResult

    /** The decision could not be sent now. [message] is redacted. The request stays open unless the gateway closed it. */
    data class Unavailable(val reason: UnavailableReason, val message: String? = null) : DecisionResult
}

/**
 * Activity this client observed for the selected gateway, and the one function that answers a request.
 * Chat and Tasks read the same state and call the same [decide], so a request is answered once.
 */
interface PhoneActivity {
    val state: StateFlow<ActivityState>

    suspend fun decide(key: RequestKey, decision: ApprovalDecision): DecisionResult
}
