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
        if (prompt.isEmpty() || _state.value.isTurnActive) return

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

        viewModelScope.launch {
            try {
                gateway.ensureConnected().getOrThrow()
                val sessionId = _state.value.sessionId ?: gateway.createSession(title = prompt.take(48)).also { id ->
                    _state.update { it.copy(sessionId = id, sessionTitle = it.sessionTitle ?: prompt.take(48)) }
                }
                val turnId = gateway.submitPrompt(sessionId, prompt)
                _state.update { current ->
                    val live = current.liveTurn ?: LiveTurnUi(turnId = turnId, phase = TurnPhase.THINKING)
                    current.copy(
                        submitting = false,
                        liveTurn = if (live.turnId == null) live.copy(turnId = turnId) else live,
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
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
        val sessionId = _state.value.sessionId ?: return
        viewModelScope.launch {
            try {
                gateway.cancelTurn(sessionId)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // Local cancel fallback
            }
            _state.update { current ->
                val partial = current.liveTurn?.streamingText?.trim().orEmpty()
                val appended = if (partial.isNotEmpty()) {
                    current.messages + ChatMessage(
                        id = "msg-${++messageCounter}",
                        author = ChatAuthor.HERMES,
                        text = partial,
                        tools = current.liveTurn?.tools.orEmpty(),
                    )
                } else {
                    current.messages
                }
                current.copy(
                    submitting = false,
                    messages = appended,
                    liveTurn = null,
                    errorMessage = "Turn cancelled",
                )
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
        viewModelScope.launch {
            try {
                gateway.respondToApproval(pending.requestId, decision)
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
        _state.update {
            it.copy(
                sessionId = session.id,
                sessionTitle = session.title ?: "Session ${session.id.take(8)}",
                messages = emptyList(),
                liveTurn = null,
                loadingSession = true,
                errorMessage = null,
                lastFailedPrompt = null,
            )
        }
        viewModelScope.launch {
            try {
                when (val transcript = gateway.getTranscript(session.id)) {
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

    private fun handleTurnEvent(event: TurnEvent) {
        val currentSession = _state.value.sessionId
        if (event.sessionId != null && currentSession != null && event.sessionId != currentSession) {
            return
        }

        _state.update { state ->
            val currentLive = state.liveTurn
            val base = if (currentLive == null || (event.turnId != null && currentLive.turnId != null && currentLive.turnId != event.turnId)) {
                LiveTurnUi(turnId = event.turnId, phase = TurnPhase.THINKING)
            } else {
                currentLive.copy(turnId = currentLive.turnId ?: event.turnId)
            }

            when (event) {
                is TurnEvent.TurnStarted -> state.copy(
                    submitting = false,
                    liveTurn = base.copy(phase = TurnPhase.THINKING, statusLine = "Thinking..."),
                )
                is TurnEvent.Commentary -> state.copy(
                    liveTurn = base.copy(statusLine = event.text),
                )
                is TurnEvent.ToolStarted -> state.copy(
                    liveTurn = base.copy(
                        phase = TurnPhase.RUNNING_TOOL,
                        statusLine = event.summary ?: "Running ${event.toolName}",
                        tools = base.tools + ToolStatus(event.callId, event.toolName, event.summary, ToolStatus.State.RUNNING),
                    ),
                )
                is TurnEvent.ToolFinished -> state.copy(
                    liveTurn = base.copy(
                        phase = TurnPhase.THINKING,
                        tools = base.tools.map { tool ->
                            if (tool.callId == event.callId) {
                                tool.copy(state = if (event.success) ToolStatus.State.SUCCEEDED else ToolStatus.State.FAILED)
                            } else {
                                tool
                            }
                        },
                    ),
                )
                is TurnEvent.TextDelta -> state.copy(
                    liveTurn = base.copy(
                        phase = TurnPhase.RESPONDING,
                        streamingText = base.streamingText + event.text,
                    ),
                )
                is TurnEvent.ApprovalRequested -> state.copy(
                    approvalDetailsExpanded = false,
                    liveTurn = base.copy(
                        phase = TurnPhase.AWAITING_APPROVAL,
                        pendingApproval = event.request,
                        statusLine = "Approval required: ${event.request.toolName}",
                    ),
                )
                is TurnEvent.ApprovalResolved -> state.copy(
                    approvalDetailsExpanded = false,
                    respondingApproval = false,
                    liveTurn = base.copy(
                        phase = TurnPhase.THINKING,
                        pendingApproval = null,
                    ),
                )
                is TurnEvent.TurnCompleted -> {
                    val finalText = (event.finalText ?: base.streamingText).trim()
                    val nextMessages = if (finalText.isNotEmpty()) {
                        state.messages + ChatMessage(
                            id = "msg-${++messageCounter}",
                            author = ChatAuthor.HERMES,
                            text = finalText,
                            tools = base.tools,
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
                    val partial = base.streamingText.trim()
                    val nextMessages = if (partial.isNotEmpty()) {
                        state.messages + ChatMessage(
                            id = "msg-${++messageCounter}",
                            author = ChatAuthor.HERMES,
                            text = partial,
                            tools = base.tools,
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
