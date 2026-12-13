package com.hermes.mobile.ui.chat

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.hermes.mobile.data.GatewayProfileScope
import com.hermes.mobile.data.MobileConfigRepository
import com.hermes.mobile.data.gatewayScope
import com.hermes.mobile.data.history.CachedChat
import com.hermes.mobile.data.history.CachedHistory
import com.hermes.mobile.data.history.CachedMessage
import com.hermes.mobile.data.history.ChatHistoryRepository
import com.hermes.mobile.data.history.UnfinishedTurn
import com.hermes.mobile.data.history.reconcileHistory
import com.hermes.mobile.data.runForProfile
import com.hermes.mobile.data.MobileGateway
import com.hermes.watch.protocol.ApprovalDecision
import com.hermes.watch.protocol.ApprovalRequest
import com.hermes.watch.protocol.ConnectionState
import com.hermes.watch.protocol.SessionSummary
import com.hermes.watch.protocol.SessionTranscript
import com.hermes.watch.protocol.ToolStatus
import com.hermes.watch.protocol.TranscriptMessage
import com.hermes.watch.protocol.TurnCursor
import com.hermes.watch.protocol.TurnEvent
import com.hermes.watch.protocol.TurnPhase
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

enum class ChatAuthor { USER, HERMES }

data class ChatMessage(
    val id: String,
    val author: ChatAuthor,
    val text: String,
    val tools: List<ToolStatus> = emptyList(),
    val interrupted: Boolean = false,
)

data class LiveTurnUi(
    val turnId: String?,
    val phase: TurnPhase,
    val statusLine: String? = null,
    val tools: List<ToolStatus> = emptyList(),
    val streamingText: String = "",
    val pendingApproval: ApprovalRequest? = null,
    val cursor: TurnCursor? = null,
    val interrupted: Boolean = false,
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
    val showingCached: Boolean = false,
    val offline: Boolean = false,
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
    private val history: ChatHistoryRepository? = null,
) : ViewModel() {
    private val _state = MutableStateFlow(ChatUiState(loadingSession = history != null))
    val state: StateFlow<ChatUiState> = _state.asStateFlow()

    private var messageCounter = 0
    private var submission: Job? = null
    private var cancellation: Job? = null
    private var sessionLoad: Job? = null
    private var clearSelection: Job? = null
    private var approvalResponse: Job? = null
    private class PendingEvents {
        private val queue = ArrayDeque<TurnEvent>()
        var incomplete = false
            private set

        fun add(event: TurnEvent) {
            if (queue.size >= 512) markIncomplete()
            if (!incomplete) queue.addLast(event)
        }

        fun markIncomplete() {
            incomplete = true
            queue.clear()
        }

        fun removeFirst(): TurnEvent? = queue.removeFirstOrNull()
    }

    private var pendingEvents: PendingEvents? = null
    private var streamGap = false
    private var lastReplayGeneration: Long? = null
    private var eventsJob: Job? = null
    private var profile: GatewayProfileScope? = null
    private var profileReady = history == null
    private var sessionSummary: SessionSummary? = null
    private var hasOlderMessages = false
    private val historyWrites = Mutex()

    init {
        viewModelScope.launch {
            var previous: ConnectionState = ConnectionState.Disconnected
            gateway.connectionState.collect { connection ->
                val current = _state.value
                val connected = connection is ConnectionState.Connected
                val automaticReplay = previous is ConnectionState.Reconnecting
                val connectedState = connection as? ConnectionState.Connected
                val epochMismatch = connectedState != null &&
                    current.liveTurn?.cursor?.epoch != null &&
                    connectedState.replayEpoch != null &&
                    connectedState.replayEpoch != current.liveTurn.cursor.epoch
                val generationChanged = connectedState != null &&
                    lastReplayGeneration != null &&
                    connectedState.replayGeneration != lastReplayGeneration
                if (connectedState != null) lastReplayGeneration = connectedState.replayGeneration
                val replayLost = connectedState?.replayReset == true || epochMismatch || generationChanged
                if (replayLost && current.liveTurn != null) streamGap = true
                previous = connection
                _state.update {
                    it.copy(
                        connectionState = connection,
                        offline = if (connected) it.offline else it.sessionId != null && it.showingCached,
                        liveTurn = if (history == null || it.liveTurn?.turnId == null) it.liveTurn else {
                            when {
                                !connected -> it.liveTurn.copy(interrupted = true, pendingApproval = null)
                                automaticReplay && !streamGap && !replayLost -> it.liveTurn.copy(interrupted = false)
                                else -> it.liveTurn
                            }
                        },
                    )
                }
                if (connected && sessionLoad?.isActive != true &&
                    (current.offline || current.liveTurn?.interrupted == true || replayLost)
                ) {
                    if (automaticReplay && current.liveTurn?.turnId != null && !streamGap && !replayLost) {
                        _state.update { it.copy(offline = false, showingCached = false) }
                    } else {
                        syncSelectedChat(forceTranscript = replayLost || streamGap)
                    }
                }
            }
        }
        if (history == null) {
            viewModelScope.launch { gateway.events.collect { handleTurnEvent(it) } }
        }
        viewModelScope.launch {
            configStore.settings.collect { settings ->
                val scope = settings.gatewayScope()
                if (history != null && scope != profile) setProfile(scope)
                _state.update { it.copy(quickPrompts = settings.quickPrompts, isDemoMode = settings.demoMode) }
            }
        }
    }

    private fun setProfile(scope: GatewayProfileScope) {
        discardChatWork()
        eventsJob?.cancel()
        profile = scope
        profileReady = false
        sessionSummary = null
        hasOlderMessages = false
        lastReplayGeneration = (gateway.connectionState.value as? ConnectionState.Connected)?.replayGeneration
        _state.value = ChatUiState(
            quickPrompts = _state.value.quickPrompts,
            isDemoMode = scope.demo,
            loadingSession = true,
        )
        eventsJob = viewModelScope.launch(start = CoroutineStart.UNDISPATCHED) {
            var lastOrdinal: Long? = null
            gateway.eventsFor(scope).collect { delivery ->
                val ordinal = delivery.ordinal
                val previous = lastOrdinal
                lastOrdinal = ordinal
                if (delivery.gapBefore || (ordinal != null && previous != null && ordinal > previous + 1)) {
                    val buffer = pendingEvents
                    if (buffer != null) buffer.markIncomplete() else interruptStream(forceTranscript = true)
                    return@collect
                }
                handleTurnEvent(delivery.event)
            }
        }
        sessionLoad = viewModelScope.launch {
            try {
                clearSelection?.join()
                val saved = scope.cacheId?.let { history?.activeChat(it) }
                profileReady = true
                if (saved != null) {
                    showCachedChat(saved)
                    refreshSelectedChat(scope, saved.session)
                } else {
                    _state.update { it.copy(loadingSession = false, connectionState = gateway.connectionState.value) }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                profileReady = true
                _state.update { it.copy(loadingSession = false, errorMessage = "Could not read saved chat") }
            }
        }
    }

    fun onDraftChange(value: String) {
        _state.update { it.copy(draftPrompt = value, errorMessage = null) }
    }

    fun sendPrompt(overrideText: String? = null) {
        val prompt = (overrideText ?: _state.value.draftPrompt).trim()
        if (!profileReady || prompt.isEmpty() || _state.value.isTurnActive || _state.value.loadingSession) return
        // Do not let a background refresh replace messages once the user starts a turn.
        sessionLoad?.cancel()
        streamGap = false
        val scope = profile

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
                clearSelection?.join()
                scope.runForProfile { gateway.ensureConnected() }.exceptionOrNull()?.let { throw it }
                ensureActive()
                val title = prompt.take(48)
                val sessionId = _state.value.sessionId ?: scope.runForProfile { gateway.createSession(title) }.also { id ->
                    ensureActive()
                    val session = SessionSummary(id, title, null, null)
                    scope?.cacheId?.let { history?.openChat(it, session) }
                    ensureActive()
                    sessionSummary = session
                    _state.update { it.copy(sessionId = id, sessionTitle = title) }
                }

                // Events can arrive before submitPrompt returns the ID needed to match them.
                val events = PendingEvents()
                pendingEvents = events
                persistChat()
                val turnId = scope.runForProfile { gateway.submitPrompt(sessionId, prompt) }
                ensureActive()
                _state.update { current ->
                    current.copy(submitting = false, liveTurn = current.liveTurn?.copy(turnId = turnId))
                }
                persistChat()
                // Keep buffering while the first checkpoint is written.
                if (!drainPendingEvents(events)) interruptStream()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                ensureActive()
                val mayHaveSubmitted = pendingEvents != null
                pendingEvents = null
                _state.update {
                    it.copy(
                        submitting = false,
                        liveTurn = it.liveTurn.takeIf { mayHaveSubmitted && scope?.cacheId != null }
                            ?.copy(interrupted = true),
                        offline = it.showingCached || (mayHaveSubmitted && scope?.cacheId != null),
                        errorMessage = e.message ?: "Could not send prompt",
                        lastFailedPrompt = prompt.takeUnless { mayHaveSubmitted && scope?.cacheId != null },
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
        sessionLoad?.cancel()
        pendingEvents = null
        streamGap = false
        approvalResponse?.cancel()

        val partial = live.streamingText.trim()
        val messages = if (partial.isEmpty()) current.messages else current.messages + ChatMessage(
            id = "msg-${++messageCounter}",
            author = ChatAuthor.HERMES,
            text = partial,
            tools = live.tools,
            interrupted = true,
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
        val scope = profile
        cancellation = viewModelScope.launch {
            pendingSubmission?.join()
            persistChat()
            if (!submitted) return@launch
            try {
                scope.runForProfile { gateway.cancelTurn(sessionId) }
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
        val scope = profile
        approvalResponse = viewModelScope.launch {
            try {
                scope.runForProfile { gateway.respondToApproval(pending.requestId, decision) }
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

    fun openSession(session: SessionSummary, expectedProfile: GatewayProfileScope? = profile) {
        if (!profileReady || expectedProfile != profile) return
        discardChatWork()
        val scope = profile
        showCachedChat(CachedChat(session, null))
        sessionLoad = viewModelScope.launch {
            try {
                clearSelection?.join()
                val saved = scope?.cacheId?.let { history?.openChat(it, session) }
                ensureActive()
                if (saved != null) showCachedChat(saved)
                refreshSelectedChat(scope, session)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.update { it.copy(loadingSession = false, errorMessage = "Could not read saved chat") }
            }
        }
    }

    fun retrySync() = syncSelectedChat()

    private fun syncSelectedChat(forceTranscript: Boolean = false) {
        val session = sessionSummary ?: return
        if (sessionLoad?.isActive == true || _state.value.submitting) return
        val scope = profile
        sessionLoad = viewModelScope.launch { refreshSelectedChat(scope, session, forceTranscript) }
    }

    private fun showCachedChat(saved: CachedChat) {
        val cached = saved.history
        sessionSummary = saved.session
        hasOlderMessages = cached?.hasOlderMessages == true
        _state.update {
            it.copy(
                sessionId = saved.session.id,
                sessionTitle = saved.session.title ?: "Session ${saved.session.id.take(8)}",
                messages = cached?.messages.orEmpty().map(::chatMessage),
                liveTurn = cached?.unfinishedTurn?.let { unfinished ->
                    LiveTurnUi(
                        unfinished.turnId, TurnPhase.RESPONDING, tools = unfinished.tools,
                        streamingText = unfinished.partialText, cursor = unfinished.cursor, interrupted = true,
                    )
                },
                draftPrompt = "",
                submitting = false,
                respondingApproval = false,
                approvalDetailsExpanded = false,
                loadingSession = cached == null,
                errorMessage = null,
                lastFailedPrompt = null,
                showingCached = cached != null,
                offline = cached != null && gateway.connectionState.value !is ConnectionState.Connected,
            )
        }
    }

    private suspend fun refreshSelectedChat(
        scope: GatewayProfileScope?,
        session: SessionSummary,
        forceTranscript: Boolean = false,
    ) {
        var buffer: PendingEvents? = null
        try {
            val live = _state.value.liveTurn
            if (live != null && !forceTranscript) {
                if (!live.interrupted) return
                val events = PendingEvents()
                buffer = events
                pendingEvents = events
                scope.runForProfile { gateway.ensureConnected() }.exceptionOrNull()?.let { throw it }
                val resumed = try {
                    live.turnId != null && scope.runForProfile {
                        gateway.resumeTurn(session.id, live.turnId, live.cursor)
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    false
                }
                if (resumed && drainPendingEvents(events)) {
                    streamGap = false
                    _state.update {
                        it.copy(
                            liveTurn = it.liveTurn?.copy(interrupted = false),
                            loadingSession = false, showingCached = false, offline = false, errorMessage = null,
                        )
                    }
                    return
                }
                streamGap = true
            }
            if (pendingEvents === buffer) pendingEvents = null
            refreshTranscript(scope, session, recoverTurn = live != null)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            _state.update {
                it.copy(
                    loadingSession = false,
                    offline = it.showingCached || it.liveTurn != null,
                    errorMessage = e.message ?: "Failed to load session transcript",
                )
            }
        } finally {
            if (pendingEvents === buffer) pendingEvents = null
        }
    }

    private suspend fun refreshTranscript(scope: GatewayProfileScope?, session: SessionSummary, recoverTurn: Boolean) {
        val profileId = scope?.cacheId
        val expectedTurn = _state.value.liveTurn.takeIf { recoverTurn }
        val transcript = scope.runForProfile { gateway.getTranscript(session.id) }
        historyWrites.withLock {
            val current = _state.value
            val recovering = current.liveTurn
            if (current.sessionId != session.id || (recovering != null) != recoverTurn ||
                recovering?.turnId != expectedTurn?.turnId
            ) {
                streamGap = false
                return
            }
            val currentHistory = current.toHistory()
            val local = if (recovering == null) currentHistory else {
                val partial = recovering.streamingText.trim()
                val interrupted = if (partial.isNotEmpty() || recovering.tools.isNotEmpty()) {
                    listOf(CachedMessage(TranscriptMessage.Speaker.HERMES, partial, recovering.tools, interrupted = true))
                } else {
                    emptyList()
                }
                currentHistory.copy(
                    messages = currentHistory.messages + interrupted,
                    unfinishedTurn = null,
                )
            }
            val stored = if (transcript is SessionTranscript.Available) {
                val remote = CachedHistory(
                    transcript.messages.map { CachedMessage(it.speaker, it.text) },
                    transcript.hasOlderMessages,
                )
                if (profileId != null && history != null) {
                    if (recovering != null) {
                        // Reconcile against the fetched transcript before clearing the unfinished checkpoint.
                        history.cacheTranscript(profileId, session, transcript, recoveredLocal = local)
                    } else {
                        history.cacheTranscript(profileId, session, transcript)
                    }
                } else if (recovering != null) {
                    reconcileHistory(local, remote, locallyUpdated = true).history
                } else {
                    remote
                }
            } else {
                if (recovering != null) scope?.cacheId?.let { history?.saveChat(it, session, local) }
                local
            }
            hasOlderMessages = stored.hasOlderMessages
            streamGap = false
            _state.update {
                it.copy(
                    messages = stored.messages.map(::chatMessage),
                    liveTurn = null,
                    loadingSession = false,
                    showingCached = transcript is SessionTranscript.Unavailable && it.showingCached,
                    offline = false,
                    errorMessage = if (transcript is SessionTranscript.Unavailable && !it.showingCached) {
                        "Transcript is unavailable for this session; send a prompt to continue."
                    } else {
                        null
                    },
                )
            }
        }
    }

    fun newChat() {
        if (!profileReady) return
        discardChatWork()
        sessionSummary = null
        hasOlderMessages = false
        _state.update {
            ChatUiState(quickPrompts = it.quickPrompts, connectionState = it.connectionState, isDemoMode = it.isDemoMode)
        }
        val profileId = profile?.cacheId ?: return
        clearSelection = viewModelScope.launch {
            try {
                historyWrites.withLock { history?.clearActiveChat(profileId) }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                _state.update { it.copy(errorMessage = "Could not clear the saved chat selection") }
            }
        }
    }

    private fun chatMessage(message: CachedMessage) = ChatMessage(
        id = "msg-${++messageCounter}",
        author = if (message.speaker == TranscriptMessage.Speaker.USER) ChatAuthor.USER else ChatAuthor.HERMES,
        text = message.text,
        tools = message.tools,
        interrupted = message.interrupted,
    )

    private fun ChatUiState.toHistory() = CachedHistory(
        messages = messages.map { message ->
            CachedMessage(
                if (message.author == ChatAuthor.USER) TranscriptMessage.Speaker.USER else TranscriptMessage.Speaker.HERMES,
                message.text, message.tools, message.interrupted,
            )
        },
        hasOlderMessages = hasOlderMessages,
        unfinishedTurn = liveTurn?.let { UnfinishedTurn(it.turnId, it.cursor, it.streamingText, it.tools) },
    )

    private suspend fun persistChat() {
        val profileId = profile?.cacheId ?: return
        val session = sessionSummary ?: return
        val snapshot = _state.value.toHistory()
        historyWrites.withLock { writeChat(profileId, session, snapshot) }
    }

    private suspend fun writeChat(profileId: String, session: SessionSummary, snapshot: CachedHistory) {
        try {
            history?.saveChat(profileId, session, snapshot)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            if (profileId == profile?.cacheId && session.id == _state.value.sessionId) {
                _state.update { it.copy(errorMessage = "Could not save chat on this device") }
            }
        }
    }

    private suspend fun drainPendingEvents(events: PendingEvents): Boolean {
        while (pendingEvents === events && !events.incomplete) {
            val event = events.removeFirst() ?: break
            if (event is TurnEvent.TurnFailed && event.replayUnavailable && event.turnId == _state.value.liveTurn?.turnId) {
                events.markIncomplete()
            } else {
                handleTurnEvent(event, fromBuffer = true)
            }
        }
        if (pendingEvents === events) pendingEvents = null
        return !events.incomplete && !streamGap
    }

    private fun interruptStream(forceTranscript: Boolean = false) {
        val live = _state.value.liveTurn ?: return
        streamGap = true
        pendingEvents?.markIncomplete()
        _state.update { it.copy(liveTurn = live.copy(interrupted = true, pendingApproval = null), showingCached = true) }
        syncSelectedChat(forceTranscript)
    }

    private fun discardChatWork() {
        submission?.cancel()
        cancellation?.cancel()
        approvalResponse?.cancel()
        sessionLoad?.cancel()
        pendingEvents = null
        streamGap = false
    }

    private suspend fun handleTurnEvent(event: TurnEvent, fromBuffer: Boolean = false) {
        if (!fromBuffer) {
            pendingEvents?.let { events ->
                if (event.sessionId == null || event.sessionId == _state.value.sessionId) events.add(event)
                return
            }
            if (streamGap) return
        }
        historyWrites.withLock { applyTurnEvent(event) }
    }

    private suspend fun applyTurnEvent(event: TurnEvent) {
        val current = _state.value
        val sessionId = current.sessionId ?: return
        val live = current.liveTurn ?: return
        if (event.sessionId != null && event.sessionId != sessionId) return

        if (live.turnId == null) return
        if (event.turnId != live.turnId && (event.turnId != null || event.sessionId != sessionId)) return
        val eventSeq = event.seq
        val cursor = live.cursor
        if (event is TurnEvent.TurnFailed && event.replayUnavailable && profile?.cacheId != null) {
            interruptStream(forceTranscript = true)
            return
        }
        if (cursor != null && eventSeq != null) {
            val epochChanged = cursor.epoch != null && event.replayEpoch != null && event.replayEpoch != cursor.epoch
            if (epochChanged) {
                interruptStream(forceTranscript = true)
                return
            }
            if (eventSeq <= cursor.seq) return
            val seqGap = eventSeq > cursor.seq + 1
            if (seqGap && !(event is TurnEvent.TurnCompleted && event.finalText != null)) {
                interruptStream(forceTranscript = true)
                return
            }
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
                            interrupted = true,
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
        _state.update {
            it.copy(
                liveTurn = it.liveTurn?.copy(
                    cursor = eventSeq?.let { seq -> TurnCursor(seq, event.replayEpoch) } ?: cursor,
                    interrupted = false,
                ),
                offline = false,
            )
        }
        val profileId = profile?.cacheId ?: return
        val session = sessionSummary ?: return
        writeChat(profileId, session, _state.value.toHistory())
    }
}
