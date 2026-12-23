package com.hermes.watch.protocol

import com.hermes.watch.protocol.transport.HttpSseTransport
import com.hermes.watch.protocol.transport.TransportListener
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class RoutineOperationsTransportTest {
    private lateinit var gateway: FakeGateway
    private lateinit var test: TestClient
    private val client get() = test.client

    private val everyRoutineCapability =
        listOf("cron.manage.list", "cron.manage.pause", "cron.manage.resume", "cron.manage.remove")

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

    private fun cronRequests() = gateway.log.filter { it["method"]?.jsonPrimitive?.contentOrNull == "cron.manage" }

    private fun JsonObject.param(name: String) = (this["params"] as JsonObject)[name]?.jsonPrimitive?.contentOrNull

    private fun fixtureResult(name: String): String {
        val stream = checkNotNull(javaClass.getResourceAsStream("/contract/v1/rpc/$name")) { "Missing fixture $name" }
        val root = stream.bufferedReader().use { Json.parseToJsonElement(it.readText()) as JsonObject }
        return root.getValue("result").toString()
    }

    private fun answer(result: (action: String, jobId: String?) -> String) {
        gateway.rpcHandlers["cron.manage"] = { ws, frame ->
            gateway.reply(ws, frame, result(frame.param("action")!!, frame.param("name")))
        }
    }

    private fun refuse(code: Int, reason: String) {
        gateway.rpcHandlers["cron.manage"] = { ws, frame ->
            ws.send(
                """{"jsonrpc":"2.0","id":${frame["id"]},"error":{"code":$code,"message":"$reason","data":{"reason":"$reason"}}}""",
            )
        }
    }

    private fun job(id: String, enabled: Boolean, state: String = if (enabled) "scheduled" else "paused") =
        """{"job_id":"$id","name":"Job","schedule":"every 30m","next_run_at":null,"enabled":$enabled,"state":"$state"}"""

    @Test
    fun listsPausesResumesAndRemovesByJobId() = runBlocking {
        gateway.describeCapabilities = everyRoutineCapability
        answer { action, id ->
            when (action) {
                "list" -> fixtureResult("cron.manage.list.json")
                "pause" -> """{"success":true,"job":${job(id!!, enabled = false)}}"""
                "resume" -> """{"success":true,"job":${job(id!!, enabled = true)}}"""
                else -> """{"success":true,"removed_job":{"id":"$id"}}"""
            }
        }
        client.connect(config()).getOrThrow()

        val listed = (client.listRoutines() as GatewayOpResult.Ok).value
        assertEquals(
            GatewayRoutine("job-fixture-1", "Weekly recap", "0 17 * * 5", "2027-01-01T17:00:00+00:00", true, RoutineStatus.SCHEDULED),
            listed[0],
        )
        assertEquals(RoutineStatus.PAUSED, listed[1].status)
        assertFalse((client.pauseRoutine("job-fixture-1") as GatewayOpResult.Ok).value.enabled)
        assertTrue((client.resumeRoutine("job-fixture-1") as GatewayOpResult.Ok).value.enabled)
        assertEquals(GatewayOpResult.Ok(Unit), client.removeRoutine("job-fixture-2"))

        val requests = cronRequests()
        assertEquals(listOf("list", "pause", "resume", "remove"), requests.map { it.param("action") })
        assertEquals("true", requests.first().param("include_disabled"))
        assertEquals(listOf(null, "job-fixture-1", "job-fixture-1", "job-fixture-2"), requests.map { it.param("name") })
    }

    @Test
    fun aBlankJobIdIsNeverSent() = runBlocking {
        gateway.describeCapabilities = everyRoutineCapability
        client.connect(config()).getOrThrow()
        assertEquals(GatewayOpResult.Malformed, client.pauseRoutine(" "))
        assertEquals(GatewayOpResult.Malformed, client.resumeRoutine(""))
        assertEquals(GatewayOpResult.Malformed, client.removeRoutine(""))
        assertTrue(cronRequests().isEmpty())
    }

    @Test
    fun eachActionNeedsItsOwnCapability() = runBlocking {
        gateway.describeCapabilities = listOf("cron.manage.list", "cron.manage.pause")
        answer { _, _ -> """{"success":true,"jobs":[]}""" }
        val connected = client.connect(config()).getOrThrow()
        assertTrue(connected.features.has(GatewayFeature.ROUTINES_LIST))
        assertTrue(connected.features.has(GatewayFeature.ROUTINE_PAUSE))
        assertFalse(connected.features.has(GatewayFeature.ROUTINE_RESUME))
        assertFalse(connected.features.has(GatewayFeature.ROUTINE_REMOVE))
        assertEquals(GatewayOpResult.Ok(emptyList<GatewayRoutine>()), client.listRoutines())
        assertEquals(GatewayOpResult.Unavailable, client.resumeRoutine("j1"))
        assertEquals(GatewayOpResult.Unavailable, client.removeRoutine("j1"))
        assertEquals(1, cronRequests().size)
    }

    /** A bare method name is not a grant: released gateways list neither it nor the action names. */
    @Test
    fun unadvertisedAndUnknownCapabilitiesAreUnavailableWithoutRequests() = runBlocking {
        gateway.describeCapabilities = listOf("event-replay-v1", "cron.manage", "cron.manage.edit")
        client.connect(config()).getOrThrow()
        assertEquals(GatewayOpResult.Unavailable, client.listRoutines())
        assertEquals(GatewayOpResult.Unavailable, client.pauseRoutine("j1"))
        assertEquals(GatewayOpResult.Unavailable, client.resumeRoutine("j1"))
        assertEquals(GatewayOpResult.Unavailable, client.removeRoutine("j1"))
        assertTrue(cronRequests().isEmpty())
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
        assertEquals(GatewayOpResult.Unavailable, http.listRoutines())
        assertEquals(GatewayOpResult.Unavailable, http.pauseRoutine("j1"))
        assertEquals(GatewayOpResult.Unavailable, http.resumeRoutine("j1"))
        assertEquals(GatewayOpResult.Unavailable, http.removeRoutine("j1"))
        assertEquals(0, gateway.requestCountExcludingStatus)
        http.close()
    }

    @Test
    fun refusalsAreTypedAndToolFailuresAreRedacted() = runBlocking {
        gateway.describeCapabilities = everyRoutineCapability
        client.connect(config()).getOrThrow()

        refuse(-32601, "method_not_found")
        assertEquals(GatewayOpResult.Unavailable, client.listRoutines())
        refuse(4003, "permission_denied")
        assertEquals(GatewayOpResult.Denied, client.listRoutines())
        assertEquals(GatewayOpResult.Denied, client.removeRoutine("j1"))

        answer { _, _ -> """{"success":false,"error":"failed for Bearer fixture-token-123"}""" }
        val failure = client.pauseRoutine("j1") as GatewayOpResult.Failed
        assertTrue("A result with success false is a reported failure", failure.rejected)
        assertFalse(failure.redactedMessage.contains("fixture-token-123"))
        assertTrue(client.listRoutines() is GatewayOpResult.Failed)

        refuse(5023, "cron_failed")
        assertFalse((client.pauseRoutine("j1") as GatewayOpResult.Failed).rejected)

        client.disconnect()
        assertFalse((client.pauseRoutine("j1") as GatewayOpResult.Failed).rejected)
    }

    @Test
    fun malformedListsAndReceiptsAreRejected() = runBlocking {
        gateway.describeCapabilities = everyRoutineCapability
        client.connect(config()).getOrThrow()

        listOf(
            """[]""",
            """{"jobs":[]}""",
            """{"success":"true","jobs":[]}""",
            """{"success":true}""",
            """{"success":true,"jobs":{}}""",
            """{"success":true,"jobs":["job"]}""",
            """{"success":true,"jobs":[{"name":"No ID"}]}""",
            """{"success":true,"jobs":[{"job_id":"j1","enabled":"false"}]}""",
            """{"success":true,"jobs":[{"job_id":"j1","schedule":8}]}""",
            """{"success":true,"jobs":[${job("j1", true)},${job("j1", true)}]}""",
        ).forEach { body ->
            answer { _, _ -> body }
            assertEquals(body, GatewayOpResult.Malformed, client.listRoutines())
        }

        // A receipt must name the requested job, in the requested state.
        listOf(
            """{"success":true}""",
            """{"success":true,"job":${job("other", false)}}""",
            """{"success":true,"job":${job("j1", true)}}""",
        ).forEach { body ->
            answer { _, _ -> body }
            assertEquals(body, GatewayOpResult.Malformed, client.pauseRoutine("j1"))
        }
        listOf("""{"success":true}""", """{"success":true,"removed_job":{"id":"other"}}""").forEach { body ->
            answer { _, _ -> body }
            assertEquals(body, GatewayOpResult.Malformed, client.removeRoutine("j1"))
        }
    }

    @Test
    fun absentFieldsStayAbsent() = runBlocking {
        gateway.describeCapabilities = everyRoutineCapability
        answer { _, _ ->
            """{"success":true,"jobs":[{"job_id":"j1","name":"","schedule":"?"},""" +
                """{"job_id":"j2","state":"completed","enabled":false},{"job_id":"j3","state":"error"}]}"""
        }
        client.connect(config()).getOrThrow()
        val routines = (client.listRoutines() as GatewayOpResult.Ok).value
        assertEquals(GatewayRoutine("j1", "j1", null, null, true, RoutineStatus.SCHEDULED), routines[0])
        assertEquals(RoutineStatus.COMPLETED, routines[1].status)
        assertEquals(RoutineStatus.ERROR, routines[2].status)
    }
}
