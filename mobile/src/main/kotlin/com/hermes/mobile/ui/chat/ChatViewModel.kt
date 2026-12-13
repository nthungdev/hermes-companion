package com.hermes.mobile.ui.chat

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.hermes.mobile.data.GatewayProfile
import com.hermes.mobile.data.MobileConfigRepository
import com.hermes.mobile.data.MobileGateway
import com.hermes.mobile.sync.WatchSyncGateway
import com.hermes.watch.protocol.ApprovalDecision
import com.hermes.watch.protocol.ApprovalRequest
import com.hermes.watch.protocol.ConnectionState
import com.hermes.watch.protocol.Redaction
import com.hermes.watch.protocol.SessionSummary
import com.hermes.watch.protocol.SessionTranscript
import com.hermes.watch.protocol.ToolStatus
import com.hermes.watch.protocol.TranscriptMessage
import com.hermes.watch.protocol.TurnEvent
import com.hermes.watch.protocol.TurnPhase
import com.hermes.watch.protocol.WatchSyncContract
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

enum class ChatAuthor { USER, HERMES }

data class ChatMessage(
    val id: String,
    val author: ChatAuthor,
    val text: String,
    val tools: List<ToolStatus> = emptyList(),
)

data class LiveTurnUi(
    val turnId: String?,
    val phase: TurnPhase,
    val statusLine: String? = null,
    val tools: List<ToolStatus> = emptyList(),
    val streamingText: String = "",
    val pendingApproval: ApprovalRequest? = null,
    val fromResume: Boolean = false,
)

data class HandoffProfilePrompt(
    val sessionId: String,
    val requestedProfileId: String?,
    val matchingProfile: GatewayProfile?,
    val activeProfileName: String? = null,
)

data class ChatUiState(
    val sessionId: String? = null,
    val sessionTitle: String? = null,
    val messages: List<ChatMessage> = emptyList(),
    val draftPrompt: String = "",
    val quickPrompts: List<String> = emptyList(),
    val liveTurn: LiveTurnUi? = null,
    val submitting: Boolean = false,
    val loadingSession: Boolean = false,
    val respondingApproval: Boolean = false,
    val approvalDetailsExpanded: Boolean = false,
    val connectionState: ConnectionState = ConnectionState.Disconnected,
    val isDemoMode: Boolean = false,
    val errorMessage: String? = null,
    val lastFailedPrompt: String? = null,
    val sendingToWatch: Boolean = false,
    val handoffMessage: String? = null,
    val handoffProfilePrompt: HandoffProfilePrompt? = null,
) {
    val isTurnActive: Boolean
        get() = submitting || (liveTurn != null && liveTurn.phase in ACTIVE_PHASES)

    val approvalsSupported: Boolean
        get() = (connectionState as? ConnectionState.Connected)?.approvalsSupported ?: false

    private companion object {
        val ACTIVE_PHASES = setOf(
            TurnPhase.THINKING,
            TurnPhase.RUNNING_TOOL,
            TurnPhase.AWAITING_APPROVAL,
            TurnPhase.RESPONDING,
        )
    }
}

class ChatViewModel(
    private val gateway: MobileGateway,
    private val configStore: MobileConfigRepository,
    private val watchSync: WatchSyncGateway? = null,
) : ViewModel() {
    private val _state = MutableStateFlow(ChatUiState())
    val state: StateFlow<ChatUiState> = _state.asStateFlow()

    private var messageCounter = 0
    private var submission: Job? = null
    private var cancellation: Job? = null
    private var sessionLoad: Job? = null
    private var handoffJob: Job? = null
    private var approvalResponse: Job? = null
    private var pendingEvents: MutableList<TurnEvent>? = null
    private var resumedSessionId: String? = null
    private val ignoredTurnIds = mutableSetOf<String>()

    init {
        viewModelScope.launch {
            gateway.connectionState.collect { conn ->
                _state.update { it.copy(connectionState = conn) }
            }
        }
        viewModelScope.launch {
            gateway.isDemoMode.collect { demo ->
                _state.update { it.copy(isDemoMode = demo) }
            }
        }
        viewModelScope.launch {
            configStore.settings.collect { settings ->
                _state.update { it.copy(quickPrompts = settings.quickPrompts) }
            }
        }
        viewModelScope.launch {
            gateway.events.collect { event ->
                handleTurnEvent(event)
            }
        }
    }

    fun onDraftChange(value: String) {
        _state.update { it.copy(draftPrompt = value, errorMessage = null) }
    }

    fun sendPrompt(overrideText: String? = null) {
        val prompt = (overrideText ?: _state.value.draftPrompt).trim()
        if (prompt.isEmpty() || _state.value.isTurnActive || _state.value.loadingSession) return
        handoffJob?.cancel()
        resumedSessionId = null

        _state.update { current ->
            current.copy(
                draftPrompt = if (overrideText == null) "" else current.draftPrompt,
                submitting = true,
                errorMessage = null,
                handoffMessage = null,
                lastFailedPrompt = null,
                approvalDetailsExpanded = false,
                messages = current.messages + ChatMessage(
                    id = "msg-${++messageCounter}",
                    author = ChatAuthor.USER,
                    text = prompt,
                ),
                liveTurn = LiveTurnUi(turnId = null, phase = TurnPhase.THINKING, statusLine = "Connecting..."),
            )
        }

        submission = viewModelScope.launch {
            try {
                cancellation?.join()
                gateway.ensureConnected().exceptionOrNull()?.let { throw it }
                ensureActive()
                val sessionId = _state.value.sessionId ?: gateway.createSession(title = prompt.take(48)).also { id ->
                    ensureActive()
                    _state.update { it.copy(sessionId = id, sessionTitle = it.sessionTitle ?: prompt.take(48)) }
                }

                // Events can arrive before submitPrompt returns the ID needed to match them.
                val events = mutableListOf<TurnEvent>()
                pendingEvents = events
                val turnId = gateway.submitPrompt(sessionId, prompt)
                ensureActive()
                pendingEvents = null
                _state.update { current ->
                    current.copy(submitting = false, liveTurn = current.liveTurn?.copy(turnId = turnId))
                }
                events.forEach(::handleTurnEvent)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                ensureActive()
                pendingEvents = null
                _state.update {
                    it.copy(
                        submitting = false,
                        liveTurn = null,
                        errorMessage = e.message ?: "Could not send prompt",
                        lastFailedPrompt = prompt,
                    )
                }
            }
        }
    }

    fun retryLast() {
        val failed = _state.value.lastFailedPrompt ?: return
        _state.update { it.copy(lastFailedPrompt = null, errorMessage = null) }
        sendPrompt(failed)
    }

    fun cancelTurn() {
        val current = _state.value
        val live = current.liveTurn ?: return
        val pendingSubmission = submission
        val submitted = live.turnId != null || pendingEvents != null
        live.turnId?.let { ignoredTurnIds += it }
        resumedSessionId = null
        pendingSubmission?.cancel()
        pendingEvents = null
        approvalResponse?.cancel()

        val partial = live.streamingText.trim()
        val messages = if (partial.isEmpty()) current.messages else current.messages + ChatMessage(
            id = "msg-${++messageCounter}",
            author = ChatAuthor.HERMES,
            text = partial,
            tools = live.tools,
        )
        _state.update {
            it.copy(
                submitting = false,
                messages = messages,
                liveTurn = null,
                respondingApproval = false,
                approvalDetailsExpanded = false,
                errorMessage = "Turn cancelled",
            )
        }

        val sessionId = current.sessionId ?: return
        if (!submitted) return
        cancellation = viewModelScope.launch {
            pendingSubmission?.join()
            try {
                gateway.cancelTurn(sessionId)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // The chat has already stopped showing this turn.
            }
        }
    }

    fun toggleApprovalDetails() {
        _state.update { it.copy(approvalDetailsExpanded = !it.approvalDetailsExpanded) }
    }

    fun respondToApproval(requestId: String, decision: ApprovalDecision) {
        val pending = _state.value.liveTurn?.pendingApproval ?: return
        if (pending.requestId != requestId || !pending.actionable || _state.value.respondingApproval) return

        _state.update { it.copy(respondingApproval = true, errorMessage = null) }
        approvalResponse = viewModelScope.launch {
            try {
                gateway.respondToApproval(requestId, decision)
                ensureActive()
                _state.update { current ->
                    val live = current.liveTurn
                    if (live?.pendingApproval?.requestId != requestId) {
                        current.copy(respondingApproval = false)
                    } else {
                        current.copy(
                            respondingApproval = false,
                            approvalDetailsExpanded = false,
                            liveTurn = live.copy(
                                phase = TurnPhase.THINKING,
                                pendingApproval = null,
                                statusLine = when (decision) {
                                    ApprovalDecision.ALLOW_ONCE -> "Allowed once"
                                    ApprovalDecision.ALWAYS_ALLOW_SESSION -> "Always allowed for session"
                                    ApprovalDecision.DECLINE -> "Declined"
                                },
                            ),
                        )
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                ensureActive()
                _state.update {
                    it.copy(
                        respondingApproval = false,
                        errorMessage = Redaction.redact(e.message ?: "Could not submit approval"),
                    )
                }
            }
        }
    }

    fun openSessionById(sessionId: String, title: String? = null) {
        openSession(SessionSummary(id = sessionId, title = title, updatedAtEpochMs = null, preview = null))
    }

    fun openSession(session: SessionSummary) {
        discardChatWork()
        // Not attachable to a resumed live turn until the transcript is applied and resume starts.
        resumedSessionId = null
        _state.update {
            it.copy(
                sessionId = session.id,
                sessionTitle = session.title ?: "Session ${session.id.take(8)}",
                messages = emptyList(),
                liveTurn = null,
                submitting = false,
                respondingApproval = false,
                approvalDetailsExpanded = false,
                loadingSession = true,
                errorMessage = null,
                handoffMessage = null,
                handoffProfilePrompt = null,
                lastFailedPrompt = null,
            )
        }
        sessionLoad = viewModelScope.launch {
            var transcriptLoaded = false
            var transcriptError: String? = null
            try {
                val transcript = gateway.getTranscript(session.id)
                ensureActive()
                when (transcript) {
                    is SessionTranscript.Available -> {
                        val loaded = transcript.messages.map { msg ->
                            ChatMessage(
                                id = "msg-${++messageCounter}",
                                author = when (msg.speaker) {
                                    TranscriptMessage.Speaker.USER -> ChatAuthor.USER
                                    TranscriptMessage.Speaker.HERMES -> ChatAuthor.HERMES
                                },
                                text = msg.text,
                            )
                        }
                        transcriptLoaded = true
                        _state.update {
                            it.copy(loadingSession = false, messages = loaded)
                        }
                    }
                    SessionTranscript.Unavailable -> {
                        _state.update { it.copy(loadingSession = false) }
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                ensureActive()
                transcriptError = e.message ?: "Failed to load session transcript"
                _state.update { it.copy(loadingSession = false) }
            }

            resumedSessionId = session.id
            val resumeOutcome = runCatching { gateway.resumeSession(session.id) }
            resumeOutcome.exceptionOrNull()?.let { if (it is CancellationException) throw it }
            ensureActive()
            resumeOutcome.exceptionOrNull()?.let { e ->
                _state.update {
                    it.copy(errorMessage = Redaction.redact(e.message ?: "Could not resume session"))
                }
            }

            if (!transcriptLoaded && _state.value.liveTurn == null) {
                _state.update {
                    it.copy(
                        errorMessage = transcriptError
                            ?: "Transcript is unavailable for this session; send a prompt to continue.",
                    )
                }
            }
        }
    }

    fun handleIncomingHandoff(sessionId: String, profileId: String?) {
        if (!WatchSyncContract.isValidId(sessionId)) return
        handoffJob?.cancel()
        handoffJob = viewModelScope.launch {
            val settings = configStore.settings.first()
            val activeId = settings.activeProfile?.id
            val validProfileId = profileId?.takeIf { WatchSyncContract.isValidId(it) }
            if (validProfileId != null && validProfileId == activeId) {
                _state.update { it.copy(handoffProfilePrompt = null) }
                openSessionById(sessionId)
            } else {
                val matching = validProfileId?.let { id -> settings.profiles.firstOrNull { it.id == id } }
                _state.update {
                    it.copy(
                        handoffProfilePrompt = HandoffProfilePrompt(
                            sessionId = sessionId,
                            requestedProfileId = validProfileId,
                            matchingProfile = matching,
                            activeProfileName = settings.activeProfile?.name,
                        ),
                    )
                }
            }
        }
    }

    fun confirmProfileSwitchAndOpen() {
        val prompt = _state.value.handoffProfilePrompt ?: return
        val target = prompt.matchingProfile ?: return
        _state.update { it.copy(handoffProfilePrompt = null, errorMessage = null) }
        handoffJob?.cancel()
        handoffJob = viewModelScope.launch {
            configStore.selectProfile(target.id)
            val conn = gateway.reconnectActiveProfile()
            if (conn.isFailure) {
                discardChatWork()
                resumedSessionId = null
                _state.update {
                    it.copy(
                        sessionId = null,
                        sessionTitle = null,
                        messages = emptyList(),
                        liveTurn = null,
                        submitting = false,
                        loadingSession = false,
                        respondingApproval = false,
                        approvalDetailsExpanded = false,
                        errorMessage = Redaction.redact(
                            conn.exceptionOrNull()?.message ?: "Could not connect to profile ${target.name}",
                        ),
                    )
                }
                return@launch
            }
            openSessionById(prompt.sessionId)
        }
    }

    fun openHandoffOnCurrentProfile() {
        val prompt = _state.value.handoffProfilePrompt ?: return
        handoffJob?.cancel()
        _state.update { it.copy(handoffProfilePrompt = null) }
        openSessionById(prompt.sessionId)
    }

    fun dismissHandoffPrompt() {
        handoffJob?.cancel()
        _state.update { it.copy(handoffProfilePrompt = null) }
    }

    fun continueOnWatch() {
        val sessionId = _state.value.sessionId ?: return
        if (!WatchSyncContract.isValidId(sessionId) || _state.value.sendingToWatch) return
        val sync = watchSync ?: run {
            _state.update { it.copy(handoffMessage = "Watch sync unavailable") }
            return
        }
        _state.update { it.copy(sendingToWatch = true, handoffMessage = null) }
        viewModelScope.launch {
            val profileId = try {
                configStore.settings.first().activeProfile?.id?.takeIf { WatchSyncContract.isValidId(it) }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            }
            val nodes = try {
                sync.connectedWatches()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.update {
                    it.copy(
                        sendingToWatch = false,
                        handoffMessage = Redaction.redact(e.message ?: "Could not query connected watches"),
                    )
                }
                return@launch
            }
            val target = nodes.firstOrNull { it.isNearby } ?: nodes.firstOrNull()
            if (target == null) {
                _state.update { it.copy(sendingToWatch = false, handoffMessage = "No connected watch found") }
                return@launch
            }
            try {
                sync.sendContinueOnWatch(
                    target.id,
                    WatchSyncContract.ContinueOnWatchPayload(
                        sessionId = sessionId,
                        profileId = profileId,
                    ),
                )
                _state.update {
                    it.copy(
                        sendingToWatch = false,
                        handoffMessage = "Opened on ${target.displayName}",
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.update {
                    it.copy(
                        sendingToWatch = false,
                        handoffMessage = Redaction.redact("Watch handoff failed: ${e.message ?: e::class.simpleName}"),
                    )
                }
            }
        }
    }

    fun clearHandoffMessage() {
        _state.update { it.copy(handoffMessage = null) }
    }

    fun newChat() {
        discardChatWork()
        resumedSessionId = null
        _state.update {
            it.copy(
                sessionId = null,
                sessionTitle = null,
                messages = emptyList(),
                liveTurn = null,
                submitting = false,
                loadingSession = false,
                respondingApproval = false,
                approvalDetailsExpanded = false,
                errorMessage = null,
                handoffMessage = null,
                handoffProfilePrompt = null,
                lastFailedPrompt = null,
            )
        }
    }

    private fun discardChatWork() {
        submission?.cancel()
        approvalResponse?.cancel()
        sessionLoad?.cancel()
        pendingEvents = null
    }

    private fun handleTurnEvent(event: TurnEvent) {
        val current = _state.value
        val sessionId = current.sessionId ?: return
        if (event.sessionId != sessionId) return
        if (event.turnId != null && event.turnId in ignoredTurnIds) return

        val preLive = current.liveTurn
        if (preLive != null && preLive.turnId == null && !preLive.fromResume) {
            if (event.turnId != null) pendingEvents?.add(event)
            return
        }

        _state.update { state ->
            val currentSessionId = state.sessionId ?: return@update state
            if (event.sessionId != currentSessionId) return@update state
            val activeLive = state.liveTurn ?: run {
                val canAttach = resumedSessionId == currentSessionId &&
                    event !is TurnEvent.TurnCompleted &&
                    event !is TurnEvent.TurnFailed &&
                    event !is TurnEvent.ApprovalResolved
                if (!canAttach) return@update state
                LiveTurnUi(turnId = event.turnId, phase = TurnPhase.THINKING, fromResume = true)
            }
            val live = if (activeLive.turnId == null && activeLive.fromResume) {
                activeLive.copy(turnId = event.turnId)
            } else {
                if (activeLive.turnId != null && event.turnId != activeLive.turnId) return@update state
                activeLive
            }

            when (event) {
                is TurnEvent.TurnStarted -> state.copy(
                    submitting = false,
                    liveTurn = live.copy(phase = TurnPhase.THINKING, statusLine = "Thinking..."),
                )
                is TurnEvent.Commentary -> state.copy(
                    liveTurn = live.copy(statusLine = event.text),
                )
                is TurnEvent.ToolStarted -> state.copy(
                    liveTurn = live.copy(
                        phase = TurnPhase.RUNNING_TOOL,
                        statusLine = event.summary ?: "Running ${event.toolName}",
                        tools = live.tools + ToolStatus(event.callId, event.toolName, event.summary, ToolStatus.State.RUNNING),
                    ),
                )
                is TurnEvent.ToolFinished -> state.copy(
                    liveTurn = live.copy(
                        phase = TurnPhase.THINKING,
                        tools = live.tools.map { tool ->
                            if (tool.callId == event.callId) {
                                tool.copy(state = if (event.success) ToolStatus.State.SUCCEEDED else ToolStatus.State.FAILED)
                            } else {
                                tool
                            }
                        },
                    ),
                )
                is TurnEvent.TextDelta -> state.copy(
                    liveTurn = live.copy(
                        phase = TurnPhase.RESPONDING,
                        streamingText = live.streamingText + event.text,
                    ),
                )
                is TurnEvent.ApprovalRequested -> state.copy(
                    approvalDetailsExpanded = false,
                    liveTurn = live.copy(
                        phase = TurnPhase.AWAITING_APPROVAL,
                        pendingApproval = event.request,
                        statusLine = "Approval required: ${event.request.toolName}",
                    ),
                )
                is TurnEvent.ApprovalResolved -> {
                    if (live.pendingApproval?.requestId != event.requestId) return@update state
                    state.copy(
                        approvalDetailsExpanded = false,
                        respondingApproval = false,
                        liveTurn = live.copy(
                            phase = TurnPhase.THINKING,
                            pendingApproval = null,
                            statusLine = if (event.decision == null) "Approval expired or resolved elsewhere" else live.statusLine,
                        ),
                    )
                }
                is TurnEvent.TurnCompleted -> {
                    val finalText = (event.finalText ?: live.streamingText).trim()
                    val alreadyInTranscript = live.fromResume &&
                        finalText.isNotEmpty() &&
                        state.messages.lastOrNull()?.let { it.author == ChatAuthor.HERMES && it.text.trim() == finalText } == true
                    val nextMessages = if (finalText.isNotEmpty() && !alreadyInTranscript) {
                        state.messages + ChatMessage(
                            id = "msg-${++messageCounter}",
                            author = ChatAuthor.HERMES,
                            text = finalText,
                            tools = live.tools,
                        )
                    } else {
                        state.messages
                    }
                    state.copy(
                        submitting = false,
                        messages = nextMessages,
                        liveTurn = null,
                    )
                }
                is TurnEvent.TurnFailed -> {
                    val lastUserPrompt = state.messages.lastOrNull { it.author == ChatAuthor.USER }?.text
                    val partial = live.streamingText.trim()
                    val nextMessages = if (partial.isNotEmpty()) {
                        state.messages + ChatMessage(
                            id = "msg-${++messageCounter}",
                            author = ChatAuthor.HERMES,
                            text = partial,
                            tools = live.tools,
                        )
                    } else {
                        state.messages
                    }
                    state.copy(
                        submitting = false,
                        messages = nextMessages,
                        liveTurn = null,
                        errorMessage = if (event.cancelled) "Turn cancelled" else event.message,
                        lastFailedPrompt = if (event.cancelled) null else lastUserPrompt,
                    )
                }
            }
        }
    }
}
