package com.hermes.watch.protocol.transport

import com.hermes.watch.protocol.ApprovalDecision
import com.hermes.watch.protocol.ApprovalRequest
import com.hermes.watch.protocol.ConnectionState
import com.hermes.watch.protocol.RuntimeInfo
import com.hermes.watch.protocol.SessionSummary
import com.hermes.watch.protocol.SessionTranscript
import com.hermes.watch.protocol.TransportMode
import com.hermes.watch.protocol.TurnCursor
import com.hermes.watch.protocol.TurnEvent

/** Callbacks a transport uses to report events and state changes after [GatewayTransport.connect]. */
interface TransportListener {
    /** Called in arrival order from a single coroutine per transport. */
    fun onEvent(event: TurnEvent)

    /** A replay epoch changed. A null session ID resets cursors for the whole gateway. */
    fun onReplayCursorReset(sessionId: String?) = Unit

    /** Reconnecting, Connected (after a reconnect) or Failed. */
    fun onStateChanged(state: ConnectionState)
}

/** One way of talking to a Hermes gateway. [com.hermes.watch.protocol.DefaultHermesGatewayClient] picks one. */
interface GatewayTransport :
    com.hermes.watch.protocol.ProjectOperations,
    com.hermes.watch.protocol.RoutineOperations,
    com.hermes.watch.protocol.AttachmentOperations,
    com.hermes.watch.protocol.SkillOperations,
    com.hermes.watch.protocol.ConnectorOperations {
    val mode: TransportMode

    /** Opens the connection and completes the handshake. Throws [com.hermes.watch.protocol.GatewayException]. */
    suspend fun connect(): ConnectionState.Connected

    /** Ends only the current reconnect delay. A pending handshake or replay continues unchanged. */
    fun wakeReconnect() = Unit

    suspend fun close()

    suspend fun describeRuntime(): RuntimeInfo

    suspend fun listSessions(limit: Int): List<SessionSummary>

    suspend fun getTranscript(sessionId: String): SessionTranscript = SessionTranscript.Unavailable

    suspend fun createSession(title: String?): String

    suspend fun submitPrompt(sessionId: String, text: String, model: String?): String

    suspend fun submitPromptWithImages(
        sessionId: String,
        text: String,
        images: List<com.hermes.watch.protocol.StagedImage>,
        model: String?,
    ): String {
        if (images.isNotEmpty()) throw com.hermes.watch.protocol.GatewayException.NotSent("This connection cannot send images")
        return submitPrompt(sessionId, text, model)
    }

    suspend fun resumeSession(sessionId: String)

    suspend fun resumeTurn(sessionId: String, turnId: String, cursor: TurnCursor?): Boolean = false

    suspend fun respondToApproval(requestId: String, decision: ApprovalDecision)

    /** Answers only this delivered request instance, even if its ID is reused. */
    suspend fun respondToApproval(request: ApprovalRequest, decision: ApprovalDecision) {
        throw UnsupportedOperationException("Approvals bound to a request are unavailable")
    }

    suspend fun cancelTurn(sessionId: String)
}

/** Client identity sent in `client.capabilities`. */
data class ClientIdentity(
    val name: String = "hermes-watch",
    val platform: String = "wear-os",
    val version: String = "0.1.0",
)

/** Timing knobs. Tests shrink them; production uses the defaults. */
data class TransportTimings(
    val requestTimeoutMs: Long = 15_000,
    val handshakeTimeoutMs: Long = 10_000,
    /** An upload of several megabytes needs longer than an ordinary request. */
    val uploadTimeoutMs: Long = 120_000,
    val reconnectBaseDelayMs: Long = 1_000,
    val reconnectMaxDelayMs: Long = 30_000,
    val maxReconnectAttempts: Int = Int.MAX_VALUE,
) {
    /** Exponential backoff: base, 2x base, 4x base, ... capped at [reconnectMaxDelayMs]. */
    fun backoffDelay(attempt: Int): Long {
        val shift = (attempt - 1).coerceIn(0, 30)
        val raw = reconnectBaseDelayMs.toDouble() * (1L shl shift)
        return raw.coerceAtMost(reconnectMaxDelayMs.toDouble()).toLong()
    }
}

/** Memory caps that protect the watch from a misbehaving or hostile server. */
data class TransportLimits(
    /** Largest inbound WebSocket text frame, in UTF-8 bytes. Larger frames close the socket with 1009. */
    val maxInboundFrameBytes: Long = 1L shl 20,
    /** Frames queued for processing before the socket is closed with 1008. */
    val inboundQueueCapacity: Int = 1024,
    /** Sessions whose last `seq` is remembered for de-duplication (least recently used are dropped). */
    val maxTrackedSessions: Int = 32,
    /** Longest SSE line. */
    val maxSseLineBytes: Int = 1 shl 20,
    /** Largest SSE event payload. */
    val maxSseEventBytes: Int = 4 shl 20,
)
