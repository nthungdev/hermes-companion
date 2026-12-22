package com.hermes.mobile.ui.tasks

import androidx.compose.runtime.Immutable
import com.hermes.mobile.ui.activity.ActivityCategory
import com.hermes.mobile.ui.activity.ActivityState
import com.hermes.mobile.ui.activity.DecisionBlock
import com.hermes.mobile.ui.activity.DecisionResult
import com.hermes.mobile.ui.activity.ObservedActivity
import com.hermes.mobile.ui.activity.ObservedApproval
import com.hermes.mobile.ui.activity.PhoneActivity
import com.hermes.mobile.ui.activity.RequestKey
import com.hermes.mobile.ui.activity.RequestStatus
import com.hermes.mobile.ui.activity.ToolOutcome
import com.hermes.mobile.ui.theme.HermesStatusKind
import com.hermes.watch.protocol.ApprovalDecision
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine

/** Loading status of the Tasks screen surface. */
enum class TasksLoadState {
    READY,
    LOADING,
    ERROR,
    UNAVAILABLE,
}

/** Key identifying optional display metadata for a session within a profile. */
@Immutable
data class SessionMetadataKey(
    val profileId: String,
    val sessionId: String,
)

/**
 * Optional read-only display metadata supplied by F/K so task rows can show a human-readable
 * session title or project label instead of opaque session IDs.
 */
@Immutable
data class TaskSessionMetadata(
    val profileId: String,
    val sessionId: String,
    val title: String? = null,
    val projectLabel: String? = null,
)

/**
 * Multi-session activity feed contract extending D's [PhoneActivity].
 *
 * Assignment K can pass either a single-session adapter (`chatViewModel.activity.asActivityFeed()`)
 * or a [MergingActivityFeed] that combines observed states from multiple session observers without
 * mutating `ChatViewModel.kt`. Decisions always route through the single owning [PhoneActivity.decide].
 */
interface ActivityFeed : PhoneActivity {
    /** Optional session titles and project labels keyed by ([SessionMetadataKey]). */
    val sessionMetadata: StateFlow<Map<SessionMetadataKey, TaskSessionMetadata>>
        get() = EmptySessionMetadata
}

private val EmptySessionMetadata: StateFlow<Map<SessionMetadataKey, TaskSessionMetadata>> =
    MutableStateFlow(emptyMap<SessionMetadataKey, TaskSessionMetadata>()).asStateFlow()

/** Adapts D's existing [PhoneActivity] into an [ActivityFeed] with optional session metadata. */
fun PhoneActivity.asActivityFeed(
    metadata: StateFlow<Map<SessionMetadataKey, TaskSessionMetadata>> = EmptySessionMetadata,
): ActivityFeed = SingleSourceActivityFeed(source = this, sessionMetadata = metadata)

private class SingleSourceActivityFeed(
    private val source: PhoneActivity,
    override val sessionMetadata: StateFlow<Map<SessionMetadataKey, TaskSessionMetadata>>,
) : ActivityFeed {
    override val state: StateFlow<ActivityState> get() = source.state

    override suspend fun decide(key: RequestKey, decision: ApprovalDecision): DecisionResult =
        source.decide(key, decision)
}

/**
 * Combines observed [ActivityState] flows across one or more [PhoneActivity] sources for [activeProfileId].
 *
 * - Filters strictly to [activeProfileId] so another profile's items never appear or authorize.
 * - Deduplicates activities by [ObservedActivity.id], keeping the entry with the highest [ObservedActivity.order].
 * - Recomputes [ActivityState.pending] and [ActivityState.actionableCount] from the deduplicated set.
 * - Routes [decide] to the single source owning the matching [RequestKey] (highest order if duplicated).
 */
class MergingActivityFeed(
    private val sources: List<PhoneActivity>,
    private val activeProfileId: () -> String,
    override val sessionMetadata: StateFlow<Map<SessionMetadataKey, TaskSessionMetadata>> = EmptySessionMetadata,
) : ActivityFeed {
    private val mergedState = MutableStateFlow(
        mergeActivityStates(
            activeProfileId = activeProfileId(),
            states = sources.map { it.state.value },
        ),
    )

    override val state: StateFlow<ActivityState> = mergedState.asStateFlow()

    /**
     * Collects upstream sources into [state]. Call from a lifecycle-aware coroutine scope owned by K.
     * Calling [refresh] also recomputes synchronously after a profile switch or source update.
     */
    fun combinedFlow(): Flow<ActivityState> {
        if (sources.isEmpty()) return MutableStateFlow(ActivityState.EMPTY).asStateFlow()
        return combine(sources.map { it.state }) { snapshots ->
            mergeActivityStates(activeProfileId(), snapshots.toList()).also {
                mergedState.value = it
            }
        }
    }

    /** Recomputes [state] immediately using the latest snapshot from each source. */
    fun refresh(): ActivityState = mergeActivityStates(
        activeProfileId = activeProfileId(),
        states = sources.map { it.state.value },
    ).also { mergedState.value = it }

    override suspend fun decide(key: RequestKey, decision: ApprovalDecision): DecisionResult {
        if (key.profileId != activeProfileId()) return DecisionResult.Stale
        val owner = sources
            .mapNotNull { source ->
                val matchingOrder = source.state.value.items
                    .filter { it.profileId == key.profileId && it.approval?.key == key }
                    .maxOfOrNull { it.order }
                matchingOrder?.let { source to it }
            }
            .maxByOrNull { it.second }
            ?.first
            ?: return DecisionResult.Stale
        return owner.decide(key, decision).also { refresh() }
    }
}

/**
 * Pure merge helper for combining observed activity snapshots within a single [activeProfileId].
 * Returns items ordered newest-first with recomputed [ActivityState.pending] and [ActivityState.actionableCount].
 */
fun mergeActivityStates(
    activeProfileId: String,
    states: List<ActivityState>,
): ActivityState {
    if (states.isEmpty()) return ActivityState.EMPTY
    val deduped = LinkedHashMap<String, ObservedActivity>()
    for (snapshot in states) {
        for (item in snapshot.items) {
            if (item.profileId != activeProfileId) continue
            val approval = item.approval
            if (approval != null && approval.key.profileId != activeProfileId) continue
            val existing = deduped[item.id]
            if (existing == null || item.order >= existing.order) {
                deduped[item.id] = item
            }
        }
    }
    val ordered = deduped.values.sortedByDescending { it.order }
    val approvals = ordered.mapNotNull { it.approval }
    return ActivityState(
        items = ordered,
        actionableCount = approvals.count { it.actionable },
        pending = approvals.filter { it.status == RequestStatus.OPEN },
    )
}

/** Strict display order matching `design/gateway-support.md` and `design/preview/workspace.html?view=tasks`. */
val TASK_CATEGORY_ORDER: List<ActivityCategory> = listOf(
    ActivityCategory.NEEDS_INPUT,
    ActivityCategory.WORKING,
    ActivityCategory.READY_FOR_REVIEW,
    ActivityCategory.ON_HOLD,
)

/** One rendered row in the Tasks list, derived purely from D's [ObservedActivity]. */
@Immutable
data class TaskRowItem(
    val activity: ObservedActivity,
    val title: String,
    val subtitle: String,
    val statusLabel: String,
    val statusKind: HermesStatusKind,
    val isActionableApproval: Boolean,
    val sessionTitle: String?,
)

/** A non-empty display group of observed client activity. */
@Immutable
data class TaskGroup(
    val category: ActivityCategory,
    val label: String,
    val statusKind: HermesStatusKind,
    val items: List<TaskRowItem>,
)

/**
 * Counts actionable `Needs input` requests for [activeProfileId] (or across all items when null).
 * Mirrors [ActivityState.actionableCount] while also guarding against profile mismatches.
 */
fun actionableBadgeCount(
    state: ActivityState,
    activeProfileId: String? = null,
): Int = state.items.count { item ->
    val approval = item.approval ?: return@count false
    val profileMatches = activeProfileId == null ||
        (item.profileId == activeProfileId && approval.key.profileId == activeProfileId)
    profileMatches && approval.actionable
}

/**
 * Groups observed activity strictly by [ActivityCategory] in display order:
 * `Needs input`, `Working`, `Ready for review`, and `On hold`.
 * Omits empty groups and excludes entries belonging to any other profile.
 */
fun buildTaskGroups(
    state: ActivityState,
    activeProfileId: String?,
    metadata: Map<SessionMetadataKey, TaskSessionMetadata> = emptyMap(),
): List<TaskGroup> {
    val scopedItems = state.items.filter { item ->
        val profileOk = activeProfileId == null || item.profileId == activeProfileId
        val approvalOk = item.approval == null || item.approval.key.profileId == item.profileId
        profileOk && approvalOk
    }
    if (scopedItems.isEmpty()) return emptyList()

    val byCategory = scopedItems
        .sortedByDescending { it.order }
        .groupBy { it.category }

    return TASK_CATEGORY_ORDER.mapNotNull { category ->
        val entries = byCategory[category].orEmpty()
        if (entries.isEmpty()) return@mapNotNull null
        val rows = entries.map { entry ->
            val sessionMeta = metadata[SessionMetadataKey(entry.profileId, entry.sessionId)]
            toTaskRowItem(entry, sessionMeta)
        }
        TaskGroup(
            category = category,
            label = category.displayLabel(),
            statusKind = category.statusKind(),
            items = rows,
        )
    }
}

private fun toTaskRowItem(
    activity: ObservedActivity,
    metadata: TaskSessionMetadata?,
): TaskRowItem {
    val approval = activity.approval
    val sessionTitle = metadata?.title?.takeIf { it.isNotBlank() }
    val title = when {
        approval != null -> approval.summary.ifBlank { approval.toolName }
        sessionTitle != null -> sessionTitle
        !activity.summary.isNullOrBlank() -> activity.summary
        else -> fallbackTitle(activity.category)
    }
    val subtitle = when {
        approval != null -> approvalSubtitle(approval, activity.toolOutcome, sessionTitle)
        !activity.summary.isNullOrBlank() && title != activity.summary -> activity.summary
        else -> fallbackSubtitle(activity.category, sessionTitle)
    }
    val (statusLabel, statusKind) = statusPresentation(activity)
    return TaskRowItem(
        activity = activity,
        title = title,
        subtitle = subtitle,
        statusLabel = statusLabel,
        statusKind = statusKind,
        isActionableApproval = approval?.actionable == true,
        sessionTitle = sessionTitle,
    )
}

private fun approvalSubtitle(
    approval: ObservedApproval,
    outcome: ToolOutcome,
    sessionTitle: String?,
): String {
    val base = when (approval.status) {
        RequestStatus.OPEN -> when (approval.block) {
            DecisionBlock.OFFLINE -> "Disconnected · Reconnect to check request"
            DecisionBlock.HTTP_ONLY -> "Read-only connection · Approvals unavailable"
            DecisionBlock.RECONCILING -> "Checking request state"
            null -> if (approval.sending) {
                "Sending decision"
            } else {
                "Review approval · ${approval.toolName}"
            }
        }
        RequestStatus.DECIDED -> when (approval.decision) {
            ApprovalDecision.DECLINE -> "Declined"
            ApprovalDecision.ALLOW_ONCE, ApprovalDecision.ALWAYS_ALLOW_SESSION, null -> when (outcome) {
                ToolOutcome.SUCCEEDED -> "Tool completed"
                ToolOutcome.FAILED -> "Tool failed after approval"
                ToolOutcome.UNKNOWN -> "Result unknown · Check chat before retrying"
                ToolOutcome.NONE -> "Approved · Waiting for tool result"
            }
        }
        RequestStatus.WITHDRAWN -> "Request withdrawn · No decision needed"
        RequestStatus.CANCELLED -> "Request cancelled"
    }
    return if (sessionTitle != null) "$base · $sessionTitle" else base
}

private fun statusPresentation(activity: ObservedActivity): Pair<String, HermesStatusKind> {
    val approval = activity.approval
    if (approval != null) {
        return when (approval.status) {
            RequestStatus.OPEN -> when (approval.block) {
                DecisionBlock.OFFLINE -> "Disconnected" to HermesStatusKind.OnHold
                DecisionBlock.HTTP_ONLY -> "Read-only" to HermesStatusKind.OnHold
                DecisionBlock.RECONCILING -> "Checking" to HermesStatusKind.OnHold
                null -> if (approval.sending) {
                    "Sending" to HermesStatusKind.Working
                } else {
                    "Needs input" to HermesStatusKind.NeedsInput
                }
            }
            RequestStatus.DECIDED -> when {
                approval.decision == ApprovalDecision.DECLINE -> "Declined" to HermesStatusKind.OnHold
                activity.toolOutcome == ToolOutcome.SUCCEEDED -> "Completed" to HermesStatusKind.ReadyForReview
                activity.toolOutcome == ToolOutcome.FAILED -> "Tool failed" to HermesStatusKind.Error
                activity.toolOutcome == ToolOutcome.UNKNOWN -> "Result unknown" to HermesStatusKind.Error
                else -> "Waiting for result" to HermesStatusKind.Working
            }
            RequestStatus.WITHDRAWN -> "Withdrawn" to HermesStatusKind.OnHold
            RequestStatus.CANCELLED -> "Cancelled" to HermesStatusKind.OnHold
        }
    }
    return activity.category.displayLabel() to activity.category.statusKind()
}

private fun fallbackTitle(category: ActivityCategory): String = when (category) {
    ActivityCategory.NEEDS_INPUT -> "Approval needed"
    ActivityCategory.WORKING -> "Turn in progress"
    ActivityCategory.READY_FOR_REVIEW -> "Reply ready"
    ActivityCategory.ON_HOLD -> "Turn on hold"
}

private fun fallbackSubtitle(category: ActivityCategory, sessionTitle: String?): String {
    val text = when (category) {
        ActivityCategory.NEEDS_INPUT -> "Open to review this request"
        ActivityCategory.WORKING -> "Waiting for gateway response"
        ActivityCategory.READY_FOR_REVIEW -> "Open chat to review"
        ActivityCategory.ON_HOLD -> "Previous reply interrupted"
    }
    return if (sessionTitle != null) "$text · $sessionTitle" else text
}

internal fun ActivityCategory.displayLabel(): String = when (this) {
    ActivityCategory.NEEDS_INPUT -> "Needs input"
    ActivityCategory.WORKING -> "Working"
    ActivityCategory.READY_FOR_REVIEW -> "Ready for review"
    ActivityCategory.ON_HOLD -> "On hold"
}

internal fun ActivityCategory.statusKind(): HermesStatusKind = when (this) {
    ActivityCategory.NEEDS_INPUT -> HermesStatusKind.NeedsInput
    ActivityCategory.WORKING -> HermesStatusKind.Working
    ActivityCategory.READY_FOR_REVIEW -> HermesStatusKind.ReadyForReview
    ActivityCategory.ON_HOLD -> HermesStatusKind.OnHold
}
