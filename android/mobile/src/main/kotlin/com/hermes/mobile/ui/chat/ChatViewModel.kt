package com.hermes.mobile.ui.chat

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.hermes.mobile.data.GatewayProfile
import com.hermes.mobile.config.ShareIntentParser
import com.hermes.mobile.launch.LaunchRequest
import com.hermes.mobile.config.SharedDraft
import com.hermes.mobile.data.GatewayProfileScope
import com.hermes.mobile.data.MobileAttachments
import com.hermes.mobile.data.MobileConnectors
import com.hermes.mobile.data.MobileSkills
import com.hermes.mobile.data.MobileConfigRepository
import com.hermes.mobile.data.gatewayScope
import com.hermes.mobile.data.normalizeQuickPrompts
import com.hermes.mobile.data.history.CachedChat
import com.hermes.mobile.data.history.CachedHistory
import com.hermes.mobile.data.history.CachedMessage
import com.hermes.mobile.data.history.ChatHistoryRepository
import com.hermes.mobile.data.history.UnfinishedTurn
import com.hermes.mobile.data.history.reconcileHistory
import com.hermes.mobile.data.runForProfile
import com.hermes.mobile.data.MobileGateway
import com.hermes.mobile.data.MobileGatewayManager
import com.hermes.mobile.sync.WatchSyncGateway
import com.hermes.mobile.notifications.ChatDestination
import com.hermes.mobile.notifications.ChatGateway
import com.hermes.mobile.notifications.ChatTurnNotifications
import com.hermes.mobile.notifications.TurnResult
import com.hermes.mobile.ui.activity.ActivityState
import com.hermes.mobile.ui.activity.ActivityTracker
import com.hermes.mobile.ui.activity.ChatActivity
import com.hermes.mobile.ui.activity.DecisionResult
import com.hermes.mobile.ui.activity.PhoneActivity
import com.hermes.mobile.ui.activity.RequestKey
import com.hermes.mobile.ui.activity.UnavailableReason
import com.hermes.mobile.voice.MobileSpeechErrorKind
import com.hermes.mobile.voice.MobileSpeechEvent
import com.hermes.mobile.voice.MobileSpeechInput
import com.hermes.mobile.voice.MobileSpeechOutput
import com.hermes.mobile.voice.ReadAloudState
import com.hermes.watch.protocol.ApprovalDecision
import com.hermes.watch.protocol.ApprovalRequest
import com.hermes.watch.protocol.AuthRequiredException
import com.hermes.watch.protocol.ConnectionState
import com.hermes.watch.protocol.GatewayException
import com.hermes.watch.protocol.Redaction
import com.hermes.watch.protocol.SessionSummary
import com.hermes.watch.protocol.SessionTranscript
import com.hermes.watch.protocol.ToolStatus
import com.hermes.watch.protocol.TranscriptMessage
import com.hermes.watch.protocol.TurnCursor
import com.hermes.watch.protocol.TurnEvent
import com.hermes.watch.protocol.TurnPhase
import com.hermes.watch.protocol.WatchSyncContract
import kotlinx.coroutines.CancellationException
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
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
    /** Files sent with a prompt in this view, keyed by message ID. Not saved with the history. */
    val messageAttachments: Map<String, List<ChatAttachment>> = emptyMap(),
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
    val showingCached: Boolean = false,
    val offline: Boolean = false,
    val isListening: Boolean = false,
    val partialTranscript: String? = null,
    val voiceError: String? = null,
    val voiceFallbackAvailable: Boolean = false,
    val speakingMessageId: String? = null,
    val autoReadReplies: Boolean = false,
    val sharedDraftNotice: String? = null,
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

/** What the screen does after [ChatViewModel.applyLaunchRequest]. */
internal data class LaunchOutcome(
    val focusComposer: Boolean = false,
    val startVoice: Boolean = false,
    val sentPrompt: Boolean = false,
)

class ChatViewModel internal constructor(
    private val gateway: MobileGateway,
    private val configStore: MobileConfigRepository,
    private val history: ChatHistoryRepository? = null,
    private val notifications: ChatTurnNotifications? = null,
    private val speechInput: MobileSpeechInput? = null,
    private val speechOutput: MobileSpeechOutput? = null,
    private val watchSync: WatchSyncGateway? = null,
) : ViewModel() {
    internal constructor(
        gateway: MobileGateway,
        configStore: MobileConfigRepository,
        notifications: ChatTurnNotifications?,
    ) : this(gateway, configStore, history = null, notifications = notifications)

    private val _state = MutableStateFlow(ChatUiState(loadingSession = history != null))
    val state: StateFlow<ChatUiState> = _state.asStateFlow()

    private var messageCounter = 0
    private val attachmentGateway = gateway as? MobileAttachments
    /** A session being created so a file can be staged before the first prompt. */
    private var stagingSession: Deferred<String>? = null
    /** A session created for staging that no prompt has named yet. */
    private var untitledSessionId: String? = null
    private var submission: Job? = null
    private var cancellation: Job? = null
    private var sessionLoad: Job? = null
    private var finishedSessionLoad: Job? = null
    // A job stays `isActive` until its completion is processed, after its body has already stopped reading state.
    // Treating it as busy then drops a recovery request that nothing else will pick up.
    private val sessionLoadBusy: Boolean
        get() = sessionLoad?.let { it.isActive && it !== finishedSessionLoad } == true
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
    private var streamingPersistJob: Job? = null
    @Volatile private var streamingPersistDirty = false
    @Volatile private var lastStreamingPersistNanos = 0L
    private val pendingDeltaText = StringBuilder()
    private var pendingDeltaCursor: TurnCursor? = null
    private var lastDeltaUiFlushNanos = 0L
    private var deltaUiFlushJob: Job? = null
    private var turnGateway: ChatGateway? = null
    private var sessionGateway: ChatGateway? = null
    private var cancelSubmittedTurn: (suspend (String) -> Unit)? = null
    private var notificationRedactor: (String) -> String = { it }
    private val resolvedApprovalIds = mutableSetOf<String>()
    private var listeningJob: Job? = null
    private var chatScreenActive = false
    private var pendingSharedDraft: String? = null
    private var handoffJob: Job? = null
    private var resumedSessionId: String? = null
    private val ignoredTurnIds = mutableSetOf<String>()
    private val activityTracker = ActivityTracker()

    /** Activity this client observed and the one function that answers a request. Chat and Tasks share it. */
    val activity: PhoneActivity = object : PhoneActivity {
        override val state: StateFlow<ActivityState> get() = chatActivity.state

        override suspend fun decide(key: RequestKey, decision: ApprovalDecision): DecisionResult =
            decideWithChatState(key, decision)
    }
    private val chatActivity = ChatActivity(activityTracker) { request, decision ->
        profile.runForProfile { gateway.respondToApproval(request, decision) }
    }

    /** Files staged for the next prompt. Declared after the state it reads and before any reset. */
    val attachments = ComposerAttachments(viewModelScope, attachmentGateway, ::sessionForStaging)

    /** Skill suggestions for the composer. Declared before any reset, like [attachments]. */
    val skills = ComposerSkills(viewModelScope, gateway as? MobileSkills)

    /** Connector status of the chat's session. Declared before any reset, like [attachments]. */
    val connectors = ChatConnectors(viewModelScope, gateway as? MobileConnectors, _state.map { it.sessionId })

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
                activityTracker.onConnection(connection)
                if (replayLost && current.liveTurn != null) current.sessionId?.let(activityTracker::interrupt)
                previous = connection
                _state.update {
                    it.copy(
                        connectionState = connection,
                        errorMessage = it.errorMessage.takeUnless { message ->
                            connected && message == MobileGatewayManager.SESSION_ENDED.reason
                        },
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
                if (!connected && cancelSubmittedTurn != null &&
                    (connection is ConnectionState.Disconnected || connection is ConnectionState.Failed) &&
                    !gateway.isConnected()
                ) {
                    if (history == null) {
                        failActiveTurn("Gateway connection lost")
                    } else {
                        flushStreamingCheckpointAsync()
                        finishTurn(TurnResult.Failed)
                    }
                } else if (connected && !sessionLoadBusy &&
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
                if (history != null && scope != profile) {
                    setProfile(scope)
                } else if (history == null && turnGateway?.let { it != ChatGateway(settings) } == true) {
                    failActiveTurn("Gateway profile changed")
                }
                _state.update {
                    it.copy(
                        quickPrompts = settings.quickPrompts,
                        isDemoMode = settings.demoMode,
                        autoReadReplies = settings.autoReadReplies,
                    )
                }
            }
        }
        speechOutput?.let { output ->
            viewModelScope.launch {
                output.state.collect { speechState ->
                    val activeId = (speechState as? ReadAloudState.Speaking)?.messageId
                    _state.update { it.copy(speakingMessageId = activeId) }
                }
            }
        }
    }

    private fun setProfile(scope: GatewayProfileScope) {
        discardChatWork()
        activityTracker.switchProfile(scope.cacheId ?: RequestKey.LOCAL_PROFILE)
        eventsJob?.cancel()
        profile = scope
        profileReady = false
        sessionSummary = null
        hasOlderMessages = false
        sessionGateway = null
        lastReplayGeneration = (gateway.connectionState.value as? ConnectionState.Connected)?.replayGeneration
        _state.value = ChatUiState(
            quickPrompts = _state.value.quickPrompts,
            isDemoMode = scope.demo,
            autoReadReplies = _state.value.autoReadReplies,
            draftPrompt = pendingSharedDraft ?: "",
            sharedDraftNotice = _state.value.sharedDraftNotice.takeIf { pendingSharedDraft != null },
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
                    if (buffer != null) buffer.markIncomplete() else interruptStream()
                    return@collect
                }
                handleTurnEvent(delivery.event)
            }
        }
        sessionLoad = launchSessionLoad {
            try {
                clearSelection?.join()
                val saved = scope.cacheId?.let { history?.activeChat(it) }
                val target = ChatGateway(configStore.settings.first())
                profileReady = true
                if (saved != null) {
                    sessionGateway = target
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

    /** The session the next prompt goes to, creating one for a new chat. */
    private suspend fun sessionForStaging(): String {
        check(profileReady)
        val target = ChatGateway(configStore.settings.first())
        check(sessionGateway == null || sessionGateway == target) { "Start a new chat for this gateway profile" }
        _state.value.sessionId?.let { return it }
        val scope = profile
        // Owned by the view model, so removing one chip does not abandon the session the others need.
        val creation = stagingSession?.takeUnless { it.isCompleted } ?: viewModelScope.async {
            clearSelection?.join()
            val id = scope.runForProfile { gateway.createSession(null) }
            ensureActive()
            sessionSummary = SessionSummary(id, null, null, null)
            sessionGateway = target
            untitledSessionId = id
            _state.update { it.copy(sessionId = id) }
            id
        }.also { stagingSession = it }
        return creation.await()
    }

    fun onDraftChange(value: String) {
        pendingSharedDraft = null
        _state.update { it.copy(draftPrompt = value, errorMessage = null, sharedDraftNotice = null) }
    }

    fun applySharedDraft(draft: SharedDraft) {
        pendingSharedDraft = draft.text
        _state.update {
            it.copy(
                draftPrompt = draft.text,
                errorMessage = null,
                sharedDraftNotice = if (draft.wasTruncated) {
                    "Shared text was trimmed to ${ShareIntentParser.MAX_SHARED_TEXT_LENGTH} characters."
                } else {
                    null
                },
            )
        }
    }

    fun dismissSharedDraftNotice() {
        _state.update { it.copy(sharedDraftNotice = null) }
    }

    fun setChatActive(active: Boolean) {
        chatScreenActive = active
        if (!active) {
            stopVoiceInput(cancel = true)
            stopSpeaking()
        }
    }

    fun setAutoReadReplies(enabled: Boolean) {
        viewModelScope.launch {
            configStore.setAutoReadReplies(enabled)
        }
    }

    fun toggleReadAloud(message: ChatMessage) {
        if (_state.value.speakingMessageId == message.id) {
            stopSpeaking()
        } else {
            speechOutput?.speak(message.id, message.text)
        }
    }

    fun stopSpeaking() {
        speechOutput?.stop()
    }

    fun startVoiceInput() {
        if (_state.value.isTurnActive || _state.value.loadingSession) return
        stopSpeaking()
        val input = speechInput ?: run {
            _state.update { it.copy(voiceError = "Voice input is unavailable on this device.", voiceFallbackAvailable = false) }
            return
        }
        if (!input.isAvailable()) {
            val fallback = input.hasSystemFallback()
            _state.update {
                it.copy(
                    isListening = false,
                    partialTranscript = null,
                    voiceError = if (fallback) {
                        "In-app speech recognizer is unavailable. Use system voice input."
                    } else {
                        "Voice input is unavailable on this device."
                    },
                    voiceFallbackAvailable = fallback,
                )
            }
            return
        }
        listeningJob?.cancel()
        _state.update {
            it.copy(
                isListening = true,
                partialTranscript = null,
                voiceError = null,
                voiceFallbackAvailable = false,
            )
        }
        listeningJob = viewModelScope.launch(start = CoroutineStart.LAZY) {
            val self = coroutineContext[Job]
            try {
                input.listen().collect { event ->
                    when (event) {
                        MobileSpeechEvent.Ready -> {
                            _state.update { it.copy(isListening = true, voiceError = null) }
                        }
                        is MobileSpeechEvent.Partial -> {
                            _state.update { it.copy(partialTranscript = event.text) }
                        }
                        is MobileSpeechEvent.Final -> {
                            pendingSharedDraft = null
                            _state.update { current ->
                                current.copy(
                                    draftPrompt = appendSpokenText(current.draftPrompt, event.text),
                                    isListening = false,
                                    partialTranscript = null,
                                    voiceError = null,
                                    voiceFallbackAvailable = false,
                                    errorMessage = null,
                                )
                            }
                        }
                        is MobileSpeechEvent.Error -> {
                            val fallback = (event.kind == MobileSpeechErrorKind.UNAVAILABLE ||
                                event.kind == MobileSpeechErrorKind.PERMISSION) && input.hasSystemFallback()
                            _state.update {
                                it.copy(
                                    isListening = false,
                                    partialTranscript = null,
                                    voiceError = event.message,
                                    voiceFallbackAvailable = fallback,
                                )
                            }
                        }
                    }
                }
            } finally {
                // A cancelled predecessor must not clear the state of the job that replaced it.
                if (listeningJob === self) {
                    _state.update { it.copy(isListening = false, partialTranscript = null) }
                }
            }
        }.also { it.start() }
    }

    fun stopVoiceInput(cancel: Boolean = false) {
        if (cancel) {
            listeningJob?.cancel()
            listeningJob = null
            _state.update { it.copy(isListening = false, partialTranscript = null) }
        } else {
            speechInput?.stopListening()
        }
    }

    fun onVoicePermissionDenied() {
        listeningJob?.cancel()
        listeningJob = null
        val fallback = speechInput?.hasSystemFallback() == true
        _state.update {
            it.copy(
                isListening = false,
                partialTranscript = null,
                voiceError = if (fallback) {
                    "Microphone permission denied. Type a message or use system voice input."
                } else {
                    "Microphone permission denied. Type your message instead."
                },
                voiceFallbackAvailable = fallback,
            )
        }
    }

    fun onSystemVoiceResult(text: String?) {
        val cleaned = text?.take(ShareIntentParser.MAX_SHARED_TEXT_LENGTH)?.trim()?.takeIf { it.isNotEmpty() } ?: return
        pendingSharedDraft = null
        _state.update { current ->
            current.copy(
                draftPrompt = appendSpokenText(current.draftPrompt, cleaned),
                isListening = false,
                partialTranscript = null,
                voiceError = null,
                voiceFallbackAvailable = false,
                errorMessage = null,
            )
        }
    }

    fun dismissVoiceError() {
        _state.update { it.copy(voiceError = null, voiceFallbackAvailable = false) }
    }

    fun canSendPrompt(overrideText: String? = null): Boolean =
        !(overrideText ?: _state.value.draftPrompt).isBlank() &&
            !_state.value.isTurnActive && !_state.value.loadingSession && !attachments.state.value.uploading

    fun sendPrompt(overrideText: String? = null) {
        val prompt = (overrideText ?: _state.value.draftPrompt).trim()
        if (!profileReady || !canSendPrompt(overrideText)) return
        handoffJob?.cancel()
        stagingSession?.cancel()
        resumedSessionId = null
        // Do not let a background refresh replace messages once the user starts a turn.
        sessionLoad?.cancel()
        stopVoiceInput(cancel = true)
        stopSpeaking()
        if (overrideText == null) pendingSharedDraft = null
        streamGap = false
        cancelStreamingPersist()
        clearPendingDeltaUi()
        lastStreamingPersistNanos = 0L
        lastDeltaUiFlushNanos = 0L
        resolvedApprovalIds.clear()
        notifications?.started()
        val scope = profile
        val staged = attachments.takeForSend()
        val text = staged.promptText(prompt)
        val messageId = "msg-${++messageCounter}"

        _state.update { current ->
            current.copy(
                draftPrompt = if (overrideText == null) "" else current.draftPrompt,
                sharedDraftNotice = if (overrideText == null) null else current.sharedDraftNotice,
                submitting = true,
                errorMessage = null,
                handoffMessage = null,
                lastFailedPrompt = null,
                approvalDetailsExpanded = false,
                messages = current.messages + ChatMessage(
                    id = messageId,
                    author = ChatAuthor.USER,
                    text = text,
                ),
                messageAttachments = if (staged.items.isEmpty()) current.messageAttachments else {
                    current.messageAttachments + (messageId to staged.items.map { it.toChatAttachment() })
                },
                liveTurn = LiveTurnUi(turnId = null, phase = TurnPhase.THINKING, statusLine = "Connecting..."),
            )
        }

        submission = viewModelScope.launch {
            try {
                cancellation?.join()
                clearSelection?.join()
                val target = ChatGateway(configStore.settings.first())
                turnGateway = target
                _state.value.sessionId?.takeIf { sessionGateway == target }?.let {
                    notifications?.sessionReady(ChatDestination(target, it))
                }
                check(sessionGateway == null || sessionGateway == target) {
                    "Start a new chat for this gateway profile"
                }
                scope.runForProfile { gateway.ensureConnected() }.exceptionOrNull()?.let { throw it }
                cancelSubmittedTurn = gateway.turnCanceller()
                notificationRedactor = gateway.notificationRedactor()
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

                if (sessionId == untitledSessionId) {
                    untitledSessionId = null
                    val session = SessionSummary(sessionId, title, null, null)
                    scope?.cacheId?.let { history?.openChat(it, session) }
                    ensureActive()
                    sessionSummary = session
                    _state.update { it.copy(sessionTitle = title) }
                }

                sessionGateway = target
                notifications?.sessionReady(ChatDestination(target, sessionId))
                // A staged file is named only in the session that acknowledged it.
                if (staged.items.any { it.sessionId != sessionId }) {
                    throw GatewayException.NotSent("Attach the files again in this chat")
                }

                // Events can arrive before submitPrompt returns the ID needed to match them.
                val events = PendingEvents()
                pendingEvents = events
                persistChat()
                val turnId = scope.runForProfile {
                    if (staged.images.isEmpty()) {
                        gateway.submitPrompt(sessionId, text)
                    } else {
                        checkNotNull(attachmentGateway).submitPromptWithImages(sessionId, text, staged.images)
                    }
                }
                ensureActive()
                cancelSubmittedTurn = gateway.turnCanceller()
                notificationRedactor = gateway.notificationRedactor()
                _state.update { current ->
                    current.copy(submitting = false, liveTurn = current.liveTurn?.copy(turnId = turnId))
                }
                persistChat()
                // Keep buffering while the first checkpoint is written.
                if (!drainPendingEvents(events)) interruptStream()
                val conn = gateway.connectionState.value
                if (_state.value.liveTurn != null && cancelSubmittedTurn != null &&
                    (conn is ConnectionState.Disconnected || conn is ConnectionState.Failed) &&
                    !gateway.isConnected()
                ) {
                    if (history == null) {
                        failActiveTurn("Gateway connection lost")
                    } else {
                        finishTurn(TurnResult.Failed)
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                ensureActive()
                // A refusal or pre-turn cancellation is the gateway's answer: no turn started and the socket is fine.
                val mayHaveSubmitted = pendingEvents != null &&
                    e !is GatewayException.NotSent &&
                    e !is GatewayException.Refused &&
                    e !is GatewayException.PromptCancelled &&
                    e !is AuthRequiredException
                pendingEvents = null
                val reason = e.message ?: "Could not send prompt"
                if (e is GatewayException.PromptCancelled) {
                    endActiveTurn(reason, TurnResult.Cancelled, sendCancel = false)
                } else if (history != null && mayHaveSubmitted && scope?.cacheId != null) {
                    _state.update {
                        it.copy(
                            submitting = false,
                            liveTurn = it.liveTurn?.copy(interrupted = true),
                            offline = true,
                            errorMessage = reason,
                            lastFailedPrompt = null,
                        )
                    }
                    finishTurn(TurnResult.Failed)
                } else {
                    failActiveTurn(reason)
                }
                if (!mayHaveSubmitted && staged.items.isNotEmpty()) {
                    // Nothing reached the chat, so the files go back and Retry sends them with the typed text.
                    attachments.restore(staged, _state.value.sessionId)
                    _state.update {
                        it.copy(
                            lastFailedPrompt = it.lastFailedPrompt?.let { prompt },
                            // A cancelled prompt offers no Retry, so its text returns to the composer.
                            draftPrompt = if (it.lastFailedPrompt == null && it.draftPrompt.isBlank()) prompt else it.draftPrompt,
                        )
                    }
                }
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
        flushPendingDeltaUi()
        val current = _state.value
        val live = current.liveTurn ?: return
        val pendingSubmission = submission
        val cancelGatewayTurn = cancelSubmittedTurn
        val submitted = live.turnId != null || pendingEvents != null
        live.turnId?.let { ignoredTurnIds += it }
        resumedSessionId = null
        pendingSubmission?.cancel()
        sessionLoad?.cancel()
        cancelStreamingPersist()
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
                errorMessage = message,
                lastFailedPrompt = if (result == TurnResult.Failed) current.lastUserPrompt() else null,
            )
        }

        finishTurn(result)
        val sessionId = current.sessionId ?: return
        activityTracker.endTurn(sessionId, live.turnId, cancelled = result == TurnResult.Cancelled)
        val scope = profile
        cancellation = viewModelScope.launch {
            pendingSubmission?.join()
            persistChat()
            if (!sendCancel || !submitted) return@launch
            val canceller = cancelGatewayTurn ?: if (history != null && gateway.isConnected()) {
                { id: String -> scope.runForProfile { gateway.cancelTurn(id) } }
            } else {
                null
            }
            if (canceller == null) return@launch
            try {
                canceller(sessionId)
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
        val sessionId = _state.value.sessionId ?: return
        val pending = _state.value.liveTurn?.pendingApproval ?: return
        if (pending.requestId != requestId || !pending.actionable || _state.value.respondingApproval) return

        // Mark the card busy now: the coroutine below may not start before the caller looks.
        _state.update { it.copy(respondingApproval = true, errorMessage = null) }
        val key = activityTracker.keyFor(sessionId, requestId)
        approvalResponse = viewModelScope.launch { activity.decide(key, decision) }
    }

    /** Sends through [chatActivity] and keeps the open chat's approval card in step, whichever screen asked. */
    private suspend fun decideWithChatState(key: RequestKey, decision: ApprovalDecision): DecisionResult {
        val pending = _state.value.liveTurn?.pendingApproval
            ?.takeIf { it.requestId == key.requestId && _state.value.sessionId == key.sessionId }
        if (pending != null) _state.update { it.copy(respondingApproval = true, errorMessage = null) }
        val result = try {
            chatActivity.decide(key, decision)
        } catch (e: CancellationException) {
            _state.update { if (it.liveTurn?.pendingApproval === pending) it.copy(respondingApproval = false) else it }
            throw e
        }
        coroutineContext.ensureActive()
        if (result == DecisionResult.Sent) resolvedApprovalIds.add(key.requestId)
        if (pending == null) {
            // The card went away before this ran, for example when the stream was interrupted. Nothing is left to be busy.
            _state.update {
                if (it.respondingApproval && it.liveTurn?.pendingApproval == null) it.copy(respondingApproval = false) else it
            }
            return result
        }
        if (result == DecisionResult.Sent) {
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
        } else {
            _state.update {
                if (it.liveTurn?.pendingApproval !== pending) return@update it
                it.copy(respondingApproval = false, errorMessage = result.userMessage())
            }
        }
        return result
    }

    private fun DecisionResult.userMessage(): String? = when (this) {
        is DecisionResult.Unavailable -> when (reason) {
            UnavailableReason.OFFLINE -> "Reconnect to answer this request."
            UnavailableReason.HTTP_ONLY -> "This request can't be answered over HTTP."
            UnavailableReason.SEND_FAILED -> message
        }
        DecisionResult.Stale -> "This request is no longer current."
        DecisionResult.AlreadyResolved, DecisionResult.Sent -> null
    }

    fun openSessionById(sessionId: String, title: String? = null) {
        openSession(SessionSummary(id = sessionId, title = title, updatedAtEpochMs = null, preview = null))
    }

    internal suspend fun openNotification(destination: ChatDestination?): Boolean {
        if (destination == null) return true
        if (!profileReady) return false
        val settings = configStore.settings.first()
        if (ChatGateway(settings) != destination.gateway) return false
        if (_state.value.sessionId == destination.sessionId && sessionGateway == destination.gateway) return true
        if (_state.value.isTurnActive) return false
        openSession(
            SessionSummary(destination.sessionId, null, null, null),
            expectedProfile = settings.gatewayScope(),
            expectedGateway = destination.gateway,
        )
        return true
    }

    /**
     * Applies a request from the widget, tile, or a shortcut. Returns null while the saved chat is
     * still loading, so the caller retries. Never replaces a chat that has a turn in progress.
     */
    internal suspend fun applyLaunchRequest(request: LaunchRequest): LaunchOutcome? {
        if (!profileReady || _state.value.loadingSession) return null
        val busy = _state.value.isTurnActive
        return when (request) {
            LaunchRequest.OpenApp -> LaunchOutcome()
            is LaunchRequest.OpenChat -> {
                val settings = configStore.settings.first()
                if (!settings.demoMode && settings.activeProfile?.id == request.profileId) {
                    openNotification(ChatDestination(ChatGateway(settings), request.sessionId))
                }
                LaunchOutcome()
            }
            is LaunchRequest.NewChat -> {
                if (busy) return LaunchOutcome()
                newChat()
                LaunchOutcome(focusComposer = true, startVoice = request.voice)
            }
            is LaunchRequest.SendPrompt -> when {
                busy -> {
                    // Keep the tap instead of dropping it, unless the user already typed something.
                    if (_state.value.draftPrompt.isBlank()) applyDraft(request.prompt)
                    LaunchOutcome()
                }
                else -> {
                    val settings = configStore.settings.first()
                    if (_state.value.isTurnActive) return LaunchOutcome()
                    val stillValid = (if (settings.demoMode) {
                        request.profileId == null
                    } else {
                        request.profileId != null && settings.activeProfile?.id == request.profileId
                    }) && request.prompt in normalizeQuickPrompts(settings.quickPrompts)
                    newChat()
                    if (stillValid && canSendPrompt(request.prompt)) {
                        sendPrompt(request.prompt)
                        LaunchOutcome(sentPrompt = true)
                    } else {
                        applyDraft(request.prompt)
                        LaunchOutcome(focusComposer = true)
                    }
                }
            }
            is LaunchRequest.DraftPrompt -> {
                if (busy) return LaunchOutcome()
                newChat()
                applyDraft(request.prompt)
                LaunchOutcome(focusComposer = true)
            }
        }
    }

    private fun applyDraft(prompt: String) {
        pendingSharedDraft = null
        _state.update { it.copy(draftPrompt = prompt, errorMessage = null, sharedDraftNotice = null) }
    }

    fun openSession(session: SessionSummary, expectedProfile: GatewayProfileScope? = profile) =
        openSession(session, expectedProfile = expectedProfile, expectedGateway = null, resumeLiveSession = true)

    private fun openSession(
        session: SessionSummary,
        expectedProfile: GatewayProfileScope?,
        expectedGateway: ChatGateway?,
        resumeLiveSession: Boolean = false,
    ) {
        if (!profileReady || expectedProfile != profile) return
        pendingSharedDraft = null
        discardChatWork()
        val scope = profile
        _state.update { it.copy(handoffMessage = null, handoffProfilePrompt = null) }
        showCachedChat(CachedChat(session, null))
        sessionLoad = launchSessionLoad {
            try {
                clearSelection?.join()
                val target = ChatGateway(configStore.settings.first())
                check(expectedGateway == null || expectedGateway == target) { "Gateway profile changed" }
                val saved = scope?.cacheId?.let { history?.openChat(it, session) }
                ensureActive()
                sessionGateway = target
                if (saved != null) showCachedChat(saved)
                refreshSelectedChat(scope, session)
                if (resumeLiveSession && _state.value.liveTurn == null && !_state.value.offline) {
                    resumedSessionId = session.id
                    scope.runForProfile { gateway.resumeSession(session.id) }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                ensureActive()
                resumedSessionId = null
                _state.update {
                    it.copy(loadingSession = false, errorMessage = Redaction.redact(e.message ?: "Could not open session"))
                }
            }
        }
    }

    fun retrySync() = syncSelectedChat()

    private fun syncSelectedChat(forceTranscript: Boolean = false) {
        val session = sessionSummary ?: return
        if (sessionLoadBusy || _state.value.submitting) return
        val scope = profile
        sessionLoad = launchSessionLoad { refreshSelectedChat(scope, session, forceTranscript) }
    }

    private fun launchSessionLoad(block: suspend CoroutineScope.() -> Unit): Job = viewModelScope.launch {
        try {
            block()
        } finally {
            finishedSessionLoad = coroutineContext.job
        }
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
                draftPrompt = pendingSharedDraft ?: "",
                sharedDraftNotice = it.sharedDraftNotice.takeIf { pendingSharedDraft != null },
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
            if (recoverTurn && turnGateway != null) {
                val reply = stored.messages.lastOrNull()?.takeIf {
                    transcript is SessionTranscript.Available &&
                        it.speaker == TranscriptMessage.Speaker.HERMES &&
                        !it.interrupted
                }
                finishTurn(
                    if (reply != null) TurnResult.Reply(notificationRedactor(reply.text)) else TurnResult.Failed,
                )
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
                openHandoffSession(sessionId, settings.gatewayScope(), ChatGateway(settings))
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
            val settings = configStore.settings.first()
            if (settings.activeProfile?.id != target.id) return@launch
            val scope = settings.gatewayScope()
            val conn = scope.runForProfile { gateway.reconnectActiveProfile() }
            if (conn.isFailure) {
                discardChatWork()
                sessionSummary = null
                hasOlderMessages = false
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
                        errorMessage = Redaction.redact(
                            conn.exceptionOrNull()?.message ?: "Could not connect to profile ${target.name}",
                        ),
                    )
                }
                return@launch
            }
            openHandoffSession(prompt.sessionId, scope, ChatGateway(settings))
        }
    }

    private suspend fun openHandoffSession(sessionId: String, scope: GatewayProfileScope, target: ChatGateway) {
        if (history != null) {
            // Profile selection may still be restoring its cached chat.
            combine(_state, configStore.settings) { _, settings ->
                settings.gatewayScope() != scope || (profileReady && profile == scope)
            }.first { it }
            if (profile != scope) return
        }
        if (ChatGateway(configStore.settings.first()) != target) return
        openSession(
            SessionSummary(sessionId, null, null, null),
            expectedProfile = profile,
            expectedGateway = target,
            resumeLiveSession = true,
        )
    }

    fun openHandoffOnCurrentProfile() {
        val prompt = _state.value.handoffProfilePrompt ?: return
        handoffJob?.cancel()
        _state.update { it.copy(handoffProfilePrompt = null) }
        handoffJob = viewModelScope.launch {
            val settings = configStore.settings.first()
            openHandoffSession(prompt.sessionId, settings.gatewayScope(), ChatGateway(settings))
        }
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
        if (!profileReady) return
        pendingSharedDraft = null
        discardChatWork()
        sessionSummary = null
        hasOlderMessages = false
        sessionGateway = null
        _state.update {
            ChatUiState(
                quickPrompts = it.quickPrompts,
                connectionState = it.connectionState,
                isDemoMode = it.isDemoMode,
                autoReadReplies = it.autoReadReplies,
                speakingMessageId = it.speakingMessageId,
            )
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
        flushPendingDeltaUi()
        cancelStreamingPersist()
        val profileId = profile?.cacheId ?: return
        val session = sessionSummary ?: return
        val snapshot = _state.value.toHistory()
        historyWrites.withLock { writeChat(profileId, session, snapshot) }
    }

    private fun clearPendingDeltaUi() {
        deltaUiFlushJob?.cancel()
        deltaUiFlushJob = null
        pendingDeltaText.setLength(0)
        pendingDeltaCursor = null
    }

    private fun flushPendingDeltaUi() {
        deltaUiFlushJob?.cancel()
        deltaUiFlushJob = null
        if (pendingDeltaText.isEmpty() && pendingDeltaCursor == null) return
        val appended = pendingDeltaText.toString()
        val cursor = pendingDeltaCursor
        pendingDeltaText.setLength(0)
        pendingDeltaCursor = null
        lastDeltaUiFlushNanos = System.nanoTime()
        _state.update { state ->
            val live = state.liveTurn ?: return@update state
            state.copy(
                liveTurn = live.copy(
                    phase = if (appended.isNotEmpty()) TurnPhase.RESPONDING else live.phase,
                    streamingText = if (appended.isNotEmpty()) live.streamingText + appended else live.streamingText,
                    cursor = cursor ?: live.cursor,
                    interrupted = false,
                ),
                offline = false,
            )
        }
    }

    private fun enqueueDeltaUi(text: String, cursor: TurnCursor?) {
        pendingDeltaText.append(text)
        if (cursor != null) pendingDeltaCursor = cursor
        val now = System.nanoTime()
        val elapsedMs = if (lastDeltaUiFlushNanos == 0L) {
            STREAMING_UI_FLUSH_INTERVAL_MS
        } else {
            (now - lastDeltaUiFlushNanos) / 1_000_000L
        }
        if (elapsedMs >= STREAMING_UI_FLUSH_INTERVAL_MS) {
            flushPendingDeltaUi()
            return
        }
        if (deltaUiFlushJob?.isActive == true) return
        val waitMs = (STREAMING_UI_FLUSH_INTERVAL_MS - elapsedMs).coerceAtLeast(1L)
        deltaUiFlushJob = viewModelScope.launch {
            delay(waitMs)
            flushPendingDeltaUi()
        }
    }

    private fun cancelStreamingPersist() {
        streamingPersistDirty = false
        streamingPersistJob?.cancel()
        streamingPersistJob = null
    }

    private fun flushStreamingCheckpointAsync() {
        if (!streamingPersistDirty && streamingPersistJob?.isActive != true) return
        val profileId = profile?.cacheId ?: return
        val session = sessionSummary ?: return
        val snapshot = _state.value.toHistory()
        cancelStreamingPersist()
        viewModelScope.launch {
            historyWrites.withLock { writeChat(profileId, session, snapshot) }
        }
    }

    /**
     * Coalesces rapid streaming checkpoints (TextDelta/Progress/Commentary) onto Dispatchers.IO so
     * WebSocket event collection and UI frames are never stalled by per-token SQLite fsyncs.
     * The first delta of a turn writes promptly; subsequent deltas are throttled to at most one
     * checkpoint per [STREAMING_CHECKPOINT_INTERVAL_MS].
     */
    private fun scheduleStreamingCheckpoint() {
        if (history == null || profile?.cacheId == null || sessionSummary == null) return
        streamingPersistDirty = true
        if (streamingPersistJob?.isActive == true) return
        streamingPersistJob = viewModelScope.launch {
            try {
                while (streamingPersistDirty) {
                    val now = System.nanoTime()
                    val elapsedMs = if (lastStreamingPersistNanos == 0L) {
                        STREAMING_CHECKPOINT_INTERVAL_MS
                    } else {
                        (now - lastStreamingPersistNanos) / 1_000_000L
                    }
                    val waitMs = STREAMING_CHECKPOINT_INTERVAL_MS - elapsedMs
                    if (waitMs > 0L) delay(waitMs)
                    if (!streamingPersistDirty) break
                    val profileId = profile?.cacheId ?: break
                    val session = sessionSummary ?: break
                    flushPendingDeltaUi()
                    val snapshot = _state.value.toHistory()
                    streamingPersistDirty = false
                    lastStreamingPersistNanos = System.nanoTime()
                    withContext(Dispatchers.IO + NonCancellable) {
                        historyWrites.withLock { writeChat(profileId, session, snapshot) }
                    }
                }
            } finally {
                if (streamingPersistJob === coroutineContext[Job]) {
                    streamingPersistJob = null
                }
            }
        }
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

    private fun interruptStream() {
        flushPendingDeltaUi()
        val live = _state.value.liveTurn ?: return
        streamGap = true
        cancelStreamingPersist()
        pendingEvents?.markIncomplete()
        _state.update { it.copy(liveTurn = live.copy(interrupted = true, pendingApproval = null), showingCached = true) }
        _state.value.sessionId?.let(activityTracker::interrupt)
        syncSelectedChat(forceTranscript = true)
    }

    private fun discardChatWork() {
        stagingSession?.cancel()
        untitledSessionId = null
        attachments.reset()
        skills.reset()
        connectors.reset()
        resumedSessionId = null
        submission?.cancel()
        cancellation?.cancel()
        approvalResponse?.cancel()
        sessionLoad?.cancel()
        clearPendingDeltaUi()
        cancelStreamingPersist()
        stopVoiceInput(cancel = true)
        stopSpeaking()
        pendingEvents = null
        streamGap = false
        resolvedApprovalIds.clear()
        activityTracker.interruptAll()
        if (turnGateway != null || _state.value.isTurnActive) finishTurn(TurnResult.Cancelled)
    }

    private fun finishTurn(result: TurnResult) {
        cancelSubmittedTurn = null
        turnGateway = null
        notificationRedactor = { it }
        notifications?.finished(result)
    }

    private fun ChatUiState.lastUserPrompt(): String? =
        messages.lastOrNull { it.author == ChatAuthor.USER }?.text

    private suspend fun handleTurnEvent(event: TurnEvent, fromBuffer: Boolean = false) {
        if (!fromBuffer) {
            pendingEvents?.let { events ->
                if (event.sessionId == null || event.sessionId == _state.value.sessionId) events.add(event)
                return
            }
            if (streamGap) return
        }
        if (history != null && event.requiresImmediatePersist()) {
            flushPendingDeltaUi()
            cancelStreamingPersist()
            historyWrites.withLock { applyTurnEvent(event, persistImmediately = true) }
        } else {
            applyTurnEvent(event, persistImmediately = false)
        }
    }

    private fun TurnEvent.requiresImmediatePersist(): Boolean = when (this) {
        is TurnEvent.TextDelta, is TurnEvent.Progress, is TurnEvent.Commentary -> false
        else -> true
    }

    private suspend fun applyTurnEvent(event: TurnEvent, persistImmediately: Boolean = true) {
        val current = _state.value
        val sessionId = current.sessionId ?: return
        if (event.sessionId != sessionId) return
        if (event.turnId != null && event.turnId in ignoredTurnIds) return

        var live = current.liveTurn ?: run {
            if (resumedSessionId != sessionId ||
                event is TurnEvent.TurnCompleted ||
                event is TurnEvent.TurnFailed ||
                event is TurnEvent.ApprovalResolved
            ) return
            LiveTurnUi(event.turnId, TurnPhase.THINKING, fromResume = true)
        }
        if (live.turnId == null && live.fromResume) {
            live = live.copy(turnId = event.turnId)
        } else if (live.turnId == null || (event.turnId != null && event.turnId != live.turnId)) {
            return
        }
        val eventSeq = event.seq
        val cursor = pendingDeltaCursor ?: live.cursor
        if (event is TurnEvent.TurnFailed && event.replayUnavailable && profile?.cacheId != null) {
            interruptStream()
            return
        }
        if (cursor != null && eventSeq != null) {
            val epochChanged = cursor.epoch != null && event.replayEpoch != null && event.replayEpoch != cursor.epoch
            if (epochChanged) {
                interruptStream()
                return
            }
            if (eventSeq <= cursor.seq) return
            val seqGap = event.firstSeq != cursor.seq + 1
            if (seqGap && !(event is TurnEvent.TurnCompleted && event.finalText != null)) {
                interruptStream()
                return
            }
        }

        // Fast path for rapid streaming text deltas when no approval banner needs clearing.
        if (event is TurnEvent.TextDelta && live.pendingApproval == null && !persistImmediately && current.liveTurn != null) {
            activityTracker.onEvent(event)
            val nextCursor = eventSeq?.let { seq -> TurnCursor(seq, event.replayEpoch) } ?: cursor
            enqueueDeltaUi(event.text, nextCursor)
            scheduleStreamingCheckpoint()
            return
        }
        flushPendingDeltaUi()
        val flushedCurrent = _state.value
        live = flushedCurrent.liveTurn ?: live

        activityTracker.onEvent(event)
        val previousApproval = live.pendingApproval
        if (previousApproval?.actionable == false &&
            event !is TurnEvent.ApprovalRequested && event !is TurnEvent.ApprovalResolved &&
            event !is TurnEvent.Commentary && event !is TurnEvent.Progress
        ) {
            live = live.copy(phase = TurnPhase.THINKING, pendingApproval = null)
        }
        var shouldNotifyApproval = false
        if (event is TurnEvent.ApprovalRequested) {
            if (event.request.requestId in resolvedApprovalIds || activityTracker.isClosed(sessionId, event.request.requestId)) return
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

        var completedReplyMessage: ChatMessage? = null
        val nextCursor = eventSeq?.let { seq -> TurnCursor(seq, event.replayEpoch) } ?: cursor
        _state.update { state ->
            val updated = when (event) {
                // Only the cursor moves, below.
                is TurnEvent.Progress -> state.copy(liveTurn = live)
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
                        statusLine = if (event.decision == null) "Approval expired or resolved elsewhere" else live.statusLine,
                    ),
                )
                is TurnEvent.TurnCompleted -> {
                    val finalText = (event.finalText?.takeIf { it.isNotBlank() } ?: live.streamingText).trim()
                    val alreadyInTranscript = live.fromResume &&
                        state.messages.lastOrNull()?.let { it.author == ChatAuthor.HERMES && it.text.trim() == finalText } == true
                    val replyMessage = if (finalText.isNotEmpty() && !alreadyInTranscript) {
                        ChatMessage(
                            id = "msg-${++messageCounter}",
                            author = ChatAuthor.HERMES,
                            text = finalText,
                            tools = live.tools,
                        )
                    } else {
                        null
                    }
                    completedReplyMessage = replyMessage
                    val nextMessages = if (replyMessage != null) state.messages + replyMessage else state.messages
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
            updated.copy(
                liveTurn = updated.liveTurn?.copy(
                    cursor = nextCursor,
                    interrupted = false,
                ),
                offline = false,
            )
        }
        if (event !is TurnEvent.TurnCompleted && event !is TurnEvent.TurnFailed) {
            val approval = _state.value.liveTurn?.pendingApproval
            if (approval == null && previousApproval != null) {
                notifications?.approvalChanged(null)
            } else if (approval != null && shouldNotifyApproval) {
                notifications?.approvalChanged(approval, notificationRedactor(approval.summary))
            }
        }
        if (persistImmediately) {
            profile?.cacheId?.let { profileId ->
                sessionSummary?.let { session ->
                    writeChat(profileId, session, _state.value.toHistory())
                }
            }
        } else {
            scheduleStreamingCheckpoint()
        }
        when (event) {
            is TurnEvent.TurnCompleted -> {
                val reply = event.finalText?.takeIf { it.isNotBlank() } ?: live.streamingText
                finishTurn(TurnResult.Reply(notificationRedactor(reply)))
                completedReplyMessage?.let { msg ->
                    if (chatScreenActive && _state.value.autoReadReplies) {
                        speechOutput?.speak(msg.id, msg.text)
                    }
                }
            }
            is TurnEvent.TurnFailed -> finishTurn(if (event.cancelled) TurnResult.Cancelled else TurnResult.Failed)
            else -> Unit
        }
    }

    private fun appendSpokenText(existing: String, spoken: String): String {
        val cleaned = spoken.trim()
        if (cleaned.isEmpty()) return existing
        if (existing.isBlank()) return cleaned
        val separator = if (existing.last().isWhitespace()) "" else " "
        return existing + separator + cleaned
    }

    private companion object {
        const val STREAMING_CHECKPOINT_INTERVAL_MS = 1_000L
        const val STREAMING_UI_FLUSH_INTERVAL_MS = 50L
    }
}
