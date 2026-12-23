package com.hermes.mobile.testing

import com.hermes.mobile.data.GatewayProfile
import com.hermes.watch.protocol.ConnectionState
import com.hermes.watch.protocol.GatewayConfig
import com.hermes.watch.protocol.GatewayFeatures
import com.hermes.watch.protocol.GatewayOpResult
import com.hermes.watch.protocol.GatewayRoutine
import com.hermes.watch.protocol.HermesGatewayClient
import com.hermes.watch.protocol.RoutineStatus
import com.hermes.watch.protocol.RuntimeInfo
import com.hermes.watch.protocol.TransportMode
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext

val routineProfiles = listOf(
    GatewayProfile(id = "studio", name = "Studio", gatewayUrl = "https://studio.example.com"),
    GatewayProfile(id = "homelab", name = "Homelab", gatewayUrl = "https://home.example.com"),
)

val everyRoutineCapability = setOf("cron.manage.list", "cron.manage.pause", "cron.manage.resume", "cron.manage.remove")

val weeklyRecap = GatewayRoutine(
    "job-1", "Weekly recap", "0 17 * * 5", "2027-01-01T17:00:00+00:00", true, RoutineStatus.SCHEDULED,
)
val inboxCheck = GatewayRoutine("job-2", "Inbox check", "every 30m", null, false, RoutineStatus.PAUSED)

/** A gateway client whose routine support and answers a test controls. One job list per gateway URL. */
class FakeRoutineClient(
    private val base: HermesGatewayClient = FakeRawGatewayClient(),
) : HermesGatewayClient by base {
    @Volatile var capabilities: Set<String> = everyRoutineCapability
    @Volatile var mode = TransportMode.WEBSOCKET_RPC
    val jobs = mutableMapOf<String, List<GatewayRoutine>>(
        "https://studio.example.com" to listOf(weeklyRecap, inboxCheck),
        "https://home.example.com" to emptyList(),
    )
    /** "list", "pause job-1" and so on, in order. */
    val calls = CopyOnWriteArrayList<String>()
    /** Replaces every list answer when set. */
    @Volatile var listAnswer: GatewayOpResult<List<GatewayRoutine>>? = null
    /** Replaces every pause, resume and remove answer when set. */
    @Volatile var changeFailure: GatewayOpResult<Nothing>? = null
    /** Holds the next answers until completed, even after the caller gave up. */
    @Volatile var hold: CompletableDeferred<Unit>? = null

    private val state = MutableStateFlow<ConnectionState>(ConnectionState.Disconnected)
    override val connectionState: StateFlow<ConnectionState> = state
    private var url = ""

    override suspend fun connect(config: GatewayConfig): Result<ConnectionState.Connected> {
        url = config.baseUrl
        return Result.success(connected().also { state.value = it })
    }

    override suspend fun disconnect() {
        state.value = ConnectionState.Disconnected
    }

    fun emit(connection: ConnectionState) {
        state.value = connection
    }

    fun connected() = ConnectionState.Connected(
        mode = mode,
        runtime = RuntimeInfo(capabilities = capabilities),
        approvalsSupported = true,
        features = GatewayFeatures(capabilities = capabilities),
    )

    override suspend fun listRoutines(): GatewayOpResult<List<GatewayRoutine>> {
        calls += "list"
        val answer = listAnswer ?: GatewayOpResult.Ok(jobs[url].orEmpty())
        await()
        return answer
    }

    override suspend fun pauseRoutine(jobId: String) = toggle("pause", jobId, enabled = false)

    override suspend fun resumeRoutine(jobId: String) = toggle("resume", jobId, enabled = true)

    private suspend fun toggle(action: String, jobId: String, enabled: Boolean): GatewayOpResult<GatewayRoutine> {
        calls += "$action $jobId"
        val at = url
        await()
        changeFailure?.let { return it }
        val row = jobs.getValue(at).first { it.jobId == jobId }.copy(
            enabled = enabled,
            status = if (enabled) RoutineStatus.SCHEDULED else RoutineStatus.PAUSED,
        )
        jobs[at] = jobs.getValue(at).map { if (it.jobId == jobId) row else it }
        return GatewayOpResult.Ok(row)
    }

    override suspend fun removeRoutine(jobId: String): GatewayOpResult<Unit> {
        calls += "remove $jobId"
        val at = url
        await()
        changeFailure?.let { return it }
        jobs[at] = jobs.getValue(at).filterNot { it.jobId == jobId }
        return GatewayOpResult.Ok(Unit)
    }

    private suspend fun await() {
        val gate = hold ?: return
        withContext(NonCancellable) { gate.await() }
    }
}
