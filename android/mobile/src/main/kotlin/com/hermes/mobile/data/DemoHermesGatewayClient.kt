package com.hermes.mobile.data

import com.hermes.watch.protocol.ApprovalDecision
import com.hermes.watch.protocol.ApprovalRequest
import com.hermes.watch.protocol.ConnectionState
import com.hermes.watch.protocol.GatewayConfig
import com.hermes.watch.protocol.HealthResult
import com.hermes.watch.protocol.HermesGatewayClient
import com.hermes.watch.protocol.RuntimeInfo
import com.hermes.watch.protocol.SessionSummary
import com.hermes.watch.protocol.SessionTranscript
import com.hermes.watch.protocol.ToolStatus
import com.hermes.watch.protocol.TranscriptMessage
import com.hermes.watch.protocol.TranscriptMessage.Speaker.HERMES
import com.hermes.watch.protocol.TranscriptMessage.Speaker.USER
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
 * Scripted in-process gateway for offline Demo mode, tests, and emulator demos.
 */
class DemoHermesGatewayClient(
    private val scope: CoroutineScope,
    private val stepDelayMs: Long = 350L,
    var mode: TransportMode = TransportMode.WEBSOCKET_RPC,
    var approvalsSupported: Boolean = true,
    var failConnect: Boolean = false,
    private val clock: () -> Long = System::currentTimeMillis,
) : HermesGatewayClient {

    private val _connectionState = MutableStateFlow<ConnectionState>(ConnectionState.Disconnected)
    override val connectionState: StateFlow<ConnectionState> = _connectionState.asStateFlow()

    private val _events = MutableSharedFlow<TurnEvent>(extraBufferCapacity = 128)
    override val events: SharedFlow<TurnEvent> = _events.asSharedFlow()

    private val _activeTurn = MutableStateFlow<TurnSnapshot?>(null)
    override val activeTurn: StateFlow<TurnSnapshot?> = _activeTurn.asStateFlow()

    val runtime = RuntimeInfo(
        serverVersion = "0.21.5-demo",
        protocol = "hermes-gateway-v1",
        models = listOf("hermes-default", "claude-sonnet-4-5", "gpt-5-mini", "local-llama"),
        defaultModel = "hermes-default",
    )

    private val sessions = CopyOnWriteArrayList(
        listOf(
            SessionSummary(
                id = "demo-homelab",
                title = "Homelab check",
                updatedAtEpochMs = clock() - 3_600_000L,
                preview = "All six containers are running; NAS usage is 61%.",
            ),
            SessionSummary(
                id = "demo-inbox",
                title = "Inbox summary",
                updatedAtEpochMs = clock() - 86_400_000L,
                preview = "Three priority threads need a reply before noon.",
            ),
            SessionSummary(
                id = "demo-deploy",
                title = "Release rollout",
                updatedAtEpochMs = clock() - 172_800_000L,
                preview = "Canary pods healthy at 100% pass rate.",
            ),
        ),
    )

    private val transcripts = ConcurrentHashMap(
        mapOf(
            "demo-homelab" to listOf(
                TranscriptMessage(USER, "Are the homelab containers running?"),
                TranscriptMessage(
                    HERMES,
                    """
                    ## Homelab status

                    All **six containers** are healthy (`nas.local`). Jellyfin restarted `2h ago` after an automatic image update.

                    | Service | Status | Uptime |
                    | :--- | :--- | :--- |
                    | jellyfin | healthy | 2h |
                    | immich | healthy | 14d |
                    | caddy | healthy | 14d |

                    ```sh
                    docker ps --format "table {{.Names}}\t{{.Status}}\t{{.Ports}}"
                    ```

                    See the [status runbook](https://hermes.example.com/runbook) for alert thresholds.
                    """.trimIndent(),
                ),
                TranscriptMessage(USER, "How much disk space is used on the NAS?"),
                TranscriptMessage(HERMES, "The ZFS pool is at **61% capacity** (`7.3 TB` of `12 TB` used) with no SMART warnings."),
            ),
            "demo-inbox" to listOf(
                TranscriptMessage(USER, "Summarize my unread inbox."),
                TranscriptMessage(HERMES, "Three threads need a reply: hardware delivery confirmation, Tailscale ACL review, and Q4 budget signoff."),
            ),
            "demo-deploy" to listOf(
                TranscriptMessage(USER, "Check canary rollout metrics."),
                TranscriptMessage(HERMES, "Canary pods are healthy with 0 error-budget burn and p95 latency at 42 ms."),
            ),
        ),
    )

    private val pendingApprovals = ConcurrentHashMap<String, CompletableDeferred<ApprovalDecision>>()
    private var turnJob: Job? = null
    private var turnCounter = 0
    private var sessionCounter = 0

    override suspend fun connect(config: GatewayConfig): Result<ConnectionState.Connected> {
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
        turnJob?.cancel()
        _connectionState.value = ConnectionState.Disconnected
    }

    override suspend fun healthCheck(config: GatewayConfig): HealthResult =
        if (failConnect) {
            HealthResult(false, null, null, null, "Demo gateway unreachable")
        } else {
            HealthResult(true, mode, 34, runtime.serverVersion, "Demo mode active (simulated gateway)")
        }

    override suspend fun describeRuntime(): RuntimeInfo = runtime

    override suspend fun listSessions(limit: Int): List<SessionSummary> =
        sessions.sortedByDescending { it.updatedAtEpochMs ?: 0L }.take(limit)

    override suspend fun getTranscript(sessionId: String): SessionTranscript {
        if (sessions.none { it.id == sessionId }) return SessionTranscript.Unavailable
        delay(stepDelayMs / 2)
        return SessionTranscript.Available(
            messages = transcripts[sessionId].orEmpty(),
            hasOlderMessages = sessionId == "demo-homelab",
        )
    }

    override suspend fun createSession(title: String?): String {
        val id = "demo-session-${++sessionCounter}"
        sessions.add(0, SessionSummary(id, title ?: "Mobile chat #$sessionCounter", clock(), null))
        return id
    }

    override suspend fun submitPrompt(sessionId: String, text: String, model: String?): String {
        val turnId = "demo-turn-${++turnCounter}"
        if (sessions.none { it.id == sessionId }) {
            sessions.add(0, SessionSummary(sessionId, text.take(40), clock(), null))
        }
        turnJob?.cancel()
        pendingApprovals.clear()
        turnJob = scope.launch { runScript(sessionId, turnId, text, model) }
        return turnId
    }

    override suspend fun resumeSession(sessionId: String) {
        val current = _activeTurn.value ?: return
        if (current.sessionId != sessionId) return
        val pending = current.pendingApproval ?: return
        if (!pendingApprovals.containsKey(pending.requestId)) return
        _events.emit(TurnEvent.ApprovalRequested(sessionId, current.turnId, pending))
    }

    override suspend fun respondToApproval(requestId: String, decision: ApprovalDecision) {
        if (!(approvalsSupported && mode == TransportMode.WEBSOCKET_RPC)) {
            throw UnsupportedOperationException("Approvals are unavailable in HTTP/SSE mode")
        }
        pendingApprovals.remove(requestId)?.complete(decision)
    }

    override suspend fun respondToApproval(request: ApprovalRequest, decision: ApprovalDecision) {
        check(_activeTurn.value?.pendingApproval === request) { "Approval is no longer pending" }
        respondToApproval(request.requestId, decision)
    }

    override suspend fun cancelTurn(sessionId: String) {
        turnJob?.cancel()
        pendingApprovals.clear()
        val current = _activeTurn.value
        if (current != null && current.sessionId == sessionId) {
            _activeTurn.value = current.copy(phase = TurnPhase.CANCELLED, pendingApproval = null)
        }
        _events.emit(TurnEvent.TurnFailed(sessionId, current?.turnId, "Cancelled by user", cancelled = true))
    }

    private suspend fun runScript(sessionId: String, turnId: String, prompt: String, model: String?) {
        val readOnlyDemo = prompt.equals("Demo read-only approval", ignoreCase = true)
        val actionable = approvalsSupported && mode == TransportMode.WEBSOCKET_RPC && !readOnlyDemo
        emit(TurnEvent.TurnStarted(sessionId, turnId))
        delay(stepDelayMs)
        emit(TurnEvent.Commentary(sessionId, turnId, "Inspecting cluster status and recent telemetry"))
        delay(stepDelayMs)
        emit(TurnEvent.ToolStarted(sessionId, turnId, "call-1", "web_search", "service health probes"))
        delay(stepDelayMs)
        emit(TurnEvent.ToolFinished(sessionId, turnId, "call-1", "web_search", true, "3 healthy nodes"))
        delay(stepDelayMs)

        if (prompt.equals("Demo failure", ignoreCase = true)) {
            emit(TurnEvent.TurnFailed(sessionId, turnId, "Demo gateway could not finish the check"))
            return
        }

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
            delay(stepDelayMs * if (readOnlyDemo) 20 else 2)
            null
        }
        emit(TurnEvent.ApprovalResolved(sessionId, turnId, request.requestId, decision))

        val modelNote = model?.let { " (using $it)" }.orEmpty()
        val answer = if (decision == ApprovalDecision.DECLINE) {
            "Skipped the terminal check as requested$modelNote. Prior cached telemetry showed all services green."
        } else {
            emit(TurnEvent.ToolStarted(sessionId, turnId, "call-2", "terminal", request.summary))
            delay(stepDelayMs)
            emit(TurnEvent.ToolFinished(sessionId, turnId, "call-2", "terminal", true, "6 containers"))
            delay(stepDelayMs / 2)
            """
            ### Cluster health summary$modelNote

            All **six containers** are healthy and NAS pool usage is **61%** with no pending alerts.

            - **Compute:** 3 healthy nodes (`nas.local`)
            - **Storage:** `7.3 TB / 12 TB` used
            - **Reference:** [homelab dashboard](https://hermes.example.com/homelab)

            ```sh
            docker ps --filter status=running --format "{{.Names}}: {{.Status}}"
            ```
            """.trimIndent()
        }

        for (piece in answer.chunkedByWords(3)) {
            emit(TurnEvent.TextDelta(sessionId, turnId, piece))
            delay(stepDelayMs / 4)
        }
        transcripts.compute(sessionId) { _, prev ->
            prev.orEmpty() + listOf(TranscriptMessage(USER, prompt), TranscriptMessage(HERMES, answer))
        }
        val idx = sessions.indexOfFirst { it.id == sessionId }
        if (idx >= 0) {
            sessions[idx] = sessions[idx].copy(updatedAtEpochMs = clock(), preview = answer.take(80))
        }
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
            is TurnEvent.TurnFailed -> base.copy(
                phase = if (event.cancelled) TurnPhase.CANCELLED else TurnPhase.FAILED,
                error = event.message,
                pendingApproval = null,
            )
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
