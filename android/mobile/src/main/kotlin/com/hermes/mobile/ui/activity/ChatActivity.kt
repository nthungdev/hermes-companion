package com.hermes.mobile.ui.activity

import com.hermes.watch.protocol.ApprovalDecision
import com.hermes.watch.protocol.ApprovalRequest
import com.hermes.watch.protocol.Redaction
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.StateFlow

/** Sends one approval reply to the current gateway. Throws when the reply could not be sent. */
internal fun interface DecisionTransport {
    suspend fun send(request: ApprovalRequest, decision: ApprovalDecision)
}

/**
 * [PhoneActivity] backed by an [ActivityTracker]. The tracker admits one sender per request, so two screens that
 * answer the same request at once produce one reply.
 */
internal class ChatActivity(
    private val tracker: ActivityTracker,
    private val transport: DecisionTransport,
) : PhoneActivity {
    override val state: StateFlow<ActivityState> get() = tracker.state

    override suspend fun decide(key: RequestKey, decision: ApprovalDecision): DecisionResult {
        val claim = when (val claimed = tracker.claim(key, decision)) {
            is ActivityTracker.Claim.Refused -> return claimed.result
            is ActivityTracker.Claim.Granted -> claimed
        }
        try {
            transport.send(claim.request, decision)
        } catch (e: CancellationException) {
            // The reply may already have left. Wait for the gateway to confirm before offering the request again.
            tracker.settleUncertain(key, claim.token)
            throw e
        } catch (e: Exception) {
            when (tracker.settleFailed(key, claim.token)) {
                RequestStatus.OPEN -> Unit
                null -> return DecisionResult.Stale
                else -> return DecisionResult.AlreadyResolved
            }
            return DecisionResult.Unavailable(
                UnavailableReason.SEND_FAILED,
                Redaction.redact(e.message ?: "Could not submit approval"),
            )
        }
        tracker.settleSent(key, claim.token, decision)
        return DecisionResult.Sent
    }
}
