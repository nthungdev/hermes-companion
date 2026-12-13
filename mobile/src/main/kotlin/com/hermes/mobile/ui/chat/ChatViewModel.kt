package com.hermes.mobile.ui.chat

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.hermes.mobile.data.MobileConfigRepository
import com.hermes.mobile.data.MobileGateway
import com.hermes.mobile.notifications.ChatDestination
import com.hermes.mobile.notifications.ChatGateway
import com.hermes.mobile.notifications.ChatTurnNotifications
import com.hermes.mobile.notifications.TurnResult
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

class ChatViewModel internal constructor(
    private val gateway: MobileGateway,
    private val configStore: MobileConfigRepository,
    private val notifications: ChatTurnNotifications? = null,
) : ViewModel() {
    private val _state = MutableStateFlow(ChatUiState())
    val state: StateFlow<ChatUiState> = _state.asStateFlow()

    private var messageCounter = 0
    private var submission: Job? = null
    private var cancellation: Job? = null
    private var sessionLoad: Job? = null
    private var approvalResponse: Job? = null
    private var pendingEvents: MutableList<TurnEvent>? = null
    private var turnGateway: ChatGateway? = null
    private var sessionGateway: ChatGateway? = null
    private var cancelSubmittedTurn: (suspend (String) -> Unit)? = null
    private var notificationRedactor: (String) -> String = { it }
    private val resolvedApprovalIds = mutableSetOf<String>()

    init {
        viewModelScope.launch {
            gateway.connectionState.collect { conn ->
                _state.update { it.copy(connectionState = conn) }
                if (cancelSubmittedTurn != null &&
                    (conn is ConnectionState.Disconnected || conn is ConnectionState.Failed) &&
                    !gateway.isConnected()
                ) {
                    failActiveTurn("Gateway connection lost")
                }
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
                if (turnGateway?.let { it != ChatGateway(settings) } == true) {
                    failActiveTurn("Gateway profile changed")
                }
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

    fun canSendPrompt(overrideText: String? = null): Boolean =
        !(overrideText ?: _state.value.draftPrompt).isBlank() &&
            !_state.value.isTurnActive && !_state.value.loadingSession

    fun sendPrompt(overrideText: String? = null) {
        val prompt = (overrideText ?: _state.value.draftPrompt).trim()
        if (!canSendPrompt(overrideText)) return
        resolvedApprovalIds.clear()
        notifications?.started()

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
                val target = ChatGateway(configStore.settings.first())
                turnGateway = target
                _state.value.sessionId?.takeIf { sessionGateway == target }?.let {
                    notifications?.sessionReady(ChatDestination(target, it))
                }
                check(sessionGateway == null || sessionGateway == target) {
                    "Start a new chat for this gateway profile"
                }
                gateway.ensureConnected().exceptionOrNull()?.let { throw it }
                cancelSubmittedTurn = gateway.turnCanceller()
                notificationRedactor = gateway.notificationRedactor()
                ensureActive()
                val sessionId = _state.value.sessionId ?: gateway.createSession(title = prompt.take(48)).also { id ->
                    ensureActive()
                    _state.update { it.copy(sessionId = id, sessionTitle = it.sessionTitle ?: prompt.take(48)) }
                }

                sessionGateway = target
                notifications?.sessionReady(ChatDestination(target, sessionId))

                // Events can arrive before submitPrompt returns the ID needed to match them.
                val events = mutableListOf<TurnEvent>()
                pendingEvents = events
                val turnId = gateway.submitPrompt(sessionId, prompt)
                ensureActive()
                cancelSubmittedTurn = gateway.turnCanceller()
                notificationRedactor = gateway.notificationRedactor()
                pendingEvents = null
                _state.update { current ->
                    current.copy(submitting = false, liveTurn = current.liveTurn?.copy(turnId = turnId))
                }
                events.forEach(::handleTurnEvent)
                val conn = gateway.connectionState.value
                if (cancelSubmittedTurn != null &&
                    (conn is ConnectionState.Disconnected || conn is ConnectionState.Failed) &&
                    !gateway.isConnected()
                ) {
                    failActiveTurn("Gateway connection lost")
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                ensureActive()
                failActiveTurn(e.message ?: "Could not send prompt")
            }
        }
    }

    fun retryLast() {
        val failed = _state.value.lastFailedPrompt ?: return
        _state.update { it.copy(lastFailedPrompt = null, errorMessage = null) }
        sendPrompt(failed)
    }

    internal fun failActiveTurn(message: String) {
        endActiveTurn(message, TurnResult.Failed, sendCancel = false)
    }

    fun cancelTurn() {
        endActiveTurn("Turn cancelled", TurnResult.Cancelled, sendCancel = true)
    }

    internal fun cancelFromNotification(): Job? {
        if (_state.value.liveTurn == null) return null
        cancelTurn()
        return cancellation
    }

    private fun endActiveTurn(message: String, result: TurnResult, sendCancel: Boolean) {
        val current = _state.value
        val live = current.liveTurn ?: return
        val pendingSubmission = submission
        val cancelGatewayTurn = cancelSubmittedTurn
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
                errorMessage = message,
                lastFailedPrompt = if (result == TurnResult.Failed) current.lastUserPrompt() else null,
            )
        }

        finishTurn(result)
        val sessionId = current.sessionId ?: return
        if (!sendCancel || !submitted || cancelGatewayTurn == null) return
        cancellation = viewModelScope.launch {
            pendingSubmission?.join()
            try {
                cancelGatewayTurn(sessionId)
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
        val requestId = _state.value.liveTurn?.pendingApproval?.requestId ?: return
        respondToApproval(requestId, decision)
    }

    internal fun respondToApprovalFromNotification(requestId: String, decision: ApprovalDecision): Job? {
        val pending = _state.value.liveTurn?.pendingApproval ?: return null
        if (pending.requestId != requestId || !pending.actionable || _state.value.respondingApproval) return null
        respondToApproval(requestId, decision)
        return approvalResponse
    }

    internal fun respondToApproval(requestId: String, decision: ApprovalDecision) {
        val pending = _state.value.liveTurn?.pendingApproval ?: return
        if (pending.requestId != requestId || !pending.actionable || _state.value.respondingApproval) return

        _state.update { it.copy(respondingApproval = true, errorMessage = null) }
        approvalResponse = viewModelScope.launch {
            try {
                gateway.respondToApproval(pending, decision)
                ensureActive()
                resolvedApprovalIds.add(requestId)
                _state.update { current ->
                    val live = current.liveTurn
                    if (live?.pendingApproval !== pending) {
                        return@update current
                    }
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
                if (_state.value.liveTurn?.pendingApproval == null) notifications?.approvalChanged(null)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                ensureActive()
                _state.update {
                    if (it.liveTurn?.pendingApproval !== pending) return@update it
                    it.copy(
                        respondingApproval = false,
                        errorMessage = e.message ?: "Could not submit approval",
                    )
                }
            }
        }
    }

    internal suspend fun openNotification(destination: ChatDestination?): Boolean {
        if (destination == null) return true
        if (ChatGateway(configStore.settings.first()) != destination.gateway) return false
        if (_state.value.sessionId == destination.sessionId && sessionGateway == destination.gateway) return true
        if (_state.value.isTurnActive) return false
        openSession(SessionSummary(destination.sessionId, null, null, null), destination.gateway)
        return true
    }

    fun openSession(session: SessionSummary) = openSession(session, expectedGateway = null)

    private fun openSession(session: SessionSummary, expectedGateway: ChatGateway?) {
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
                val target = ChatGateway(configStore.settings.first())
                check(expectedGateway == null || expectedGateway == target) { "Gateway profile changed" }
                sessionGateway = target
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
        sessionGateway = null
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
        finishTurn(TurnResult.Cancelled)
    }

    private fun finishTurn(result: TurnResult) {
        cancelSubmittedTurn = null
        turnGateway = null
        notificationRedactor = { it }
        notifications?.finished(result)
    }

    private fun ChatUiState.lastUserPrompt(): String? =
        messages.lastOrNull { it.author == ChatAuthor.USER }?.text

    private fun handleTurnEvent(event: TurnEvent) {
        val current = _state.value
        val sessionId = current.sessionId ?: return
        var live = current.liveTurn ?: return
        if (event.sessionId != null && event.sessionId != sessionId) return

        if (live.turnId == null) {
            pendingEvents?.add(event)
            return
        }
        if (event.turnId != live.turnId && (event.turnId != null || event.sessionId != sessionId)) return

        val previousApproval = live.pendingApproval
        if (previousApproval?.actionable == false &&
            event !is TurnEvent.ApprovalRequested && event !is TurnEvent.ApprovalResolved &&
            event !is TurnEvent.Commentary
        ) {
            live = live.copy(phase = TurnPhase.THINKING, pendingApproval = null)
        }
        var shouldNotifyApproval = false
        if (event is TurnEvent.ApprovalRequested) {
            if (event.request.requestId in resolvedApprovalIds) return
            if (previousApproval?.requestId == event.request.requestId) {
                val becameActionable = !previousApproval.actionable && event.request.actionable
                if (!becameActionable) return
                shouldNotifyApproval = true
            } else {
                shouldNotifyApproval = true
            }
        }
        if (event is TurnEvent.ApprovalResolved) {
            if (event.decision != null) resolvedApprovalIds.add(event.requestId)
            if (previousApproval?.requestId != event.requestId) return
        }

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
                    respondingApproval = false,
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
                    val finalText = (event.finalText?.takeIf { it.isNotBlank() } ?: live.streamingText).trim()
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
                    val lastUserPrompt = state.lastUserPrompt()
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
        when (event) {
            is TurnEvent.TurnCompleted -> {
                val reply = event.finalText?.takeIf { it.isNotBlank() } ?: live.streamingText
                finishTurn(TurnResult.Reply(notificationRedactor(reply)))
            }
            is TurnEvent.TurnFailed -> finishTurn(if (event.cancelled) TurnResult.Cancelled else TurnResult.Failed)
            else -> {
                val approval = _state.value.liveTurn?.pendingApproval
                if (approval == null && previousApproval != null) {
                    notifications?.approvalChanged(null)
                } else if (approval != null && shouldNotifyApproval) {
                    notifications?.approvalChanged(approval, notificationRedactor(approval.summary))
                }
            }
        }
    }
}
