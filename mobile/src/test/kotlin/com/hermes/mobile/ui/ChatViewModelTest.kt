package com.hermes.mobile.ui

import androidx.lifecycle.viewModelScope
import com.hermes.mobile.data.DemoHermesGatewayClient
import com.hermes.mobile.data.GatewayProfile
import com.hermes.mobile.sync.WatchNode
import com.hermes.mobile.testing.FakeMobileConfigStore
import com.hermes.mobile.testing.FakeMobileGateway
import com.hermes.mobile.testing.FakeWatchSync
import com.hermes.mobile.data.MobileGateway
import com.hermes.mobile.notifications.ChatDestination
import com.hermes.mobile.notifications.ChatGateway
import com.hermes.mobile.notifications.ChatTurnNotifications
import com.hermes.mobile.notifications.TurnResult
import com.hermes.mobile.ui.chat.ChatAuthor
import com.hermes.mobile.ui.chat.ChatViewModel
import com.hermes.watch.protocol.ApprovalDecision
import com.hermes.watch.protocol.ApprovalRequest
import com.hermes.watch.protocol.GatewayConfig
import com.hermes.watch.protocol.ConnectionState
import com.hermes.watch.protocol.SessionSummary
import com.hermes.watch.protocol.SessionTranscript
import com.hermes.watch.protocol.ToolStatus
import com.hermes.watch.protocol.TranscriptMessage
import com.hermes.watch.protocol.TurnEvent
import com.hermes.watch.protocol.TurnPhase
import com.hermes.watch.protocol.WatchSyncContract
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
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

        vm.respondToApproval("req-1", ApprovalDecision.ALLOW_ONCE)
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
        val notifications = RecordingTurnNotifications()
        val vm = ChatViewModel(gateway, FakeMobileConfigStore(), notifications)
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

        vm.respondToApproval("req-ro", ApprovalDecision.ALLOW_ONCE)
        advanceUntilIdle()

        assertTrue(gateway.approvalDecisions.isEmpty())
        assertFalse(vm.state.value.liveTurn?.pendingApproval?.actionable ?: true)
        assertEquals(listOf(readOnly to "ls"), notifications.approvals)

        gateway._events.emit(TurnEvent.TextDelta("session-1", "turn-1", "Continuing"))
        advanceUntilIdle()

        assertEquals(listOf(readOnly to "ls", null to ""), notifications.approvals)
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
        val notifications = RecordingTurnNotifications()
        val vm = ChatViewModel(gateway, FakeMobileConfigStore(), notifications)
        advanceUntilIdle()

        vm.sendPrompt("Retry me")
        advanceUntilIdle()

        assertNotNull(vm.state.value.errorMessage)
        assertEquals("Retry me", vm.state.value.lastFailedPrompt)
        assertEquals(listOf(TurnResult.Failed), notifications.results)

        gateway.failSubmitPrompt = false
        vm.retryLast()
        advanceUntilIdle()

        assertNull(vm.state.value.errorMessage)
        assertEquals(1, gateway.submittedPrompts.size)
        assertEquals(2, notifications.starts)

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
        val notifications = RecordingTurnNotifications()
        val vm = ChatViewModel(gateway, FakeMobileConfigStore(), notifications)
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
        assertEquals(listOf(TurnResult.Cancelled), notifications.results)
        vm.viewModelScope.cancel()
    }

    @Test
    fun acceptedPromptStartsNotificationBeforeAcknowledgementAndReportsRedactedReply() = runTest {
        val gateway = FakeMobileGateway()
        val acknowledgement = CompletableDeferred<Unit>()
        gateway.beforeSubmitReturns = { acknowledgement.await() }
        val notifications = RecordingTurnNotifications()
        val vm = ChatViewModel(gateway, FakeMobileConfigStore(initialDemoMode = true), notifications)
        advanceUntilIdle()

        vm.sendPrompt("  ")
        assertEquals(0, notifications.starts)

        vm.sendPrompt("Check status")
        vm.sendPrompt("Duplicate prompt")
        assertEquals(1, notifications.starts)
        advanceUntilIdle()

        assertTrue(vm.state.value.submitting)
        assertEquals(
            ChatDestination(ChatGateway(profileId = null, gatewayUrl = null, demo = true), "session-1"),
            notifications.destinations.single(),
        )
        gateway._events.emit(TurnEvent.TextDelta("session-1", "turn-1", "Bearer fixture-token"))
        gateway._events.emit(TurnEvent.TurnCompleted("session-1", "turn-1", null))
        advanceUntilIdle()
        assertTrue(notifications.results.isEmpty())

        acknowledgement.complete(Unit)
        advanceUntilIdle()

        assertEquals(listOf(TurnResult.Reply("Bearer ***")), notifications.results)
        assertEquals("Bearer fixture-token", vm.state.value.messages.last().text)
        vm.viewModelScope.cancel()
    }

    @Test
    fun replayedApprovalDoesNotNotifyAgainBeforeOrAfterResolution() = runTest {
        val gateway = FakeMobileGateway()
        val notifications = RecordingTurnNotifications()
        val vm = ChatViewModel(gateway, FakeMobileConfigStore(), notifications)
        advanceUntilIdle()
        vm.sendPrompt("Run a tool")
        advanceUntilIdle()

        val request = ApprovalRequest(
            requestId = "req-1",
            sessionId = "session-1",
            turnId = "turn-1",
            toolName = "terminal",
            summary = "Bearer fixture-token",
            argumentsJson = "{}",
            actionable = true,
        )
        val approval = TurnEvent.ApprovalRequested("session-1", "turn-1", request)
        gateway._events.emit(approval)
        gateway._events.emit(approval.copy(request = request.copy(summary = "Replay")))
        advanceUntilIdle()

        assertEquals(listOf(request to "Bearer ***"), notifications.approvals)
        vm.respondToApproval("old-request", ApprovalDecision.ALLOW_ONCE)
        advanceUntilIdle()
        assertTrue(gateway.approvalDecisions.isEmpty())

        vm.respondToApproval(request.requestId, ApprovalDecision.ALLOW_ONCE)
        advanceUntilIdle()
        gateway._events.emit(approval)
        advanceUntilIdle()

        assertEquals(listOf(request.requestId to ApprovalDecision.ALLOW_ONCE), gateway.approvalDecisions)
        assertEquals(listOf(request to "Bearer ***", null to ""), notifications.approvals)
        assertNull(vm.state.value.liveTurn?.pendingApproval)
        vm.viewModelScope.cancel()
    }

    @Test
    fun disconnectEndsNotificationOnceAndIgnoresLateTerminalEvents() = runTest {
        val gateway = FakeMobileGateway()
        val notifications = RecordingTurnNotifications()
        val vm = ChatViewModel(gateway, FakeMobileConfigStore(), notifications)
        advanceUntilIdle()
        vm.sendPrompt("Check status")
        advanceUntilIdle()

        gateway._connectionState.value = ConnectionState.Disconnected
        advanceUntilIdle()
        gateway._events.emit(TurnEvent.TurnFailed("session-1", "turn-1", "Lost connection"))
        gateway._events.emit(TurnEvent.TurnCompleted("session-1", "turn-1", "Late reply"))
        advanceUntilIdle()

        assertEquals(listOf(TurnResult.Failed), notifications.results)
        assertNull(vm.state.value.liveTurn)
        assertEquals("Check status", vm.state.value.lastFailedPrompt)
        assertEquals(listOf("Check status"), vm.state.value.messages.map { it.text })
        vm.viewModelScope.cancel()
    }

    @Test
    fun gatewayTerminalFailureReportsGenericNotificationResult() = runTest {
        val gateway = FakeMobileGateway()
        val notifications = RecordingTurnNotifications()
        val vm = ChatViewModel(gateway, FakeMobileConfigStore(), notifications)
        advanceUntilIdle()
        vm.sendPrompt("Check status")
        advanceUntilIdle()

        gateway._events.emit(TurnEvent.TurnFailed("session-1", "turn-1", "Gateway overloaded"))
        advanceUntilIdle()

        assertEquals(listOf(TurnResult.Failed), notifications.results)
        assertEquals("Gateway overloaded", vm.state.value.errorMessage)
        assertNull(vm.state.value.liveTurn)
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

    @Test
    fun reconnectingKeepsActiveTurnAndNotificationAliveWhileFailedEndsThem() = runTest {
        val gateway = FakeMobileGateway()
        val notifications = RecordingTurnNotifications()
        val vm = ChatViewModel(gateway, FakeMobileConfigStore(), notifications)
        advanceUntilIdle()
        vm.sendPrompt("Check status")
        advanceUntilIdle()

        gateway._connectionState.value = ConnectionState.Reconnecting(attempt = 1, lastError = "socket drop")
        advanceUntilIdle()

        assertTrue(vm.state.value.connectionState is ConnectionState.Reconnecting)
        assertTrue(vm.state.value.isTurnActive)
        assertNotNull(vm.state.value.liveTurn)
        assertTrue(notifications.results.isEmpty())

        gateway._connectionState.value = ConnectionState.Failed("reconnect exhausted")
        advanceUntilIdle()

        assertNull(vm.state.value.liveTurn)
        assertEquals("Gateway connection lost", vm.state.value.errorMessage)
        assertEquals("Check status", vm.state.value.lastFailedPrompt)
        assertEquals(listOf(TurnResult.Failed), notifications.results)
        vm.viewModelScope.cancel()
    }

    @Test
    fun socketReconnectMidTurnRestoresPendingApprovalBoundToNewInstanceAndSuppressesResolvedDuplicates() = runTest {
        val fake = FakeMobileGateway()
        val gateway = RecordingApprovalGateway(fake)
        val notifications = RecordingTurnNotifications()
        val vm = ChatViewModel(gateway, FakeMobileConfigStore(), notifications)
        advanceUntilIdle()
        vm.sendPrompt("Run tool")
        advanceUntilIdle()

        val req1 = ApprovalRequest(
            requestId = "req-1",
            sessionId = "session-1",
            turnId = "turn-1",
            toolName = "terminal",
            summary = "docker ps",
            argumentsJson = "{}",
            actionable = true,
        )
        fake._events.emit(TurnEvent.ApprovalRequested("session-1", "turn-1", req1))
        advanceUntilIdle()
        assertSame(req1, vm.state.value.liveTurn?.pendingApproval)

        // Socket drop clears approval without decision (decision == null).
        fake._events.emit(TurnEvent.ApprovalResolved("session-1", "turn-1", "req-1", decision = null))
        advanceUntilIdle()
        assertNull(vm.state.value.liveTurn?.pendingApproval)
        assertEquals(TurnPhase.THINKING, vm.state.value.liveTurn?.phase)

        // Reconnect replays same requestId as a new instance; must rebind and allow response.
        val req2 = req1.copy(summary = "docker ps")
        fake._events.emit(TurnEvent.ApprovalRequested("session-1", "turn-1", req2))
        advanceUntilIdle()
        assertSame(req2, vm.state.value.liveTurn?.pendingApproval)

        vm.respondToApproval(ApprovalDecision.ALLOW_ONCE)
        advanceUntilIdle()
        assertEquals(1, gateway.respondedRequests.size)
        assertSame(req2, gateway.respondedRequests.single())
        assertNull(vm.state.value.liveTurn?.pendingApproval)

        // Replay after respondToApproval success is suppressed.
        fake._events.emit(TurnEvent.ApprovalRequested("session-1", "turn-1", req2.copy()))
        advanceUntilIdle()
        assertNull(vm.state.value.liveTurn?.pendingApproval)

        // Replay after ApprovalResolved with non-null decision is also suppressed.
        val req3 = req1.copy(requestId = "req-3")
        fake._events.emit(TurnEvent.ApprovalRequested("session-1", "turn-1", req3))
        advanceUntilIdle()
        fake._events.emit(TurnEvent.ApprovalResolved("session-1", "turn-1", "req-3", ApprovalDecision.ALLOW_ONCE))
        advanceUntilIdle()
        val approvalsBeforeReplay = notifications.approvals.size
        fake._events.emit(TurnEvent.ApprovalRequested("session-1", "turn-1", req3.copy()))
        advanceUntilIdle()
        assertNull(vm.state.value.liveTurn?.pendingApproval)
        assertEquals(approvalsBeforeReplay, notifications.approvals.size)
        vm.viewModelScope.cancel()
    }

    @Test
    fun respondToApprovalFromNotificationValidatesStateAndReturnsInFlightJob() = runTest {
        val fake = FakeMobileGateway()
        val approvalGate = CompletableDeferred<Unit>()
        val gateway = RecordingApprovalGateway(fake, beforeApprovalReturns = { approvalGate.await() })
        val vm = ChatViewModel(gateway, FakeMobileConfigStore())
        advanceUntilIdle()

        assertNull(vm.respondToApprovalFromNotification("req-1", ApprovalDecision.ALLOW_ONCE))

        vm.sendPrompt("Run tool")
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
        fake._events.emit(TurnEvent.ApprovalRequested("session-1", "turn-1", readOnly))
        advanceUntilIdle()
        assertNull(vm.respondToApprovalFromNotification("req-ro", ApprovalDecision.ALLOW_ONCE))

        val actionable = readOnly.copy(requestId = "req-1", actionable = true)
        fake._events.emit(TurnEvent.ApprovalRequested("session-1", "turn-1", actionable))
        advanceUntilIdle()

        assertNull(vm.respondToApprovalFromNotification("wrong-id", ApprovalDecision.ALLOW_ONCE))

        val job = vm.respondToApprovalFromNotification("req-1", ApprovalDecision.ALLOW_ONCE)
        assertNotNull(job)
        assertTrue(job!!.isActive)
        assertTrue(vm.state.value.respondingApproval)
        assertNull(vm.respondToApprovalFromNotification("req-1", ApprovalDecision.DECLINE))

        approvalGate.complete(Unit)
        advanceUntilIdle()

        assertTrue(job.isCompleted)
        assertFalse(vm.state.value.respondingApproval)
        assertNull(vm.state.value.liveTurn?.pendingApproval)
        assertEquals(listOf("req-1" to ApprovalDecision.ALLOW_ONCE), fake.approvalDecisions)
        vm.viewModelScope.cancel()
    }

    @Test
    fun duplicateApprovalEventWithSameRequestIdKeepsOriginalBoundInstance() = runTest {
        val fake = FakeMobileGateway()
        val vm = ChatViewModel(fake, FakeMobileConfigStore())
        advanceUntilIdle()

        vm.sendPrompt("Run tool")
        advanceUntilIdle()

        val original = ApprovalRequest(
            requestId = "req-bind",
            sessionId = "session-1",
            turnId = "turn-1",
            toolName = "terminal",
            summary = "original",
            argumentsJson = "{}",
            actionable = true,
        )
        fake._events.emit(TurnEvent.ApprovalRequested("session-1", "turn-1", original))
        advanceUntilIdle()

        val duplicate = original.copy(summary = "overwritten")
        fake._events.emit(TurnEvent.ApprovalRequested("session-1", "turn-1", duplicate))
        advanceUntilIdle()

        assertTrue(vm.state.value.liveTurn?.pendingApproval === original)
        vm.viewModelScope.cancel()
    }

    @Test
    fun openSessionCallsResumeHydratesPendingApprovalAndResponds() = runTest {
        val request = ApprovalRequest(
            requestId = "req-resume-1",
            sessionId = "s-resume",
            turnId = "turn-resume-1",
            toolName = "terminal",
            summary = "docker ps",
            argumentsJson = """{"command":"docker ps"}""",
            actionable = true,
        )
        val gateway = FakeMobileGateway(
            transcripts = mutableMapOf(
                "s-resume" to SessionTranscript.Available(
                    listOf(TranscriptMessage(TranscriptMessage.Speaker.USER, "Check containers")),
                ),
            ),
        )
        gateway.onResumeSession = { id ->
            gateway._events.emit(TurnEvent.ApprovalRequested(id, "turn-resume-1", request))
        }
        val vm = ChatViewModel(gateway, FakeMobileConfigStore())
        advanceUntilIdle()

        vm.openSessionById("s-resume")
        advanceUntilIdle()

        assertEquals(listOf("s-resume"), gateway.resumedSessions)
        val live = vm.state.value.liveTurn
        assertNotNull(live)
        assertTrue(live!!.fromResume)
        assertEquals(TurnPhase.AWAITING_APPROVAL, live.phase)
        assertEquals(request, live.pendingApproval)

        vm.respondToApproval("req-resume-1", ApprovalDecision.ALLOW_ONCE)
        advanceUntilIdle()

        assertEquals(listOf("req-resume-1" to ApprovalDecision.ALLOW_ONCE), gateway.approvalDecisions)
        assertNull(vm.state.value.liveTurn?.pendingApproval)

        gateway._events.emit(TurnEvent.TurnCompleted("s-resume", "turn-resume-1", "Done"))
        advanceUntilIdle()
        assertNull(vm.state.value.liveTurn)
        assertEquals(listOf("Check containers", "Done"), vm.state.value.messages.map { it.text })
        vm.viewModelScope.cancel()
    }

    @Test
    fun openSessionIgnoresLiveEventsArrivingBeforeTranscriptLoads() = runTest {
        val gateway = FakeMobileGateway(
            transcripts = mutableMapOf(
                "s-race" to SessionTranscript.Available(
                    listOf(TranscriptMessage(TranscriptMessage.Speaker.USER, "Hi")),
                ),
            ),
        )
        gateway.beforeTranscriptReturns = {
            gateway._events.emit(TurnEvent.TextDelta("s-race", "turn-early", "early"))
            kotlinx.coroutines.yield()
        }
        val vm = ChatViewModel(gateway, FakeMobileConfigStore())
        advanceUntilIdle()

        vm.openSessionById("s-race")
        advanceUntilIdle()

        assertNull(vm.state.value.liveTurn)
        assertEquals(listOf("Hi"), vm.state.value.messages.map { it.text })
        vm.viewModelScope.cancel()
    }

    @Test
    fun openSessionShowsErrorWhenResumeFails() = runTest {
        val gateway = FakeMobileGateway(
            transcripts = mutableMapOf(
                "s-fail" to SessionTranscript.Available(
                    listOf(TranscriptMessage(TranscriptMessage.Speaker.USER, "Hi")),
                ),
            ),
        )
        gateway.onResumeSession = { throw java.io.IOException("resume refused") }
        val vm = ChatViewModel(gateway, FakeMobileConfigStore())
        advanceUntilIdle()

        vm.openSessionById("s-fail")
        advanceUntilIdle()

        assertEquals("resume refused", vm.state.value.errorMessage)
        vm.viewModelScope.cancel()
    }

    @Test
    fun openSessionReplayAvoidsDuplicatingAlreadyLoadedTrailingHermesMessage() = runTest {
        val gateway = FakeMobileGateway(
            transcripts = mutableMapOf(
                "s-dup" to SessionTranscript.Available(
                    listOf(
                        TranscriptMessage(TranscriptMessage.Speaker.USER, "Hi"),
                        TranscriptMessage(TranscriptMessage.Speaker.HERMES, "Final answer"),
                    ),
                ),
            ),
        )
        gateway.onResumeSession = { id ->
            gateway._events.emit(TurnEvent.TextDelta(id, "turn-replay", "Final answer"))
            gateway._events.emit(TurnEvent.TurnCompleted(id, "turn-replay", "Final answer"))
        }
        val vm = ChatViewModel(gateway, FakeMobileConfigStore())
        advanceUntilIdle()

        vm.openSessionById("s-dup")
        advanceUntilIdle()

        assertEquals(2, vm.state.value.messages.size)
        assertEquals(listOf("Hi", "Final answer"), vm.state.value.messages.map { it.text })
        assertNull(vm.state.value.liveTurn)
        vm.viewModelScope.cancel()
    }

    @Test
    fun handleIncomingHandoffOpensImmediatelyWhenProfileMatchesOrNull() = runTest {
        val p1 = GatewayProfile("p1", "Home", "https://home.example.com")
        val p2 = GatewayProfile("p2", "Office", "https://office.example.com")
        val store = FakeMobileConfigStore(initialProfiles = listOf(p1, p2))
        val gateway = FakeMobileGateway(
            transcripts = mutableMapOf(
                "s-1" to SessionTranscript.Available(listOf(TranscriptMessage(TranscriptMessage.Speaker.USER, "One"))),
                "s-2" to SessionTranscript.Available(listOf(TranscriptMessage(TranscriptMessage.Speaker.USER, "Two"))),
            ),
        )
        val vm = ChatViewModel(gateway, store)
        advanceUntilIdle()

        vm.handleIncomingHandoff("../bad", "p1")
        advanceUntilIdle()
        assertNull(vm.state.value.sessionId)

        vm.handleIncomingHandoff("s-1", "p1")
        advanceUntilIdle()
        assertNull(vm.state.value.handoffProfilePrompt)
        assertEquals("s-1", vm.state.value.sessionId)
        assertEquals(listOf("s-1"), gateway.resumedSessions)

        vm.viewModelScope.cancel()
    }

    @Test
    fun handleIncomingHandoffWithNullProfilePromptsBeforeOpening() = runTest {
        val p1 = GatewayProfile("p1", "Home", "https://home.example.com")
        val store = FakeMobileConfigStore(initialProfiles = listOf(p1))
        val gateway = FakeMobileGateway(
            transcripts = mutableMapOf(
                "s-2" to SessionTranscript.Available(listOf(TranscriptMessage(TranscriptMessage.Speaker.USER, "Two"))),
            ),
        )
        val vm = ChatViewModel(gateway, store)
        advanceUntilIdle()

        vm.handleIncomingHandoff("s-2", null)
        advanceUntilIdle()
        val prompt = vm.state.value.handoffProfilePrompt
        assertEquals("s-2", prompt!!.sessionId)
        assertNull(prompt.requestedProfileId)
        assertEquals("Home", prompt.activeProfileName)
        assertNull(vm.state.value.sessionId)
        assertEquals(emptyList<String>(), gateway.resumedSessions)

        vm.openHandoffOnCurrentProfile()
        advanceUntilIdle()
        assertNull(vm.state.value.handoffProfilePrompt)
        assertEquals("s-2", vm.state.value.sessionId)
        assertEquals(listOf("s-2"), gateway.resumedSessions)
        vm.viewModelScope.cancel()
    }

    @Test
    fun handleIncomingHandoffHandlesMismatchSwitchCurrentDismissAndUnknownProfile() = runTest {
        val p1 = GatewayProfile("p1", "Home", "https://home.example.com")
        val p2 = GatewayProfile("p2", "Office", "https://office.example.com")
        val store = FakeMobileConfigStore(initialProfiles = listOf(p1, p2))
        val gateway = FakeMobileGateway(
            transcripts = mutableMapOf(
                "s-switch" to SessionTranscript.Available(listOf(TranscriptMessage(TranscriptMessage.Speaker.USER, "Switched"))),
                "s-current" to SessionTranscript.Available(listOf(TranscriptMessage(TranscriptMessage.Speaker.USER, "Kept"))),
                "s-unknown" to SessionTranscript.Available(listOf(TranscriptMessage(TranscriptMessage.Speaker.USER, "Unknown"))),
            ),
        )
        val vm = ChatViewModel(gateway, store)
        advanceUntilIdle()

        // Mismatch with known profile -> prompts, then confirm switches profile + reconnects + opens.
        vm.handleIncomingHandoff("s-switch", "p2")
        advanceUntilIdle()
        val prompt = vm.state.value.handoffProfilePrompt
        assertNotNull(prompt)
        assertEquals("s-switch", prompt!!.sessionId)
        assertEquals("p2", prompt.requestedProfileId)
        assertEquals(p2, prompt.matchingProfile)
        assertNull(vm.state.value.sessionId)

        vm.confirmProfileSwitchAndOpen()
        advanceUntilIdle()
        assertNull(vm.state.value.handoffProfilePrompt)
        assertEquals("p2", store.settings.first().activeProfileId)
        assertEquals(1, gateway.reconnectCount)
        assertEquals("s-switch", vm.state.value.sessionId)

        // Mismatch -> open on current profile without switching or reconnecting.
        vm.handleIncomingHandoff("s-current", "p1")
        advanceUntilIdle()
        assertNotNull(vm.state.value.handoffProfilePrompt)
        vm.openHandoffOnCurrentProfile()
        advanceUntilIdle()
        assertNull(vm.state.value.handoffProfilePrompt)
        assertEquals("p2", store.settings.first().activeProfileId)
        assertEquals(1, gateway.reconnectCount)
        assertEquals("s-current", vm.state.value.sessionId)

        // Mismatch -> dismiss clears prompt without opening.
        vm.handleIncomingHandoff("s-dismiss", "p1")
        advanceUntilIdle()
        assertNotNull(vm.state.value.handoffProfilePrompt)
        vm.dismissHandoffPrompt()
        assertNull(vm.state.value.handoffProfilePrompt)
        assertEquals("s-current", vm.state.value.sessionId)

        // Unknown profileId -> matchingProfile is null; confirm is no-op; open on current works.
        vm.handleIncomingHandoff("s-unknown", "missing-profile")
        advanceUntilIdle()
        val unknownPrompt = vm.state.value.handoffProfilePrompt
        assertNotNull(unknownPrompt)
        assertEquals("missing-profile", unknownPrompt!!.requestedProfileId)
        assertNull(unknownPrompt.matchingProfile)

        vm.confirmProfileSwitchAndOpen()
        advanceUntilIdle()
        assertEquals(unknownPrompt, vm.state.value.handoffProfilePrompt)
        assertEquals("s-current", vm.state.value.sessionId)

        vm.openHandoffOnCurrentProfile()
        advanceUntilIdle()
        assertNull(vm.state.value.handoffProfilePrompt)
        assertEquals("s-unknown", vm.state.value.sessionId)
        vm.viewModelScope.cancel()
    }

    @Test
    fun continueOnWatchPrefersNearbyNodeAndHandlesNoWatchAndFailure() = runTest {
        val gateway = FakeMobileGateway(
            transcripts = mutableMapOf(
                "s-watch" to SessionTranscript.Available(listOf(TranscriptMessage(TranscriptMessage.Speaker.USER, "Hi"))),
            ),
        )
        val noSyncVm = ChatViewModel(gateway, FakeMobileConfigStore(), watchSync = null)
        noSyncVm.openSessionById("s-watch")
        advanceUntilIdle()
        noSyncVm.continueOnWatch()
        assertEquals("Watch sync unavailable", noSyncVm.state.value.handoffMessage)
        noSyncVm.viewModelScope.cancel()

        val watchSync = FakeWatchSync(
            watches = listOf(
                WatchNode("cloud-watch", "Cloud Watch", isNearby = false),
                WatchNode("nearby-watch", "Pixel Watch 5", isNearby = true),
            ),
        )
        val storeWithProfile = FakeMobileConfigStore(
            initialProfiles = listOf(GatewayProfile("work", "Work", "https://work.example.com")),
        )
        val vm = ChatViewModel(gateway, storeWithProfile, watchSync = watchSync)
        vm.openSessionById("s-watch")
        advanceUntilIdle()

        vm.continueOnWatch()
        advanceUntilIdle()
        assertEquals(
            listOf("nearby-watch" to WatchSyncContract.ContinueOnWatchPayload(sessionId = "s-watch", profileId = "work")),
            watchSync.sentContinueOnWatch,
        )
        assertEquals("Opened on Pixel Watch 5", vm.state.value.handoffMessage)
        assertFalse(vm.state.value.sendingToWatch)

        watchSync.failSendContinueOnWatch = true
        vm.continueOnWatch()
        advanceUntilIdle()
        assertEquals("Watch handoff failed: Watch unreachable", vm.state.value.handoffMessage)
        assertFalse(vm.state.value.sendingToWatch)

        watchSync.failSendContinueOnWatch = false
        watchSync.watches = emptyList()
        vm.continueOnWatch()
        advanceUntilIdle()
        assertEquals("No connected watch found", vm.state.value.handoffMessage)
        assertFalse(vm.state.value.sendingToWatch)
        vm.viewModelScope.cancel()
    }

    @Test
    fun demoGatewayResumeSessionReEmitsActivePendingApproval() = runTest {
        val demoScope = CoroutineScope(StandardTestDispatcher(testScheduler) + SupervisorJob())
        val demo = DemoHermesGatewayClient(scope = demoScope, stepDelayMs = 50L)
        val events = mutableListOf<TurnEvent>()
        val collectJob = launch { demo.events.collect { events += it } }
        runCurrent()

        demo.connect(GatewayConfig("https://demo.example.com"))
        val sessionId = demo.createSession("Demo")
        val turnId = demo.submitPrompt(sessionId, "Check pods")

        // Advance past the 4 steps (4 * 50ms) until ApprovalRequested is emitted and awaited.
        advanceTimeBy(250L)
        runCurrent()

        val initialApproval = events.filterIsInstance<TurnEvent.ApprovalRequested>().singleOrNull()
        assertNotNull(initialApproval)
        events.clear()

        // Different session does not re-emit.
        demo.resumeSession("other-session")
        runCurrent()
        assertTrue(events.isEmpty())

        // Matching session re-emits the active pending approval.
        demo.resumeSession(sessionId)
        runCurrent()
        val reEmitted = events.filterIsInstance<TurnEvent.ApprovalRequested>()
        assertEquals(1, reEmitted.size)
        assertEquals(initialApproval!!.request, reEmitted.single().request)
        assertEquals(turnId, reEmitted.single().turnId)

        // Once resolved, resumeSession no longer re-emits that approval.
        demo.respondToApproval(initialApproval.request.requestId, ApprovalDecision.ALLOW_ONCE)
        advanceUntilIdle()
        events.clear()
        demo.resumeSession(sessionId)
        runCurrent()
        assertTrue(events.filterIsInstance<TurnEvent.ApprovalRequested>().isEmpty())

        collectJob.cancel()
        demoScope.cancel()
    }

    @Test
    fun ignoresStaleApprovalRespondAndOutOfOrderResolveAndNullSessionEvents() = runTest {
        val gateway = FakeMobileGateway()
        val vm = ChatViewModel(gateway, FakeMobileConfigStore())
        advanceUntilIdle()

        vm.sendPrompt("Check")
        advanceUntilIdle()

        val reqA = ApprovalRequest("req-A", "session-1", "turn-1", "terminal", "ls", "{}", true)
        val reqB = ApprovalRequest("req-B", "session-1", "turn-1", "terminal", "pwd", "{}", true)
        gateway._events.emit(TurnEvent.ApprovalRequested("session-1", "turn-1", reqB))
        // Null sessionId must be rejected once a session is active.
        gateway._events.emit(TurnEvent.ApprovalRequested(null, "turn-1", reqA))
        advanceUntilIdle()

        assertEquals("req-B", vm.state.value.liveTurn?.pendingApproval?.requestId)

        // Out-of-order resolve for req-A must not dismiss req-B.
        gateway._events.emit(TurnEvent.ApprovalResolved("session-1", "turn-1", "req-A", null))
        advanceUntilIdle()
        assertEquals("req-B", vm.state.value.liveTurn?.pendingApproval?.requestId)

        // Stale requestId tap must be dropped.
        vm.respondToApproval("req-A", ApprovalDecision.ALLOW_ONCE)
        advanceUntilIdle()
        assertTrue(gateway.approvalDecisions.isEmpty())
        assertEquals("req-B", vm.state.value.liveTurn?.pendingApproval?.requestId)
        vm.viewModelScope.cancel()
    }

    @Test
    fun confirmProfileSwitchAbortsOpenWhenReconnectFails() = runTest {
        val p1 = GatewayProfile("p1", "Home", "https://home.example.com")
        val p2 = GatewayProfile("p2", "Office", "https://office.example.com")
        val store = FakeMobileConfigStore(initialProfiles = listOf(p1, p2))
        val gateway = FakeMobileGateway(
            transcripts = mutableMapOf(
                "s-switch" to SessionTranscript.Available(listOf(TranscriptMessage(TranscriptMessage.Speaker.USER, "Hi"))),
            ),
        )
        val vm = ChatViewModel(gateway, store)
        advanceUntilIdle()

        vm.handleIncomingHandoff("s-switch", "p2")
        advanceUntilIdle()
        gateway.failConnect = true
        vm.confirmProfileSwitchAndOpen()
        advanceUntilIdle()

        assertNull(vm.state.value.sessionId)
        assertNotNull(vm.state.value.errorMessage)
        vm.viewModelScope.cancel()
    }
}

private class RecordingApprovalGateway(
    private val delegate: FakeMobileGateway,
    private val beforeApprovalReturns: suspend () -> Unit = {},
) : MobileGateway by delegate {
    val respondedRequests = mutableListOf<ApprovalRequest>()

    override suspend fun respondToApproval(request: ApprovalRequest, decision: ApprovalDecision) {
        beforeApprovalReturns()
        respondedRequests += request
        delegate.respondToApproval(request.requestId, decision)
    }
}

private class RecordingTurnNotifications : ChatTurnNotifications {
    var starts = 0
        private set
    val destinations = mutableListOf<ChatDestination>()
    val approvals = mutableListOf<Pair<ApprovalRequest?, String>>()
    val results = mutableListOf<TurnResult>()

    override fun started() {
        starts++
    }

    override fun sessionReady(destination: ChatDestination) {
        destinations += destination
    }

    override fun approvalChanged(approval: ApprovalRequest?, safeSummary: String) {
        approvals += approval to safeSummary
    }

    override fun finished(result: TurnResult) {
        results += result
    }
}
