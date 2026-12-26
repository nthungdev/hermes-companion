package com.hermes.watch.ui.conversation

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.hermes.watch.data.GatewayConnection
import com.hermes.watch.data.NotConfiguredException
import com.hermes.watch.data.SessionCache
import com.hermes.watch.data.SettingsRepository
import com.hermes.watch.data.current
import com.hermes.watch.protocol.ApprovalDecision
import com.hermes.watch.protocol.ApprovalRequest
import com.hermes.watch.protocol.ConnectionState
import com.hermes.watch.protocol.GatewayException
import com.hermes.watch.protocol.Redaction
import com.hermes.watch.protocol.SessionSummary
import com.hermes.watch.protocol.SessionTranscript
import com.hermes.watch.protocol.TurnEvent
import com.hermes.watch.sync.HandoffSendResult
import com.hermes.watch.sync.NoopWatchSessionHandoffSender
import com.hermes.watch.sync.WatchSessionHandoffSender
import com.hermes.watch.ui.approval.ApprovalOutcome
import com.hermes.watch.ui.approval.ApprovalStaleReason
import com.hermes.watch.voice.ApprovalVoiceParser
import com.hermes.watch.voice.Earcons
import com.hermes.watch.voice.Haptics
import com.hermes.watch.voice.MicPermission
import com.hermes.watch.voice.SentenceChunker
import com.hermes.watch.voice.SpeechErrorKind
import com.hermes.watch.voice.SpeechEvent
import com.hermes.watch.voice.SpeechInput
import com.hermes.watch.voice.SpeechOutput
import com.hermes.watch.voice.SpeechOutputState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** Explicit states of one voice turn, in the order a turn normally walks through them. */
enum class ConversationPhase {
    IDLE,
    LISTENING,
    SUBMITTING,
    THINKING,
    RUNNING_TOOL,
    AWAITING_APPROVAL,
    RESPONDING,
    DONE,
    ERROR,
}

data class ConversationUiState(
    val phase: ConversationPhase = ConversationPhase.IDLE,
    val sessionId: String? = null,
    val userText: String = "",
    val partialTranscript: String = "",
    /** Recent input levels, normalized to 0..1, oldest first. */
    val levels: List<Float> = emptyList(),
    val statusLine: String? = null,
    val toolName: String? = null,
    val responseText: String = "",
    val isSpeaking: Boolean = false,
    val isMuted: Boolean = false,
    /** TTS was cut off by an audio focus loss and can be resumed. */
    val interrupted: Boolean = false,
    val pendingApproval: ApprovalRequest? = null,
    val approvalDetailsExpanded: Boolean = false,
    val listeningForApprovalAnswer: Boolean = false,
    /** Why [pendingApproval] can no longer be answered, or null while answerable. */
    val approvalStaleReason: ApprovalStaleReason? = null,
    /** Last permission decision and, separately, its confirmed tool execution result if received. */
    val approvalOutcome: ApprovalOutcome? = null,
    /** The pending approval can no longer be answered (server dropped it, for example after a reconnect). */
    val approvalExpired: Boolean = false,
    val errorMessage: String? = null,
    val autoListen: Boolean = true,
    val transcript: TranscriptState? = null,
    val continuingOnPhone: Boolean = false,
    val handoffStatus: String? = null,
    val handoffSucceeded: Boolean = false,
) {
    val summary: String get() = GlanceSummary.of(responseText)
}

sealed interface TranscriptState {
    data object Loading : TranscriptState
    data class Loaded(val transcript: SessionTranscript.Available) : TranscriptState
    data object Unavailable : TranscriptState
    data object Error : TranscriptState
}

enum class ListenPurpose { PROMPT, APPROVAL }

sealed interface ConversationEffect {
    data class RequestMicPermission(val purpose: ListenPurpose) : ConversationEffect
    data class LaunchSystemRecognizer(val purpose: ListenPurpose) : ConversationEffect
}

data class ConversationArgs(
    val sessionId: String? = null,
    val startVoice: Boolean = false,
    val prompt: String? = null,
    val fromHandoff: Boolean = false,
    val profileMismatch: Boolean = false,
)

class ConversationViewModel(
    private val args: ConversationArgs,
    private val connection: GatewayConnection,
    private val settings: SettingsRepository,
    private val sessionCache: SessionCache,
    private val speechInput: SpeechInput,
    private val speechOutput: SpeechOutput,
    private val earcons: Earcons,
    private val haptics: Haptics,
    private val micPermission: MicPermission,
    private val handoffSender: WatchSessionHandoffSender = NoopWatchSessionHandoffSender,
) : ViewModel() {
    private val client get() = connection.client

    private val _state = MutableStateFlow(
        ConversationUiState(sessionId = args.sessionId, transcript = args.sessionId?.let { TranscriptState.Loading }),
    )
    val state: StateFlow<ConversationUiState> = _state.asStateFlow()

    private val effectChannel = Channel<ConversationEffect>(Channel.BUFFERED)
    val effects: Flow<ConversationEffect> = effectChannel.receiveAsFlow()

    private val chunker = SentenceChunker()
    private var listenJob: Job? = null
    private var submitJob: Job? = null
    private val turnSubmission = Mutex()
    private var currentTurnId: String? = null
    private val ignoredTurns = mutableSetOf<String>()
    private var suppressAutoListen = false
    private var bufferingHandoffReplay = false
    private val handoffReplayBuffer = mutableListOf<TurnEvent>()

    /** Request id the in-flight voice answer belongs to, captured when listening started. */
    private var approvalVoiceTarget: String? = null
    /** Tracks whether the current pending approval arrived while the gateway connection was up. */
    private var approvalArrivedWhileConnected = false

    init {
        viewModelScope.launch {
            settings.settings.collect { s ->
                speechOutput.setSpeed(s.ttsSpeed)
                speechOutput.setVoice(s.ttsVoice)
                _state.update { it.copy(autoListen = s.autoListen) }
            }
        }
        viewModelScope.launch {
            connection.state.collect { connState ->
                onConnectionStateChanged(connState)
            }
        }
        viewModelScope.launch {
            client.events.collect { event ->
                turnSubmission.withLock {
                    if (bufferingHandoffReplay) {
                        handoffReplayBuffer += event
                    } else {
                        onTurnEvent(event)
                    }
                }
            }
        }
        viewModelScope.launch {
            var previous = speechOutput.state.value
            speechOutput.state.collect { output ->
                _state.update {
                    it.copy(
                        isSpeaking = output == SpeechOutputState.SPEAKING,
                        interrupted = output == SpeechOutputState.INTERRUPTED,
                    )
                }
                if (previous == SpeechOutputState.SPEAKING && output == SpeechOutputState.IDLE) maybeAutoListen()
                previous = output
            }
        }
        viewModelScope.launch {
            when {
                args.sessionId != null -> loadTranscript(args.sessionId)
                !args.prompt.isNullOrBlank() -> submit(args.prompt)
                args.startVoice -> startListening()
            }
        }
    }

    private suspend fun loadTranscript(sessionId: String) {
        if (args.profileMismatch) {
            _state.update {
                it.copy(
                    transcript = TranscriptState.Unavailable,
                    statusLine = "Phone uses a different gateway profile. Sync from phone.",
                )
            }
            return
        }
        if (args.fromHandoff) {
            // Buffer from the start so events that arrive while the transcript loads are filtered like the replay batch.
            turnSubmission.withLock {
                bufferingHandoffReplay = true
                handoffReplayBuffer.clear()
            }
        }
        val transcript = try {
            connection.ensureConnected().getOrThrow()
            val loaded = when (val result = client.getTranscript(sessionId)) {
                is SessionTranscript.Available -> TranscriptState.Loaded(result)
                SessionTranscript.Unavailable -> TranscriptState.Unavailable
            }
            if (args.fromHandoff) {
                try {
                    client.resumeSession(sessionId)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    // Replay is optional; fall back to the loaded transcript.
                }
            }
            loaded
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            TranscriptState.Error
        } finally {
            if (args.fromHandoff) {
                val active = currentCoroutineContext().isActive
                withContext(NonCancellable) {
                    turnSubmission.withLock {
                        bufferingHandoffReplay = false
                        val buffered = handoffReplayBuffer.toList()
                        handoffReplayBuffer.clear()
                        if (active && buffered.isNotEmpty()) {
                            processHandoffReplayBatchLocked(sessionId, buffered)
                        }
                    }
                }
            }
        }
        _state.update { it.copy(transcript = transcript) }
    }

    private fun processHandoffReplayBatchLocked(sessionId: String, batch: List<TurnEvent>) {
        // Ignore completed/failed turns in the initial replay batch so old replies are not spoken again.
        val terminalTurnIds = batch.mapNotNull { event ->
            if (event.sessionId == sessionId && (event is TurnEvent.TurnCompleted || event is TurnEvent.TurnFailed)) {
                event.turnId
            } else {
                null
            }
        }.toSet()
        ignoredTurns += terminalTurnIds
        for (event in batch) {
            if (event.turnId != null && event.turnId in terminalTurnIds) continue
            onTurnEvent(event)
        }
    }

    // ---- Listening ----

    fun startListening() = listen(ListenPurpose.PROMPT)

    /**
     * Listens for "yes", "always" or "no" for the approval card showing [requestId]. The answer is
     * applied only if that same request is still pending when recognition finishes.
     */
    fun listenForApprovalAnswer(requestId: String) {
        val pending = _state.value.pendingApproval
        if (pending?.requestId != requestId || !pending.actionable || _state.value.approvalExpired || _state.value.approvalStaleReason != null) return
        approvalVoiceTarget = requestId
        listen(ListenPurpose.APPROVAL)
    }

    /** Ends capture early and submits what was heard. */
    fun finishListening() = speechInput.finishNow()

    /**
     * Stops voice capture without submitting or cancelling any active server turn.
     * Safe to call for either prompt dictation or an approval voice answer.
     */
    fun cancelListening() {
        listenJob?.cancel()
        listenJob = null
        val wasApprovalVoice = _state.value.listeningForApprovalAnswer || approvalVoiceTarget != null
        approvalVoiceTarget = null
        _state.update {
            if (wasApprovalVoice) {
                it.copy(
                    listeningForApprovalAnswer = false,
                    partialTranscript = "",
                    levels = emptyList(),
                    statusLine = LISTENING_CANCELLED,
                )
            } else if (it.phase == ConversationPhase.LISTENING) {
                it.copy(
                    phase = if (it.responseText.isNotEmpty()) ConversationPhase.DONE else ConversationPhase.IDLE,
                    partialTranscript = "",
                    levels = emptyList(),
                    statusLine = LISTENING_CANCELLED,
                )
            } else {
                it
            }
        }
    }

    fun onMicPermissionResult(purpose: ListenPurpose, granted: Boolean) {
        if (granted) listen(purpose) else effectChannel.trySend(ConversationEffect.LaunchSystemRecognizer(purpose))
    }

    /** Result of the system recognizer or keyboard fallback. Null or blank means the user backed out. */
    fun onExternalTranscript(purpose: ListenPurpose, text: String?) {
        val value = text?.trim().orEmpty()
        when (purpose) {
            ListenPurpose.APPROVAL -> if (value.isNotEmpty()) answerApprovalByVoice(value, approvalVoiceTarget)
            ListenPurpose.PROMPT -> if (value.isNotEmpty()) {
                submit(value)
            } else {
                _state.update { if (it.phase == ConversationPhase.LISTENING) it.copy(phase = ConversationPhase.IDLE) else it }
            }
        }
    }

    private fun listen(purpose: ListenPurpose) {
        if (!speechInput.isAvailable()) {
            effectChannel.trySend(ConversationEffect.LaunchSystemRecognizer(purpose))
            return
        }
        if (!micPermission.isGranted()) {
            effectChannel.trySend(ConversationEffect.RequestMicPermission(purpose))
            return
        }
        speechOutput.stop()
        listenJob?.cancel()
        _state.update {
            when (purpose) {
                ListenPurpose.PROMPT -> it.copy(
                    phase = ConversationPhase.LISTENING,
                    partialTranscript = "",
                    levels = emptyList(),
                    errorMessage = null,
                )
                ListenPurpose.APPROVAL -> it.copy(listeningForApprovalAnswer = true, levels = emptyList(), partialTranscript = "")
            }
        }
        earcons.listenStart()
        val voiceTarget = approvalVoiceTarget
        listenJob = viewModelScope.launch {
            speechInput.listen().collect { event ->
                when (event) {
                    SpeechEvent.Ready -> Unit
                    is SpeechEvent.Partial -> _state.update { it.copy(partialTranscript = event.text) }
                    is SpeechEvent.Rms -> _state.update { it.copy(levels = (it.levels + normalize(event.db)).takeLast(MAX_LEVELS)) }
                    is SpeechEvent.Final -> {
                        earcons.listenEnd()
                        when (purpose) {
                            ListenPurpose.PROMPT -> submit(event.text)
                            ListenPurpose.APPROVAL -> answerApprovalByVoice(event.text, voiceTarget)
                        }
                    }
                    is SpeechEvent.Error -> onSpeechError(purpose, event)
                }
            }
        }
    }

    private fun onSpeechError(purpose: ListenPurpose, event: SpeechEvent.Error) {
        when (event.kind) {
            SpeechErrorKind.UNAVAILABLE -> effectChannel.trySend(ConversationEffect.LaunchSystemRecognizer(purpose))
            SpeechErrorKind.PERMISSION -> effectChannel.trySend(ConversationEffect.RequestMicPermission(purpose))
            else -> Unit
        }
        if (purpose == ListenPurpose.APPROVAL) {
            _state.update { it.copy(listeningForApprovalAnswer = false, statusLine = event.message) }
            return
        }
        if (event.kind == SpeechErrorKind.NETWORK || event.kind == SpeechErrorKind.OTHER) earcons.error()
        _state.update {
            it.copy(
                phase = if (it.responseText.isNotEmpty()) ConversationPhase.DONE else ConversationPhase.IDLE,
                partialTranscript = "",
                statusLine = event.message,
            )
        }
    }

    // ---- Turn ----

    fun submit(text: String) {
        val prompt = text.trim()
        if (prompt.isEmpty()) return
        submitJob?.cancel()
        listenJob?.cancel()
        speechOutput.stop()
        chunker.reset()
        finishCurrentTurn()
        suppressAutoListen = false
        _state.update {
            it.copy(
                phase = ConversationPhase.SUBMITTING,
                userText = prompt,
                partialTranscript = "",
                levels = emptyList(),
                responseText = "",
                statusLine = null,
                toolName = null,
                pendingApproval = null,
                approvalDetailsExpanded = false,
                listeningForApprovalAnswer = false,
                approvalStaleReason = null,
                approvalOutcome = null,
                approvalExpired = false,
                errorMessage = null,
                interrupted = false,
                handoffStatus = null,
                handoffSucceeded = false,
            )
        }
        submitJob = viewModelScope.launch {
            try {
                connection.ensureConnected().getOrThrow()
                val sessionId = _state.value.sessionId ?: client.createSession(title = prompt.take(TITLE_LENGTH)).also { id ->
                    _state.update { it.copy(sessionId = id) }
                }
                sessionCache.upsert(SessionSummary(sessionId, prompt.take(TITLE_LENGTH), System.currentTimeMillis(), prompt))
                val model = settings.current().modelOverride
                // A transport can emit TurnStarted before it returns the new turn id.
                turnSubmission.withLock {
                    currentTurnId = client.submitPrompt(sessionId, prompt, model)
                }
                _state.update { if (it.phase == ConversationPhase.SUBMITTING) it.copy(phase = ConversationPhase.THINKING) else it }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                fail(if (e is NotConfiguredException) e.message!! else "Couldn't reach Hermes: ${e.message ?: e::class.simpleName}")
            }
        }
    }

    fun cancelTurn() {
        val sessionId = _state.value.sessionId
        submitJob?.cancel()
        speechOutput.stop()
        listenJob?.cancel()
        finishCurrentTurn()
        _state.update { it.copy(phase = ConversationPhase.IDLE, pendingApproval = null, toolName = null, statusLine = "Cancelled") }
        if (sessionId != null) viewModelScope.launch { runCatching { client.cancelTurn(sessionId) } }
    }

    private fun onTurnEvent(event: TurnEvent) {
        val current = _state.value
        val sessionId = current.sessionId ?: return
        if (event.sessionId != sessionId) return
        val turnId = currentTurnId
        if (args.sessionId != null) {
            if (turnId == null) {
                val notIgnored = event.turnId == null || event.turnId !in ignoredTurns
                val isMatchingApprovalResolve =
                    event is TurnEvent.ApprovalResolved && event.requestId == current.pendingApproval?.requestId
                val canAdopt = args.fromHandoff && notIgnored &&
                    (isMatchingApprovalResolve || (event !is TurnEvent.TurnCompleted && event !is TurnEvent.TurnFailed))
                if (!canAdopt) return
                currentTurnId = event.turnId
            } else if (event.turnId != turnId) {
                return
            }
        }
        if (event.turnId != null && event.turnId in ignoredTurns) return
        if (turnId != null && event.turnId != turnId) return

        when (event) {
            is TurnEvent.Progress -> Unit
            is TurnEvent.TurnStarted -> _state.update {
                if (it.phase == ConversationPhase.SUBMITTING) it.copy(phase = ConversationPhase.THINKING) else it
            }
            is TurnEvent.Commentary -> _state.update {
                val phase = if (it.phase == ConversationPhase.SUBMITTING) ConversationPhase.THINKING else it.phase
                it.copy(phase = phase, statusLine = event.text)
            }
            is TurnEvent.ToolStarted -> _state.update {
                it.copy(phase = ConversationPhase.RUNNING_TOOL, toolName = event.toolName, statusLine = event.summary)
            }
            is TurnEvent.ToolFinished -> _state.update {
                val updatedOutcome = when (val outcome = it.approvalOutcome) {
                    is ApprovalOutcome.AllowedWaitingForResult -> {
                        val toolMatches = event.toolName == null || event.toolName == outcome.toolName
                        if (toolMatches) {
                            ApprovalOutcome.ToolResultReceived(
                                requestId = outcome.requestId,
                                toolName = outcome.toolName,
                                decision = outcome.decision,
                                succeeded = event.success,
                                summary = event.summary,
                            )
                        } else {
                            outcome
                        }
                    }
                    else -> outcome
                }
                it.copy(
                    phase = if (it.phase == ConversationPhase.RUNNING_TOOL) ConversationPhase.THINKING else it.phase,
                    toolName = if (it.phase == ConversationPhase.RUNNING_TOOL) null else it.toolName,
                    approvalOutcome = updatedOutcome,
                )
            }
            is TurnEvent.TextDelta -> {
                _state.update { it.copy(phase = ConversationPhase.RESPONDING, responseText = it.responseText + event.text) }
                chunker.push(event.text).forEach(::speakChunk)
            }
            is TurnEvent.ApprovalRequested -> onApprovalRequested(event)
            is TurnEvent.ApprovalResolved -> {
                val pending = _state.value.pendingApproval
                if (pending?.requestId == event.requestId) {
                    if (pending.actionable && event.decision == null) {
                        // Resolved without an answer from us: the server withdrew or expired it.
                        markApprovalStale(pending, ApprovalStaleReason.WITHDRAWN, APPROVAL_EXPIRED)
                    } else if (pending.actionable && event.decision != null) {
                        // Decided elsewhere while this card was still open on the watch.
                        markApprovalStale(pending, ApprovalStaleReason.ALREADY_RESOLVED, ApprovalStaleReason.ALREADY_RESOLVED.badgeText)
                    } else {
                        _state.update {
                            it.copy(
                                pendingApproval = null,
                                approvalStaleReason = null,
                                approvalExpired = false,
                                phase = ConversationPhase.THINKING,
                                listeningForApprovalAnswer = false,
                            )
                        }
                    }
                }
            }
            is TurnEvent.TurnCompleted -> {
                finishCurrentTurn()
                val streamed = _state.value.responseText
                val finalText = event.finalText
                if (streamed.isBlank() && !finalText.isNullOrBlank()) {
                    _state.update { it.copy(responseText = finalText) }
                    chunker.push(finalText).forEach(::speakChunk)
                }
                chunker.flush().forEach(::speakChunk)
                _state.update { it.copy(phase = ConversationPhase.DONE, pendingApproval = null, toolName = null, statusLine = null) }
                viewModelScope.launch {
                    val s = _state.value
                    s.sessionId?.let { id ->
                        sessionCache.upsert(SessionSummary(id, null, System.currentTimeMillis(), s.summary.ifBlank { s.userText }))
                    }
                }
                if (speechOutput.state.value != SpeechOutputState.SPEAKING) maybeAutoListen()
            }
            is TurnEvent.TurnFailed -> {
                finishCurrentTurn()
                fail(event.message)
            }
        }
    }

    private fun finishCurrentTurn() {
        currentTurnId?.let { ignoredTurns += it }
        currentTurnId = null
    }

    private fun fail(message: String) {
        earcons.error()
        _state.update { it.copy(phase = ConversationPhase.ERROR, errorMessage = message, pendingApproval = null, toolName = null) }
    }

    private fun speakChunk(text: String) {
        if (!_state.value.isMuted) speechOutput.speak(text)
    }

    private fun maybeAutoListen() {
        val s = _state.value
        if (suppressAutoListen) return
        if (s.autoListen && !s.isMuted && !s.interrupted && s.phase == ConversationPhase.DONE) startListening()
    }

    // ---- Speech output controls ----

    /** Stops talking. Auto-listen stays off until the next prompt, since the user asked for quiet. */
    fun stopSpeaking() {
        suppressAutoListen = true
        speechOutput.stop()
    }

    fun toggleMute() {
        val muted = !_state.value.isMuted
        if (muted) suppressAutoListen = true
        _state.update { it.copy(isMuted = muted) }
        if (muted) speechOutput.stop()
    }

    /** Picks TTS up again after a phone call or notification took audio focus. */
    fun resumeSpeaking() {
        speechOutput.resume()
    }

    // ---- Approvals ----

    fun toggleApprovalDetails() = _state.update { it.copy(approvalDetailsExpanded = !it.approvalDetailsExpanded) }

    private fun onConnectionStateChanged(connState: ConnectionState) {
        val pending = _state.value.pendingApproval ?: return
        if (!pending.actionable || !approvalArrivedWhileConnected) return
        val lost = when (connState) {
            is ConnectionState.Connected -> !connState.approvalsSupported
            ConnectionState.Disconnected, is ConnectionState.Reconnecting, is ConnectionState.Failed -> true
            ConnectionState.Connecting -> false
        }
        if (lost && _state.value.approvalStaleReason == null) {
            markApprovalStale(pending, ApprovalStaleReason.DISCONNECTED, ApprovalStaleReason.DISCONNECTED.badgeText)
        }
    }

    private fun onApprovalRequested(event: TurnEvent.ApprovalRequested) {
        val activeSessionId = _state.value.sessionId
        val request = event.request
        if (request.sessionId != null && activeSessionId != null && request.sessionId != activeSessionId) {
            return
        }
        val current = _state.value.pendingApproval
        if (current != null && current.requestId == request.requestId) {
            // A re-emit of the card we already show. Losing actionability means it expired.
            if (current.actionable && !request.actionable) {
                markApprovalStale(current, ApprovalStaleReason.EXPIRED, APPROVAL_EXPIRED)
                return
            }
            // After a reconnect the gateway may re-send the same request on the new socket.
            // An actionable re-send revives an expired or read-only card; anything else is a duplicate.
            if (!((_state.value.approvalExpired || !current.actionable) && request.actionable)) return
        }
        if (_state.value.listeningForApprovalAnswer) listenJob?.cancel()
        approvalVoiceTarget = null
        approvalArrivedWhileConnected = connection.state.value is ConnectionState.Connected
        _state.update {
            it.copy(
                phase = ConversationPhase.AWAITING_APPROVAL,
                pendingApproval = request,
                approvalDetailsExpanded = false,
                approvalExpired = false,
                approvalStaleReason = null,
                listeningForApprovalAnswer = false,
                toolName = request.toolName,
            )
        }
        haptics.approvalArrived()
        earcons.approval()
    }

    private fun markApprovalStale(
        request: ApprovalRequest,
        reason: ApprovalStaleReason,
        statusLine: String = reason.badgeText,
    ) {
        if (approvalVoiceTarget == request.requestId) listenJob?.cancel()
        approvalVoiceTarget = null
        _state.update {
            it.copy(
                pendingApproval = request,
                approvalExpired = true,
                approvalStaleReason = reason,
                listeningForApprovalAnswer = false,
                phase = ConversationPhase.AWAITING_APPROVAL,
                statusLine = statusLine,
            )
        }
    }

    /**
     * Answers the approval card that showed [requestId]. Dropped when another request replaced it
     * in the meantime, when the session mismatches, when disconnected, or when it is stale.
     */
    fun respondToApproval(requestId: String, decision: ApprovalDecision, sessionId: String? = null) {
        val currentState = _state.value
        val request = currentState.pendingApproval ?: return
        if (request.requestId != requestId || currentState.approvalExpired || currentState.approvalStaleReason != null) return
        if (sessionId != null && request.sessionId != null && request.sessionId != sessionId) {
            return
        }
        if (request.sessionId != null && currentState.sessionId != null && request.sessionId != currentState.sessionId) {
            markApprovalStale(request, ApprovalStaleReason.MISMATCHED_CONTEXT, ApprovalStaleReason.MISMATCHED_CONTEXT.badgeText)
            return
        }
        if (!request.actionable) {
            dismissApproval()
            return
        }
        if (decision !in request.decisions) {
            // Reached by voice: the buttons show only what the gateway offers.
            _state.update { it.copy(statusLine = ANSWER_NOT_OFFERED) }
            return
        }
        val connState = connection.state.value
        if (approvalArrivedWhileConnected && (connState !is ConnectionState.Connected || !connState.approvalsSupported)) {
            markApprovalStale(request, ApprovalStaleReason.DISCONNECTED, ApprovalStaleReason.DISCONNECTED.badgeText)
            return
        }
        approvalVoiceTarget = null
        listenJob?.cancel()
        haptics.tick()
        val pendingOutcome = when (decision) {
            ApprovalDecision.DECLINE -> ApprovalOutcome.Declined(
                requestId = request.requestId,
                toolName = request.toolName,
            )
            ApprovalDecision.ALLOW_ONCE, ApprovalDecision.ALWAYS_ALLOW_SESSION -> ApprovalOutcome.AllowedWaitingForResult(
                requestId = request.requestId,
                toolName = request.toolName,
                decision = decision,
                summary = request.summary,
            )
        }
        _state.update {
            it.copy(
                pendingApproval = null,
                approvalStaleReason = null,
                approvalOutcome = pendingOutcome,
                listeningForApprovalAnswer = false,
                phase = ConversationPhase.THINKING,
            )
        }
        viewModelScope.launch {
            try {
                client.respondToApproval(request.requestId, decision)
            } catch (e: CancellationException) {
                throw e
            } catch (_: UnsupportedOperationException) {
                _state.update {
                    it.copy(
                        pendingApproval = request.copy(actionable = false),
                        approvalOutcome = null,
                        phase = ConversationPhase.AWAITING_APPROVAL,
                    )
                }
            } catch (_: GatewayException) {
                // The gateway rejects answers for approvals it no longer tracks (for example after a reconnect).
                _state.update { it.copy(approvalOutcome = null) }
                markApprovalStale(request, ApprovalStaleReason.EXPIRED, APPROVAL_EXPIRED)
            } catch (_: IllegalArgumentException) {
                _state.update { it.copy(approvalOutcome = null) }
                markApprovalStale(request, ApprovalStaleReason.EXPIRED, APPROVAL_EXPIRED)
            } catch (e: Exception) {
                _state.update {
                    it.copy(
                        pendingApproval = request,
                        approvalOutcome = null,
                        phase = ConversationPhase.AWAITING_APPROVAL,
                        statusLine = "Couldn't send answer: ${e.message}",
                    )
                }
            }
        }
    }

    /** Hides a read-only (HTTP mode) or stale approval card. The turn keeps running on the server. */
    fun dismissApproval() {
        approvalVoiceTarget = null
        approvalArrivedWhileConnected = false
        _state.update {
            it.copy(
                pendingApproval = null,
                approvalExpired = false,
                approvalStaleReason = null,
                listeningForApprovalAnswer = false,
                phase = ConversationPhase.THINKING,
            )
        }
    }

    private fun answerApprovalByVoice(text: String, targetRequestId: String?) {
        _state.update { it.copy(listeningForApprovalAnswer = false) }
        if (targetRequestId == null || _state.value.pendingApproval?.requestId != targetRequestId) return
        when (ApprovalVoiceParser.parse(text)) {
            ApprovalVoiceParser.Answer.ALLOW_ONCE -> respondToApproval(targetRequestId, ApprovalDecision.ALLOW_ONCE)
            ApprovalVoiceParser.Answer.ALWAYS_ALLOW -> respondToApproval(targetRequestId, ApprovalDecision.ALWAYS_ALLOW_SESSION)
            ApprovalVoiceParser.Answer.DECLINE -> respondToApproval(targetRequestId, ApprovalDecision.DECLINE)
            null -> _state.update { it.copy(statusLine = SAY_YES_NO) }
        }
    }

    fun continueOnPhone() {
        val sessionId = _state.value.pendingApproval?.sessionId ?: _state.value.sessionId ?: return
        if (_state.value.continuingOnPhone) return
        if (speechOutput.state.value == SpeechOutputState.SPEAKING) {
            stopSpeaking()
        }
        _state.update { it.copy(continuingOnPhone = true, handoffStatus = null, handoffSucceeded = false) }
        viewModelScope.launch {
            val profileId = try {
                settings.current().profileId
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            }
            val result = try {
                handoffSender.sendContinueOnPhone(sessionId, profileId)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                HandoffSendResult.Failed(Redaction.redact(e.message ?: "Could not reach phone"))
            }
            val (status, ok) = when (result) {
                is HandoffSendResult.Sent -> if (result.openedPhone) {
                    "Opened on phone" to true
                } else {
                    "Sent to phone; open Hermes on phone" to true
                }
                HandoffSendResult.NoPhoneConnected -> "No connected phone found" to false
                is HandoffSendResult.Failed -> Redaction.redact(result.reason) to false
            }
            _state.update {
                it.copy(
                    continuingOnPhone = false,
                    handoffStatus = status,
                    handoffSucceeded = ok,
                )
            }
        }
    }

    override fun onCleared() {
        listenJob?.cancel()
        speechOutput.stop()
    }

    companion object {
        const val APPROVAL_EXPIRED = "Approval expired"
        const val SAY_YES_NO = "Say yes, always, or no"
        const val ANSWER_NOT_OFFERED = "That answer isn't offered. Use a button."
        const val LISTENING_CANCELLED = "Listening cancelled"
        private const val MAX_LEVELS = 28
        private const val TITLE_LENGTH = 40

        private fun normalize(db: Float): Float = ((db + 2f) / 12f).coerceIn(0f, 1f)
    }
}

/** Short, glanceable version of a reply: the first sentence, capped for a round screen. */
object GlanceSummary {
    private const val MAX_LENGTH = 90

    fun of(text: String): String {
        val trimmed = text.trim().replace(Regex("""\s+"""), " ")
        if (trimmed.isEmpty()) return ""
        val sentenceEnd = Regex("""[.!?…](\s|$)""").find(trimmed)?.range?.first?.plus(1)
        val first = if (sentenceEnd != null) trimmed.substring(0, sentenceEnd) else trimmed
        if (first.length <= MAX_LENGTH) return first
        val cut = first.lastIndexOf(' ', MAX_LENGTH - 1).takeIf { it > MAX_LENGTH / 2 } ?: (MAX_LENGTH - 1)
        return first.substring(0, cut).trimEnd(',', ';', ':', ' ') + "…"
    }
}
