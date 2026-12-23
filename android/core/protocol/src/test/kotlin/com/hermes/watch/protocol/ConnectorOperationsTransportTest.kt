package com.hermes.watch.protocol

import com.hermes.watch.protocol.transport.HttpSseTransport
import com.hermes.watch.protocol.transport.TransportListener
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.WebSocket
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class ConnectorOperationsTransportTest {
    private lateinit var gateway: FakeGateway
    private lateinit var test: TestClient
    private val client get() = test.client

    @Before
    fun setUp() {
        gateway = FakeGateway()
        test = TestClient()
        gateway.serveStatus("1.0.3")
    }

    @After
    fun tearDown() {
        runBlocking { client.disconnect() }
        test.scope.cancel()
        gateway.shutdown()
    }

    private fun config() = GatewayConfig(baseUrl = gateway.baseUrl, token = "fixture-token-123")

    private fun methods() = gateway.log.mapNotNull { it["method"]?.jsonPrimitive?.contentOrNull }

    private fun connectorRequests() =
        gateway.log.filter { it["method"]?.jsonPrimitive?.contentOrNull == "connectors.list" }

    private fun answer(result: () -> String) {
        gateway.rpcHandlers["connectors.list"] = { ws, frame -> gateway.reply(ws, frame, result()) }
    }

    private fun refuse(code: Int, reason: String, message: String = reason) {
        gateway.rpcHandlers["connectors.list"] = { ws, frame ->
            ws.send(
                """{"jsonrpc":"2.0","id":${frame["id"]},"error":{"code":$code,"message":"$message","data":{"reason":"$reason"}}}""",
            )
        }
    }

    private fun fixtureResult(): String {
        val stream = checkNotNull(javaClass.getResourceAsStream("/contract/v1/rpc/connectors.list.json"))
        val root = stream.bufferedReader().use { Json.parseToJsonElement(it.readText()) as JsonObject }
        return root.getValue("result").toString()
    }

    private fun row(
        name: String = "gmail",
        enabled: String = "true",
        connected: String = "true",
        status: String = "null",
    ) = """{"connector":"$name","enabled":$enabled,"connected":$connected,"connection_status":$status,""" +
        """"status_reason":null,"gateway_disabled_tools":[]}"""

    private fun listed(vararg rows: String) = """{"available":true,"connectors":[${rows.joinToString(",")}]}"""

    private fun connect() = runBlocking {
        gateway.describeCapabilities = listOf("connectors.list")
        client.connect(config()).getOrThrow()
    }

    private fun ok(result: GatewayOpResult<SessionConnectorStatus>) = (result as GatewayOpResult.Ok).value

    @Test
    fun listsTheSessionsConnectorsWithASessionOwnerOnly() = runBlocking {
        answer { fixtureResult() }
        assertTrue(connect().features.has(GatewayFeature.CONNECTORS_LIST))

        val value = ok(client.listConnectors("sess-1"))
        assertTrue(value.available)
        assertEquals(
            listOf(
                GatewayConnector("gmail", ConnectorStatus.CONNECTED),
                GatewayConnector("google-calendar", ConnectorStatus.EXPIRED),
                GatewayConnector("notion", ConnectorStatus.NOT_CONNECTED),
            ),
            value.connectors,
        )
        ok(client.listConnectors("sess-2"))
        // A session owner and nothing else: no account owner, no profile.
        assertEquals(
            listOf("sess-1", "sess-2").map { Json.parseToJsonElement("""{"owner":{"type":"session","session_id":"$it"}}""") },
            connectorRequests().map { it["params"] },
        )
        assertFalse(methods().any { it.startsWith("connectors.") && it != "connectors.list" })
        assertFalse(methods().any { it == "connection.respond" })
    }

    /** The reason and tool names can name an account or a link, so the model has no field for them. */
    @Test
    fun freeTextFromTheRowIsNotKept() = runBlocking {
        answer {
            """{"available":true,"connectors":[{"connector":"gmail","enabled":true,"connected":true,""" +
                """"connection_status":"active","status_reason":"signed in as person@example.com",""" +
                """"gateway_disabled_tools":["https://private.example.com/tool"]}]}"""
        }
        connect()
        assertFalse(ok(client.listConnectors("sess-1")).toString().contains("example.com"))
    }

    @Test
    fun eachStateComesFromEnabledConnectedAndTheAccountStatus() = runBlocking {
        answer {
            listed(
                row("a", status = "null"),
                row("b", connected = "false", status = "\"active\""),
                row("c", connected = "false", status = "\"pending\""),
                row("d", status = "\"expired\""),
                row("e", connected = "false", status = "\"failed\""),
                row("f", connected = "false", status = "\"revoked\""),
                row("g", connected = "false", status = "\"inactive\""),
                row("h", enabled = "false", status = "\"active\""),
                row("i", status = "\"something-new\""),
            )
        }
        connect()
        assertEquals(
            listOf(
                ConnectorStatus.CONNECTED,
                ConnectorStatus.NOT_CONNECTED,
                ConnectorStatus.PENDING,
                ConnectorStatus.EXPIRED,
                ConnectorStatus.FAILED,
                ConnectorStatus.NOT_CONNECTED,
                ConnectorStatus.NOT_CONNECTED,
                ConnectorStatus.TURNED_OFF,
                ConnectorStatus.UNKNOWN,
            ),
            ok(client.listConnectors("sess-1")).connectors.map { it.status },
        )
    }

    @Test
    fun aSessionWithoutConnectorToolsAndAnEmptyListAreDistinct() = runBlocking {
        connect()
        answer { """{"available":false,"connectors":[]}""" }
        assertEquals(SessionConnectorStatus(false, emptyList()), ok(client.listConnectors("sess-1")))
        answer { listed() }
        assertEquals(SessionConnectorStatus(true, emptyList()), ok(client.listConnectors("sess-1")))
    }

    /** Only a slug is shown, so an address or a sentence in the name field never reaches the screen. */
    @Test
    fun namesThatAreNotSlugsAreLeftOutAndCounted() = runBlocking {
        val long = "n".repeat(65)
        answer {
            listed(
                row("person@example.com"), row("https://private.example.com"), row("Two Words"),
                row("over\u202eride"), row(long), row("Gmail"), row("google.calendar"), row("kept"), row("kept"),
            )
        }
        connect()
        val result = ok(client.listConnectors("sess-1"))
        assertEquals(listOf("kept"), result.connectors.map { it.name })
        assertEquals(7, result.hidden)
        // A list of only such names is not an empty one.
        answer { listed(row("Gmail")) }
        assertEquals(SessionConnectorStatus(true, emptyList(), hidden = 1), ok(client.listConnectors("sess-1")))
    }

    /** Neither another connector method nor another optional feature grants the list. */
    @Test
    fun withoutItsOwnCapabilityTheListIsUnavailableAndNothingIsSent() = runBlocking {
        gateway.describeCapabilities =
            listOf("event-replay-v1", "connectors.connect", "connectors.catalog", "skills.manage.list", "file.attach")
        val connected = client.connect(config()).getOrThrow()
        assertFalse(connected.features.has(GatewayFeature.CONNECTORS_LIST))
        assertEquals(GatewayOpResult.Unavailable, client.listConnectors("sess-1"))
        assertTrue(connectorRequests().isEmpty())
    }

    @Test
    fun theListCapabilityGrantsNothingElse() {
        val features = connect().features
        assertFalse(features.has(GatewayFeature.SKILLS_LIST))
        assertFalse(features.has(GatewayFeature.FILE_ATTACH))
        assertFalse(features.has(GatewayFeature.PROJECTS_LIST))
    }

    @Test
    fun aBlankSessionSendsNothing() = runBlocking {
        connect()
        assertTrue(client.listConnectors(" ") is GatewayOpResult.Failed)
        assertTrue(connectorRequests().isEmpty())
    }

    @Test
    fun httpTransportIsUnavailable() = runBlocking {
        val listener = object : TransportListener {
            override fun onEvent(event: TurnEvent) = Unit
            override fun onStateChanged(state: ConnectionState) = Unit
        }
        val http = HttpSseTransport(
            config = GatewayConfig(baseUrl = gateway.baseUrl, forceMode = TransportMode.HTTP_SSE),
            client = DefaultHermesGatewayClient.defaultHttpClient(),
            scope = test.scope,
            listener = listener,
        )
        assertEquals(GatewayOpResult.Unavailable, http.listConnectors("sess-1"))
        assertEquals(0, gateway.requestCountExcludingStatus)
        http.close()
    }

    @Test
    fun refusalsAreTypedAndCarryNoGatewayText() = runBlocking {
        connect()
        refuse(-32601, "method_not_found")
        assertEquals(GatewayOpResult.Unavailable, client.listConnectors("sess-1"))
        refuse(4003, "permission_denied")
        assertEquals(GatewayOpResult.Denied, client.listConnectors("sess-1"))
        refuse(4030, "FORBIDDEN_SCOPE")
        assertEquals(GatewayOpResult.Denied, client.listConnectors("sess-1"))
        refuse(4030, "ORG_ACCESS_DENIED")
        assertEquals(GatewayOpResult.Denied, client.listConnectors("sess-1"))
        refuse(4032, "NEEDS_NOUS_AUTH")
        assertEquals(GatewayOpResult.Denied, client.listConnectors("sess-1"))
        refuse(4000, "INVALID_PARAMS")
        assertEquals(GatewayOpResult.Malformed, client.listConnectors("sess-1"))

        for ((code, reason) in listOf(4001 to "NOT_OWNER", 5033 to "UNSUPPORTED_RUNTIME", 5034 to "CONNECTOR_REQUEST_FAILED")) {
            refuse(code, reason, "failed for person@example.com at https://private.example.com/link")
            val failure = client.listConnectors("sess-1") as GatewayOpResult.Failed
            assertEquals(reason, "Couldn't load connectors", failure.redactedMessage)
        }
    }

    @Test
    fun malformedResultsAreRejected() = runBlocking {
        connect()
        listOf(
            """[]""",
            """{}""",
            """{"available":true}""",
            """{"connectors":[]}""",
            """{"available":"true","connectors":[]}""",
            """{"available":true,"connectors":{}}""",
            listed("\"gmail\""),
            listed(row(name = " ")),
            listed(row(enabled = "\"true\"")),
            listed(row(connected = "null")),
            listed(row(status = "7")),
            listed("""{"connector":"gmail","enabled":true,"connected":true}"""),
        ).forEach { body ->
            answer { body }
            assertEquals(body, GatewayOpResult.Malformed, client.listConnectors("sess-1"))
        }
    }

    @Test
    fun aMissingAnswerTimesOutAsAFailure() = runBlocking {
        val quick = DefaultHermesGatewayClient(
            httpClient = testHttpClient(),
            scope = test.scope,
            clock = { 1_000L },
            timings = testTimings.copy(requestTimeoutMs = 200),
            idGenerator = { "quick" },
        )
        try {
            gateway.describeCapabilities = listOf("connectors.list")
            gateway.rpcHandlers["connectors.list"] = { _, _ -> }
            quick.connect(config()).getOrThrow()
            val failure = quick.listConnectors("sess-1") as GatewayOpResult.Failed
            assertFalse(failure.rejected)
        } finally {
            quick.disconnect()
        }
    }

    @Test
    fun disconnectingFailsAWaitingListAndLaterCalls() = runBlocking {
        val asked = CompletableDeferred<Unit>()
        gateway.rpcHandlers["connectors.list"] = { _, _ -> asked.complete(Unit) }
        connect()
        val waiting = async { client.listConnectors("sess-1") }
        withTimeout(5_000) { asked.await() }
        client.disconnect()
        assertTrue(withTimeout(5_000) { waiting.await() } is GatewayOpResult.Failed)
        assertTrue(client.listConnectors("sess-1") is GatewayOpResult.Failed)
    }

    /** An answer to a cancelled read must not complete the next session's. */
    @Test
    fun aLateAnswerToACancelledListIsDropped() = runBlocking {
        val first = CompletableDeferred<Pair<WebSocket, JsonObject>>()
        gateway.rpcHandlers["connectors.list"] = { ws, frame -> first.complete(ws to frame) }
        connect()
        val cancelled = async { client.listConnectors("sess-1") }
        val (socket, frame) = withTimeout(5_000) { first.await() }
        cancelled.cancelAndJoin()
        gateway.rpcHandlers["connectors.list"] = { ws, next ->
            gateway.reply(socket, frame, listed(row("stale")))
            gateway.reply(ws, next, listed(row("fresh")))
        }
        assertEquals(listOf("fresh"), ok(client.listConnectors("sess-2")).connectors.map { it.name })
    }
}
