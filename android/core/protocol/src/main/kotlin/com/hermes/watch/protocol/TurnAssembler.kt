package com.hermes.watch.protocol

/**
 * Pure reducer that folds [TurnEvent]s into the active [TurnSnapshot].
 *
 * Rules:
 * - An event whose turn id differs from the current snapshot starts a new snapshot.
 * - An event with a sequence number at or below [TurnSnapshot.lastSeq] of the same turn is a replay
 *   and is dropped.
 * - After COMPLETED, FAILED or CANCELLED, further events for the same turn are ignored.
 * - Phases move THINKING, RUNNING_TOOL, AWAITING_APPROVAL, RESPONDING, then COMPLETED or FAILED.
 */
object TurnAssembler {
    private val terminal = setOf(TurnPhase.COMPLETED, TurnPhase.FAILED, TurnPhase.CANCELLED)

    fun isTerminal(phase: TurnPhase): Boolean = phase in terminal

    fun reduce(previous: TurnSnapshot?, event: TurnEvent): TurnSnapshot? {
        val sameTurn = previous != null && (event.turnId == null || event.turnId == previous.turnId)
        if (sameTurn) {
            val prev: TurnSnapshot = previous
            val seq = event.seq
            if (seq != null && prev.lastSeq != null && seq <= prev.lastSeq) return prev
            if (isTerminal(prev.phase)) return prev
            return apply(clearInformationalApproval(prev, event), event).withSeq(seq)
        }
        // A different (or first) turn. Events that only make sense inside a known turn are ignored.
        if (event is TurnEvent.ApprovalResolved) return previous
        val fresh = TurnSnapshot(
            sessionId = event.sessionId ?: previous?.sessionId.orEmpty(),
            turnId = event.turnId,
            phase = TurnPhase.THINKING,
        )
        return apply(fresh, event).withSeq(event.seq)
    }

    private fun apply(s: TurnSnapshot, e: TurnEvent): TurnSnapshot = when (e) {
        is TurnEvent.TurnStarted, is TurnEvent.Progress -> s
        is TurnEvent.Commentary -> s.copy(statusLine = e.text)
        is TurnEvent.ToolStarted -> {
            val tool = ToolStatus(e.callId, e.toolName, e.summary, ToolStatus.State.RUNNING)
            val tools = if (s.tools.any { it.callId == e.callId }) {
                s.tools.map { if (it.callId == e.callId) tool else it }
            } else {
                s.tools + tool
            }
            s.copy(
                tools = tools,
                phase = if (s.pendingApproval != null) TurnPhase.AWAITING_APPROVAL else TurnPhase.RUNNING_TOOL,
                statusLine = "Running ${e.toolName}",
            )
        }
        is TurnEvent.ToolFinished -> {
            val state = if (e.success) ToolStatus.State.SUCCEEDED else ToolStatus.State.FAILED
            val index = s.tools.indexOfFirst { it.callId == e.callId }.takeIf { it >= 0 }
                ?: s.tools.indexOfLast { it.toolName == e.toolName && it.state == ToolStatus.State.RUNNING }.takeIf { it >= 0 }
            val tools = if (index != null) {
                s.tools.toMutableList().also {
                    val old = it[index]
                    it[index] = old.copy(state = state, summary = e.summary ?: old.summary)
                }
            } else {
                s.tools + ToolStatus(e.callId, e.toolName ?: "tool", e.summary, state)
            }
            s.copy(tools = tools, phase = idlePhase(s.copy(tools = tools)))
        }
        is TurnEvent.TextDelta -> s.copy(
            text = s.text + e.text,
            phase = if (s.pendingApproval != null) TurnPhase.AWAITING_APPROVAL else TurnPhase.RESPONDING,
        )
        is TurnEvent.ApprovalRequested -> s.copy(
            pendingApproval = e.request,
            phase = TurnPhase.AWAITING_APPROVAL,
            statusLine = "Approve ${e.request.toolName}?",
        )
        is TurnEvent.ApprovalResolved ->
            if (s.pendingApproval?.requestId == e.requestId) {
                val cleared = s.copy(pendingApproval = null)
                cleared.copy(phase = idlePhase(cleared))
            } else {
                s
            }
        is TurnEvent.TurnCompleted -> s.copy(
            phase = TurnPhase.COMPLETED,
            text = e.finalText?.takeIf { it.isNotBlank() } ?: s.text,
            pendingApproval = null,
            statusLine = null,
        )
        is TurnEvent.TurnFailed -> s.copy(
            phase = if (e.cancelled) TurnPhase.CANCELLED else TurnPhase.FAILED,
            error = e.message,
            pendingApproval = null,
            statusLine = null,
        )
    }

    /**
     * A non-actionable approval (HTTP/SSE mode) is resolved elsewhere, so any later progress event
     * means the agent moved on and the card can go.
     */
    private fun clearInformationalApproval(s: TurnSnapshot, e: TurnEvent): TurnSnapshot {
        val pending = s.pendingApproval ?: return s
        if (pending.actionable || e is TurnEvent.ApprovalRequested || e is TurnEvent.Commentary || e is TurnEvent.Progress) return s
        val cleared = s.copy(pendingApproval = null)
        return cleared.copy(phase = idlePhase(cleared))
    }

    /** Phase to return to when nothing is blocking: tools still running, else responding or thinking. */
    private fun idlePhase(s: TurnSnapshot): TurnPhase = when {
        s.pendingApproval != null -> TurnPhase.AWAITING_APPROVAL
        s.tools.any { it.state == ToolStatus.State.RUNNING } -> TurnPhase.RUNNING_TOOL
        s.phase == TurnPhase.RESPONDING -> TurnPhase.RESPONDING
        else -> TurnPhase.THINKING
    }

    private fun TurnSnapshot.withSeq(seq: Long?): TurnSnapshot =
        if (seq == null || (lastSeq != null && lastSeq >= seq)) this else copy(lastSeq = seq)
}
