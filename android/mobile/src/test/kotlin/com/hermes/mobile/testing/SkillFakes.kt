package com.hermes.mobile.testing

import com.hermes.watch.protocol.ConnectionState
import com.hermes.watch.protocol.GatewayConfig
import com.hermes.watch.protocol.GatewayFeatures
import com.hermes.watch.protocol.GatewayOpResult
import com.hermes.watch.protocol.GatewaySkill
import com.hermes.watch.protocol.HermesGatewayClient
import com.hermes.watch.protocol.RuntimeInfo
import com.hermes.watch.protocol.TransportMode
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext

val studioSkills = listOf(
    GatewaySkill("meeting-notes", "general"),
    GatewaySkill("release-notes", "writing"),
    GatewaySkill("changelog", "writing"),
)

/** A gateway client whose skill listing a test controls. One list per gateway URL. */
class FakeSkillClient(
    private val base: HermesGatewayClient = FakeRawGatewayClient(),
) : HermesGatewayClient by base {
    @Volatile var capabilities: Set<String> = setOf("skills.manage.list")
    @Volatile var mode = TransportMode.WEBSOCKET_RPC
    val skills = mutableMapOf(
        "https://studio.example.com" to studioSkills,
        "https://home.example.com" to listOf(GatewaySkill("backup-check", "homelab")),
    )
    /** The URL each list request went to. */
    val calls = CopyOnWriteArrayList<String>()
    /** Replaces every list answer when set. */
    @Volatile var answer: GatewayOpResult<List<GatewaySkill>>? = null
    /** Holds the next answers until completed, even after the caller gave up. */
    @Volatile var hold: CompletableDeferred<Unit>? = null
    /** Every prompt sent. Picking a skill must never add one. */
    val prompts = CopyOnWriteArrayList<String>()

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

    override suspend fun submitPrompt(sessionId: String, text: String, model: String?): String {
        prompts += text
        return "turn-1"
    }

    override suspend fun listSkills(): GatewayOpResult<List<GatewaySkill>> {
        calls += url
        val result = answer ?: GatewayOpResult.Ok(skills[url].orEmpty())
        hold?.let { gate -> withContext(NonCancellable) { gate.await() } }
        return result
    }
}
