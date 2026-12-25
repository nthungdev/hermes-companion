package com.hermes.mobile.ui.activity

import com.hermes.watch.protocol.ApprovalDecision
import com.hermes.watch.protocol.ApprovalRequest
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * In-memory [PhoneActivity] for screens and notification code that consume activity state.
 * It shares nothing with the real tracker, so downstream tests do not depend on turn events or a gateway.
 *
 * Set [state] to what the screen should see. By default [decide] answers like the real one for the same states:
 * it sends once per open actionable request and then marks it decided. Set [nextResult] or [resultFor] to force an outcome.
 */
class FakePhoneActivity(initial: ActivityState = ActivityState.EMPTY) : PhoneActivity {
    private val mutable = MutableStateFlow(initial)
    override val state: StateFlow<ActivityState> = mutable.asStateFlow()

    /** Every call to [decide], including the ones that were refused. */
    val calls = mutableListOf<Pair<RequestKey, ApprovalDecision>>()

    /** Decisions that would have reached the gateway. */
    val sent = mutableListOf<Pair<RequestKey, ApprovalDecision>>()

    /** Forces the result of the next call, then clears. */
    var nextResult: DecisionResult? = null
    val resultFor = mutableMapOf<RequestKey, DecisionResult>()

    /** Runs inside [decide] after the request is claimed, to hold a decision in flight. */
    var beforeSendReturns: suspend () -> Unit = {}

    fun emit(next: ActivityState) {
        mutable.value = next
    }

    fun emit(vararg items: ObservedActivity) = emit(stateOf(*items))

    override suspend fun decide(key: RequestKey, decision: ApprovalDecision): DecisionResult {
        calls += key to decision
        nextResult?.let { forced ->
            nextResult = null
            return forced
        }
        resultFor[key]?.let { return it }
        val approval = mutable.value.items.firstNotNullOfOrNull { item -> item.approval?.takeIf { it.key == key } }
            ?: return DecisionResult.Stale
        when {
            approval.status == RequestStatus.DECIDED || approval.status == RequestStatus.WITHDRAWN || approval.sending ->
                return DecisionResult.AlreadyResolved
            approval.status == RequestStatus.CANCELLED -> return DecisionResult.Stale
            approval.block == DecisionBlock.OFFLINE -> return DecisionResult.Unavailable(UnavailableReason.OFFLINE)
            approval.block == DecisionBlock.HTTP_ONLY -> return DecisionResult.Unavailable(UnavailableReason.HTTP_ONLY)
            approval.block == DecisionBlock.RECONCILING -> return DecisionResult.Stale
        }
        mutable.update { replace(it, key) { a -> a.copy(sending = true) } }
        sent += key to decision
        beforeSendReturns()
        mutable.update { replace(it, key) { a -> a.copy(status = RequestStatus.DECIDED, decision = decision, sending = false) } }
        return DecisionResult.Sent
    }

    private fun replace(state: ActivityState, key: RequestKey, change: (ObservedApproval) -> ObservedApproval): ActivityState =
        stateOf(
            *state.items.map { item ->
                if (item.approval?.key == key) item.copy(approval = change(item.approval)) else item
            }.toTypedArray(),
        )

    companion object {
        fun stateOf(vararg items: ObservedActivity): ActivityState {
            val approvals = items.mapNotNull { it.approval }
            return ActivityState(
                items = items.toList(),
                actionableCount = approvals.count { it.actionable },
                pending = approvals.filter { it.status == RequestStatus.OPEN },
            )
        }

        fun approval(
            key: RequestKey,
            toolName: String = "calendar.update",
            status: RequestStatus = RequestStatus.OPEN,
            block: DecisionBlock? = null,
            decision: ApprovalDecision? = null,
            decisions: Set<ApprovalDecision> = ApprovalDecision.entries.toSet(),
        ) = ObservedApproval(
            key = key, turnId = "turn-1", toolName = toolName, summary = "Move standup to 10:00", argumentsJson = "{}",
            status = status, decision = decision, sending = false, block = block, decisions = decisions,
        )

        fun item(
            approval: ObservedApproval,
            category: ActivityCategory = ActivityCategory.NEEDS_INPUT,
            toolOutcome: ToolOutcome = ToolOutcome.NONE,
        ) = ObservedActivity(
            id = "turn:${approval.key.profileId}/${approval.key.sessionId}/turn-1",
            profileId = approval.key.profileId, sessionId = approval.key.sessionId, turnId = "turn-1",
            category = category, summary = approval.summary, approval = approval, toolOutcome = toolOutcome, order = 1,
        )

        @Suppress("unused")
        fun request(requestId: String, sessionId: String = "session-1", actionable: Boolean = true) =
            ApprovalRequest(requestId, sessionId, "turn-1", "calendar.update", "Move standup to 10:00", "{}", actionable)
    }
}
