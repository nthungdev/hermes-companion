package com.hermes.watch.protocol

import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.Json

class ProjectOperationsTransportTest {
    private lateinit var gateway: FakeGateway
    private lateinit var test: TestClient
    private val client get() = test.client

    @Before
    fun setUp() {
        gateway = FakeGateway()
        test = TestClient()
    }

    @After
    fun tearDown() {
        runBlocking { client.disconnect() }
        test.scope.cancel()
        gateway.shutdown()
    }

    private fun config() = GatewayConfig(baseUrl = gateway.baseUrl, token = "fixture-token-123")

    @Test
    fun ordinarySessionListsProjectsAndSessionsAndCreatesExplicitScopedSession() = runBlocking {
        gateway.serveStatus("1.0.3")
        gateway.describeCapabilities = listOf("projects.list", "projects.project_sessions", "session.create.scoped")
        gateway.rpcHandlers["projects.list"] = { ws, frame ->
            gateway.reply(ws, frame, fixtureResult("projects.list.json"))
        }
        gateway.rpcHandlers["projects.project_sessions"] = { ws, frame ->
            gateway.reply(ws, frame, fixtureResult("projects.project_sessions.json"))
        }
        gateway.rpcHandlers["session.create"] = { ws, frame ->
            gateway.reply(ws, frame, """{"session_id":"s-new"}""")
        }

        client.connect(config()).getOrThrow()
        assertEquals(GatewayOpResult.Ok(listOf(GatewayProject("project-demo", "Demo", "/workspace/demo"))), client.listProjects())
        assertEquals(GatewayOpResult.Malformed, client.projectSessions("  "))
        assertEquals(GatewayOpResult.Malformed, client.createScopedSession("project-demo", "/workspace/demo", false))
        assertEquals(
            GatewayOpResult.Ok(listOf(ProjectSession("session-demo", "Demo session", 1_800_000_000_000L, "Fixture preview"), ProjectSession("session-older", null, null, null))),
            client.projectSessions("project-demo"),
        )
        assertEquals(GatewayOpResult.Ok("s-new"), client.createScopedSession("project-demo", "/workspace/demo", true))
        val create = gateway.awaitMethod("session.create")
        val params = create["params"] as JsonObject
        assertEquals("project-demo", params["project_id"]?.jsonPrimitive?.contentOrNull)
        assertEquals("/workspace/demo", params["cwd"]?.jsonPrimitive?.contentOrNull)
        assertEquals("true", params["cwd_explicit"]?.jsonPrimitive?.contentOrNull)
        assertFalse(gateway.log.any { it["method"]?.jsonPrimitive?.contentOrNull == "projects.set_active" })
    }

    private fun fixtureResult(name: String): String {
        val resource = "/contract/v1/rpc/$name"
        val stream = checkNotNull(javaClass.getResourceAsStream(resource)) { "Missing fixture $resource" }
        val root = stream.bufferedReader().use { Json.parseToJsonElement(it.readText()) as JsonObject }
        return root.getValue("result").toString()
    }

    @Test
    fun authoritySessionMutatesWithRevisionAndRequestIdAndReturnsReceipts() = runBlocking {
        gateway.serveStatus("1.0.3")
        gateway.sessionAuthority = true
        gateway.describeCapabilities = listOf("session.mutate.rename", "session.mutate.archive")
        gateway.rpcHandlers["session.mutate"] = { ws, frame ->
            val params = frame["params"] as JsonObject
            val operation = params["operation"]!!.jsonPrimitive.content
            val payload = params["payload"] as JsonObject
            when (params["request_id"]?.jsonPrimitive?.contentOrNull) {
                "req-missing" -> gateway.reply(ws, frame, """{"session_id":"s1","operation":"$operation"}""")
                "req-malformed" -> gateway.reply(ws, frame, """{"session_id":"s1","operation":"$operation","revision":"9"}""")
                else -> {
                    val projection = if (operation == "rename") "\"title\":\"Renamed\"" else "\"archived\":${payload["archived"]}"
                    gateway.reply(ws, frame, """{"session_id":"s1","operation":"$operation","revision":9,$projection}""")
                }
            }
        }

        client.connect(config()).getOrThrow()
        assertEquals(
            GatewayMutationResult.Confirmed(SessionMutationReceipt("s1", 9L, title = "Renamed")),
            client.rename("s1", "Renamed", 8L, "req-rename"),
        )
        assertEquals(GatewayMutationResult.Malformed, client.rename("s1", "  ", 8L, "req-blank"))
        assertEquals(GatewayMutationResult.Malformed, client.rename("s1", "Renamed", 8L, "req-missing"))
        assertEquals(GatewayMutationResult.Malformed, client.rename("s1", "Renamed", 8L, "req-malformed"))
        assertEquals(
            GatewayMutationResult.Confirmed(SessionMutationReceipt("s1", 9L, archived = true)),
            client.setArchived("s1", true, 8L, "req-archive"),
        )
        assertEquals(GatewayMutationResult.Malformed, client.setArchived("s1", true, 8L, "req-missing"))
        assertEquals(
            GatewayMutationResult.Confirmed(SessionMutationReceipt("s1", 9L, archived = false)),
            client.setArchived("s1", false, 8L, "req-restore"),
        )
        assertEquals(GatewayMutationResult.Malformed, client.setArchived("s1", false, 8L, "req-malformed"))
        val mutations = gateway.log.filter { it["method"]?.jsonPrimitive?.contentOrNull == "session.mutate" }
        assertEquals(7, mutations.size)
        mutations.forEach { frame ->
            val params = frame["params"] as JsonObject
            assertEquals("s1", params["session_id"]?.jsonPrimitive?.contentOrNull)
            assertEquals("8", params["expected_revision"]?.jsonPrimitive?.contentOrNull)
            assertTrue(params["request_id"]?.jsonPrimitive?.contentOrNull.orEmpty().startsWith("req-"))
        }
    }

    @Test
    fun missingMethodIsUnavailableAndOtherFailuresAreRedacted() = runBlocking {
        gateway.serveStatus("1.0.3")
        gateway.describeCapabilities = listOf("projects.list", "projects.project_sessions")
        gateway.rpcHandlers["projects.list"] = { ws, frame ->
            ws.send("""{"jsonrpc":"2.0","id":${frame["id"]},"error":{"code":-32601,"message":"Method not found"}}""")
        }
        gateway.rpcHandlers["projects.project_sessions"] = { ws, frame ->
            ws.send("""{"jsonrpc":"2.0","id":${frame["id"]},"error":{"code":-32000,"message":"gateway failed for Bearer fixture-token-123","data":{"reason":"gateway_failure"}}}""")
        }

        client.connect(config()).getOrThrow()
        assertEquals(GatewayOpResult.Unavailable, client.listProjects())
        val failure = client.projectSessions("p1") as GatewayOpResult.Failed
        assertFalse(failure.redactedMessage.contains("fixture-token-123"))
        assertTrue(failure.redactedMessage.contains("***"))
    }

    @Test
    fun missingUnknownDeniedMalformedConflictAndDisconnectAreTyped() = runBlocking {
        gateway.serveStatus("1.0.3")
        gateway.sessionAuthority = true
        gateway.describeCapabilities = listOf("projects.list", "projects.project_sessions", "session.mutate.rename")
        gateway.rpcHandlers["projects.list"] = { ws, frame ->
            gateway.reply(ws, frame, """{"projects":"bad"}""")
        }
        gateway.rpcHandlers["projects.project_sessions"] = { ws, frame ->
            ws.send("""{"jsonrpc":"2.0","id":${frame["id"]},"error":{"code":4003,"message":"permission_denied","data":{"reason":"permission_denied"}}}""")
        }
        gateway.rpcHandlers["session.mutate"] = { ws, frame ->
            val params = frame["params"] as JsonObject
            when (params["request_id"]?.jsonPrimitive?.contentOrNull) {
                "conflict" -> ws.send("""{"jsonrpc":"2.0","id":${frame["id"]},"error":{"code":409,"message":"revision conflict","data":{"reason":"revision_conflict","current_revision":12}}}""")
                "invalid-revision" -> ws.send("""{"jsonrpc":"2.0","id":${frame["id"]},"error":{"code":-32000,"message":"invalid revision","data":{"reason":"invalid_revision"}}}""")
                "string-revision" -> gateway.reply(ws, frame, """{"session_id":"s1","operation":"rename","revision":"9","title":"Title"}""")
                else -> gateway.reply(ws, frame, """{"session_id":"wrong","operation":"rename"}""")
            }
        }

        client.connect(config()).getOrThrow()
        assertEquals(GatewayOpResult.Malformed, client.listProjects())
        assertEquals(GatewayOpResult.Denied, client.projectSessions("p1"))
        assertEquals(GatewayMutationResult.Unavailable, client.setArchived("s1", true, 1L, "req"))
        assertEquals(GatewayMutationResult.Conflict(12L), client.rename("s1", "Title", 11L, "conflict"))
        assertEquals(GatewayMutationResult.Malformed, client.rename("s1", "Title", 11L, "invalid-revision"))
        assertEquals(GatewayMutationResult.Malformed, client.rename("s1", "Title", 11L, "string-revision"))
        assertEquals(GatewayMutationResult.Malformed, client.rename("s1", "Title", 11L, "malformed"))
        client.disconnect()
        assertTrue(client.listProjects() is GatewayOpResult.Failed)
    }

    @Test
    fun projectSessionsRejectsMalformedContainersAndStringTimestamps() = runBlocking {
        gateway.serveStatus("1.0.3")
        gateway.describeCapabilities = listOf("projects.project_sessions")
        gateway.rpcHandlers["projects.project_sessions"] = { ws, frame ->
            val params = frame["params"] as JsonObject
            when (params["project_id"]?.jsonPrimitive?.contentOrNull) {
                "bad-preview" -> gateway.reply(ws, frame, """{"project":{"previewSessions":{}}}""")
                "bad-shelf" -> gateway.reply(ws, frame, """{"project":{"shelfSessions":{}}}""")
                "bad-repos" -> gateway.reply(ws, frame, """{"project":{"repos":{}}}""")
                "bad-groups" -> gateway.reply(ws, frame, """{"project":{"repos":[{"groups":{}}]}}""")
                "bad-sessions" -> gateway.reply(ws, frame, """{"project":{"repos":[{"groups":[{"sessions":{}}]}]}}""")
                "bad-timestamp" -> gateway.reply(ws, frame, """{"project":{"previewSessions":[{"id":"s1","last_active":"1800000000"}]}}""")
                else -> gateway.reply(ws, frame, """{"project":{"previewSessions":[]}}""")
            }
        }

        client.connect(config()).getOrThrow()
        listOf("bad-preview", "bad-shelf", "bad-repos", "bad-groups", "bad-sessions").forEach { projectId ->
            assertEquals(GatewayOpResult.Malformed, client.projectSessions(projectId))
        }
        assertEquals(GatewayOpResult.Malformed, client.projectSessions("bad-timestamp"))
    }

    @Test
    fun unknownCapabilitiesAndHttpTransportAreUnavailableWithoutRequests() = runBlocking {
        gateway.serveStatus("1.0.3")
        client.connect(config()).getOrThrow()
        assertEquals(GatewayOpResult.Unavailable, client.listProjects())
        assertFalse(gateway.log.any { it["method"]?.jsonPrimitive?.contentOrNull == "projects.list" })

        val listener = object : com.hermes.watch.protocol.transport.TransportListener {
            override fun onEvent(event: TurnEvent) = Unit
            override fun onStateChanged(state: ConnectionState) = Unit
        }
        val http = com.hermes.watch.protocol.transport.HttpSseTransport(
            config = GatewayConfig(baseUrl = gateway.baseUrl, forceMode = TransportMode.HTTP_SSE),
            client = DefaultHermesGatewayClient.defaultHttpClient(),
            scope = test.scope,
            listener = listener,
        )
        assertEquals(GatewayOpResult.Unavailable, http.listProjects())
        assertEquals(GatewayOpResult.Unavailable, http.projectSessions("p1"))
        assertEquals(GatewayMutationResult.Unavailable, http.rename("s1", "Title", 1L, "req-rename"))
        assertEquals(GatewayMutationResult.Unavailable, http.setArchived("s1", true, 1L, "req-archive"))
        http.close()
    }
}
