package com.hermes.watch.ui

import androidx.lifecycle.viewModelScope
import com.hermes.watch.data.AppSettings
import com.hermes.watch.data.GatewayConnection
import com.hermes.watch.data.fake.FakeHermesGatewayClient
import com.hermes.watch.protocol.ApprovalDecision
import com.hermes.watch.protocol.ApprovalRequest
import com.hermes.watch.protocol.GatewayException
import com.hermes.watch.protocol.SessionTranscript
import com.hermes.watch.protocol.TranscriptMessage
import com.hermes.watch.protocol.TranscriptMessage.Speaker.HERMES
import com.hermes.watch.protocol.TranscriptMessage.Speaker.USER
import com.hermes.watch.protocol.TurnEvent
import com.hermes.watch.sync.HandoffSendResult
import com.hermes.watch.sync.WatchSessionHandoffSender
import com.hermes.watch.testing.FakeMicPermission
import com.hermes.watch.testing.FakeSpeechInput
import com.hermes.watch.testing.FakeSpeechOutput
import com.hermes.watch.testing.InMemorySessionCache
import com.hermes.watch.testing.InMemorySettingsRepository
import com.hermes.watch.testing.InMemoryTokenStore
import com.hermes.watch.testing.MainDispatcherRule
import com.hermes.watch.testing.RecordingEarcons
import com.hermes.watch.testing.RecordingHaptics
import com.hermes.watch.testing.foregroundScope
import com.hermes.watch.ui.approval.ApprovalOutcome
import com.hermes.watch.ui.approval.ApprovalStaleReason
import com.hermes.watch.ui.conversation.ConversationArgs
import com.hermes.watch.ui.conversation.ConversationEffect
import com.hermes.watch.ui.conversation.ConversationPhase
import com.hermes.watch.ui.conversation.ConversationViewModel
import com.hermes.watch.ui.conversation.ListenPurpose
import com.hermes.watch.ui.conversation.TranscriptState
import com.hermes.watch.voice.SpeechErrorKind
import com.hermes.watch.voice.SpeechEvent
import com.hermes.watch.voice.SpeechOutputState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ConversationViewModelTest {
    @get:Rule
    val mainRule = MainDispatcherRule(StandardTestDispatcher())

    private class FakeHandoffSender(
        var nextResult: HandoffSendResult = HandoffSendResult.Sent(openedPhone = true),
        var nextError: Throwable? = null,
    ) : WatchSessionHandoffSender {
        val sent = mutableListOf<Pair<String, String?>>()

        override suspend fun sendContinueOnPhone(sessionId: String, profileId: String?): HandoffSendResult {
            sent += sessionId to profileId
            nextError?.let { throw it }
            return nextResult
        }
    }

    private class Harness(
        val vm: ConversationViewModel,
        val client: FakeHermesGatewayClient,
        val input: FakeSpeechInput,
        val output: FakeSpeechOutput,
        val earcons: RecordingEarcons,
        val haptics: RecordingHaptics,
        val cache: InMemorySessionCache,
        val handoffSender: FakeHandoffSender,
        val effects: MutableList<ConversationEffect>,
        val scope: CoroutineScope,
    )

    private fun TestScope.harness(
        args: ConversationArgs = ConversationArgs(startVoice = true),
        settings: AppSettings = AppSettings(gatewayUrl = "https://hermes.example.ts.net", modelOverride = "local-llama"),
        approvalsSupported: Boolean = true,
        speechScripts: List<List<SpeechEvent>> = listOf(listOf(SpeechEvent.Partial("check the"), SpeechEvent.Final("Check homelab"))),
        micGranted: Boolean = true,
        speechAvailable: Boolean = true,
        existingDemo: FakeHermesGatewayClient? = null,
        handoffSender: FakeHandoffSender = FakeHandoffSender(),
    ): Harness {
        val scope = foregroundScope()
        val client = existingDemo
            ?: FakeHermesGatewayClient(scope, stepDelayMs = 100, approvalsSupported = approvalsSupported)
        val settingsRepo = InMemorySettingsRepository(settings)
        val connection = GatewayConnection(client, settingsRepo, InMemoryTokenStore(), scope, graceMs = 1_000)
        val input = FakeSpeechInput(available = speechAvailable).apply { speechScripts.forEach { scripts.addLast(it) } }
        val output = FakeSpeechOutput()
        val earcons = RecordingEarcons()
        val haptics = RecordingHaptics()
        val cache = InMemorySessionCache()
        val vm = ConversationViewModel(
            args = args,
            connection = connection,
            settings = settingsRepo,
            sessionCache = cache,
            speechInput = input,
            speechOutput = output,
            earcons = earcons,
            haptics = haptics,
            micPermission = FakeMicPermission(micGranted),
            handoffSender = handoffSender,
        )
        val effects = mutableListOf<ConversationEffect>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.effects.toList(effects) }
        return Harness(vm, client, input, output, earcons, haptics, cache, handoffSender, effects, scope)
    }

    private fun Harness.pendingId(): String = vm.state.value.pendingApproval?.requestId ?: "none"

    private fun Harness.close() {
        vm.viewModelScope.cancel()
        scope.cancel()
    }

    @Test
    fun newSessionFlow_listensSubmitsAndPausesOnApproval() = runTest {
        val h = harness()
        advanceUntilIdle()

        val state = h.vm.state.value
        assertEquals(1, h.input.listenCount)
        assertEquals("Check homelab", h.client.submittedPrompts.single().text)
        assertEquals("local-llama", h.client.submittedPrompts.single().model)
        assertEquals("demo-session-1", state.sessionId)
        assertEquals("Check homelab", state.userText)
        assertEquals(ConversationPhase.AWAITING_APPROVAL, state.phase)
        assertEquals("terminal", state.pendingApproval?.toolName)
        assertTrue(state.pendingApproval!!.actionable)
        assertEquals(1, h.haptics.approvals)
        assertEquals(listOf("start", "end", "approval"), h.earcons.played)
        assertEquals("demo-session-1", h.cache.sessions.first().id)
        h.close()
    }

    @Test
    fun allowOnce_sendsDecisionAndStreamsSpokenReply() = runTest {
        val h = harness()
        advanceUntilIdle()
        h.vm.respondToApproval(h.pendingId(), ApprovalDecision.ALLOW_ONCE)
        advanceUntilIdle()

        assertEquals(listOf("approval-turn-1" to ApprovalDecision.ALLOW_ONCE), h.client.approvalResponses)
        val state = h.vm.state.value
        assertEquals(ConversationPhase.DONE, state.phase)
        assertNull(state.pendingApproval)
        assertTrue(state.responseText.startsWith("All six containers are running."))
        assertEquals("All six containers are running.", state.summary)
        // Sentence chunks were spoken while text streamed in.
        assertEquals(
            listOf(
                "All six containers are running.",
                "Jellyfin restarted two hours ago after an update.",
                "Disk usage on the NAS is at 61 percent, so nothing needs attention.",
            ),
            h.output.spoken,
        )
        assertEquals(1, h.haptics.ticks)
        h.close()
    }

    @Test
    fun alwaysAllow_sendsSessionWideDecision() = runTest {
        val h = harness()
        advanceUntilIdle()
        h.vm.respondToApproval(h.pendingId(), ApprovalDecision.ALWAYS_ALLOW_SESSION)
        advanceUntilIdle()

        assertEquals(listOf("approval-turn-1" to ApprovalDecision.ALWAYS_ALLOW_SESSION), h.client.approvalResponses)
        assertEquals("always_allow", h.client.approvalResponses.single().second.wireValue)
        assertEquals(ConversationPhase.DONE, h.vm.state.value.phase)
        h.close()
    }

    @Test
    fun decline_sendsDeclineAndAgentSkipsTool() = runTest {
        val h = harness()
        advanceUntilIdle()
        h.vm.respondToApproval(h.pendingId(), ApprovalDecision.DECLINE)
        advanceUntilIdle()

        assertEquals(listOf("approval-turn-1" to ApprovalDecision.DECLINE), h.client.approvalResponses)
        assertTrue(h.vm.state.value.responseText.contains("skipped the command"))
        h.close()
    }

    @Test
    fun voiceAnswer_thatIsNotOfferedIsNotSent() = runTest {
        val h = harness(
            speechScripts = listOf(
                listOf(SpeechEvent.Final("Check homelab")),
                listOf(SpeechEvent.Final("always")),
            ),
        )
        advanceUntilIdle()
        val pending = h.vm.state.value.pendingApproval!!
        val narrowed = pending.copy(requestId = "narrow", decisions = setOf(ApprovalDecision.ALLOW_ONCE, ApprovalDecision.DECLINE))
        h.client.inject(TurnEvent.ApprovalRequested(pending.sessionId, pending.turnId, narrowed))
        advanceUntilIdle()
        h.vm.listenForApprovalAnswer("narrow")
        advanceUntilIdle()

        assertEquals(emptyList<Any>(), h.client.approvalResponses)
        assertEquals("narrow", h.vm.state.value.pendingApproval?.requestId)
        assertEquals(ConversationViewModel.ANSWER_NOT_OFFERED, h.vm.state.value.statusLine)
        h.close()
    }

    @Test
    fun voiceAnswer_yesMapsToAllowOnce() = runTest {
        val h = harness(
            speechScripts = listOf(
                listOf(SpeechEvent.Final("Check homelab")),
                listOf(SpeechEvent.Final("yes go ahead")),
            ),
        )
        advanceUntilIdle()
        h.vm.listenForApprovalAnswer(h.pendingId())
        advanceUntilIdle()

        assertEquals(listOf("approval-turn-1" to ApprovalDecision.ALLOW_ONCE), h.client.approvalResponses)
        h.close()
    }

    @Test
    fun httpMode_showsReadOnlyApprovalAndNeverCallsRespond() = runTest {
        val h = harness(approvalsSupported = false)
        advanceUntilIdle()

        // The read-only card resolves by itself in HTTP mode; capture it on the way.
        assertEquals(ConversationPhase.DONE, h.vm.state.value.phase)
        assertTrue(h.client.approvalResponses.isEmpty())
        assertEquals(1, h.haptics.approvals)
        h.close()
    }

    @Test
    fun httpMode_dismissReadOnlyCardDoesNotRespond() = runTest {
        val h = harness(approvalsSupported = false)
        // Stop right after the approval arrives.
        advanceTimeToApproval()
        val pending = h.vm.state.value.pendingApproval
        assertNotNull(pending)
        assertFalse(pending!!.actionable)
        h.vm.respondToApproval(h.pendingId(), ApprovalDecision.ALLOW_ONCE)
        assertNull(h.vm.state.value.pendingApproval)
        advanceUntilIdle()
        assertTrue(h.client.approvalResponses.isEmpty())
        h.close()
    }

    private fun TestScope.advanceTimeToApproval() {
        // Script: 4 steps of 100 ms before the approval request.
        testScheduler.advanceTimeBy(450)
        testScheduler.runCurrent()
    }

    @Test
    fun interruption_pausesTtsOffersResumeAndResumes() = runTest {
        val h = harness()
        advanceUntilIdle()
        h.vm.respondToApproval(h.pendingId(), ApprovalDecision.ALLOW_ONCE)
        advanceUntilIdle()
        assertTrue(h.vm.state.value.isSpeaking)

        h.output.interrupt() // incoming phone call takes audio focus
        advanceUntilIdle()
        assertTrue(h.vm.state.value.interrupted)
        assertFalse(h.vm.state.value.isSpeaking)
        assertEquals(1, h.input.listenCount) // no auto-listen while interrupted

        h.vm.resumeSpeaking()
        advanceUntilIdle()
        assertEquals(1, h.output.resumeCount)
        assertEquals(SpeechOutputState.SPEAKING, h.output.state.value)
        assertFalse(h.vm.state.value.interrupted)

        h.output.finishAll()
        advanceUntilIdle()
        assertEquals(2, h.input.listenCount) // auto-listen for a follow-up
        assertEquals(ConversationPhase.LISTENING, h.vm.state.value.phase)
        h.close()
    }

    @Test
    fun autoListenOff_staysDoneAfterSpeaking() = runTest {
        val h = harness(settings = AppSettings(gatewayUrl = "https://hermes.example.ts.net", autoListen = false))
        advanceUntilIdle()
        h.vm.respondToApproval(h.pendingId(), ApprovalDecision.ALLOW_ONCE)
        advanceUntilIdle()
        h.output.finishAll()
        advanceUntilIdle()
        assertEquals(1, h.input.listenCount)
        assertEquals(ConversationPhase.DONE, h.vm.state.value.phase)
        h.close()
    }

    @Test
    fun stopSpeaking_suppressesAutoListen() = runTest {
        val h = harness()
        advanceUntilIdle()
        h.vm.respondToApproval(h.pendingId(), ApprovalDecision.ALLOW_ONCE)
        advanceUntilIdle()
        h.vm.stopSpeaking()
        advanceUntilIdle()
        assertEquals(1, h.input.listenCount)
        assertFalse(h.vm.state.value.isSpeaking)
        h.close()
    }

    @Test
    fun muted_doesNotSpeak() = runTest {
        val h = harness()
        advanceUntilIdle()
        h.vm.toggleMute()
        h.vm.respondToApproval(h.pendingId(), ApprovalDecision.ALLOW_ONCE)
        advanceUntilIdle()
        assertTrue(h.output.spoken.isEmpty())
        assertTrue(h.vm.state.value.isMuted)
        h.close()
    }

    @Test
    fun listening_showsPartialTranscriptAndLevels() = runTest {
        val h = harness(speechScripts = listOf(listOf(SpeechEvent.Partial("what is"), SpeechEvent.Rms(10f), SpeechEvent.Rms(-2f))))
        advanceUntilIdle()
        val state = h.vm.state.value
        assertEquals(ConversationPhase.LISTENING, state.phase)
        assertEquals("what is", state.partialTranscript)
        assertEquals(listOf(1f, 0f), state.levels)
        h.vm.finishListening()
        assertEquals(1, h.input.finishCount)
        h.close()
    }

    @Test
    fun promptArg_submitsWithoutListening() = runTest {
        val h = harness(args = ConversationArgs(prompt = "Status check"))
        advanceUntilIdle()
        assertEquals(0, h.input.listenCount)
        assertEquals("Status check", h.client.submittedPrompts.single().text)
        h.close()
    }

    @Test
    fun recentSession_readsChronologicalMessagesWithoutReplayingEvents() = runTest {
        val h = harness(args = ConversationArgs(sessionId = "demo-homelab"))
        assertEquals(TranscriptState.Loading, h.vm.state.value.transcript)
        testScheduler.runCurrent()

        val oldTurn = "old-turn"
        h.client.inject(TurnEvent.ApprovalRequested(
            "demo-homelab",
            oldTurn,
            ApprovalRequest("old-approval", "demo-homelab", oldTurn, "terminal", "Old command", "{}", true),
        ))
        h.client.inject(TurnEvent.TextDelta("demo-homelab", oldTurn, "Old speech."))
        h.client.inject(TurnEvent.TurnCompleted("demo-homelab", oldTurn, "Old speech."))
        advanceUntilIdle()

        val state = h.vm.state.value
        val messages = (state.transcript as TranscriptState.Loaded).transcript.messages
        assertEquals(listOf(USER, HERMES, USER, HERMES), messages.map { it.speaker })
        assertEquals("Are the containers running?", messages.first().text)
        assertEquals("The NAS is at 61 percent.", messages.last().text)
        assertEquals(ConversationPhase.IDLE, state.phase)
        assertNull(state.pendingApproval)
        assertEquals(0, h.haptics.approvals)
        assertTrue(h.output.spoken.isEmpty())
        assertEquals(0, h.input.listenCount)
        assertTrue(h.client.submittedPrompts.isEmpty())
        assertTrue(h.client.resumedSessions.isEmpty())
        h.close()
    }

    @Test
    fun recentSession_talkContinuesDuringLoadAndReopeningShowsNewDemoTurn() = runTest {
        val h = harness(
            args = ConversationArgs(sessionId = "demo-inbox"),
            speechScripts = listOf(listOf(SpeechEvent.Final("Anything new?"))),
        )
        testScheduler.runCurrent()
        h.vm.startListening()
        testScheduler.runCurrent()
        assertEquals(ConversationPhase.THINKING, h.vm.state.value.phase)
        assertEquals(FakeHermesGatewayClient.SubmittedPrompt("demo-inbox", "Anything new?", "local-llama"),
            h.client.submittedPrompts.single())

        h.client.inject(TurnEvent.TurnCompleted("demo-inbox", "old-turn", "Stale reply."))
        testScheduler.advanceTimeBy(150)
        testScheduler.runCurrent()
        assertEquals(ConversationPhase.THINKING, h.vm.state.value.phase)
        assertEquals("Anything new?", h.vm.state.value.userText)
        assertTrue(h.vm.state.value.responseText.isEmpty())
        val inboxSeed = SessionTranscript.Available(listOf(
            TranscriptMessage(USER, "What needs a reply?"),
            TranscriptMessage(HERMES, "Three emails need a reply."),
        ))
        assertEquals(TranscriptState.Loaded(inboxSeed), h.vm.state.value.transcript)

        advanceUntilIdle()
        h.vm.respondToApproval(h.pendingId(), ApprovalDecision.DECLINE)
        advanceUntilIdle()
        val reply = h.vm.state.value.responseText
        assertTrue(reply.startsWith("Okay, I skipped the command."))
        h.vm.viewModelScope.cancel()

        val reopened = harness(args = ConversationArgs(sessionId = "demo-inbox"), existingDemo = h.client)
        advanceUntilIdle()
        val messages = (reopened.vm.state.value.transcript as TranscriptState.Loaded).transcript.messages
        assertEquals(inboxSeed.messages + listOf(TranscriptMessage(USER, "Anything new?"), TranscriptMessage(HERMES, reply)), messages)
        assertTrue(reopened.output.spoken.isEmpty())
        assertEquals(1, h.client.submittedPrompts.size)
        reopened.close()
        h.close()
    }

    @Test
    fun recentSession_distinguishesEmptyUnavailableAndFailedHistory() = runTest {
        val empty = harness(args = ConversationArgs(sessionId = "demo-session-1"))
        assertEquals("demo-session-1", empty.client.createSession())
        val unavailable = harness(args = ConversationArgs(sessionId = "unknown"))
        val failed = harness(args = ConversationArgs(sessionId = "demo-homelab"))
        failed.client.failConnect = true
        advanceUntilIdle()
        assertEquals(TranscriptState.Loaded(SessionTranscript.Available(emptyList())), empty.vm.state.value.transcript)
        assertEquals(TranscriptState.Unavailable, unavailable.vm.state.value.transcript)
        assertEquals(TranscriptState.Error, failed.vm.state.value.transcript)
        for (h in listOf(empty, unavailable, failed)) {
            assertEquals(ConversationPhase.IDLE, h.vm.state.value.phase)
            assertTrue(h.client.submittedPrompts.isEmpty())
            h.close()
        }
    }

    @Test
    fun micDenied_fallsBackToSystemRecognizer() = runTest {
        val h = harness(micGranted = false)
        advanceUntilIdle()
        assertEquals(listOf<ConversationEffect>(ConversationEffect.RequestMicPermission(ListenPurpose.PROMPT)), h.effects)
        h.vm.onMicPermissionResult(ListenPurpose.PROMPT, granted = false)
        advanceUntilIdle()
        assertEquals(ConversationEffect.LaunchSystemRecognizer(ListenPurpose.PROMPT), h.effects.last())
        h.vm.onExternalTranscript(ListenPurpose.PROMPT, "Summarize inbox")
        advanceUntilIdle()
        assertEquals("Summarize inbox", h.client.submittedPrompts.single().text)
        h.close()
    }

    @Test
    fun recognizerUnavailable_launchesSystemActivity() = runTest {
        val h = harness(speechAvailable = false)
        advanceUntilIdle()
        assertEquals(listOf<ConversationEffect>(ConversationEffect.LaunchSystemRecognizer(ListenPurpose.PROMPT)), h.effects)
        h.close()
    }

    @Test
    fun onDeviceLanguageMissing_launchesSystemActivity() = runTest {
        val h = harness(speechScripts = listOf(listOf(SpeechEvent.Error(SpeechErrorKind.UNAVAILABLE, "no language pack"))))
        advanceUntilIdle()
        assertEquals(ConversationEffect.LaunchSystemRecognizer(ListenPurpose.PROMPT), h.effects.single())
        assertEquals(ConversationPhase.IDLE, h.vm.state.value.phase)
        h.close()
    }

    @Test
    fun notConfigured_showsErrorWithoutCallingGateway() = runTest {
        val h = harness(settings = AppSettings(gatewayUrl = ""), args = ConversationArgs(prompt = "hi"))
        advanceUntilIdle()
        assertEquals(ConversationPhase.ERROR, h.vm.state.value.phase)
        assertEquals("Set the gateway URL in Settings", h.vm.state.value.errorMessage)
        assertEquals(0, h.client.connectCount)
        h.close()
    }

    @Test
    fun cancelTurn_ignoresLateEvents() = runTest {
        val h = harness(args = ConversationArgs(prompt = "Status check"))
        testScheduler.advanceTimeBy(150)
        testScheduler.runCurrent()
        h.vm.cancelTurn()
        advanceUntilIdle()
        assertEquals(ConversationPhase.IDLE, h.vm.state.value.phase)
        assertEquals(listOf("demo-session-1"), h.client.cancelledSessions)
        h.close()
    }

    private fun approvalB(turnId: String = "turn-1") = TurnEvent.ApprovalRequested(
        "demo-session-1",
        turnId,
        ApprovalRequest("approval-B", "demo-session-1", turnId, "terminal", "rm -rf /srv/media", "{}", actionable = true),
    )

    @Test
    fun voiceYesForReplacedCard_doesNotApproveNewCard() = runTest {
        val h = harness()
        h.input.liveWhenNoScript = true
        advanceUntilIdle()
        val cardA = h.pendingId()
        h.vm.listenForApprovalAnswer(cardA)
        advanceUntilIdle()
        assertTrue(h.vm.state.value.listeningForApprovalAnswer)

        // Approval B replaces A while recognition is still running, then the user says "yes".
        h.client.inject(approvalB())
        advanceUntilIdle()
        h.input.live.send(SpeechEvent.Final("yes"))
        advanceUntilIdle()

        assertEquals("approval-B", h.pendingId())
        assertTrue(h.client.approvalResponses.isEmpty())
        assertFalse(h.vm.state.value.approvalExpired)
        h.close()
    }

    @Test
    fun systemRecognizerAndTapAnswersForReplacedCard_areDropped() = runTest {
        val h = harness(args = ConversationArgs(prompt = "Check homelab"), speechAvailable = false)
        advanceUntilIdle()
        val cardA = h.pendingId()
        h.vm.listenForApprovalAnswer(cardA)
        advanceUntilIdle()
        assertEquals(ConversationEffect.LaunchSystemRecognizer(ListenPurpose.APPROVAL), h.effects.last())

        h.client.inject(approvalB())
        advanceUntilIdle()
        h.vm.onExternalTranscript(ListenPurpose.APPROVAL, "yes") // result for card A arrives late
        h.vm.respondToApproval(cardA, ApprovalDecision.ALLOW_ONCE) // stale tap
        advanceUntilIdle()
        assertTrue(h.client.approvalResponses.isEmpty())

        h.vm.respondToApproval("approval-B", ApprovalDecision.DECLINE)
        advanceUntilIdle()
        assertEquals(listOf("approval-B" to ApprovalDecision.DECLINE), h.client.approvalResponses)
        h.close()
    }

    @Test
    fun staleApprovalRejectedByGateway_showsExpired() = runTest {
        val h = harness()
        advanceUntilIdle()
        h.client.approvalFailure = GatewayException("No pending approval with that id")
        val id = h.pendingId()
        h.vm.respondToApproval(id, ApprovalDecision.ALLOW_ONCE)
        advanceUntilIdle()

        val state = h.vm.state.value
        assertTrue(state.approvalExpired)
        assertEquals(id, state.pendingApproval?.requestId)
        assertEquals("Approval expired", state.statusLine)
        // An expired card ignores further answers until dismissed.
        h.client.approvalFailure = null
        h.vm.respondToApproval(id, ApprovalDecision.ALLOW_ONCE)
        h.vm.listenForApprovalAnswer(id)
        advanceUntilIdle()
        assertTrue(h.client.approvalResponses.isEmpty())
        assertEquals(1, h.input.listenCount)
        h.vm.dismissApproval()
        assertNull(h.vm.state.value.pendingApproval)
        assertFalse(h.vm.state.value.approvalExpired)
        h.close()
    }

    @Test
    fun resolvedWithoutDecisionOrReadOnlyReEmit_marksExpired() = runTest {
        val h = harness()
        advanceUntilIdle()
        val pending = h.vm.state.value.pendingApproval!!
        h.client.inject(TurnEvent.ApprovalRequested(pending.sessionId, pending.turnId, pending.copy(actionable = false)))
        advanceUntilIdle()
        assertTrue(h.vm.state.value.approvalExpired)
        assertTrue(h.vm.state.value.pendingApproval!!.actionable)

        h.vm.dismissApproval()
        h.client.inject(approvalB())
        advanceUntilIdle()
        assertFalse(h.vm.state.value.approvalExpired)
        h.client.inject(TurnEvent.ApprovalResolved("demo-session-1", "turn-1", "approval-B", null))
        advanceUntilIdle()
        assertTrue(h.vm.state.value.approvalExpired)
        assertEquals("approval-B", h.pendingId())
        h.close()
    }

    @Test
    fun actionableReSendAfterExpiry_revivesCard() = runTest {
        val h = harness()
        advanceUntilIdle()
        val pending = h.vm.state.value.pendingApproval!!
        h.client.inject(TurnEvent.ApprovalResolved(pending.sessionId, pending.turnId, pending.requestId, null))
        advanceUntilIdle()
        assertTrue(h.vm.state.value.approvalExpired)

        h.client.inject(TurnEvent.ApprovalRequested(pending.sessionId, pending.turnId, pending.copy(actionable = true)))
        advanceUntilIdle()
        assertFalse(h.vm.state.value.approvalExpired)
        assertEquals(pending.requestId, h.pendingId())
        h.close()
    }

    @Test
    fun continueOnPhone_sendsSessionAndProfileIdStopsTtsAndReportsStatuses() = runTest {
        val h = harness(
            settings = AppSettings(
                gatewayUrl = "https://hermes.example.ts.net",
                profileId = "work-profile",
                autoListen = false,
            ),
        )
        advanceUntilIdle()
        h.vm.respondToApproval(h.pendingId(), ApprovalDecision.ALLOW_ONCE)
        advanceUntilIdle()
        assertTrue(h.vm.state.value.isSpeaking)
        val stopsBefore = h.output.stopCount

        h.handoffSender.nextResult = HandoffSendResult.Sent(openedPhone = true)
        h.vm.continueOnPhone()
        advanceUntilIdle()

        assertEquals(stopsBefore + 1, h.output.stopCount)
        assertFalse(h.vm.state.value.isSpeaking)
        assertEquals(listOf("demo-session-1" to "work-profile"), h.handoffSender.sent)
        assertEquals("Opened on phone", h.vm.state.value.handoffStatus)
        assertTrue(h.vm.state.value.handoffSucceeded)
        assertFalse(h.vm.state.value.continuingOnPhone)

        h.handoffSender.nextResult = HandoffSendResult.Sent(openedPhone = false)
        h.vm.continueOnPhone()
        advanceUntilIdle()
        assertEquals("Sent to phone; open Hermes on phone", h.vm.state.value.handoffStatus)
        assertTrue(h.vm.state.value.handoffSucceeded)

        h.handoffSender.nextResult = HandoffSendResult.NoPhoneConnected
        h.vm.continueOnPhone()
        advanceUntilIdle()
        assertEquals("No connected phone found", h.vm.state.value.handoffStatus)
        assertFalse(h.vm.state.value.handoffSucceeded)

        h.handoffSender.nextResult = HandoffSendResult.Failed("Phone link timed out")
        h.vm.continueOnPhone()
        advanceUntilIdle()
        assertEquals("Phone link timed out", h.vm.state.value.handoffStatus)
        assertFalse(h.vm.state.value.handoffSucceeded)

        h.handoffSender.nextError = IllegalStateException("Transport closed")
        h.vm.continueOnPhone()
        advanceUntilIdle()
        assertEquals("Transport closed", h.vm.state.value.handoffStatus)
        assertFalse(h.vm.state.value.handoffSucceeded)
        h.close()
    }

    @Test
    fun continueOnPhone_worksWhilePendingApprovalShown() = runTest {
        val h = harness(
            settings = AppSettings(gatewayUrl = "https://hermes.example.ts.net", profileId = "home-profile"),
        )
        advanceUntilIdle()
        assertEquals(ConversationPhase.AWAITING_APPROVAL, h.vm.state.value.phase)
        assertNotNull(h.vm.state.value.pendingApproval)

        h.vm.continueOnPhone()
        advanceUntilIdle()

        assertEquals(listOf("demo-session-1" to "home-profile"), h.handoffSender.sent)
        assertEquals("Opened on phone", h.vm.state.value.handoffStatus)
        assertTrue(h.vm.state.value.handoffSucceeded)
        assertNotNull(h.vm.state.value.pendingApproval)
        h.close()
    }

    @Test
    fun fromHandoff_callsResumeSessionAdoptsLiveTurnAndApproves() = runTest {
        val h = harness(
            args = ConversationArgs(sessionId = "demo-homelab", fromHandoff = true),
            settings = AppSettings(gatewayUrl = "https://hermes.example.ts.net", autoListen = false),
        )
        advanceUntilIdle()

        assertEquals(listOf("demo-homelab"), h.client.resumedSessions)
        assertTrue(h.vm.state.value.transcript is TranscriptState.Loaded)

        // Completion from an older finished turn before any live turn is adopted is ignored.
        h.client.inject(TurnEvent.TurnCompleted("demo-homelab", "stale-turn", "Old finished text"))
        advanceUntilIdle()
        assertEquals(ConversationPhase.IDLE, h.vm.state.value.phase)

        val request = ApprovalRequest(
            requestId = "handoff-req-1",
            sessionId = "demo-homelab",
            turnId = "handoff-turn-1",
            toolName = "terminal",
            summary = "systemctl status caddy",
            argumentsJson = """{"command":"systemctl status caddy"}""",
            actionable = true,
        )
        h.client.inject(TurnEvent.ApprovalRequested("demo-homelab", "handoff-turn-1", request))
        advanceUntilIdle()

        assertEquals(ConversationPhase.AWAITING_APPROVAL, h.vm.state.value.phase)
        assertEquals("handoff-req-1", h.pendingId())

        h.vm.respondToApproval("handoff-req-1", ApprovalDecision.ALLOW_ONCE)
        advanceUntilIdle()
        assertEquals(listOf("handoff-req-1" to ApprovalDecision.ALLOW_ONCE), h.client.approvalResponses)

        h.client.inject(TurnEvent.TextDelta("demo-homelab", "handoff-turn-1", "Caddy is active."))
        h.client.inject(TurnEvent.TurnCompleted("demo-homelab", "handoff-turn-1", "Caddy is active."))
        advanceUntilIdle()

        assertEquals(ConversationPhase.DONE, h.vm.state.value.phase)
        assertEquals("Caddy is active.", h.vm.state.value.responseText)
        assertNull(h.vm.state.value.pendingApproval)
        h.close()
    }

    @Test
    fun onApprovalRequested_upgradesReadOnlyCardWhenReEmittedAsActionable() = runTest {
        val h = harness(
            args = ConversationArgs(sessionId = "demo-homelab", fromHandoff = true),
            settings = AppSettings(gatewayUrl = "https://hermes.example.ts.net", autoListen = false),
        )
        advanceUntilIdle()

        val readOnly = ApprovalRequest(
            requestId = "req-upgrade",
            sessionId = "demo-homelab",
            turnId = "turn-upgrade",
            toolName = "terminal",
            summary = "ls -la",
            argumentsJson = "{}",
            actionable = false,
        )
        h.client.inject(TurnEvent.ApprovalRequested("demo-homelab", "turn-upgrade", readOnly))
        advanceUntilIdle()
        assertEquals(false, h.vm.state.value.pendingApproval?.actionable)
        assertFalse(h.vm.state.value.approvalExpired)

        // Gateway openRequests re-emits the same request as actionable.
        h.client.inject(TurnEvent.ApprovalRequested("demo-homelab", "turn-upgrade", readOnly.copy(actionable = true)))
        advanceUntilIdle()
        assertEquals(true, h.vm.state.value.pendingApproval?.actionable)
        assertFalse(h.vm.state.value.approvalExpired)
        assertEquals(ConversationPhase.AWAITING_APPROVAL, h.vm.state.value.phase)

        h.vm.respondToApproval("req-upgrade", ApprovalDecision.ALLOW_ONCE)
        advanceUntilIdle()
        assertEquals(listOf("req-upgrade" to ApprovalDecision.ALLOW_ONCE), h.client.approvalResponses)
        h.close()
    }

    @Test
    fun fromHandoff_filtersStaleTurnEventsArrivingWhileTranscriptLoads() = runTest {
        val h = harness(
            args = ConversationArgs(sessionId = "demo-homelab", fromHandoff = true),
            settings = AppSettings(gatewayUrl = "https://hermes.example.ts.net", autoListen = false),
        )
        // The transcript load takes 100 ms in the fake gateway; emit an old turn's events during it.
        testScheduler.advanceTimeBy(50)
        h.client.inject(TurnEvent.TurnStarted("demo-homelab", "stale-turn"))
        h.client.inject(TurnEvent.TurnCompleted("demo-homelab", "stale-turn", "Old finished text"))
        advanceUntilIdle()

        assertTrue(h.vm.state.value.transcript is TranscriptState.Loaded)
        assertEquals(ConversationPhase.IDLE, h.vm.state.value.phase)
        assertEquals("", h.vm.state.value.responseText)
        h.close()
    }

    @Test
    fun fromHandoff_profileMismatchShowsNoticeAndSkipsSessionLoad() = runTest {
        val h = harness(
            args = ConversationArgs(sessionId = "demo-homelab", fromHandoff = true, profileMismatch = true),
            settings = AppSettings(gatewayUrl = "https://hermes.example.ts.net", profileId = "watch-profile", autoListen = false),
        )
        advanceUntilIdle()

        assertEquals(TranscriptState.Unavailable, h.vm.state.value.transcript)
        assertEquals("Phone uses a different gateway profile. Sync from phone.", h.vm.state.value.statusLine)
        assertTrue(h.client.resumedSessions.isEmpty())
        h.close()
    }

    @Test
    fun fromHandoff_ignoresNullSessionEvents() = runTest {
        val h = harness(
            args = ConversationArgs(sessionId = "demo-homelab", fromHandoff = true),
            settings = AppSettings(gatewayUrl = "https://hermes.example.ts.net", autoListen = false),
        )
        advanceUntilIdle()

        val rogue = ApprovalRequest("rogue-1", null, "t1", "terminal", "rm -rf /", "{}", true)
        h.client.inject(TurnEvent.ApprovalRequested(null, "t1", rogue))
        advanceUntilIdle()

        assertNull(h.vm.state.value.pendingApproval)
        assertEquals(ConversationPhase.IDLE, h.vm.state.value.phase)
        h.close()
    }

    @Test
    fun cancelListening_stopsPromptCaptureWithoutCancellingServerTurn() = runTest {
        val h = harness(
            speechScripts = listOf(listOf(SpeechEvent.Partial("check the"), SpeechEvent.Rms(6f))),
        )
        advanceUntilIdle()
        assertEquals(ConversationPhase.LISTENING, h.vm.state.value.phase)

        h.vm.cancelListening()
        advanceUntilIdle()

        assertEquals(ConversationPhase.IDLE, h.vm.state.value.phase)
        assertEquals("", h.vm.state.value.partialTranscript)
        assertTrue(h.vm.state.value.levels.isEmpty())
        assertEquals(ConversationViewModel.LISTENING_CANCELLED, h.vm.state.value.statusLine)
        assertTrue(h.client.cancelledSessions.isEmpty())
        assertTrue(h.client.submittedPrompts.isEmpty())
        h.close()
    }

    @Test
    fun cancelListening_duringApprovalVoiceKeepsPendingCardIntact() = runTest {
        val h = harness()
        h.input.liveWhenNoScript = true
        advanceUntilIdle()
        val id = h.pendingId()
        h.vm.listenForApprovalAnswer(id)
        advanceUntilIdle()
        assertTrue(h.vm.state.value.listeningForApprovalAnswer)

        h.vm.cancelListening()
        advanceUntilIdle()

        assertFalse(h.vm.state.value.listeningForApprovalAnswer)
        assertEquals(id, h.pendingId())
        assertTrue(h.client.approvalResponses.isEmpty())
        h.close()
    }

    @Test
    fun approvalGrantAndToolResultStayStrictlySeparate() = runTest {
        val h = harness(
            args = ConversationArgs(sessionId = "demo-homelab", fromHandoff = true),
            settings = AppSettings(gatewayUrl = "https://hermes.example.ts.net", autoListen = false),
        )
        advanceUntilIdle()
        val req = ApprovalRequest(
            requestId = "req-sep",
            sessionId = "demo-homelab",
            turnId = "turn-sep",
            toolName = "calendar",
            summary = "Move review to 3:30 PM",
            argumentsJson = "{}",
            actionable = true,
        )
        h.client.inject(TurnEvent.ApprovalRequested("demo-homelab", "turn-sep", req))
        advanceUntilIdle()

        h.vm.respondToApproval("req-sep", ApprovalDecision.ALLOW_ONCE, sessionId = "demo-homelab")
        advanceUntilIdle()

        // Immediately after grant, outcome is waiting for result, NOT tool success.
        val waiting = h.vm.state.value.approvalOutcome
        assertTrue(waiting is ApprovalOutcome.AllowedWaitingForResult)
        assertEquals("Waiting for result", waiting?.headline)

        // Even TurnCompleted without a ToolFinished event must NOT claim tool success.
        h.client.inject(TurnEvent.TurnCompleted("demo-homelab", "turn-sep", "Done."))
        advanceUntilIdle()
        assertTrue(h.vm.state.value.approvalOutcome is ApprovalOutcome.AllowedWaitingForResult)
        h.close()
    }

    @Test
    fun approvalGrantThenToolFailureReportsFailureSeparately() = runTest {
        val h = harness(
            args = ConversationArgs(sessionId = "demo-homelab", fromHandoff = true),
            settings = AppSettings(gatewayUrl = "https://hermes.example.ts.net", autoListen = false),
        )
        advanceUntilIdle()
        val req = ApprovalRequest(
            requestId = "req-fail",
            sessionId = "demo-homelab",
            turnId = "turn-fail",
            toolName = "calendar",
            summary = "Update event",
            argumentsJson = "{}",
            actionable = true,
        )
        h.client.inject(TurnEvent.ApprovalRequested("demo-homelab", "turn-fail", req))
        advanceUntilIdle()

        h.vm.respondToApproval("req-fail", ApprovalDecision.ALLOW_ONCE, sessionId = "demo-homelab")
        advanceUntilIdle()
        assertTrue(h.vm.state.value.approvalOutcome is ApprovalOutcome.AllowedWaitingForResult)

        h.client.inject(TurnEvent.ToolFinished("demo-homelab", "turn-fail", "call-1", "calendar", success = false, summary = "Conflict on server"))
        advanceUntilIdle()
        val result = h.vm.state.value.approvalOutcome as ApprovalOutcome.ToolResultReceived
        assertFalse(result.succeeded)
        assertEquals("Permission granted, tool failed", result.headline)
        assertEquals("Conflict on server", result.detail)
        h.close()
    }

    @Test
    fun approvalGrantThenToolSuccessReportsConfirmedResult() = runTest {
        val h = harness(
            args = ConversationArgs(sessionId = "demo-homelab", fromHandoff = true),
            settings = AppSettings(gatewayUrl = "https://hermes.example.ts.net", autoListen = false),
        )
        advanceUntilIdle()
        val req = ApprovalRequest(
            requestId = "req-ok",
            sessionId = "demo-homelab",
            turnId = "turn-ok",
            toolName = "calendar",
            summary = "Update event",
            argumentsJson = "{}",
            actionable = true,
        )
        h.client.inject(TurnEvent.ApprovalRequested("demo-homelab", "turn-ok", req))
        advanceUntilIdle()

        h.vm.respondToApproval("req-ok", ApprovalDecision.ALLOW_ONCE, sessionId = "demo-homelab")
        advanceUntilIdle()
        h.client.inject(TurnEvent.ToolFinished("demo-homelab", "turn-ok", "call-1", "calendar", success = true, summary = "Moved to 3:30 PM"))
        advanceUntilIdle()

        val result = h.vm.state.value.approvalOutcome as ApprovalOutcome.ToolResultReceived
        assertTrue(result.succeeded)
        assertEquals("Result confirmed", result.badgeLabel)
        assertEquals("Moved to 3:30 PM", result.detail)
        h.close()
    }

    @Test
    fun staleApprovals_disconnectWithdrawnAlreadyResolvedAndMismatchedSession() = runTest {
        val h = harness(
            args = ConversationArgs(sessionId = "demo-homelab", fromHandoff = true),
            settings = AppSettings(gatewayUrl = "https://hermes.example.ts.net", autoListen = false),
        )
        advanceUntilIdle()

        // Mismatched sessionId on incoming approval is ignored.
        val otherSessionReq = ApprovalRequest("req-other", "other-session", "t1", "terminal", "ls", "{}", true)
        h.client.inject(TurnEvent.ApprovalRequested("demo-homelab", "t1", otherSessionReq))
        advanceUntilIdle()
        assertNull(h.vm.state.value.pendingApproval)

        // Matching request arrives; mismatched sessionId passed to respondToApproval is dropped.
        val req = ApprovalRequest("req-1", "demo-homelab", "t1", "terminal", "ls", "{}", true)
        h.client.inject(TurnEvent.ApprovalRequested("demo-homelab", "t1", req))
        advanceUntilIdle()
        h.vm.respondToApproval("req-1", ApprovalDecision.ALLOW_ONCE, sessionId = "wrong-session")
        advanceUntilIdle()
        assertTrue(h.client.approvalResponses.isEmpty())
        assertEquals("req-1", h.pendingId())

        // Already resolved on another device marks ALREADY_RESOLVED and blocks decision.
        h.client.inject(TurnEvent.ApprovalResolved("demo-homelab", "t1", "req-1", ApprovalDecision.ALLOW_ONCE))
        advanceUntilIdle()
        assertEquals(ApprovalStaleReason.ALREADY_RESOLVED, h.vm.state.value.approvalStaleReason)
        h.vm.respondToApproval("req-1", ApprovalDecision.ALLOW_ONCE, sessionId = "demo-homelab")
        advanceUntilIdle()
        assertTrue(h.client.approvalResponses.isEmpty())

        // Withdrawn marks WITHDRAWN.
        h.vm.dismissApproval()
        val req2 = ApprovalRequest("req-2", "demo-homelab", "t1", "terminal", "ls", "{}", true)
        h.client.inject(TurnEvent.ApprovalRequested("demo-homelab", "t1", req2))
        advanceUntilIdle()
        h.client.inject(TurnEvent.ApprovalResolved("demo-homelab", "t1", "req-2", null))
        advanceUntilIdle()
        assertEquals(ApprovalStaleReason.WITHDRAWN, h.vm.state.value.approvalStaleReason)

        // Disconnecting while actionable approval is open marks DISCONNECTED and blocks decision.
        h.vm.dismissApproval()
        val req3 = ApprovalRequest("req-3", "demo-homelab", "t1", "terminal", "ls", "{}", true)
        h.client.inject(TurnEvent.ApprovalRequested("demo-homelab", "t1", req3))
        advanceUntilIdle()
        h.client.disconnect()
        advanceUntilIdle()
        assertEquals(ApprovalStaleReason.DISCONNECTED, h.vm.state.value.approvalStaleReason)
        h.vm.respondToApproval("req-3", ApprovalDecision.ALLOW_ONCE, sessionId = "demo-homelab")
        advanceUntilIdle()
        assertTrue(h.client.approvalResponses.isEmpty())
        h.close()
    }
}
