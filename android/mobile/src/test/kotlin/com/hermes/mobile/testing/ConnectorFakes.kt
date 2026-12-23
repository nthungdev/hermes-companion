package com.hermes.mobile.testing

import com.hermes.watch.protocol.ConnectionState
import com.hermes.watch.protocol.ConnectorStatus
import com.hermes.watch.protocol.GatewayConfig
import com.hermes.watch.protocol.GatewayConnector
import com.hermes.watch.protocol.GatewayFeatures
import com.hermes.watch.protocol.GatewayOpResult
import com.hermes.watch.protocol.HermesGatewayClient
import com.hermes.watch.protocol.RuntimeInfo
import com.hermes.watch.protocol.SessionConnectorStatus
import com.hermes.watch.protocol.TransportMode
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext

/** One connector in each state, in the order a gateway might send them. */
val mixedConnectors = listOf(
    GatewayConnector("notion", ConnectorStatus.NOT_CONNECTED),
    GatewayConnector("gmail", ConnectorStatus.CONNECTED),
    GatewayConnector("google-calendar", ConnectorStatus.EXPIRED),
    GatewayConnector("slack", ConnectorStatus.PENDING),
    GatewayConnector("github", ConnectorStatus.FAILED),
    GatewayConnector("linear", ConnectorStatus.TURNED_OFF),
    GatewayConnector("dropbox", ConnectorStatus.UNKNOWN),
)

/** A gateway client whose connector status a test controls. */
class FakeConnectorClient(
    private val base: HermesGatewayClient = FakeRawGatewayClient(),
) : HermesGatewayClient by base {
    @Volatile var capabilities: Set<String> = setOf("connectors.list")
    @Volatile var mode = TransportMode.WEBSOCKET_RPC
    @Volatile var connectors: List<GatewayConnector> = mixedConnectors
    /** The gateway URL and session of each list request. */
    val calls = CopyOnWriteArrayList<Pair<String, String>>()
    /** Replaces every answer when set. */
    @Volatile var answer: GatewayOpResult<SessionConnectorStatus>? = null
    /** Holds the next answers until completed, even after the caller gave up. */
    @Volatile var hold: CompletableDeferred<Unit>? = null
    /** Sessions created and prompts sent. Reading status must add neither. */
    val writes = CopyOnWriteArrayList<String>()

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

    override suspend fun createSession(title: String?): String {
        writes += "session"
        return "session-new"
    }

    override suspend fun submitPrompt(sessionId: String, text: String, model: String?): String {
        writes += "prompt"
        return "turn-1"
    }

    override suspend fun listConnectors(sessionId: String): GatewayOpResult<SessionConnectorStatus> {
        calls += url to sessionId
        val result = answer ?: GatewayOpResult.Ok(SessionConnectorStatus(true, connectors))
        hold?.let { gate -> withContext(NonCancellable) { gate.await() } }
        return result
    }
}
