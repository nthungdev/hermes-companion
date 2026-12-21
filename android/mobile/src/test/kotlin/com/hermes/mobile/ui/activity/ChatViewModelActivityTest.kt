package com.hermes.mobile.ui.activity

import androidx.lifecycle.viewModelScope
import com.hermes.mobile.data.MobileGateway
import com.hermes.mobile.testing.FakeMobileConfigStore
import com.hermes.mobile.testing.FakeMobileGateway
import com.hermes.mobile.ui.chat.ChatViewModel
import com.hermes.watch.protocol.ApprovalDecision
import com.hermes.watch.protocol.ApprovalRequest
import com.hermes.watch.protocol.ConnectionState
import com.hermes.watch.protocol.RuntimeInfo
import com.hermes.watch.protocol.TransportMode
import com.hermes.watch.protocol.TurnEvent
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test

/** The view model feeds [PhoneActivity] from the same events that build the chat, and shares one decision path. */
@OptIn(ExperimentalCoroutinesApi::class)
class ChatViewModelActivityTest {
    private val key = RequestKey(RequestKey.LOCAL_PROFILE, "session-1", "req-1")
    private val request = ApprovalRequest("req-1", "session-1", "turn-1", "calendar.update", "Move standup", "{}", true)

    @Before
    fun setUp() {
        Dispatchers.setMain(StandardTestDispatcher())
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private class Gated(private val delegate: FakeMobileGateway, val gate: CompletableDeferred<Unit>? = null) :
        MobileGateway by delegate {
        val sent = mutableListOf<Pair<String, ApprovalDecision>>()
        override suspend fun respondToApproval(request: ApprovalRequest, decision: ApprovalDecision) {
            sent += request.requestId to decision
            gate?.await()
        }
    }

    private suspend fun kotlinx.coroutines.test.TestScope.start(
        fake: FakeMobileGateway = FakeMobileGateway(),
        gate: CompletableDeferred<Unit>? = null,
    ): Triple<ChatViewModel, FakeMobileGateway, Gated> {
        val gateway = Gated(fake, gate)
        val vm = ChatViewModel(gateway, FakeMobileConfigStore())
        advanceUntilIdle()
        vm.sendPrompt("Move my standup")
        advanceUntilIdle()
        fake._events.emit(TurnEvent.TurnStarted("session-1", "turn-1"))
        fake._events.emit(TurnEvent.ApprovalRequested("session-1", "turn-1", request, seq = null))
        advanceUntilIdle()
        return Triple(vm, fake, gateway)
    }

    @Test
    fun requestShowsInActivityAndDecisionIsSharedWithTheChatCard() = runTest {
        val (vm, _, gateway) = start()

        val activity = vm.activity.state.value
        assertEquals(1, activity.actionableCount)
        assertEquals(ActivityCategory.NEEDS_INPUT, activity.items.single().category)
        assertEquals(key, activity.pending.single().key)
        assertNotNull(vm.state.value.liveTurn?.pendingApproval)

        assertEquals(DecisionResult.Sent, vm.activity.decide(key, ApprovalDecision.ALLOW_ONCE))
        advanceUntilIdle()

        assertEquals(listOf("req-1" to ApprovalDecision.ALLOW_ONCE), gateway.sent)
        assertEquals(0, vm.activity.state.value.actionableCount)
        assertEquals(ToolOutcome.NONE, vm.activity.state.value.items.single().toolOutcome)
        vm.viewModelScope.cancel()
    }

    @Test
    fun chatCardAndTasksRaceSendsOneReply() = runTest {
        val gate = CompletableDeferred<Unit>()
        val (vm, _, gateway) = start(gate = gate)

        vm.respondToApproval("req-1", ApprovalDecision.ALLOW_ONCE)
        val fromTasks = async { vm.activity.decide(key, ApprovalDecision.DECLINE) }
        runCurrent()

        assertEquals(DecisionResult.AlreadyResolved, fromTasks.await())
        gate.complete(Unit)
        advanceUntilIdle()

        assertEquals(listOf("req-1" to ApprovalDecision.ALLOW_ONCE), gateway.sent)
        assertNull(vm.state.value.liveTurn?.pendingApproval)
        vm.viewModelScope.cancel()
    }

    @Test
    fun replayCannotResurrectADecidedRequest() = runTest {
        val (vm, fake, _) = start()
        vm.activity.decide(key, ApprovalDecision.DECLINE)
        advanceUntilIdle()

        fake._events.emit(TurnEvent.ApprovalRequested("session-1", "turn-1", request))
        advanceUntilIdle()

        assertEquals(0, vm.activity.state.value.actionableCount)
        assertNull(vm.state.value.liveTurn?.pendingApproval)
        assertEquals(DecisionResult.AlreadyResolved, vm.activity.decide(key, ApprovalDecision.ALLOW_ONCE))
        vm.viewModelScope.cancel()
    }

    @Test
    fun replayCannotResurrectARequestResolvedElsewhere() = runTest {
        val (vm, fake, gateway) = start()
        fake._events.emit(TurnEvent.ApprovalResolved("session-1", "turn-1", "req-1", ApprovalDecision.ALLOW_ONCE))
        fake._events.emit(TurnEvent.ApprovalRequested("session-1", "turn-1", request))
        advanceUntilIdle()

        assertEquals(0, vm.activity.state.value.actionableCount)
        assertEquals(RequestStatus.DECIDED, vm.activity.state.value.items.single().approval?.status)
        assertEquals(DecisionResult.AlreadyResolved, vm.activity.decide(key, ApprovalDecision.ALLOW_ONCE))
        assertEquals(emptyList<Pair<String, ApprovalDecision>>(), gateway.sent)
        vm.viewModelScope.cancel()
    }

    @Test
    fun withdrawalLeavesTheRequestInspectableButNotActionable() = runTest {
        val (vm, fake, gateway) = start()
        fake._events.emit(TurnEvent.ApprovalResolved("session-1", "turn-1", "req-1", null))
        advanceUntilIdle()

        val approval = vm.activity.state.value.items.single().approval!!
        assertEquals(RequestStatus.WITHDRAWN, approval.status)
        assertEquals("calendar.update", approval.toolName)
        assertEquals(0, vm.activity.state.value.actionableCount)
        assertEquals(DecisionResult.AlreadyResolved, vm.activity.decide(key, ApprovalDecision.ALLOW_ONCE))
        assertEquals(emptyList<Pair<String, ApprovalDecision>>(), gateway.sent)
        vm.viewModelScope.cancel()
    }

    @Test
    fun cancellingTheTurnClearsTheBadgeAndKeepsTheRequest() = runTest {
        val (vm, _, gateway) = start()
        vm.cancelTurn()
        advanceUntilIdle()

        val approval = vm.activity.state.value.items.single().approval!!
        assertEquals(RequestStatus.CANCELLED, approval.status)
        assertEquals(0, vm.activity.state.value.actionableCount)
        assertEquals(ActivityCategory.ON_HOLD, vm.activity.state.value.items.single().category)
        assertEquals(DecisionResult.Stale, vm.activity.decide(key, ApprovalDecision.ALLOW_ONCE))
        assertEquals(emptyList<Pair<String, ApprovalDecision>>(), gateway.sent)
        vm.viewModelScope.cancel()
    }

    @Test
    fun cancellingWhileADecisionIsInFlightLeavesItCancelled() = runTest {
        val gate = CompletableDeferred<Unit>()
        val (vm, _, gateway) = start(gate = gate)
        vm.respondToApproval("req-1", ApprovalDecision.ALLOW_ONCE)
        runCurrent()

        vm.cancelTurn()
        advanceUntilIdle()

        assertEquals(1, gateway.sent.size)
        assertEquals(RequestStatus.CANCELLED, vm.activity.state.value.items.single().approval?.status)
        assertEquals(0, vm.activity.state.value.actionableCount)
        vm.viewModelScope.cancel()
    }

    @Test
    fun disconnectBlocksDecisionsUntilTheRequestIsRepeated() = runTest {
        val (vm, fake, gateway) = start()
        fake._connectionState.value = ConnectionState.Reconnecting(1, "lost")
        advanceUntilIdle()

        assertEquals(0, vm.activity.state.value.actionableCount)
        assertEquals(DecisionResult.Unavailable(UnavailableReason.OFFLINE), vm.activity.decide(key, ApprovalDecision.ALLOW_ONCE))

        fake._connectionState.value = ConnectionState.Connected(TransportMode.WEBSOCKET_RPC, RuntimeInfo(), true)
        advanceUntilIdle()
        assertEquals(DecisionResult.Stale, vm.activity.decide(key, ApprovalDecision.ALLOW_ONCE))

        fake._events.emit(TurnEvent.ApprovalRequested("session-1", "turn-1", request))
        advanceUntilIdle()
        assertEquals(1, vm.activity.state.value.actionableCount)
        assertEquals(emptyList<Pair<String, ApprovalDecision>>(), gateway.sent)
        vm.viewModelScope.cancel()
    }

    @Test
    fun replayEpochChangeMakesTheRequestStaleUntilItIsRepeatedOnTheNewEpoch() = runTest {
        val fake = FakeMobileGateway()
        fake._connectionState.value =
            ConnectionState.Connected(TransportMode.WEBSOCKET_RPC, RuntimeInfo(), true, replayEpoch = "e1")
        val gateway = Gated(fake)
        val vm = ChatViewModel(gateway, FakeMobileConfigStore())
        advanceUntilIdle()
        vm.sendPrompt("Move my standup")
        advanceUntilIdle()
        fake._events.emit(TurnEvent.ApprovalRequested("session-1", "turn-1", request, seq = 1, replayEpoch = "e1"))
        advanceUntilIdle()
        assertEquals(1, vm.activity.state.value.actionableCount)

        fake._connectionState.value =
            ConnectionState.Connected(TransportMode.WEBSOCKET_RPC, RuntimeInfo(), true, replayEpoch = "e2")
        advanceUntilIdle()

        assertEquals(0, vm.activity.state.value.actionableCount)
        assertEquals(DecisionResult.Stale, vm.activity.decide(key, ApprovalDecision.ALLOW_ONCE))
        assertEquals(emptyList<Pair<String, ApprovalDecision>>(), gateway.sent)
        vm.viewModelScope.cancel()
    }

    @Test
    fun interruptedStreamBeforeTheDecisionRunsDoesNotLeaveTheCardBusy() = runTest {
        val fake = FakeMobileGateway()
        val gateway = Gated(fake)
        val vm = ChatViewModel(gateway, FakeMobileConfigStore())
        advanceUntilIdle()
        vm.sendPrompt("Move my standup")
        advanceUntilIdle()
        fake._events.emit(TurnEvent.ApprovalRequested("session-1", "turn-1", request, seq = 1, replayEpoch = "e1"))
        advanceUntilIdle()

        // The epoch change interrupts the stream and clears the card before the queued decision starts.
        fake._events.emit(TurnEvent.TextDelta("session-1", "turn-1", "x", seq = 2, replayEpoch = "e2"))
        vm.respondToApproval("req-1", ApprovalDecision.ALLOW_ONCE)
        advanceUntilIdle()

        assertNull(vm.state.value.liveTurn?.pendingApproval)
        assertEquals(false, vm.state.value.respondingApproval)
        assertEquals(emptyList<Pair<String, ApprovalDecision>>(), gateway.sent)
        vm.viewModelScope.cancel()
    }

    @Test
    fun httpRequestIsUnavailable() = runTest {
        val fake = FakeMobileGateway()
        fake._connectionState.value = ConnectionState.Connected(TransportMode.HTTP_SSE, RuntimeInfo(), false)
        val gateway = Gated(fake)
        val vm = ChatViewModel(gateway, FakeMobileConfigStore())
        advanceUntilIdle()
        vm.sendPrompt("Move my standup")
        advanceUntilIdle()
        fake._events.emit(TurnEvent.ApprovalRequested("session-1", "turn-1", request.copy(actionable = false)))
        advanceUntilIdle()

        assertEquals(0, vm.activity.state.value.actionableCount)
        assertEquals(DecisionResult.Unavailable(UnavailableReason.HTTP_ONLY), vm.activity.decide(key, ApprovalDecision.ALLOW_ONCE))
        assertEquals(emptyList<Pair<String, ApprovalDecision>>(), gateway.sent)
        vm.viewModelScope.cancel()
    }

    @Test
    fun allowWithoutToolResultEndsAsUnknown() = runTest {
        val (vm, fake, _) = start()
        vm.activity.decide(key, ApprovalDecision.ALLOW_ONCE)
        advanceUntilIdle()
        assertEquals(ToolOutcome.NONE, vm.activity.state.value.items.single().toolOutcome)

        fake._events.emit(TurnEvent.TurnCompleted("session-1", "turn-1", "I updated your calendar"))
        advanceUntilIdle()

        assertEquals(ToolOutcome.UNKNOWN, vm.activity.state.value.items.single().toolOutcome)
        assertEquals(ActivityCategory.READY_FOR_REVIEW, vm.activity.state.value.items.single().category)
        vm.viewModelScope.cancel()
    }

    @Test
    fun toolFailureAfterAnAllowedRequestIsReportedSeparately() = runTest {
        val (vm, fake, _) = start()
        vm.activity.decide(key, ApprovalDecision.ALLOW_ONCE)
        fake._events.emit(TurnEvent.ToolFinished("session-1", "turn-1", "c1", "calendar.update", false, "Calendar refused"))
        advanceUntilIdle()

        val item = vm.activity.state.value.items.single()
        assertEquals(ToolOutcome.FAILED, item.toolOutcome)
        assertEquals(RequestStatus.DECIDED, item.approval?.status)
        assertEquals(ApprovalDecision.ALLOW_ONCE, item.approval?.decision)
        vm.viewModelScope.cancel()
    }

    @Test
    fun failedSendKeepsTheRequestAnswerableAndShowsTheError() = runTest {
        val fake = FakeMobileGateway()
        val failing = object : MobileGateway by fake {
            override suspend fun respondToApproval(request: ApprovalRequest, decision: ApprovalDecision) {
                throw java.io.IOException("socket closed")
            }
        }
        val vm = ChatViewModel(failing, FakeMobileConfigStore())
        advanceUntilIdle()
        vm.sendPrompt("Move my standup")
        advanceUntilIdle()
        fake._events.emit(TurnEvent.ApprovalRequested("session-1", "turn-1", request))
        advanceUntilIdle()

        vm.respondToApproval("req-1", ApprovalDecision.ALLOW_ONCE)
        advanceUntilIdle()

        assertEquals("socket closed", vm.state.value.errorMessage)
        assertEquals(1, vm.activity.state.value.actionableCount)
        vm.viewModelScope.cancel()
    }
}
