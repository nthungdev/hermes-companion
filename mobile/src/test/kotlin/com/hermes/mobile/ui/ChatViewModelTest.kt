package com.hermes.mobile.ui

import androidx.lifecycle.viewModelScope
import com.hermes.mobile.testing.FakeMobileConfigStore
import com.hermes.mobile.testing.FakeMobileGateway
import com.hermes.mobile.testing.FakeRawGatewayClient
import com.hermes.mobile.ui.chat.ChatAuthor
import com.hermes.mobile.ui.chat.ChatViewModel
import com.hermes.watch.protocol.ApprovalDecision
import com.hermes.watch.protocol.ApprovalRequest
import com.hermes.watch.protocol.SessionSummary
import com.hermes.watch.protocol.SessionTranscript
import com.hermes.watch.protocol.ToolStatus
import com.hermes.watch.protocol.TranscriptMessage
import com.hermes.watch.protocol.TurnEvent
import com.hermes.watch.protocol.TurnPhase
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ChatViewModelTest {
    private val dispatcher = StandardTestDispatcher()

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun streamsTurnWithToolStatusInteractiveApprovalAndCompletion() = runTest {
        val gateway = FakeMobileGateway()
        val store = FakeMobileConfigStore()
        val vm = ChatViewModel(gateway, store)
        advanceUntilIdle()

        vm.onDraftChange("Check homelab status")
        vm.sendPrompt()
        advanceUntilIdle()

        assertEquals(1, gateway.submittedPrompts.size)
        assertEquals("Check homelab status", gateway.submittedPrompts.single().second)

        gateway._events.emit(TurnEvent.TurnStarted("session-1", "turn-1"))
        gateway._events.emit(TurnEvent.Commentary("session-1", "turn-1", "Checking telemetry"))
        gateway._events.emit(TurnEvent.ToolStarted("session-1", "turn-1", "c1", "web_search", "probes"))
        advanceUntilIdle()

        assertEquals(TurnPhase.RUNNING_TOOL, vm.state.value.liveTurn?.phase)
        assertEquals(ToolStatus.State.RUNNING, vm.state.value.liveTurn?.tools?.single()?.state)

        val request = ApprovalRequest(
            requestId = "req-1",
            sessionId = "session-1",
            turnId = "turn-1",
            toolName = "terminal",
            summary = "docker ps",
            argumentsJson = """{"command":"docker ps"}""",
            actionable = true,
        )
        gateway._events.emit(TurnEvent.ToolFinished("session-1", "turn-1", "c1", "web_search", true, "ok"))
        gateway._events.emit(TurnEvent.ApprovalRequested("session-1", "turn-1", request))
        advanceUntilIdle()

        assertEquals(TurnPhase.AWAITING_APPROVAL, vm.state.value.liveTurn?.phase)
        assertNotNull(vm.state.value.liveTurn?.pendingApproval)

        vm.respondToApproval(ApprovalDecision.ALLOW_ONCE)
        advanceUntilIdle()

        assertEquals(listOf("req-1" to ApprovalDecision.ALLOW_ONCE), gateway.approvalDecisions)
        assertNull(vm.state.value.liveTurn?.pendingApproval)

        gateway._events.emit(TurnEvent.TextDelta("session-1", "turn-1", "All containers "))
        gateway._events.emit(TurnEvent.TextDelta("session-1", "turn-1", "healthy."))
        gateway._events.emit(TurnEvent.TurnCompleted("session-1", "turn-1", "All containers healthy."))
        advanceUntilIdle()

        assertNull(vm.state.value.liveTurn)
        assertEquals(2, vm.state.value.messages.size)
        assertEquals(ChatAuthor.USER, vm.state.value.messages[0].author)
        assertEquals(ChatAuthor.HERMES, vm.state.value.messages[1].author)
        assertEquals("All containers healthy.", vm.state.value.messages[1].text)
        vm.viewModelScope.cancel()
    }

    @Test
    fun readOnlyApprovalInHttpModeCannotBeAnswered() = runTest {
        val gateway = FakeMobileGateway()
        val vm = ChatViewModel(gateway, FakeMobileConfigStore())
        advanceUntilIdle()

        vm.sendPrompt("Test")
        advanceUntilIdle()

        val readOnly = ApprovalRequest(
            requestId = "req-ro",
            sessionId = "session-1",
            turnId = "turn-1",
            toolName = "terminal",
            summary = "ls",
            argumentsJson = "{}",
            actionable = false,
        )
        gateway._events.emit(TurnEvent.ApprovalRequested("session-1", "turn-1", readOnly))
        advanceUntilIdle()

        vm.respondToApproval(ApprovalDecision.ALLOW_ONCE)
        advanceUntilIdle()

        assertTrue(gateway.approvalDecisions.isEmpty())
        assertFalse(vm.state.value.liveTurn?.pendingApproval?.actionable ?: true)
        vm.viewModelScope.cancel()
    }

    @Test
    fun retryResubmitsFailedPromptAndOpenSessionLoadsTranscript() = runTest {
        val gateway = FakeMobileGateway(
            failSubmitPrompt = true,
            transcripts = mutableMapOf(
                "s-old" to SessionTranscript.Available(
                    listOf(
                        TranscriptMessage(TranscriptMessage.Speaker.USER, "Hi"),
                        TranscriptMessage(TranscriptMessage.Speaker.HERMES, "Hello!"),
                    ),
                ),
            ),
        )
        val vm = ChatViewModel(gateway, FakeMobileConfigStore())
        advanceUntilIdle()

        vm.sendPrompt("Retry me")
        advanceUntilIdle()

        assertNotNull(vm.state.value.errorMessage)
        assertEquals("Retry me", vm.state.value.lastFailedPrompt)

        gateway.failSubmitPrompt = false
        vm.retryLast()
        advanceUntilIdle()

        assertNull(vm.state.value.errorMessage)
        assertEquals(1, gateway.submittedPrompts.size)

        vm.openSession(SessionSummary("s-old", "Old chat", 1000L, "Hello!"))
        advanceUntilIdle()

        assertEquals("s-old", vm.state.value.sessionId)
        assertEquals(2, vm.state.value.messages.size)
        assertEquals("Hello!", vm.state.value.messages[1].text)
        vm.viewModelScope.cancel()
    }

    @Test
    fun cancelTurnInvokesGatewayAndClearsLiveTurn() = runTest {
        val gateway = FakeMobileGateway()
        val vm = ChatViewModel(gateway, FakeMobileConfigStore())
        advanceUntilIdle()

        vm.sendPrompt("Long task")
        advanceUntilIdle()
        gateway._events.emit(TurnEvent.TextDelta("session-1", "turn-1", "Partial answer"))
        advanceUntilIdle()

        vm.cancelTurn()
        advanceUntilIdle()

        assertEquals(listOf("session-1"), gateway.cancelledSessions)
        assertNull(vm.state.value.liveTurn)
        assertEquals("Turn cancelled", vm.state.value.errorMessage)
        assertEquals("Partial answer", vm.state.value.messages.last().text)
        gateway._events.emit(TurnEvent.TextDelta("session-1", "turn-1", "late"))
        gateway._events.emit(TurnEvent.TurnFailed("session-1", "turn-1", "Cancelled", cancelled = true))
        gateway._events.emit(TurnEvent.TurnCompleted("session-1", "turn-1", "Late answer"))
        advanceUntilIdle()

        assertNull(vm.state.value.liveTurn)
        assertEquals(listOf("Long task", "Partial answer"), vm.state.value.messages.map { it.text })
        vm.viewModelScope.cancel()
    }

    @Test
    fun newChatIgnoresOldEventsAndInFlightSubmission() = runTest {
        val gateway = FakeMobileGateway()
        val acknowledgement = CompletableDeferred<Unit>()
        gateway.beforeSubmitReturns = { acknowledgement.await() }
        val vm = ChatViewModel(gateway, FakeMobileConfigStore())
        advanceUntilIdle()

        vm.sendPrompt("Old chat")
        advanceUntilIdle()
        assertTrue(vm.state.value.submitting)

        vm.newChat()
        gateway._events.emit(TurnEvent.TextDelta("session-1", "turn-1", "late"))
        gateway._events.emit(TurnEvent.TurnCompleted("session-1", "turn-1", "Old answer"))
        acknowledgement.complete(Unit)
        advanceUntilIdle()

        assertNull(vm.state.value.sessionId)
        assertNull(vm.state.value.liveTurn)
        assertTrue(vm.state.value.messages.isEmpty())
        vm.viewModelScope.cancel()
    }

    @Test
    fun submissionReplaysOnlyMatchingEventsThatArrivedBeforeAcknowledgement() = runTest {
        val gateway = FakeMobileGateway()
        val vm = ChatViewModel(gateway, FakeMobileConfigStore())
        advanceUntilIdle()

        vm.sendPrompt("First prompt")
        advanceUntilIdle()
        vm.cancelTurn()
        advanceUntilIdle()

        val acknowledgement = CompletableDeferred<Unit>()
        gateway.beforeSubmitReturns = { acknowledgement.await() }
        vm.sendPrompt("Second prompt")
        advanceUntilIdle()

        gateway._events.emit(TurnEvent.TurnCompleted("session-1", "turn-1", "Old answer"))
        gateway._events.emit(TurnEvent.TextDelta("session-1", "turn-2", "New answer"))
        gateway._events.emit(TurnEvent.TurnCompleted("session-1", "turn-2", null))
        advanceUntilIdle()
        acknowledgement.complete(Unit)
        advanceUntilIdle()

        assertNull(vm.state.value.liveTurn)
        assertEquals(listOf("First prompt", "Second prompt", "New answer"), vm.state.value.messages.map { it.text })
        vm.viewModelScope.cancel()
    }
}
