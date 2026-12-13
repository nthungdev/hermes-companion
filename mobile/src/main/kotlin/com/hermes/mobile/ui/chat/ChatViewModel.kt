package com.hermes.mobile.ui.chat

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.hermes.mobile.data.MobileConfigRepository
import com.hermes.mobile.data.MobileGateway
import com.hermes.watch.protocol.ApprovalDecision
import com.hermes.watch.protocol.ApprovalRequest
import com.hermes.watch.protocol.ConnectionState
import com.hermes.watch.protocol.SessionSummary
import com.hermes.watch.protocol.SessionTranscript
import com.hermes.watch.protocol.ToolStatus
import com.hermes.watch.protocol.TranscriptMessage
import com.hermes.watch.protocol.TurnEvent
import com.hermes.watch.protocol.TurnPhase
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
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
) : ViewModel() {
    private val _state = MutableStateFlow(ChatUiState())
    val state: StateFlow<ChatUiState> = _state.asStateFlow()

    private var messageCounter = 0
    private var submission: Job? = null
    private var cancellation: Job? = null
    private var sessionLoad: Job? = null
    private var approvalResponse: Job? = null
    private var pendingEvents: MutableList<TurnEvent>? = null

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

        _state.update { current ->
            current.copy(
                draftPrompt = if (overrideText == null) "" else current.draftPrompt,
                submitting = true,
                errorMessage = null,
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

    fun respondToApproval(decision: ApprovalDecision) {
        val pending = _state.value.liveTurn?.pendingApproval ?: return
        if (!pending.actionable || _state.value.respondingApproval) return

        _state.update { it.copy(respondingApproval = true, errorMessage = null) }
        approvalResponse = viewModelScope.launch {
            try {
                gateway.respondToApproval(pending.requestId, decision)
                ensureActive()
                _state.update { current ->
                    current.copy(
                        respondingApproval = false,
                        approvalDetailsExpanded = false,
                        liveTurn = current.liveTurn?.copy(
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
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                ensureActive()
                _state.update {
                    it.copy(
                        respondingApproval = false,
                        errorMessage = e.message ?: "Could not submit approval",
                    )
                }
            }
        }
    }

    fun openSession(session: SessionSummary) {
        discardChatWork()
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
                lastFailedPrompt = null,
            )
        }
        sessionLoad = viewModelScope.launch {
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
                        _state.update {
                            it.copy(loadingSession = false, messages = loaded)
                        }
                    }
                    SessionTranscript.Unavailable -> {
                        _state.update {
                            it.copy(
                                loadingSession = false,
                                errorMessage = "Transcript is unavailable for this session; send a prompt to continue.",
                            )
                        }
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                ensureActive()
                _state.update {
                    it.copy(
                        loadingSession = false,
                        errorMessage = e.message ?: "Failed to load session transcript",
                    )
                }
            }
        }
    }

    fun newChat() {
        discardChatWork()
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
        val live = current.liveTurn ?: return
        if (event.sessionId != null && event.sessionId != sessionId) return

        if (live.turnId == null) {
            if (event.turnId != null) pendingEvents?.add(event)
            return
        }
        if (event.turnId != live.turnId && (event.turnId != null || event.sessionId != sessionId)) return

        _state.update { state ->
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
                is TurnEvent.ApprovalResolved -> state.copy(
                    approvalDetailsExpanded = false,
                    respondingApproval = false,
                    liveTurn = live.copy(
                        phase = TurnPhase.THINKING,
                        pendingApproval = null,
                    ),
                )
                is TurnEvent.TurnCompleted -> {
                    val finalText = (event.finalText ?: live.streamingText).trim()
                    val nextMessages = if (finalText.isNotEmpty()) {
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
