package com.hermes.mobile.ui.activity

import com.hermes.watch.protocol.ApprovalDecision
import com.hermes.watch.protocol.ApprovalRequest
import com.hermes.watch.protocol.ConnectionState
import com.hermes.watch.protocol.RuntimeInfo
import com.hermes.watch.protocol.TransportMode
import com.hermes.watch.protocol.TurnEvent
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.util.concurrent.atomic.AtomicInteger

@OptIn(ExperimentalCoroutinesApi::class)
class ChatActivityTest {
    private val tracker = ActivityTracker("p1")
    private val key = RequestKey("p1", "s1", "r1")
    private val sent = mutableListOf<Pair<String, ApprovalDecision>>()
    private var send: suspend (ApprovalRequest) -> Unit = {}
    private val activity = ChatActivity(tracker) { request, decision ->
        sent += request.requestId to decision
        send(request)
    }

    init {
        tracker.onConnection(ConnectionState.Connected(TransportMode.WEBSOCKET_RPC, RuntimeInfo(), true, "e1", false, 1))
        tracker.onEvent(TurnEvent.TurnStarted("s1", "t1"))
        tracker.onEvent(
            TurnEvent.ApprovalRequested(
                "s1", "t1", ApprovalRequest("r1", "s1", "t1", "calendar.update", "Move standup", "{}", true), 3, "e1",
            ),
        )
    }

    private val approval get() = activity.state.value.items.single().approval!!

    @Test
    fun sendsOnceThenReportsAlreadyResolved() = runTest {
        assertEquals(DecisionResult.Sent, activity.decide(key, ApprovalDecision.ALLOW_ONCE))
        assertEquals(DecisionResult.AlreadyResolved, activity.decide(key, ApprovalDecision.ALLOW_ONCE))
        assertEquals(DecisionResult.AlreadyResolved, activity.decide(key, ApprovalDecision.DECLINE))

        assertEquals(listOf("r1" to ApprovalDecision.ALLOW_ONCE), sent)
        assertEquals(RequestStatus.DECIDED, approval.status)
        assertEquals(ApprovalDecision.ALLOW_ONCE, approval.decision)
        assertEquals(0, activity.state.value.actionableCount)
    }

    @Test
    fun concurrentDecisionsSendOnce() = runTest {
        val gate = CompletableDeferred<Unit>()
        send = { gate.await() }

        val allow = async { activity.decide(key, ApprovalDecision.ALLOW_ONCE) }
        val decline = async { activity.decide(key, ApprovalDecision.DECLINE) }
        runCurrent()

        assertTrue(approval.sending)
        assertEquals(0, activity.state.value.actionableCount)
        assertEquals(1, sent.size)
        assertTrue(decline.isCompleted)
        assertEquals(DecisionResult.AlreadyResolved, decline.await())

        gate.complete(Unit)
        assertEquals(DecisionResult.Sent, allow.await())
        assertEquals(listOf("r1" to ApprovalDecision.ALLOW_ONCE), sent)
    }

    @Test
    fun manyThreadsRacingSendExactlyOneReply() = runBlocking(Dispatchers.Default) {
        val count = AtomicInteger()
        val racing = ChatActivity(tracker) { _, _ ->
            count.incrementAndGet()
            kotlinx.coroutines.yield()
        }

        val results = (1..64).map { index ->
            async {
                racing.decide(key, if (index % 2 == 0) ApprovalDecision.ALLOW_ONCE else ApprovalDecision.DECLINE)
            }
        }.awaitAll()

        assertEquals(1, count.get())
        assertEquals(1, results.count { it == DecisionResult.Sent })
        assertEquals(63, results.count { it == DecisionResult.AlreadyResolved })
    }

    @Test
    fun failedSendReportsRedactedReasonAndKeepsRequestOpen() = runTest {
        send = { throw IOException("socket closed, Bearer abc.def.ghi") }

        val result = activity.decide(key, ApprovalDecision.ALLOW_ONCE) as DecisionResult.Unavailable

        assertEquals(UnavailableReason.SEND_FAILED, result.reason)
        assertFalse(result.message.orEmpty().contains("abc.def.ghi"))
        assertEquals(RequestStatus.OPEN, approval.status)
        assertEquals(1, activity.state.value.actionableCount)

        send = {}
        assertEquals(DecisionResult.Sent, activity.decide(key, ApprovalDecision.ALLOW_ONCE))
    }

    @Test
    fun requestWithdrawnWhileSendingIsAlreadyResolvedWhenTheSendFails() = runTest {
        val gate = CompletableDeferred<Unit>()
        send = {
            gate.await()
            throw IOException("closed")
        }
        val pending = async { activity.decide(key, ApprovalDecision.ALLOW_ONCE) }
        runCurrent()
        tracker.onEvent(TurnEvent.ApprovalResolved("s1", "t1", "r1", null))

        gate.complete(Unit)

        assertEquals(DecisionResult.AlreadyResolved, pending.await())
        assertEquals(RequestStatus.WITHDRAWN, approval.status)
    }

    @Test
    fun decisionAnsweredElsewhereWhileSendingStaysTheOtherDecision() = runTest {
        val gate = CompletableDeferred<Unit>()
        send = { gate.await() }
        val pending = async { activity.decide(key, ApprovalDecision.ALLOW_ONCE) }
        runCurrent()
        tracker.onEvent(TurnEvent.ApprovalResolved("s1", "t1", "r1", ApprovalDecision.DECLINE))
        gate.complete(Unit)

        assertEquals(DecisionResult.Sent, pending.await())
        assertEquals(ApprovalDecision.DECLINE, approval.decision)
    }

    @Test
    fun cancellationPropagatesAndHoldsTheRequestUntilTheGatewayConfirms() = runTest {
        val gate = CompletableDeferred<Unit>()
        send = { gate.await() }
        val pending = async { activity.decide(key, ApprovalDecision.ALLOW_ONCE) }
        runCurrent()

        pending.cancel()
        runCurrent()

        assertTrue(pending.isCancelled)
        assertTrue(runCatching { pending.await() }.exceptionOrNull() is CancellationException)
        assertEquals(1, sent.size)
        assertFalse(approval.sending)
        assertEquals(DecisionBlock.RECONCILING, approval.block)
        assertEquals(DecisionResult.Stale, activity.decide(key, ApprovalDecision.ALLOW_ONCE))
        assertEquals(1, sent.size)

        tracker.onEvent(
            TurnEvent.ApprovalRequested(
                "s1", "t1", ApprovalRequest("r1", "s1", "t1", "calendar.update", "Move standup", "{}", true), 6, "e1",
            ),
        )
        assertEquals(1, activity.state.value.actionableCount)
    }

    @Test
    fun offlineAndHttpRequestsNeverReachTheTransport() = runTest {
        tracker.onConnection(ConnectionState.Disconnected)
        assertEquals(DecisionResult.Unavailable(UnavailableReason.OFFLINE), activity.decide(key, ApprovalDecision.ALLOW_ONCE))

        tracker.onConnection(ConnectionState.Connected(TransportMode.HTTP_SSE, RuntimeInfo(), false, null, false, 1))
        assertEquals(DecisionResult.Unavailable(UnavailableReason.HTTP_ONLY), activity.decide(key, ApprovalDecision.ALLOW_ONCE))

        assertEquals(emptyList<Pair<String, ApprovalDecision>>(), sent)
    }

    @Test
    fun keyFromBeforeAProfileSwitchIsStaleAndSendsNothing() = runTest {
        tracker.switchProfile("p2")

        assertEquals(DecisionResult.Stale, activity.decide(key, ApprovalDecision.ALLOW_ONCE))
        assertEquals(emptyList<Pair<String, ApprovalDecision>>(), sent)
    }

    @Test
    fun cancelledTurnCannotBeAnswered() = runTest {
        tracker.endTurn("s1", "t1", cancelled = true)

        assertEquals(DecisionResult.Stale, activity.decide(key, ApprovalDecision.ALLOW_ONCE))
        assertEquals(emptyList<Pair<String, ApprovalDecision>>(), sent)
    }

    /** Same profile, session and request id, but the gateway's fresh epoch makes it a different request. */
    private fun returnToFirstProfileWithFreshRequest() {
        tracker.switchProfile("p2")
        tracker.switchProfile("p1")
        tracker.onConnection(ConnectionState.Connected(TransportMode.WEBSOCKET_RPC, RuntimeInfo(), true, "e2", false, 2))
        tracker.onEvent(
            TurnEvent.ApprovalRequested(
                "s1", "t1", ApprovalRequest("r1", "s1", "t1", "calendar.update", "Move standup", "{}", true), 1, "e2",
            ),
        )
    }

    @Test
    fun delayedDecisionCannotCloseANewClaimAfterAProfileRoundTrip() = runTest {
        val gate = CompletableDeferred<Unit>()
        send = { gate.await() }
        val delayed = async { activity.decide(key, ApprovalDecision.ALLOW_ONCE) }
        runCurrent()

        returnToFirstProfileWithFreshRequest()
        gate.complete(Unit)

        assertEquals(DecisionResult.Sent, delayed.await())
        assertEquals(RequestStatus.OPEN, approval.status)
        assertFalse(approval.sending)
        assertEquals(1, activity.state.value.actionableCount)
        assertFalse(tracker.isClosed("s1", "r1"))

        send = {}
        assertEquals(DecisionResult.Sent, activity.decide(key, ApprovalDecision.DECLINE))
        assertEquals(listOf("r1" to ApprovalDecision.ALLOW_ONCE, "r1" to ApprovalDecision.DECLINE), sent)
    }

    @Test
    fun delayedFailureCannotBlockOrReopenANewClaimAfterAProfileRoundTrip() = runTest {
        val gate = CompletableDeferred<Unit>()
        send = {
            gate.await()
            throw IOException("closed")
        }
        val delayed = async { activity.decide(key, ApprovalDecision.ALLOW_ONCE) }
        runCurrent()

        returnToFirstProfileWithFreshRequest()
        gate.complete(Unit)
        delayed.await()

        assertNull(approval.block)
        assertEquals(1, activity.state.value.actionableCount)
    }

    @Test
    fun delayedCancellationCannotBlockANewClaimAfterAProfileRoundTrip() = runTest {
        val gate = CompletableDeferred<Unit>()
        send = { gate.await() }
        val delayed = async { activity.decide(key, ApprovalDecision.ALLOW_ONCE) }
        runCurrent()

        returnToFirstProfileWithFreshRequest()
        delayed.cancel()
        runCurrent()

        assertNull(approval.block)
        assertEquals(1, activity.state.value.actionableCount)
    }

    private fun repeatRequest(epoch: String = "e1", seq: Long = 6) {
        tracker.onEvent(
            TurnEvent.ApprovalRequested(
                "s1", "t1", ApprovalRequest("r1", "s1", "t1", "calendar.update", "Move standup", "{}", true), seq, epoch,
            ),
        )
    }

    private fun reconnect(epoch: String = "e2", generation: Long = 2) {
        tracker.onConnection(ConnectionState.Disconnected)
        tracker.onConnection(ConnectionState.Connected(TransportMode.WEBSOCKET_RPC, RuntimeInfo(), true, epoch, false, generation))
    }

    @Test
    fun repeatedOpenRequestDuringAnInFlightSendDoesNotAllowASecondReply() = runTest {
        val gate = CompletableDeferred<Unit>()
        send = { gate.await() }
        val first = async { activity.decide(key, ApprovalDecision.ALLOW_ONCE) }
        runCurrent()

        repeatRequest()

        assertTrue(approval.sending)
        assertEquals(0, activity.state.value.actionableCount)
        assertEquals(DecisionResult.AlreadyResolved, activity.decide(key, ApprovalDecision.DECLINE))
        assertEquals(1, sent.size)

        gate.complete(Unit)
        assertEquals(DecisionResult.Sent, first.await())
        assertEquals(RequestStatus.DECIDED, approval.status)
        assertEquals(ApprovalDecision.ALLOW_ONCE, approval.decision)
        assertEquals(DecisionResult.AlreadyResolved, activity.decide(key, ApprovalDecision.DECLINE))
        assertEquals(listOf("r1" to ApprovalDecision.ALLOW_ONCE), sent)
    }

    @Test
    fun repeatAfterReconnectDuringAnInFlightSendDoesNotAllowASecondReply() = runTest {
        val gate = CompletableDeferred<Unit>()
        send = { gate.await() }
        val first = async { activity.decide(key, ApprovalDecision.ALLOW_ONCE) }
        runCurrent()

        reconnect()
        repeatRequest(epoch = "e2", seq = 1)

        assertEquals(DecisionResult.AlreadyResolved, activity.decide(key, ApprovalDecision.DECLINE))
        assertEquals(1, sent.size)
        gate.complete(Unit)
        assertEquals(DecisionResult.Sent, first.await())
        assertEquals(1, sent.size)
    }

    @Test
    fun withdrawalAndRepeatDuringAnInFlightSendDoNotAllowASecondReply() = runTest {
        val gate = CompletableDeferred<Unit>()
        send = { gate.await() }
        val first = async { activity.decide(key, ApprovalDecision.ALLOW_ONCE) }
        runCurrent()

        tracker.onEvent(TurnEvent.ApprovalResolved("s1", "t1", "r1", null))
        assertEquals(DecisionResult.AlreadyResolved, activity.decide(key, ApprovalDecision.DECLINE))
        repeatRequest()
        assertEquals(DecisionResult.AlreadyResolved, activity.decide(key, ApprovalDecision.DECLINE))

        gate.complete(Unit)
        first.await()
        assertEquals(1, sent.size)
    }

    @Test
    fun confirmedFailureAfterARepeatLeavesTheRequestOpenForOneRetry() = runTest {
        val gate = CompletableDeferred<Unit>()
        send = {
            gate.await()
            throw IOException("closed")
        }
        val first = async { activity.decide(key, ApprovalDecision.ALLOW_ONCE) }
        runCurrent()
        reconnect()
        repeatRequest(epoch = "e2", seq = 1)
        assertEquals(DecisionResult.AlreadyResolved, activity.decide(key, ApprovalDecision.DECLINE))

        gate.complete(Unit)
        assertEquals(UnavailableReason.SEND_FAILED, (first.await() as DecisionResult.Unavailable).reason)

        assertEquals(RequestStatus.OPEN, approval.status)
        assertEquals(1, activity.state.value.actionableCount)
        send = {}
        assertEquals(DecisionResult.Sent, activity.decide(key, ApprovalDecision.DECLINE))
        assertEquals(DecisionResult.AlreadyResolved, activity.decide(key, ApprovalDecision.DECLINE))
        assertEquals(listOf("r1" to ApprovalDecision.ALLOW_ONCE, "r1" to ApprovalDecision.DECLINE), sent)
    }

    @Test
    fun failureAfterTheConnectionDroppedStaysBlockedUntilTheGatewayRepeatsTheRequest() = runTest {
        val gate = CompletableDeferred<Unit>()
        send = {
            gate.await()
            throw IOException("closed")
        }
        val first = async { activity.decide(key, ApprovalDecision.ALLOW_ONCE) }
        runCurrent()
        tracker.onConnection(ConnectionState.Disconnected)
        gate.complete(Unit)
        first.await()

        assertEquals(DecisionResult.Unavailable(UnavailableReason.OFFLINE), activity.decide(key, ApprovalDecision.ALLOW_ONCE))
        tracker.onConnection(ConnectionState.Connected(TransportMode.WEBSOCKET_RPC, RuntimeInfo(), true, "e1", false, 1))
        assertEquals(DecisionResult.Stale, activity.decide(key, ApprovalDecision.ALLOW_ONCE))
        repeatRequest()
        send = {}
        assertEquals(DecisionResult.Sent, activity.decide(key, ApprovalDecision.ALLOW_ONCE))
        assertEquals(2, sent.size)
    }

    @Test
    fun explicitWithdrawalWithoutARepeatNeverAllowsARetry() = runTest {
        val gate = CompletableDeferred<Unit>()
        send = {
            gate.await()
            throw IOException("closed")
        }
        val first = async { activity.decide(key, ApprovalDecision.ALLOW_ONCE) }
        runCurrent()
        tracker.onEvent(TurnEvent.ApprovalResolved("s1", "t1", "r1", null))
        gate.complete(Unit)

        assertEquals(DecisionResult.AlreadyResolved, first.await())
        assertEquals(DecisionResult.AlreadyResolved, activity.decide(key, ApprovalDecision.ALLOW_ONCE))
        assertEquals(1, sent.size)
    }

    @Test
    fun sendSettlingAfterTheTurnEndedNeverDecidesOrReopensTheRequest() = runTest {
        val gate = CompletableDeferred<Unit>()
        send = { gate.await() }
        val first = async { activity.decide(key, ApprovalDecision.ALLOW_ONCE) }
        runCurrent()

        tracker.onEvent(TurnEvent.TurnCompleted("s1", "t1", "Done"))
        gate.complete(Unit)

        assertEquals(DecisionResult.Sent, first.await())
        assertEquals(RequestStatus.CANCELLED, approval.status)
        assertNull(approval.decision)
        assertFalse(approval.sending)
        assertEquals(0, activity.state.value.actionableCount)
        assertEquals(DecisionResult.Stale, activity.decide(key, ApprovalDecision.DECLINE))
        assertEquals(1, sent.size)
    }

    @Test
    fun failedSendAfterACancelledTurnStaysClosed() = runTest {
        val gate = CompletableDeferred<Unit>()
        send = {
            gate.await()
            throw IOException("closed")
        }
        val first = async { activity.decide(key, ApprovalDecision.ALLOW_ONCE) }
        runCurrent()

        tracker.endTurn("s1", "t1", cancelled = true)
        gate.complete(Unit)

        assertEquals(DecisionResult.AlreadyResolved, first.await())
        assertEquals(RequestStatus.CANCELLED, approval.status)
        assertEquals(0, activity.state.value.actionableCount)
        assertEquals(DecisionResult.Stale, activity.decide(key, ApprovalDecision.ALLOW_ONCE))
        assertEquals(1, sent.size)
    }

    @Test
    fun failedSendAfterAStreamGapStaysBlockedUntilTheGatewayRepeatsTheRequest() = runTest {
        val gate = CompletableDeferred<Unit>()
        send = {
            gate.await()
            throw IOException("closed")
        }
        val first = async { activity.decide(key, ApprovalDecision.ALLOW_ONCE) }
        runCurrent()

        tracker.interrupt("s1")
        gate.complete(Unit)
        first.await()

        assertEquals(DecisionResult.Stale, activity.decide(key, ApprovalDecision.ALLOW_ONCE))
        repeatRequest()
        send = {}
        assertEquals(DecisionResult.Sent, activity.decide(key, ApprovalDecision.ALLOW_ONCE))
        assertEquals(2, sent.size)
    }

    @Test
    fun cancellationAfterTheSendReturnedStillSettlesTheClaim() = runTest {
        // The send returns normally, and the caller is cancelled before decide continues. Nothing suspends between the
        // send returning and the claim settling, so the cancellation is only seen after the request is settled.
        var caller: kotlinx.coroutines.Job? = null
        send = { caller!!.cancel() }
        val deferred = async { activity.decide(key, ApprovalDecision.ALLOW_ONCE) }
        caller = deferred
        runCurrent()

        assertEquals(RequestStatus.DECIDED, approval.status)
        assertEquals(ApprovalDecision.ALLOW_ONCE, approval.decision)
        assertFalse(approval.sending)
        assertEquals(DecisionResult.AlreadyResolved, activity.decide(key, ApprovalDecision.DECLINE))
        assertEquals(1, sent.size)
    }
}
