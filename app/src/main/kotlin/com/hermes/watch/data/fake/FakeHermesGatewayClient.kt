package com.hermes.watch.data.fake

import com.hermes.watch.protocol.ApprovalDecision
import com.hermes.watch.protocol.ApprovalRequest
import com.hermes.watch.protocol.ConnectionState
import com.hermes.watch.protocol.GatewayConfig
import com.hermes.watch.protocol.HealthResult
import com.hermes.watch.protocol.HermesGatewayClient
import com.hermes.watch.protocol.RuntimeInfo
import com.hermes.watch.protocol.SessionSummary
import com.hermes.watch.protocol.SessionTranscript
import com.hermes.watch.protocol.TranscriptMessage
import com.hermes.watch.protocol.TranscriptMessage.Speaker.HERMES
import com.hermes.watch.protocol.TranscriptMessage.Speaker.USER
import com.hermes.watch.protocol.ToolStatus
import com.hermes.watch.protocol.TransportMode
import com.hermes.watch.protocol.TurnEvent
import com.hermes.watch.protocol.TurnPhase
import com.hermes.watch.protocol.TurnSnapshot
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Scripted in-process gateway for demo mode, previews and tests.
 *
 * Each prompt plays a realistic turn: thinking, a `web_search` tool call, an approval request for a
 * `terminal` command, the command itself, then a streamed answer. In WebSocket mode the script waits
 * for [respondToApproval]; with [approvalsSupported] false it behaves like HTTP/SSE mode and shows a
 * read-only approval that resolves by itself.
 */
class FakeHermesGatewayClient(
    private val scope: CoroutineScope,
    private val stepDelayMs: Long = 700L,
    var mode: TransportMode = TransportMode.WEBSOCKET_RPC,
    var approvalsSupported: Boolean = true,
    var failConnect: Boolean = false,
    var failListSessions: Boolean = false,
    private val clock: () -> Long = System::currentTimeMillis,
) : HermesGatewayClient {

    data class SubmittedPrompt(val sessionId: String, val text: String, val model: String?)

    private val _connectionState = MutableStateFlow<ConnectionState>(ConnectionState.Disconnected)
    override val connectionState: StateFlow<ConnectionState> = _connectionState.asStateFlow()

    private val _events = MutableSharedFlow<TurnEvent>(extraBufferCapacity = 128)
    override val events: SharedFlow<TurnEvent> = _events.asSharedFlow()

    private val _activeTurn = MutableStateFlow<TurnSnapshot?>(null)
    override val activeTurn: StateFlow<TurnSnapshot?> = _activeTurn.asStateFlow()

    val runtime = RuntimeInfo(
        serverVersion = "0.21.5-demo",
        protocol = "hermes-gateway-v1",
        models = listOf("hermes-default", "claude-sonnet-5-5", "local-llama"),
        defaultModel = "hermes-default",
    )

    val submittedPrompts: MutableList<SubmittedPrompt> = CopyOnWriteArrayList()
    val approvalResponses: MutableList<Pair<String, ApprovalDecision>> = CopyOnWriteArrayList()
    val resumedSessions: MutableList<String> = CopyOnWriteArrayList()
    val cancelledSessions: MutableList<String> = CopyOnWriteArrayList()
    /** When set, [respondToApproval] throws it, like a gateway that no longer tracks the request. */
    var approvalFailure: Exception? = null
    var lastConfig: GatewayConfig? = null
        private set
    var connectCount = 0
        private set

    private val sessions = CopyOnWriteArrayList(
        listOf(
            SessionSummary("demo-homelab", "Homelab check", clock() - 3_600_000L, "The NAS is at 61 percent."),
            SessionSummary("demo-inbox", "Inbox summary", clock() - 86_400_000L, "Three emails need a reply."),
        ),
    )
    private val transcripts = ConcurrentHashMap(
        mapOf(
            "demo-homelab" to listOf(
                TranscriptMessage(USER, "Are the containers running?"),
                TranscriptMessage(HERMES, "All six containers are running."),
                TranscriptMessage(USER, "How much disk space is used?"),
                TranscriptMessage(HERMES, "The NAS is at 61 percent."),
            ),
            "demo-inbox" to listOf(
                TranscriptMessage(USER, "What needs a reply?"),
                TranscriptMessage(HERMES, "Three emails need a reply."),
            ),
        ),
    )
    private val pendingApprovals = ConcurrentHashMap<String, CompletableDeferred<ApprovalDecision>>()
    private var turnJob: Job? = null
    private var turnCounter = 0
    private var sessionCounter = 0

    override suspend fun connect(config: GatewayConfig): Result<ConnectionState.Connected> {
        lastConfig = config
        connectCount++
        _connectionState.value = ConnectionState.Connecting
        if (failConnect) {
            _connectionState.value = ConnectionState.Failed("Demo gateway unreachable")
            return Result.failure(IOException("Demo gateway unreachable"))
        }
        val connected = ConnectionState.Connected(
            mode = mode,
            runtime = runtime,
            approvalsSupported = approvalsSupported && mode == TransportMode.WEBSOCKET_RPC,
        )
        _connectionState.value = connected
        return Result.success(connected)
    }

    override suspend fun disconnect() {
        _connectionState.value = ConnectionState.Disconnected
    }

    override suspend fun healthCheck(config: GatewayConfig): HealthResult =
        if (failConnect) {
            HealthResult(ok = false, mode = null, latencyMs = null, serverVersion = null, message = "Demo gateway unreachable")
        } else {
            HealthResult(ok = true, mode = mode, latencyMs = 42, serverVersion = runtime.serverVersion, message = "Demo gateway is healthy")
        }

    override suspend fun describeRuntime(): RuntimeInfo = runtime

    override suspend fun listSessions(limit: Int): List<SessionSummary> {
        if (failListSessions) throw IOException("Session list unavailable")
        return sessions.sortedByDescending { it.updatedAtEpochMs ?: 0L }.take(limit)
    }

    override suspend fun getTranscript(sessionId: String): SessionTranscript {
        if (sessions.none { it.id == sessionId }) return SessionTranscript.Unavailable
        delay(stepDelayMs)
        return SessionTranscript.Available(transcripts[sessionId].orEmpty())
    }

    override suspend fun createSession(title: String?): String {
        val id = "demo-session-${++sessionCounter}"
        sessions.add(0, SessionSummary(id, title, clock(), null))
        return id
    }

    override suspend fun submitPrompt(sessionId: String, text: String, model: String?): String {
        submittedPrompts += SubmittedPrompt(sessionId, text, model)
        val turnId = "turn-${++turnCounter}"
        turnJob?.cancel()
        turnJob = scope.launch { runScript(sessionId, turnId, text) }
        return turnId
    }

    override suspend fun resumeSession(sessionId: String) {
        resumedSessions += sessionId
    }

    override suspend fun respondToApproval(requestId: String, decision: ApprovalDecision) {
        if (!(approvalsSupported && mode == TransportMode.WEBSOCKET_RPC)) {
            throw UnsupportedOperationException("Approvals are unavailable in HTTP mode")
        }
        approvalFailure?.let { throw it }
        approvalResponses += requestId to decision
        pendingApprovals.remove(requestId)?.complete(decision)
    }

    override suspend fun cancelTurn(sessionId: String) {
        cancelledSessions += sessionId
        turnJob?.cancel()
        _activeTurn.value = _activeTurn.value?.copy(phase = TurnPhase.CANCELLED)
    }

    /** Emits [event] as if the gateway sent it. Used by tests and previews. */
    suspend fun inject(event: TurnEvent) = emit(event)

    private suspend fun runScript(sessionId: String, turnId: String, prompt: String) {
        val actionable = approvalsSupported && mode == TransportMode.WEBSOCKET_RPC
        emit(TurnEvent.TurnStarted(sessionId, turnId))
        delay(stepDelayMs)
        emit(TurnEvent.Commentary(sessionId, turnId, "Checking the homelab"))
        delay(stepDelayMs)
        emit(TurnEvent.ToolStarted(sessionId, turnId, "call-1", "web_search", "hermes agent release notes"))
        delay(stepDelayMs)
        emit(TurnEvent.ToolFinished(sessionId, turnId, "call-1", "web_search", true, "3 results"))
        delay(stepDelayMs)

        val request = ApprovalRequest(
            requestId = "approval-$turnId",
            sessionId = sessionId,
            turnId = turnId,
            toolName = "terminal",
            summary = "docker ps --format '{{.Names}}: {{.Status}}'",
            argumentsJson = """
                {
                  "command": "docker ps --format '{{.Names}}: {{.Status}}'",
                  "host": "nas.local",
                  "timeout_s": 30
                }
            """.trimIndent(),
            actionable = actionable,
        )
        val decision: ApprovalDecision? = if (actionable) {
            val deferred = CompletableDeferred<ApprovalDecision>()
            pendingApprovals[request.requestId] = deferred
            emit(TurnEvent.ApprovalRequested(sessionId, turnId, request))
            deferred.await()
        } else {
            emit(TurnEvent.ApprovalRequested(sessionId, turnId, request))
            delay(stepDelayMs * 2)
            null
        }
        emit(TurnEvent.ApprovalResolved(sessionId, turnId, request.requestId, decision))

        val answer = if (decision == ApprovalDecision.DECLINE) {
            "Okay, I skipped the command. The last check an hour ago showed everything healthy."
        } else {
            emit(TurnEvent.ToolStarted(sessionId, turnId, "call-2", "terminal", request.summary))
            delay(stepDelayMs)
            emit(TurnEvent.ToolFinished(sessionId, turnId, "call-2", "terminal", true, "6 containers"))
            delay(stepDelayMs / 2)
            "All six containers are running. Jellyfin restarted two hours ago after an update. " +
                "Disk usage on the NAS is at 61 percent, so nothing needs attention."
        }
        for (piece in answer.chunkedByWords(3)) {
            emit(TurnEvent.TextDelta(sessionId, turnId, piece))
            delay(stepDelayMs / 6)
        }
        transcripts.compute(sessionId) { _, previous ->
            previous.orEmpty() + listOf(TranscriptMessage(USER, prompt), TranscriptMessage(HERMES, answer))
        }
        val index = sessions.indexOfFirst { it.id == sessionId }
        if (index >= 0) sessions[index] = sessions[index].copy(updatedAtEpochMs = clock(), preview = answer.take(80))
        emit(TurnEvent.TurnCompleted(sessionId, turnId, answer))
    }

    private suspend fun emit(event: TurnEvent) {
        _activeTurn.value = reduce(_activeTurn.value, event)
        _events.emit(event)
    }

    private fun reduce(current: TurnSnapshot?, event: TurnEvent): TurnSnapshot {
        val sessionId = event.sessionId.orEmpty()
        val base = if (current == null || current.turnId != event.turnId) {
            TurnSnapshot(sessionId = sessionId, turnId = event.turnId, phase = TurnPhase.THINKING)
        } else {
            current
        }
        return when (event) {
            is TurnEvent.TurnStarted, is TurnEvent.Progress -> base
            is TurnEvent.Commentary -> base.copy(statusLine = event.text)
            is TurnEvent.ToolStarted -> base.copy(
                phase = TurnPhase.RUNNING_TOOL,
                statusLine = event.summary,
                tools = base.tools + ToolStatus(event.callId, event.toolName, event.summary, ToolStatus.State.RUNNING),
            )
            is TurnEvent.ToolFinished -> base.copy(
                phase = TurnPhase.THINKING,
                tools = base.tools.map {
                    if (it.callId == event.callId) {
                        it.copy(state = if (event.success) ToolStatus.State.SUCCEEDED else ToolStatus.State.FAILED)
                    } else {
                        it
                    }
                },
            )
            is TurnEvent.TextDelta -> base.copy(phase = TurnPhase.RESPONDING, text = base.text + event.text)
            is TurnEvent.ApprovalRequested -> base.copy(phase = TurnPhase.AWAITING_APPROVAL, pendingApproval = event.request)
            is TurnEvent.ApprovalResolved -> base.copy(phase = TurnPhase.THINKING, pendingApproval = null)
            is TurnEvent.TurnCompleted -> base.copy(phase = TurnPhase.COMPLETED, text = event.finalText ?: base.text)
            is TurnEvent.TurnFailed -> base.copy(phase = TurnPhase.FAILED, error = event.message)
        }
    }
}

private fun String.chunkedByWords(wordsPerChunk: Int): List<String> {
    val words = split(' ')
    return words.chunked(wordsPerChunk).mapIndexed { i, chunk ->
        val joined = chunk.joinToString(" ")
        if (i < (words.size + wordsPerChunk - 1) / wordsPerChunk - 1) "$joined " else joined
    }
}
