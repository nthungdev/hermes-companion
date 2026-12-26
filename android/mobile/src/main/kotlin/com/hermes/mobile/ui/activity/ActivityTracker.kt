package com.hermes.mobile.ui.activity

import com.hermes.watch.protocol.ApprovalDecision
import com.hermes.watch.protocol.ApprovalRequest
import com.hermes.watch.protocol.ConnectionState
import com.hermes.watch.protocol.TurnEvent
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Folds validated turn events and connection changes into [ActivityState].
 *
 * The caller owns turn assembly and replay. It passes only events it accepted, so a replayed or out-of-order event
 * never reaches this class. Every method is synchronized, and [claim] is the single point that decides which of
 * several concurrent decisions may send.
 */
internal class ActivityTracker(initialProfileId: String = RequestKey.LOCAL_PROFILE) {
    private enum class Phase { LIVE, COMPLETED, FAILED, CANCELLED }

    private data class Link(
        val connected: Boolean = false,
        val approvalsSupported: Boolean = false,
        val epoch: String? = null,
        val generation: Long? = null,
    )

    private data class Req(
        val raw: ApprovalRequest,
        val key: RequestKey,
        val status: RequestStatus = RequestStatus.OPEN,
        val decision: ApprovalDecision? = null,
        val sending: Boolean = false,
        val pendingDecision: ApprovalDecision? = null,
        /**
         * Which claim is sending. A settle applies only to the claim that is still current, so a send that outlives
         * a profile switch, a reopen or a newer request cannot change the request that took its place.
         */
        val claim: Long? = null,
        /** The gateway must repeat the request before it can be answered again. */
        val reconcile: Boolean = false,
        val epoch: String?,
        val generation: Long?,
        val seq: Long?,
        /** The tool call this request guards, when the tool start was seen before the request. */
        val callId: String?,
    )

    private data class Entry(
        val id: String,
        val sessionId: String,
        val turnId: String?,
        val phase: Phase = Phase.LIVE,
        val interrupted: Boolean = false,
        /** Events may be missing, so only a repeated request or a resync clears this. */
        val gap: Boolean = false,
        val request: Req? = null,
        val outcome: ToolOutcome = ToolOutcome.NONE,
        val summary: String? = null,
        val calls: Map<String, String> = emptyMap(),
        val lastCallId: String? = null,
        val order: Long = 0,
    )

    private val lock = Any()
    private var profileId = initialProfileId
    private var link = Link()
    private var entries = LinkedHashMap<String, Entry>()
    private val closed = LinkedHashSet<RequestKey>()
    private var order = 0L
    private var claimCounter = 0L
    private val mutableState = MutableStateFlow(ActivityState.EMPTY)

    val state: StateFlow<ActivityState> = mutableState.asStateFlow()

    /** Drops everything visible. Keys of the old profile become stale. Closed requests stay closed. */
    fun switchProfile(id: String) = synchronized(lock) {
        profileId = id
        entries = LinkedHashMap()
        publish()
    }

    /** The key a caller must use for a request of the current profile. */
    fun keyFor(sessionId: String, requestId: String): RequestKey = synchronized(lock) {
        RequestKey(profileId, sessionId, requestId)
    }

    /** True when the request was decided, withdrawn or cancelled, so a replay must not show it again. */
    fun isClosed(sessionId: String, requestId: String): Boolean = synchronized(lock) {
        RequestKey(profileId, sessionId, requestId) in closed
    }

    fun onConnection(connection: ConnectionState) = synchronized(lock) {
        val connected = connection as? ConnectionState.Connected
        val previousGeneration = link.generation
        link = if (connected == null) {
            link.copy(connected = false)
        } else {
            Link(true, connected.approvalsSupported, connected.replayEpoch, connected.replayGeneration)
        }
        val lost = connected != null &&
            (connected.replayReset || (previousGeneration != null && previousGeneration != connected.replayGeneration))
        entries.replaceAll { _, entry ->
            when {
                entry.phase != Phase.LIVE -> entry
                connected == null -> entry.interrupt(gap = false)
                lost -> entry.interrupt(gap = true)
                entry.gap -> entry
                else -> entry.copy(interrupted = false)
            }
        }
        publish()
    }

    /** The stream lost events, or the chat stopped following this session. Requests wait for the gateway to repeat them. */
    fun interrupt(sessionId: String) = synchronized(lock) {
        entries.replaceAll { _, entry ->
            if (entry.sessionId == sessionId && entry.phase == Phase.LIVE) entry.interrupt(gap = true) else entry
        }
        publish()
    }

    /** Stops following everything, for example when the open chat changes. */
    fun interruptAll() = synchronized(lock) {
        entries.replaceAll { _, entry -> if (entry.phase == Phase.LIVE) entry.interrupt(gap = true) else entry }
        publish()
    }

    /** The user or the client ended the turn. */
    fun endTurn(sessionId: String, turnId: String?, cancelled: Boolean) = synchronized(lock) {
        val entry = findLive(sessionId, turnId) ?: return@synchronized
        put(entry.finish(if (cancelled) Phase.CANCELLED else Phase.FAILED))
        publish()
    }

    fun onEvent(event: TurnEvent) = synchronized(lock) {
        val sessionId = event.sessionId ?: return@synchronized
        when (event) {
            is TurnEvent.TurnStarted, is TurnEvent.TextDelta, is TurnEvent.Commentary, is TurnEvent.Progress ->
                live(sessionId, event.turnId)?.let { put(it.touch()) }
            is TurnEvent.ToolStarted -> live(sessionId, event.turnId)?.let {
                put(
                    it.touch().copy(
                        summary = event.summary ?: "Running ${event.toolName}",
                        calls = it.calls + (event.callId to event.toolName),
                        lastCallId = event.callId,
                    ),
                )
            }
            is TurnEvent.ToolFinished -> toolFinished(sessionId, event)
            is TurnEvent.ApprovalRequested -> approvalRequested(sessionId, event)
            is TurnEvent.ApprovalResolved -> approvalResolved(sessionId, event)
            is TurnEvent.TurnCompleted -> findLive(sessionId, event.turnId)?.let { put(it.finish(Phase.COMPLETED)) }
            is TurnEvent.TurnFailed ->
                findLive(sessionId, event.turnId)?.let { put(it.finish(if (event.cancelled) Phase.CANCELLED else Phase.FAILED)) }
        }
        publish()
    }

    sealed interface Claim {
        data class Granted(val request: ApprovalRequest, val token: Long) : Claim
        data class Refused(val result: DecisionResult) : Claim
    }

    /** Takes the right to send [decision]. Only one concurrent caller gets [Claim.Granted] for a request. */
    fun claim(key: RequestKey, decision: ApprovalDecision): Claim = synchronized(lock) {
        val entry = entries.values.firstOrNull { it.request?.key == key }
        val req = entry?.request
        val refused: DecisionResult? = when {
            key.profileId != profileId -> DecisionResult.Stale
            req == null -> if (key in closed) DecisionResult.AlreadyResolved else DecisionResult.Stale
            req.status == RequestStatus.DECIDED || req.status == RequestStatus.WITHDRAWN -> DecisionResult.AlreadyResolved
            req.status == RequestStatus.CANCELLED -> DecisionResult.Stale
            req.sending -> DecisionResult.AlreadyResolved
            else -> when (blockOf(req)) {
                DecisionBlock.OFFLINE -> DecisionResult.Unavailable(UnavailableReason.OFFLINE)
                DecisionBlock.HTTP_ONLY -> DecisionResult.Unavailable(UnavailableReason.HTTP_ONLY)
                DecisionBlock.RECONCILING -> DecisionResult.Stale
                null -> null
            }
        }
        if (refused != null) return@synchronized Claim.Refused(refused)
        val token = ++claimCounter
        put(entry!!.copy(request = req!!.copy(sending = true, pendingDecision = decision, claim = token)))
        publish()
        Claim.Granted(req.raw, token)
    }

    /**
     * The gateway accepted the decision. The request closes unless the gateway already closed it.
     * Does nothing when [token] is no longer the current claim, for example after a profile switch.
     */
    fun settleSent(key: RequestKey, token: Long, decision: ApprovalDecision) = synchronized(lock) {
        val entry = currentClaim(key, token) ?: return@synchronized
        val req = entry.request!!
        rememberClosed(key)
        val next = if (req.status == RequestStatus.OPEN) {
            req.copy(status = RequestStatus.DECIDED, decision = decision, sending = false, pendingDecision = null, claim = null)
        } else {
            req.copy(sending = false, pendingDecision = null, claim = null)
        }
        put(entry.copy(request = next))
        publish()
    }

    /**
     * Sending failed and nothing is known to have left the client. The request can be answered again.
     * Returns the request's status, or null when the claim is no longer current.
     */
    fun settleFailed(key: RequestKey, token: Long): RequestStatus? = settleUnsent(key, token, reconcile = false)

    /** The caller was cancelled mid-send, so a reply may or may not have left. Wait for the gateway to confirm. */
    fun settleUncertain(key: RequestKey, token: Long): RequestStatus? = settleUnsent(key, token, reconcile = true)

    private fun settleUnsent(key: RequestKey, token: Long, reconcile: Boolean): RequestStatus? = synchronized(lock) {
        val entry = currentClaim(key, token) ?: return@synchronized null
        val req = entry.request!!
        put(
            entry.copy(
                request = req.copy(
                    sending = false, pendingDecision = null, claim = null, reconcile = req.reconcile || reconcile,
                ),
            ),
        )
        publish()
        req.status
    }

    private fun currentClaim(key: RequestKey, token: Long): Entry? =
        entries.values.firstOrNull { it.request?.key == key && it.request?.claim == token }

    private fun approvalRequested(sessionId: String, event: TurnEvent.ApprovalRequested) {
        val request = event.request
        val key = RequestKey(profileId, sessionId, request.requestId)
        if (key in closed) return
        val entry = live(sessionId, event.turnId ?: request.turnId) ?: return
        val existing = entry.request
        if (existing != null && existing.key == key) {
            // A withdrawal may be a dropped socket. The gateway repeating the request, which the caller has already
            // checked against the replay cursor, reopens it. A decided or cancelled request never reopens.
            if (existing.status != RequestStatus.OPEN && existing.status != RequestStatus.WITHDRAWN) return
            put(
                entry.touch().copy(
                    request = existing.copy(
                        raw = request,
                        status = RequestStatus.OPEN,
                        // A repeat keeps the claim of a send still in flight, so no second reply can leave. The send
                        // settles the request: accepted closes it, a confirmed failure leaves it open for one retry.
                        reconcile = false,
                        epoch = event.replayEpoch ?: existing.epoch,
                        generation = link.generation,
                        seq = event.seq ?: existing.seq,
                    ),
                ),
            )
            return
        }
        // The newer request supersedes the old one, whatever its status, so the gateway repeating the old id cannot
        // replace the current request. A send still in flight for the old one settles as a no-op and its tool result,
        // which this entry no longer tracks, is not shown.
        if (existing != null) rememberClosed(existing.key)
        val call = entry.lastCallId?.takeIf { entry.calls[it] == request.toolName }
        put(
            entry.touch().copy(
                request = Req(
                    raw = request, key = key, epoch = event.replayEpoch, generation = link.generation,
                    seq = event.seq, callId = call,
                ),
                outcome = ToolOutcome.NONE,
                summary = request.summary,
            ),
        )
    }

    private fun approvalResolved(sessionId: String, event: TurnEvent.ApprovalResolved) {
        val key = RequestKey(profileId, sessionId, event.requestId)
        if (event.decision != null) rememberClosed(key)
        val entry = entries.values.firstOrNull { it.request?.key == key } ?: return
        val req = entry.request ?: return
        if (req.status != RequestStatus.OPEN) return
        val resolved = if (event.decision != null) {
            req.copy(status = RequestStatus.DECIDED, decision = event.decision, reconcile = false)
        } else {
            req.copy(status = RequestStatus.WITHDRAWN, reconcile = false)
        }
        put(entry.copy(request = resolved))
    }

    private fun toolFinished(sessionId: String, event: TurnEvent.ToolFinished) {
        val entry = findAny(sessionId, event.turnId) ?: return
        val req = entry.request ?: return
        val granted = when {
            req.status == RequestStatus.DECIDED -> req.decision
            req.status == RequestStatus.OPEN && req.sending -> req.pendingDecision
            else -> null
        }
        if (granted == null || granted == ApprovalDecision.DECLINE) return
        if (entry.outcome == ToolOutcome.SUCCEEDED || entry.outcome == ToolOutcome.FAILED) return
        val name = event.toolName ?: entry.calls[event.callId]
        val seq = event.seq
        val matches = if (req.callId != null) {
            req.callId == event.callId
        } else {
            name == req.raw.toolName && (req.seq == null || seq == null || seq > req.seq)
        }
        if (!matches) return
        put(entry.copy(outcome = if (event.success) ToolOutcome.SUCCEEDED else ToolOutcome.FAILED, summary = event.summary ?: entry.summary))
    }

    private fun Entry.touch(): Entry = copy(interrupted = false, gap = false)

    private fun Entry.interrupt(gap: Boolean): Entry = copy(
        interrupted = true,
        gap = this.gap || gap,
        request = request?.let { if (it.status == RequestStatus.OPEN) it.copy(reconcile = true) else it },
        outcome = unknownIfUnconfirmed(),
    )

    private fun Entry.finish(next: Phase): Entry {
        val req = request
        val ended = if (req != null && req.status == RequestStatus.OPEN) {
            rememberClosed(req.key)
            req.copy(status = RequestStatus.CANCELLED, sending = false, pendingDecision = null)
        } else {
            req
        }
        return copy(phase = next, interrupted = false, gap = false, request = ended, outcome = unknownIfUnconfirmed())
    }

    /** An allowed tool with no result becomes unknown once nothing more is guaranteed to arrive. */
    private fun Entry.unknownIfUnconfirmed(): ToolOutcome {
        val req = request ?: return outcome
        val allowed = req.status == RequestStatus.DECIDED && req.decision != null && req.decision != ApprovalDecision.DECLINE
        return if (allowed && outcome == ToolOutcome.NONE) ToolOutcome.UNKNOWN else outcome
    }

    private fun blockOf(req: Req): DecisionBlock? = when {
        !link.connected -> DecisionBlock.OFFLINE
        !req.raw.actionable || !link.approvalsSupported -> DecisionBlock.HTTP_ONLY
        req.reconcile -> DecisionBlock.RECONCILING
        req.epoch != null && link.epoch != null && req.epoch != link.epoch -> DecisionBlock.RECONCILING
        req.generation != null && link.generation != null && req.generation != link.generation -> DecisionBlock.RECONCILING
        else -> null
    }

    private fun findLive(sessionId: String, turnId: String?): Entry? =
        entries.values.lastOrNull {
            it.sessionId == sessionId && it.phase == Phase.LIVE && (turnId == null || it.turnId == null || it.turnId == turnId)
        }

    private fun findAny(sessionId: String, turnId: String?): Entry? =
        entries.values.lastOrNull { it.sessionId == sessionId && (turnId == null || it.turnId == turnId) }

    /** The live entry of the turn, created on first sight. A finished turn is never reopened. */
    private fun live(sessionId: String, turnId: String?): Entry? {
        findLive(sessionId, turnId)?.let { found ->
            return if (found.turnId == null && turnId != null) found.copy(turnId = turnId, id = entryId(sessionId, turnId)).also {
                entries.remove(found.id)
            } else {
                found
            }
        }
        if (turnId != null && entries.values.any { it.sessionId == sessionId && it.turnId == turnId }) return null
        val id = entryId(sessionId, turnId)
        return Entry(id = id, sessionId = sessionId, turnId = turnId)
    }

    private fun entryId(sessionId: String, turnId: String?) = "turn:$profileId/$sessionId/${turnId ?: "pending"}"

    private fun put(entry: Entry) {
        entries[entry.id] = entry.copy(order = ++order)
        if (entries.size > MAX_ENTRIES) {
            val evict = entries.values.firstOrNull { it.phase != Phase.LIVE && it.request?.status != RequestStatus.OPEN }
            if (evict != null) entries.remove(evict.id)
        }
    }

    private fun rememberClosed(key: RequestKey) {
        closed.add(key)
        while (closed.size > MAX_CLOSED) closed.remove(closed.first())
    }

    private fun categoryOf(entry: Entry, approval: ObservedApproval?): ActivityCategory = when {
        approval != null && approval.status == RequestStatus.OPEN && approval.block == null -> ActivityCategory.NEEDS_INPUT
        approval != null && approval.status == RequestStatus.OPEN && approval.block != DecisionBlock.HTTP_ONLY -> ActivityCategory.ON_HOLD
        entry.interrupted || entry.phase == Phase.FAILED || entry.phase == Phase.CANCELLED -> ActivityCategory.ON_HOLD
        entry.phase == Phase.COMPLETED -> ActivityCategory.READY_FOR_REVIEW
        else -> ActivityCategory.WORKING
    }

    private fun publish() {
        val items = entries.values.sortedByDescending { it.order }.map { entry ->
            val req = entry.request
            val approval = req?.let {
                ObservedApproval(
                    key = it.key,
                    turnId = entry.turnId,
                    toolName = it.raw.toolName,
                    summary = it.raw.summary,
                    argumentsJson = it.raw.argumentsJson,
                    status = it.status,
                    decision = it.decision,
                    sending = it.sending,
                    block = if (it.status == RequestStatus.OPEN) blockOf(it) else null,
                    decisions = it.raw.decisions,
                )
            }
            ObservedActivity(
                id = entry.id,
                profileId = profileId,
                sessionId = entry.sessionId,
                turnId = entry.turnId,
                category = categoryOf(entry, approval),
                summary = entry.summary,
                approval = approval,
                toolOutcome = entry.outcome,
                order = entry.order,
            )
        }
        val approvals = items.mapNotNull { it.approval }
        mutableState.value = ActivityState(
            items = items,
            actionableCount = approvals.count { it.actionable },
            pending = approvals.filter { it.status == RequestStatus.OPEN },
        )
    }

    private companion object {
        const val MAX_ENTRIES = 64
        const val MAX_CLOSED = 512
    }
}
