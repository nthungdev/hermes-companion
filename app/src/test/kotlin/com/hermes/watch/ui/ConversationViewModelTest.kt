package com.hermes.watch.ui

import androidx.lifecycle.viewModelScope
import com.hermes.watch.data.AppSettings
import com.hermes.watch.data.GatewayConnection
import com.hermes.watch.data.fake.FakeHermesGatewayClient
import com.hermes.watch.protocol.ApprovalDecision
import com.hermes.watch.protocol.ApprovalRequest
import com.hermes.watch.protocol.GatewayException
import com.hermes.watch.protocol.TurnEvent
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

    private class Harness(
        val vm: ConversationViewModel,
        val client: FakeHermesGatewayClient,
        val input: FakeSpeechInput,
        val output: FakeSpeechOutput,
        val earcons: RecordingEarcons,
        val haptics: RecordingHaptics,
        val cache: InMemorySessionCache,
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
    ): Harness {
        val scope = foregroundScope()
        val client = FakeHermesGatewayClient(scope, stepDelayMs = 100, approvalsSupported = approvalsSupported)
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
        )
        val effects = mutableListOf<ConversationEffect>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.effects.toList(effects) }
        return Harness(vm, client, input, output, earcons, haptics, cache, effects, scope)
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
    fun recentSessionArg_loadsHistoryAndContinuesSameSession() = runTest {
        val h = harness(args = ConversationArgs(sessionId = "demo-homelab"))
        advanceUntilIdle()
        assertTrue(h.client.resumedSessions.isEmpty())
        assertTrue(h.vm.state.value.transcript is TranscriptState.Loaded)
        assertEquals(ConversationPhase.IDLE, h.vm.state.value.phase)
        h.vm.submit("Anything new?")
        advanceUntilIdle()
        assertEquals("demo-homelab", h.client.submittedPrompts.single().sessionId)
        h.close()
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
}
