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
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.WebSocket
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class SkillOperationsTransportTest {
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

    private fun skillRequests() = gateway.log.filter { it["method"]?.jsonPrimitive?.contentOrNull == "skills.manage" }

    private fun answer(result: () -> String) {
        gateway.rpcHandlers["skills.manage"] = { ws, frame -> gateway.reply(ws, frame, result()) }
    }

    private fun refuse(code: Int, reason: String) {
        gateway.rpcHandlers["skills.manage"] = { ws, frame ->
            ws.send(
                """{"jsonrpc":"2.0","id":${frame["id"]},"error":{"code":$code,"message":"$reason","data":{"reason":"$reason"}}}""",
            )
        }
    }

    private fun fixtureResult(): String {
        val stream = checkNotNull(javaClass.getResourceAsStream("/contract/v1/rpc/skills.manage.list.json"))
        val root = stream.bufferedReader().use { Json.parseToJsonElement(it.readText()) as JsonObject }
        return root.getValue("result").toString()
    }

    private fun connect() = runBlocking {
        gateway.describeCapabilities = listOf("skills.manage.list")
        client.connect(config()).getOrThrow()
    }

    @Test
    fun listsSkillsByCategoryAndSendsOnlyTheListAction() = runBlocking {
        answer { fixtureResult() }
        assertTrue(connect().features.has(GatewayFeature.SKILLS_LIST))

        assertEquals(
            listOf(
                GatewaySkill("meeting-notes", "general"),
                GatewaySkill("release-notes", "writing"),
                GatewaySkill("changelog", "writing"),
            ),
            (client.listSkills() as GatewayOpResult.Ok).value,
        )
        // No profile, query or paging: the connection's sign-in picks the profile.
        assertEquals(JsonObject(mapOf("action" to JsonPrimitive("list"))), skillRequests().single()["params"])
    }

    @Test
    fun anEmptyGatewayListsNothing() = runBlocking {
        answer { """{"skills":{}}""" }
        connect()
        assertEquals(GatewayOpResult.Ok(emptyList<GatewaySkill>()), client.listSkills())
    }

    /** Neither a bare method name, another action nor another optional feature grants listing. */
    @Test
    fun withoutItsOwnCapabilityListingIsUnavailableAndNothingIsSent() = runBlocking {
        gateway.describeCapabilities =
            listOf("event-replay-v1", "skills.manage", "skills.manage.install", "cron.manage.list", "file.attach")
        val connected = client.connect(config()).getOrThrow()
        assertFalse(connected.features.has(GatewayFeature.SKILLS_LIST))
        assertEquals(GatewayOpResult.Unavailable, client.listSkills())
        assertTrue(skillRequests().isEmpty())
    }

    @Test
    fun theListCapabilityGrantsNothingElse() {
        val features = connect().features
        assertFalse(features.has(GatewayFeature.ROUTINES_LIST))
        assertFalse(features.has(GatewayFeature.FILE_ATTACH))
        assertFalse(features.has(GatewayFeature.PROJECTS_LIST))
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
        assertEquals(GatewayOpResult.Unavailable, http.listSkills())
        assertEquals(0, gateway.requestCountExcludingStatus)
        http.close()
    }

    @Test
    fun refusalsAreTypedAndFailureTextIsRedacted() = runBlocking {
        connect()
        refuse(-32601, "method_not_found")
        assertEquals(GatewayOpResult.Unavailable, client.listSkills())
        refuse(4003, "permission_denied")
        assertEquals(GatewayOpResult.Denied, client.listSkills())
        refuse(4001, "invalid_params")
        assertEquals(GatewayOpResult.Malformed, client.listSkills())
        refuse(5024, "scan failed for Bearer fixture-token-123")
        val failure = client.listSkills() as GatewayOpResult.Failed
        assertFalse(failure.redactedMessage.contains("fixture-token-123"))
    }

    @Test
    fun malformedListsAreRejected() = runBlocking {
        connect()
        listOf(
            """[]""",
            """{}""",
            """{"skills":null}""",
            """{"skills":[]}""",
            """{"skills":{"general":"notes"}}""",
            """{"skills":{"general":[1]}}""",
            """{"skills":{"general":[null]}}""",
            """{"skills":{"general":[{"name":"notes"}]}}""",
            """{"skills":{"general":["  "]}}""",
        ).forEach { body ->
            answer { body }
            assertEquals(body, GatewayOpResult.Malformed, client.listSkills())
        }
    }

    /** A line break, a bidirectional override or an essay has no place in a prompt draft. */
    @Test
    fun namesThatCouldHideDraftTextAreLeftOut() = runBlocking {
        val long = "n".repeat(201)
        answer { """{"skills":{"general":["two\nlines","over\u202eride","sep\u2028arated","$long","kept","kept"]}}""" }
        connect()
        assertEquals(GatewayOpResult.Ok(listOf(GatewaySkill("kept", "general"))), client.listSkills())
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
            gateway.describeCapabilities = listOf("skills.manage.list")
            gateway.rpcHandlers["skills.manage"] = { _, _ -> }
            quick.connect(config()).getOrThrow()
            val failure = quick.listSkills() as GatewayOpResult.Failed
            assertFalse(failure.rejected)
            assertTrue(failure.redactedMessage, failure.redactedMessage.contains("timed out"))
        } finally {
            quick.disconnect()
        }
    }

    @Test
    fun disconnectingFailsAWaitingListAndLaterCalls() = runBlocking {
        val asked = CompletableDeferred<Unit>()
        gateway.rpcHandlers["skills.manage"] = { _, _ -> asked.complete(Unit) }
        connect()
        val waiting = async { client.listSkills() }
        withTimeout(5_000) { asked.await() }
        client.disconnect()
        assertTrue(withTimeout(5_000) { waiting.await() } is GatewayOpResult.Failed)
        assertTrue(client.listSkills() is GatewayOpResult.Failed)
    }

    /** An answer to a cancelled read must not complete the next one. */
    @Test
    fun aLateAnswerToACancelledListIsDropped() = runBlocking {
        val first = CompletableDeferred<Pair<WebSocket, JsonObject>>()
        gateway.rpcHandlers["skills.manage"] = { ws, frame -> first.complete(ws to frame) }
        connect()
        val cancelled = async { client.listSkills() }
        val (socket, frame) = withTimeout(5_000) { first.await() }
        cancelled.cancelAndJoin()
        gateway.rpcHandlers["skills.manage"] = { ws, next ->
            gateway.reply(socket, frame, """{"skills":{"general":["stale"]}}""")
            gateway.reply(ws, next, """{"skills":{"general":["fresh"]}}""")
        }
        assertEquals(GatewayOpResult.Ok(listOf(GatewaySkill("fresh", "general"))), client.listSkills())
    }
}
