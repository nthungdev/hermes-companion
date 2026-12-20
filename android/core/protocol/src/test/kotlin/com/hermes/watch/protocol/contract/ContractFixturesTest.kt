package com.hermes.watch.protocol.contract

import com.hermes.watch.protocol.FakeGateway
import com.hermes.watch.protocol.GatewayConfig
import com.hermes.watch.protocol.GatewayHost
import com.hermes.watch.protocol.GatewayRoute
import com.hermes.watch.protocol.GatewayRoutes
import com.hermes.watch.protocol.RouteAuth
import com.hermes.watch.protocol.SessionTranscript
import com.hermes.watch.protocol.TestClient
import com.hermes.watch.protocol.ToolStatus
import com.hermes.watch.protocol.TranscriptMessage
import com.hermes.watch.protocol.TransportMode
import com.hermes.watch.protocol.TurnEvent
import com.hermes.watch.protocol.TurnPhase
import com.hermes.watch.protocol.awaitFirst
import com.hermes.watch.protocol.dto.TicketResponse
import com.hermes.watch.protocol.gateway.v1.V1Names
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.mockwebserver.MockResponse
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File

/**
 * Checks the recorded 1.0.3 contract in `contract/v1/` against itself and against
 * the app: every fixture matches the pinned OpenRPC schema, every route the app calls has a fixture
 * from upstream source, and the HTTP fixtures decode through the HTTP transport.
 *
 * What the WebSocket dialect makes of the RPC fixtures is in `V1DialectContractTest` and
 * `V1TurnFixturesTest`.
 */
class ContractFixturesTest {
    private val contract = ContractFixtures("v1")

    @Test
    fun pinnedContractIsHermes103() {
        val source = contract.pinned["source"]!!.jsonObject
        assertEquals("NousResearch/hermes-agent", source["repo"]!!.jsonPrimitive.content)
        assertEquals("v1.0.3", source["tag"]!!.jsonPrimitive.content)
        assertEquals("0d1146454c1f98757ec420f14ab480c29dc8367e", source["commit"]!!.jsonPrimitive.content)
        assertEquals("1", contract.pinned["info"]!!.jsonObject["version"]!!.jsonPrimitive.content)
        // The contract's counts match the endpoint reference: 268 methods, 59 canonical, 21 requests, 80 notifications.
        assertEquals(268, contract.names("methods").size)
        assertEquals(59, contract.names("x-canonical-methods").size)
        assertEquals(21, contract.names("x-server-requests").size)
        assertEquals(80, contract.names("x-notifications").size)
    }

    @Test
    fun everyWatchedAppNameHasAFixture() {
        val watched = contract.pinned["watched"]!!.jsonObject
        val appNames = watched.filterValues { it.jsonObject["app"]!!.jsonPrimitive.content == "true" }.keys
        assertEquals(9, appNames.size)
        val covered = appNames.filter { key -> "rpc/${key.substringAfter('/')}.json" in ContractFixtures.RPC_FILES }
        assertEquals(appNames, covered.toSet())
    }

    @Test
    fun singleFrameFixturesMatchThePinnedSchemas() {
        val violations = ContractFixtures.RPC_FILES.flatMap { file ->
            val name = file.removePrefix("rpc/").removeSuffix(".json")
            check(contract.json(file).jsonObject, responseKey = methodKey(name)).map { "$file: $it" }
        }
        assertEquals(emptyList<String>(), violations)
    }

    @Test
    fun recordedTurnsMatchThePinnedSchemas() {
        // Responses in a turn recording are matched to their method by id.
        val responses = mapOf("id7" to "method/session.interrupt")
        val violations = ContractFixtures.TURN_FILES.flatMap { file ->
            contract.frames(file).flatMapIndexed { line, frame ->
                val key = frame["id"]?.jsonPrimitive?.content?.let(responses::get)
                check(frame, responseKey = key).map { "$file:${line + 1}: $it" }
            }
        }
        assertEquals(emptyList<String>(), violations)
    }

    @Test
    fun replayedEventsAndOpenRequestsMatchThePinnedSchemas() {
        val result = contract.json("rpc/session.events.since.json").jsonObject["result"]!!.jsonObject
        val violations = result["events"]!!.jsonArray.flatMap { event ->
            val e = event.jsonObject
            SchemaCheck.violations(contract.schema("notification/${e.str("type")}", "params"), e["payload"]!!)
        } + result["open_requests"]!!.jsonArray.flatMap { request ->
            val r = request.jsonObject
            SchemaCheck.violations(contract.schema("server_request/${r.str("method")}", "params"), r["params"]!!)
        }
        assertEquals(emptyList<String>(), violations)
    }

    /** The checker itself rejects what the contract forbids, so a clean run above means something. */
    @Test
    fun schemaCheckRejectsContractViolations() {
        val schema = contract.schema("method/session.interrupt", "params")
        assertEquals(emptyList<String>(), SchemaCheck.violations(schema, json("""{"session_id":"s"}""")))
        assertEquals(listOf("$.session_id is required"), SchemaCheck.violations(schema, json("{}")))
        assertEquals(listOf("$.turn_id is not allowed"), SchemaCheck.violations(schema, json("""{"session_id":"s","turn_id":"t"}""")))
        assertEquals(listOf("$.session_id is not string"), SchemaCheck.violations(schema, json("""{"session_id":3}""")))
        val result = contract.schema("server_request/approval", "result")
        assertTrue(SchemaCheck.violations(result, json("""{"choice":"allow_once"}""")).single().contains("not one of"))
    }

    @Test
    fun schemaCheckNeverPassesASchemaItCannotRead() {
        val any = json("""{"a":1}""")
        assertEquals(emptyList<String>(), SchemaCheck.violations(json("true"), any))
        assertEquals(listOf("$ is not allowed"), SchemaCheck.violations(json("false"), any))
        assertEquals(
            listOf("$ schema uses unsupported keyword \$ref"),
            SchemaCheck.violations(json("""{"${'$'}ref":"#/components/schemas/X"}"""), any),
        )
        assertEquals(
            listOf("$ schema uses unsupported type decimal", "$ is not decimal"),
            SchemaCheck.violations(json("""{"type":"decimal"}"""), json("1")),
        )
        assertEquals(emptyList<String>(), SchemaCheck.violations(json("""{"type":"integer"}"""), json("1.0")))
        assertEquals(listOf("$ is not integer"), SchemaCheck.violations(json("""{"type":"integer"}"""), json("1.5")))
    }

    /** Every event and server request the `v1` dialect reads is a 1.0.3 name. */
    @Test
    fun v1DialectNamesAreAllInThe103Contract() {
        val notifications = listOf(
            V1Names.GATEWAY_READY, V1Names.APPROVAL_CANCELLED, V1Names.REQUEST_CANCEL, V1Names.MESSAGE_START,
            V1Names.MESSAGE_INTERIM, V1Names.MESSAGE_DELTA, V1Names.MESSAGE_COMPLETE, V1Names.STATUS_UPDATE,
            V1Names.TOOL_START, V1Names.TOOL_COMPLETE, V1Names.ERROR,
        )
        assertEquals(emptyList<String>(), notifications.filterNot { it in contract.names("x-notifications") })
        assertTrue(V1Names.APPROVAL in contract.names("x-server-requests"))
    }

    @Test
    fun everyRouteTheAppCallsHasAnUpstreamSourceAndFixture() {
        val manifest = contract.json("http/routes.json").jsonObject["routes"]!!.jsonArray.map { it.jsonObject }
        assertEquals(10, manifest.size)
        val table = mapOf(
            "WS_TICKET" to GatewayRoutes.WS_TICKET,
            "WEBSOCKET" to GatewayRoutes.WEBSOCKET,
            "HEALTH" to GatewayRoutes.HEALTH,
            "MODELS" to GatewayRoutes.MODELS,
            "SESSIONS_LIST" to GatewayRoutes.SESSIONS_LIST,
            "SESSIONS_CREATE" to GatewayRoutes.SESSIONS_CREATE,
            "DASHBOARD_SESSION_MESSAGES" to GatewayRoutes.DASHBOARD_SESSION_MESSAGES,
            "SESSION_MESSAGES" to GatewayRoutes.SESSION_MESSAGES,
            "SESSION_CHAT_STREAM" to GatewayRoutes.SESSION_CHAT_STREAM,
            "CHAT_COMPLETIONS" to GatewayRoutes.CHAT_COMPLETIONS,
        )
        assertEquals(table.keys, manifest.map { it.str("route") }.toSet())
        manifest.forEach { entry ->
            val expected = GatewayRoute(
                entry.str("method"), entry.str("path"), GatewayHost.valueOf(entry.str("host")), RouteAuth.valueOf(entry.str("auth")),
            )
            assertEquals(entry.str("route"), table.getValue(entry.str("route")), expected)
            assertTrue(entry.str("source"), Regex("[a-z_/]+\\.py:\\d+").matches(entry.str("source")))
            entry["fixtures"]!!.jsonArray.forEach { contract.text("http/" + it.jsonPrimitive.content) }
        }
    }

    @Test
    fun wsTicketFixtureDecodes() {
        val ticket = Json { ignoreUnknownKeys = true }.decodeFromString(TicketResponse.serializer(), contract.text("http/ws-ticket.json"))
        assertEquals("ticket-fixture-0001", ticket.ticket)
    }

    /** Fixtures are written by hand from source: keep tokens, keys and real hostnames out of them. */
    @Test
    fun fixturesHoldNoSecretsOrHostnames() {
        val dir = generateSequence(File("").absoluteFile) { it.parentFile }
            .first { File(it, "settings.gradle.kts").exists() }
            .resolve("../contract")
        check(dir.isDirectory) { "Missing contract fixtures at $dir" }
        val forbidden = listOf(
            Regex("https?://"), Regex("\\beyJ[A-Za-z0-9_-]{10,}"), Regex("\\bsk-[A-Za-z0-9]{8,}"),
            Regex("(?i)bearer\\s+[A-Za-z0-9._-]{8,}"),
            // Email addresses and host names on public or tailnet suffixes.
            Regex("(?i)@[a-z0-9-]+\\.[a-z]{2,}"),
            Regex("(?i)\\b[a-z0-9-]+\\.(com|net|org|io|dev|app|cloud|ts\\.net)\\b"),
        )
        // openrpc-pinned.json is generated from upstream by openrpc.py, so only hand-written fixtures are scanned.
        val handWritten = dir.walkTopDown().filter { it.isFile && it.name != "README.md" && it.name != "openrpc-pinned.json" }
        val hits = handWritten.flatMap { file ->
            val text = file.readText()
            forbidden.filter { it.containsMatchIn(text) }.map { "${file.relativeTo(dir)}: $it" }
        }.toList()
        assertEquals(emptyList<String>(), hits)
    }

    /** Validates a frame: an event envelope, a server request, or a response to [responseKey]. */
    private fun check(frame: JsonObject, responseKey: String?): List<String> {
        val params = frame["params"]?.jsonObject
        return when {
            frame["method"]?.jsonPrimitive?.content == "event" -> {
                val type = params!!.str("type")
                val envelope = setOf("type", "session_id", "seq", "payload")
                val key = "notification/$type"
                // Events the app does not read (session.info, thinking.delta, agent.step) only need the envelope.
                (params.keys - envelope).map { "event envelope has unexpected $it" } +
                    if (key in contract.pinned["watched"]!!.jsonObject) {
                        SchemaCheck.violations(contract.schema(key, "params"), params["payload"] ?: JsonObject(emptyMap()))
                    } else {
                        emptyList()
                    }
            }
            frame["method"] != null && frame["id"] != null ->
                SchemaCheck.violations(contract.schema("server_request/${frame.str("method")}", "params"), params!!)
            frame["result"] != null ->
                SchemaCheck.violations(contract.schema(responseKey ?: error("No method for $frame"), "result"), frame["result"]!!)
            else -> listOf("not an event, server request or response")
        }
    }

    /** Fixture file name to its watched contract key, for response fixtures. */
    private fun methodKey(name: String): String? = when (name) {
        "runtime.describe" -> "canonical/$name"
        "gateway.ready", "approval.cancelled", "approval" -> null
        else -> "method/$name"
    }

    private fun json(text: String): JsonElement = Json.parseToJsonElement(text)

    private fun JsonObject.str(key: String): String = this[key]!!.jsonPrimitive.content
}

/** The HTTP fixtures, served by a fake gateway and read by the real HTTP transport. */
class HttpContractFixturesTest {
    private val contract = ContractFixtures("v1")
    private lateinit var gateway: FakeGateway
    private lateinit var test: TestClient
    private val client get() = test.client

    @Before
    fun setUp() {
        gateway = FakeGateway()
        gateway.upgradeStatus = 404
        gateway.routes["GET /health"] = { MockResponse().setBody(contract.text("http/health.json")) }
        gateway.routes["GET /v1/models"] = { MockResponse().setBody(contract.text("http/models.json")) }
        gateway.routes["GET /api/sessions"] = { MockResponse().setBody(contract.text("http/sessions-list.json")) }
        gateway.routes["GET /api/sessions/sess-fixture-1/messages"] = {
            MockResponse().setBody(contract.text("http/session-messages.json"))
        }
        test = TestClient()
    }

    @After
    fun tearDown() {
        runBlocking { client.disconnect() }
        test.scope.cancel()
        gateway.shutdown()
    }

    private fun config() = GatewayConfig(baseUrl = gateway.baseUrl, token = "fixture-key")

    private fun sse(file: String) = MockResponse()
        .setHeader("Content-Type", "text/event-stream")
        .setBody(contract.text(file))

    @Test
    fun connectListAndTranscriptDecodeFromFixtures() = runBlocking {
        val connected = client.connect(config()).getOrThrow()
        assertEquals(TransportMode.HTTP_SSE, connected.mode)
        assertEquals("1.0.3", connected.runtime.serverVersion)
        assertEquals(listOf("hermes-agent", "fast"), connected.runtime.models)

        val sessions = client.listSessions(50)
        assertEquals(listOf("sess-fixture-1", "sess-fixture-2"), sessions.map { it.id })
        assertEquals("Calendar", sessions.first().title)
        assertEquals("What is on my calendar today?", sessions.first().preview)
        // 1.0.3 sends `last_active`, which the app does not read yet, so the list shows no time.
        assertNull(sessions.first().updatedAtEpochMs)

        assertEquals(
            SessionTranscript.Available(
                listOf(
                    TranscriptMessage(TranscriptMessage.Speaker.USER, "What is on my calendar today?"),
                    TranscriptMessage(TranscriptMessage.Speaker.HERMES, "You have two meetings."),
                ),
                hasOlderMessages = false,
            ),
            client.getTranscript("sess-fixture-1"),
        )
    }

    @Test
    fun sessionChatStreamDecodesIntoTurnEvents() = runBlocking {
        gateway.routes["POST /api/sessions"] = { MockResponse().setResponseCode(201).setBody(contract.text("http/sessions-create-201.json")) }
        gateway.routes["POST /api/sessions/watch-id1/chat/stream"] = { sse("http/session-chat-stream.sse") }
        client.connect(config()).getOrThrow()

        val approval = async(start = CoroutineStart.UNDISPATCHED) {
            withTimeout(5_000) { client.events.filterIsInstance<TurnEvent.ApprovalRequested>().first() }
        }
        val commentary = async(start = CoroutineStart.UNDISPATCHED) {
            withTimeout(5_000) { client.events.filterIsInstance<TurnEvent.Commentary>().first() }
        }
        val sessionId = client.createSession("From the watch")
        client.submitPrompt(sessionId, "What is on my calendar today?")

        val done = client.activeTurn.awaitFirst { it?.phase == TurnPhase.COMPLETED }!!
        assertEquals("You have two meetings: standup and a review.", done.text)
        assertEquals(
            listOf(ToolStatus("calendar_list", "calendar_list", "2 events", ToolStatus.State.SUCCEEDED)),
            done.tools,
        )
        assertEquals("Let me check your calendar.", commentary.await().text)
        val request = approval.await().request
        assertEquals("rm -rf build/", request.summary)
        assertFalse(request.actionable)
    }

    @Test
    fun existingSessionAndCompletionsFallbackDecodeFromFixtures() = runBlocking {
        // 409 means the session exists; the turn then streams from the session API.
        gateway.routes["POST /api/sessions"] = { MockResponse().setResponseCode(409).setBody(contract.text("http/sessions-create-409.json")) }
        gateway.routes["POST /api/sessions/watch-id1/chat/stream"] = { sse("http/session-chat-stream.sse") }
        client.connect(config()).getOrThrow()
        client.submitPrompt(client.createSession(null), "hi")
        assertEquals(TurnPhase.COMPLETED, client.activeTurn.awaitFirst { it?.phase == TurnPhase.COMPLETED }!!.phase)
    }

    @Test
    fun chatCompletionsStreamDecodes() = runBlocking {
        gateway.routes["POST /api/sessions"] = { MockResponse().setResponseCode(404) }
        gateway.routes["POST /v1/chat/completions"] = { sse("http/chat-completions.sse") }
        client.connect(config()).getOrThrow()
        client.submitPrompt(client.createSession(null), "What is on my calendar today?")
        val done = client.activeTurn.awaitFirst { it?.phase == TurnPhase.COMPLETED }!!
        assertEquals("Two meetings today.", done.text)
    }
}
