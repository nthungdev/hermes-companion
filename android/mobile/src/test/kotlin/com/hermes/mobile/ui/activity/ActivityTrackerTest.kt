package com.hermes.mobile.ui.activity

import com.hermes.watch.protocol.ApprovalDecision
import com.hermes.watch.protocol.ApprovalRequest
import com.hermes.watch.protocol.ConnectionState
import com.hermes.watch.protocol.RuntimeInfo
import com.hermes.watch.protocol.TransportMode
import com.hermes.watch.protocol.TurnEvent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ActivityTrackerTest {
    private val tracker = ActivityTracker("p1")
    private val key = RequestKey("p1", "s1", "r1")

    private fun connected(epoch: String? = "e1", generation: Long = 1, approvals: Boolean = true, reset: Boolean = false) =
        ConnectionState.Connected(TransportMode.WEBSOCKET_RPC, RuntimeInfo(), approvals, epoch, reset, generation)

    private fun request(id: String = "r1", tool: String = "calendar.update", actionable: Boolean = true) =
        ApprovalRequest(id, "s1", "t1", tool, "Move standup to 10:00", "{\"when\":\"10:00\"}", actionable)

    private fun requested(id: String = "r1", seq: Long? = null, epoch: String? = "e1", tool: String = "calendar.update") =
        TurnEvent.ApprovalRequested("s1", "t1", request(id, tool), seq, epoch)

    private fun resolved(decision: ApprovalDecision?, id: String = "r1") =
        TurnEvent.ApprovalResolved("s1", "t1", id, decision)

    private val item get() = tracker.state.value.items.single()
    private val approval get() = item.approval!!

    private fun openRequest() {
        tracker.onConnection(connected())
        tracker.onEvent(TurnEvent.TurnStarted("s1", "t1"))
        tracker.onEvent(requested(seq = 3))
    }

    private fun claimToken(decision: ApprovalDecision = ApprovalDecision.ALLOW_ONCE): Long =
        (tracker.claim(key, decision) as ActivityTracker.Claim.Granted).token

    private fun claimResult(decision: ApprovalDecision = ApprovalDecision.ALLOW_ONCE) =
        (tracker.claim(key, decision) as? ActivityTracker.Claim.Refused)?.result

    @Test
    fun turnMovesFromWorkingToReadyForReview() {
        tracker.onConnection(connected())
        tracker.onEvent(TurnEvent.TurnStarted("s1", "t1"))
        assertEquals(ActivityCategory.WORKING, item.category)

        tracker.onEvent(TurnEvent.TurnCompleted("s1", "t1", "Done"))
        assertEquals(ActivityCategory.READY_FOR_REVIEW, item.category)
        assertEquals(0, tracker.state.value.actionableCount)
    }

    @Test
    fun openRequestNeedsInputAndCounts() {
        openRequest()

        assertEquals(ActivityCategory.NEEDS_INPUT, item.category)
        assertEquals(1, tracker.state.value.actionableCount)
        assertEquals(listOf(approval), tracker.state.value.pending)
        assertEquals("calendar.update", approval.toolName)
        assertEquals("{\"when\":\"10:00\"}", approval.argumentsJson)
        assertEquals(key, approval.key)
    }

    @Test
    fun approvalAloneNeverReportsToolSuccess() {
        openRequest()
        val token = claimToken()
        tracker.settleSent(key, token, ApprovalDecision.ALLOW_ONCE)

        assertEquals(RequestStatus.DECIDED, approval.status)
        assertEquals(ToolOutcome.NONE, item.toolOutcome)
        assertEquals(ActivityCategory.WORKING, item.category)
        assertEquals(0, tracker.state.value.actionableCount)
    }

    @Test
    fun toolResultAfterApprovalSetsOutcome() {
        tracker.onConnection(connected())
        tracker.onEvent(TurnEvent.ToolStarted("s1", "t1", "c1", "calendar.update", null, seq = 2))
        tracker.onEvent(requested(seq = 3))
        val token = claimToken()
        tracker.settleSent(key, token, ApprovalDecision.ALLOW_ONCE)
        tracker.onEvent(TurnEvent.ToolFinished("s1", "t1", "other", "web_search", true, null, seq = 4))
        assertEquals(ToolOutcome.NONE, item.toolOutcome)

        tracker.onEvent(TurnEvent.ToolFinished("s1", "t1", "c1", "calendar.update", false, "Calendar refused", seq = 5))
        assertEquals(ToolOutcome.FAILED, item.toolOutcome)
        assertEquals(RequestStatus.DECIDED, approval.status)
    }

    @Test
    fun successfulToolResultIsRecordedOnlyAfterAllow() {
        tracker.onConnection(connected())
        tracker.onEvent(TurnEvent.ToolStarted("s1", "t1", "c1", "calendar.update", null, seq = 2))
        tracker.onEvent(requested(seq = 3))
        tracker.onEvent(resolved(ApprovalDecision.ALLOW_ONCE))
        tracker.onEvent(TurnEvent.ToolFinished("s1", "t1", "c1", null, true, null, seq = 4))

        assertEquals(ToolOutcome.SUCCEEDED, item.toolOutcome)
    }

    @Test
    fun declinedRequestNeverReportsAToolOutcome() {
        tracker.onConnection(connected())
        tracker.onEvent(TurnEvent.ToolStarted("s1", "t1", "c1", "calendar.update", null, seq = 2))
        tracker.onEvent(requested(seq = 3))
        tracker.onEvent(resolved(ApprovalDecision.DECLINE))
        tracker.onEvent(TurnEvent.ToolFinished("s1", "t1", "c1", "calendar.update", true, null, seq = 4))
        tracker.onEvent(TurnEvent.TurnCompleted("s1", "t1", "Declined"))

        assertEquals(ToolOutcome.NONE, item.toolOutcome)
    }

    @Test
    fun toolResultThatPredatesTheRequestIsIgnored() {
        tracker.onConnection(connected())
        tracker.onEvent(requested(seq = 10))
        tracker.onEvent(resolved(ApprovalDecision.ALLOW_ONCE))
        tracker.onEvent(TurnEvent.ToolFinished("s1", "t1", "old", "calendar.update", true, null, seq = 4))

        assertEquals(ToolOutcome.NONE, item.toolOutcome)
    }

    @Test
    fun allowedToolWithoutResultIsUnknownWhenTurnEnds() {
        openRequest()
        tracker.onEvent(resolved(ApprovalDecision.ALLOW_ONCE))
        assertEquals(ToolOutcome.NONE, item.toolOutcome)

        tracker.onEvent(TurnEvent.TurnCompleted("s1", "t1", "I updated your calendar"))

        assertEquals(ToolOutcome.UNKNOWN, item.toolOutcome)
        assertEquals(ActivityCategory.READY_FOR_REVIEW, item.category)
    }

    @Test
    fun allowedToolWithoutResultIsUnknownAfterDisconnectAndReplayCanConfirmIt() {
        tracker.onConnection(connected())
        tracker.onEvent(TurnEvent.ToolStarted("s1", "t1", "c1", "calendar.update", null, seq = 2))
        tracker.onEvent(requested(seq = 3))
        tracker.onEvent(resolved(ApprovalDecision.ALLOW_ONCE))
        tracker.onConnection(ConnectionState.Disconnected)

        assertEquals(ToolOutcome.UNKNOWN, item.toolOutcome)
        assertEquals(ActivityCategory.ON_HOLD, item.category)

        tracker.onConnection(connected())
        tracker.onEvent(TurnEvent.ToolFinished("s1", "t1", "c1", "calendar.update", true, null, seq = 4))
        assertEquals(ToolOutcome.SUCCEEDED, item.toolOutcome)
    }

    @Test
    fun lateToolResultUpgradesFinishedTurn() {
        openRequest()
        tracker.onEvent(resolved(ApprovalDecision.ALLOW_ONCE))
        tracker.onEvent(TurnEvent.TurnCompleted("s1", "t1", null))
        assertEquals(ToolOutcome.UNKNOWN, item.toolOutcome)

        tracker.onEvent(TurnEvent.ToolFinished("s1", "t1", "c9", "calendar.update", true, null, seq = 9))
        assertEquals(ToolOutcome.SUCCEEDED, item.toolOutcome)
    }

    @Test
    fun withdrawnRequestStaysInspectableButNotActionable() {
        openRequest()
        tracker.onEvent(resolved(null))

        assertEquals(RequestStatus.WITHDRAWN, approval.status)
        assertEquals("calendar.update", approval.toolName)
        assertEquals(0, tracker.state.value.actionableCount)
        assertEquals(emptyList<ObservedApproval>(), tracker.state.value.pending)
        assertEquals(DecisionResult.AlreadyResolved, claimResult())
    }

    @Test
    fun withdrawnRequestReopensOnlyWhenTheGatewayRepeatsIt() {
        openRequest()
        tracker.onEvent(resolved(null))
        tracker.onEvent(requested(seq = 6))

        assertEquals(RequestStatus.OPEN, approval.status)
        assertEquals(1, tracker.state.value.actionableCount)
    }

    @Test
    fun cancelledTurnClearsBadgeAndKeepsRequestInspectable() {
        openRequest()
        tracker.onEvent(TurnEvent.TurnFailed("s1", "t1", "Cancelled", cancelled = true))

        assertEquals(RequestStatus.CANCELLED, approval.status)
        assertEquals(ActivityCategory.ON_HOLD, item.category)
        assertEquals(0, tracker.state.value.actionableCount)
        assertEquals(DecisionResult.Stale, claimResult())

        tracker.onEvent(requested(seq = 7))
        assertEquals(RequestStatus.CANCELLED, approval.status)
        assertEquals(0, tracker.state.value.actionableCount)
    }

    @Test
    fun clientSideCancellationAlsoClearsTheBadge() {
        openRequest()
        tracker.endTurn("s1", "t1", cancelled = true)

        assertEquals(RequestStatus.CANCELLED, approval.status)
        assertEquals(0, tracker.state.value.actionableCount)
    }

    @Test
    fun resolvedRequestCannotBeResurrectedByReplay() {
        openRequest()
        tracker.onEvent(resolved(ApprovalDecision.DECLINE))
        tracker.onEvent(requested(seq = 8))

        assertEquals(RequestStatus.DECIDED, approval.status)
        assertEquals(ApprovalDecision.DECLINE, approval.decision)
        assertEquals(0, tracker.state.value.actionableCount)
        assertTrue(tracker.isClosed("s1", "r1"))
        assertEquals(DecisionResult.AlreadyResolved, claimResult())
    }

    @Test
    fun requestDecidedHereCannotBeResurrectedByReplay() {
        openRequest()
        val token = claimToken()
        tracker.settleSent(key, token, ApprovalDecision.ALLOW_ONCE)
        tracker.onEvent(requested(seq = 8))

        assertEquals(RequestStatus.DECIDED, approval.status)
        assertEquals(0, tracker.state.value.actionableCount)
    }

    @Test
    fun requestResolvedBeforeItWasSeenStaysClosed() {
        tracker.onConnection(connected())
        tracker.onEvent(resolved(ApprovalDecision.ALLOW_ONCE))
        tracker.onEvent(requested())

        assertEquals(emptyList<ObservedActivity>(), tracker.state.value.items)
        assertEquals(DecisionResult.AlreadyResolved, claimResult())
    }

    @Test
    fun secondClaimWhileFirstIsSendingIsRefused() {
        openRequest()

        assertTrue(tracker.claim(key, ApprovalDecision.ALLOW_ONCE) is ActivityTracker.Claim.Granted)
        assertTrue(approval.sending)
        assertEquals(0, tracker.state.value.actionableCount)
        assertEquals(DecisionResult.AlreadyResolved, claimResult(ApprovalDecision.DECLINE))
    }

    @Test
    fun failedSendReopensTheRequestForAnotherAttempt() {
        openRequest()
        tracker.settleFailed(key, claimToken())

        assertEquals(1, tracker.state.value.actionableCount)
        assertTrue(tracker.claim(key, ApprovalDecision.ALLOW_ONCE) is ActivityTracker.Claim.Granted)
    }

    @Test
    fun offlineBlocksDecisionsAndOnlyAReplayedRequestRestoresThem() {
        openRequest()
        tracker.onConnection(ConnectionState.Reconnecting(1, "lost"))

        assertEquals(0, tracker.state.value.actionableCount)
        assertEquals(DecisionBlock.OFFLINE, approval.block)
        assertEquals(ActivityCategory.ON_HOLD, item.category)
        assertEquals(listOf(approval), tracker.state.value.pending)
        assertEquals(DecisionResult.Unavailable(UnavailableReason.OFFLINE), claimResult())

        tracker.onConnection(connected())
        assertEquals(DecisionBlock.RECONCILING, approval.block)
        assertEquals(DecisionResult.Stale, claimResult())

        tracker.onEvent(requested(seq = 6))
        assertNull(approval.block)
        assertEquals(1, tracker.state.value.actionableCount)
        assertEquals(ActivityCategory.NEEDS_INPUT, item.category)
    }

    @Test
    fun httpOnlyRequestIsInformationalAndNotCounted() {
        tracker.onConnection(connected(approvals = false))
        tracker.onEvent(TurnEvent.ApprovalRequested("s1", "t1", request(actionable = false)))

        assertEquals(DecisionBlock.HTTP_ONLY, approval.block)
        assertEquals(0, tracker.state.value.actionableCount)
        assertEquals(ActivityCategory.WORKING, item.category)
        assertEquals(DecisionResult.Unavailable(UnavailableReason.HTTP_ONLY), claimResult())
    }

    @Test
    fun requestOnAConnectionWithoutApprovalsIsNotActionable() {
        tracker.onConnection(connected(approvals = false))
        tracker.onEvent(requested())

        assertEquals(DecisionBlock.HTTP_ONLY, approval.block)
        assertEquals(DecisionResult.Unavailable(UnavailableReason.HTTP_ONLY), claimResult())
    }

    @Test
    fun requestBeforeAnyConnectionIsOffline() {
        tracker.onEvent(requested())

        assertEquals(DecisionResult.Unavailable(UnavailableReason.OFFLINE), claimResult())
    }

    @Test
    fun epochChangeMakesRequestStale() {
        openRequest()
        tracker.onConnection(connected(epoch = "e2"))

        assertEquals(DecisionBlock.RECONCILING, approval.block)
        assertEquals(0, tracker.state.value.actionableCount)
        assertEquals(DecisionResult.Stale, claimResult())
    }

    @Test
    fun requestFromAnOlderEpochIsNotActionable() {
        tracker.onConnection(connected(epoch = "e2"))
        tracker.onEvent(requested(epoch = "e1"))

        assertEquals(DecisionBlock.RECONCILING, approval.block)
        assertEquals(DecisionResult.Stale, claimResult())
    }

    @Test
    fun repeatedRequestOnTheCurrentEpochRestoresIt() {
        openRequest()
        tracker.onConnection(connected(epoch = "e2"))
        tracker.onEvent(requested(epoch = "e2", seq = 1))

        assertNull(approval.block)
        assertEquals(1, tracker.state.value.actionableCount)
    }

    @Test
    fun generationChangeMakesRequestStaleUntilRepeated() {
        openRequest()
        tracker.onConnection(connected(generation = 2))

        assertEquals(DecisionResult.Stale, claimResult())
        tracker.onEvent(requested(seq = 9))
        assertEquals(1, tracker.state.value.actionableCount)
    }

    @Test
    fun replayResetMakesRequestStale() {
        openRequest()
        tracker.onConnection(connected(reset = true))

        assertEquals(DecisionResult.Stale, claimResult())
        assertEquals(ActivityCategory.ON_HOLD, item.category)
    }

    @Test
    fun losslessReconnectResumesWorkingTurnWithoutRequest() {
        tracker.onConnection(connected())
        tracker.onEvent(TurnEvent.TurnStarted("s1", "t1"))
        tracker.onConnection(ConnectionState.Disconnected)
        assertEquals(ActivityCategory.ON_HOLD, item.category)

        tracker.onConnection(connected())
        assertEquals(ActivityCategory.WORKING, item.category)
    }

    @Test
    fun streamGapKeepsTurnOnHoldUntilEventsResume() {
        openRequest()
        tracker.interrupt("s1")

        assertEquals(ActivityCategory.ON_HOLD, item.category)
        assertEquals(DecisionResult.Stale, claimResult())
        tracker.onConnection(connected())
        assertEquals(ActivityCategory.ON_HOLD, item.category)

        tracker.onEvent(requested(seq = 9))
        assertEquals(ActivityCategory.NEEDS_INPUT, item.category)
    }

    @Test
    fun stoppingObservationHoldsTheTurnAndItsRequest() {
        openRequest()
        tracker.interruptAll()

        assertEquals(ActivityCategory.ON_HOLD, item.category)
        assertEquals(0, tracker.state.value.actionableCount)
    }

    @Test
    fun profileSwitchClearsStateAndInvalidatesKeys() {
        openRequest()
        tracker.switchProfile("p2")

        assertEquals(ActivityState.EMPTY, tracker.state.value)
        assertEquals(DecisionResult.Stale, claimResult())
        assertEquals(RequestKey("p2", "s1", "r1"), tracker.keyFor("s1", "r1"))
    }

    @Test
    fun profileSwitchDoesNotLetOldDecisionLandOnNewState() {
        openRequest()
        val token = claimToken()
        tracker.switchProfile("p2")
        tracker.onConnection(connected())
        tracker.onEvent(requested())
        tracker.settleSent(key, token, ApprovalDecision.ALLOW_ONCE)

        val other = tracker.state.value.items.single().approval!!
        assertEquals(RequestKey("p2", "s1", "r1"), other.key)
        assertEquals(RequestStatus.OPEN, other.status)
        assertEquals(1, tracker.state.value.actionableCount)
    }

    @Test
    fun decidedRequestStaysClosedAfterSwitchingAwayAndBack() {
        openRequest()
        tracker.onEvent(resolved(ApprovalDecision.ALLOW_ONCE))
        tracker.switchProfile("p2")
        tracker.switchProfile("p1")
        tracker.onConnection(connected())
        tracker.onEvent(requested())

        assertEquals(emptyList<ObservedActivity>(), tracker.state.value.items)
    }

    @Test
    fun unknownKeyIsStale() {
        openRequest()

        assertEquals(DecisionResult.Stale, (tracker.claim(RequestKey("p1", "s1", "nope"), ApprovalDecision.ALLOW_ONCE) as ActivityTracker.Claim.Refused).result)
        assertEquals(DecisionResult.Stale, (tracker.claim(RequestKey("p1", "other", "r1"), ApprovalDecision.ALLOW_ONCE) as ActivityTracker.Claim.Refused).result)
    }

    @Test
    fun newerRequestInTheSameTurnClosesTheOlderOne() {
        openRequest()
        tracker.onEvent(requested(id = "r2", seq = 5))

        assertEquals("r2", approval.key.requestId)
        tracker.onEvent(requested(id = "r1", seq = 6))
        assertEquals("r2", approval.key.requestId)
    }

    @Test
    fun sendSettlingAfterANewerRequestSupersededItDoesNotTouchTheNewRequest() {
        openRequest()
        val token = claimToken()
        tracker.onEvent(requested(id = "r2", seq = 5))

        tracker.settleSent(key, token, ApprovalDecision.ALLOW_ONCE)

        assertEquals("r2", approval.key.requestId)
        assertEquals(RequestStatus.OPEN, approval.status)
        assertEquals(1, tracker.state.value.actionableCount)
        assertTrue(tracker.isClosed("s1", "r1"))
        tracker.onEvent(requested(id = "r1", seq = 6))
        assertEquals("r2", approval.key.requestId)
    }

    @Test
    fun delayedSettleAfterAProfileRoundTripLeavesTheFreshRequestOpenAndOpenToReplay() {
        openRequest()
        val token = claimToken()
        tracker.switchProfile("p2")
        tracker.switchProfile("p1")
        tracker.onConnection(connected(epoch = "e2", generation = 2))
        tracker.onEvent(requested(seq = 1, epoch = "e2"))

        tracker.settleSent(key, token, ApprovalDecision.ALLOW_ONCE)
        assertEquals(RequestStatus.OPEN, approval.status)
        assertEquals(1, tracker.state.value.actionableCount)
        assertEquals(false, tracker.isClosed("s1", "r1"))

        assertEquals(null, tracker.settleFailed(key, token))
        assertEquals(null, tracker.settleUncertain(key, token))
        assertNull(approval.block)

        // The fresh request is answered on its own claim and only then closes.
        val fresh = claimToken(ApprovalDecision.DECLINE)
        tracker.settleSent(key, fresh, ApprovalDecision.DECLINE)
        assertEquals(RequestStatus.DECIDED, approval.status)
        assertEquals(ApprovalDecision.DECLINE, approval.decision)
        assertTrue(tracker.isClosed("s1", "r1"))
    }

    @Test
    fun aClaimIsSettledOnlyOnce() {
        openRequest()
        val token = claimToken()
        tracker.settleSent(key, token, ApprovalDecision.ALLOW_ONCE)

        assertEquals(null, tracker.settleFailed(key, token))
        assertEquals(RequestStatus.DECIDED, approval.status)
        assertEquals(ApprovalDecision.ALLOW_ONCE, approval.decision)
    }

    @Test
    fun repeatedRequestKeepsTheClaimOfASendStillInFlight() {
        openRequest()
        val token = claimToken()
        tracker.onEvent(resolved(null))
        tracker.onEvent(requested(seq = 6))

        assertEquals(true, approval.sending)
        assertEquals(RequestStatus.OPEN, approval.status)
        assertEquals(0, tracker.state.value.actionableCount)
        assertEquals(DecisionResult.AlreadyResolved, claimResult(ApprovalDecision.DECLINE))

        assertEquals(RequestStatus.OPEN, tracker.settleFailed(key, token))
        assertEquals(1, tracker.state.value.actionableCount)
    }

    @Test
    fun supersededWithdrawnRequestStaysClosedWhenTheGatewayRepeatsItsId() {
        openRequest()
        tracker.onEvent(resolved(null))
        tracker.onEvent(requested(id = "r2", seq = 5))
        tracker.onEvent(requested(id = "r1", seq = 6))

        assertEquals("r2", approval.key.requestId)
        assertTrue(tracker.isClosed("s1", "r1"))
    }

    @Test
    fun explicitWithdrawalIsInspectableAndNotCountedOrClosed() {
        openRequest()
        tracker.onEvent(resolved(null))

        assertEquals(RequestStatus.WITHDRAWN, approval.status)
        assertNull(approval.decision)
        assertNull(approval.block)
        assertEquals(ToolOutcome.NONE, item.toolOutcome)
        assertEquals(0, tracker.state.value.actionableCount)
        assertEquals(DecisionResult.AlreadyResolved, claimResult())
        // A decision closes the request for good. A withdrawal does not.
        assertEquals(false, tracker.isClosed("s1", "r1"))
    }

    @Test
    fun withdrawalCausedByAReconnectIsRestoredOnlyByTheGatewayRepeatingTheRequest() {
        openRequest()
        // The transport reports a lost socket as a withdrawal and then the connection state follows.
        tracker.onEvent(resolved(null))
        tracker.onConnection(ConnectionState.Disconnected)
        tracker.onConnection(connected())

        assertEquals(RequestStatus.WITHDRAWN, approval.status)
        assertEquals(0, tracker.state.value.actionableCount)
        assertEquals(DecisionResult.AlreadyResolved, claimResult())

        tracker.onEvent(requested(seq = 6))
        assertEquals(RequestStatus.OPEN, approval.status)
        assertNull(approval.block)
        assertEquals(1, tracker.state.value.actionableCount)
    }

    @Test
    fun withdrawalReportedAfterTheConnectionDroppedIsRestoredTheSameWay() {
        openRequest()
        tracker.onConnection(ConnectionState.Disconnected)
        tracker.onEvent(resolved(null))
        tracker.onConnection(connected())
        tracker.onEvent(requested(seq = 6))

        assertEquals(RequestStatus.OPEN, approval.status)
        assertEquals(1, tracker.state.value.actionableCount)
    }

    @Test
    fun withdrawnRequestRepeatedFromAnOlderEpochIsNotActionable() {
        openRequest()
        tracker.onEvent(resolved(null))
        tracker.onConnection(connected(epoch = "e2", generation = 2))
        tracker.onEvent(requested(seq = 2, epoch = "e1"))

        assertEquals(RequestStatus.OPEN, approval.status)
        assertEquals(DecisionBlock.RECONCILING, approval.block)
        assertEquals(0, tracker.state.value.actionableCount)
        assertEquals(DecisionResult.Stale, claimResult())
    }

    @Test
    fun decidedRequestIsNeverRestoredByAReconnectReplay() {
        openRequest()
        tracker.onEvent(resolved(ApprovalDecision.ALLOW_ONCE))
        tracker.onConnection(ConnectionState.Disconnected)
        tracker.onConnection(connected(generation = 2))
        tracker.onEvent(requested(seq = 6))

        assertEquals(RequestStatus.DECIDED, approval.status)
        assertEquals(0, tracker.state.value.actionableCount)
        assertTrue(tracker.isClosed("s1", "r1"))
    }
}
