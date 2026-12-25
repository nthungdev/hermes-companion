package com.hermes.watch.protocol.gateway.v1

import com.hermes.watch.protocol.ApprovalDecision
import com.hermes.watch.protocol.GatewayCompatibility
import com.hermes.watch.protocol.ConnectorStatus
import com.hermes.watch.protocol.GatewayConnector
import com.hermes.watch.protocol.GatewayDialects
import com.hermes.watch.protocol.GatewayException
import com.hermes.watch.protocol.GatewayHello
import com.hermes.watch.protocol.GatewayNotification
import com.hermes.watch.protocol.GatewaySkill
import com.hermes.watch.protocol.ReplayCheckpoint
import com.hermes.watch.protocol.RoutineStatus
import com.hermes.watch.protocol.TurnEvent
import com.hermes.watch.protocol.contract.ContractFixtures
import com.hermes.watch.protocol.contract.SchemaCheck
import com.hermes.watch.protocol.transport.ClientIdentity
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.Parameterized
import java.io.File

/**
 * What the `v1` dialect makes of the recorded Hermes frames, and what it sends. Runs against the pinned 1.1.1
 * contract and against the 1.0.3 one, because the app supports both.
 */
@RunWith(Parameterized::class)
class V1DialectContractTest(openrpc: String) {
    private val contract = ContractFixtures("v1", openrpc)
    private val dialect = V1Dialect

    private fun result(file: String) = contract.json(file).jsonObject["result"]

    @Test
    fun everySupportedGatewayGetsTheV1Dialect() {
        assertSame(V1Dialect, GatewayDialects.select(GatewayCompatibility.Supported("1.0.3")))
        assertSame(V1Dialect, GatewayDialects.select(GatewayCompatibility.Newer("1.0.6")))
        assertSame(V1Dialect, GatewayDialects.select(GatewayCompatibility.Unverified(null, "no version")))
        assertSame(V1Dialect, GatewayDialects.select(null))
        val refused = GatewayCompatibility.Unsupported("2.0.0", null, GatewayCompatibility.Unsupported.Reason.NEW_MAJOR)
        assertTrue(runCatching { GatewayDialects.select(refused) }.exceptionOrNull() is IllegalArgumentException)
    }

    @Test
    fun resultsDecode() {
        assertEquals(true, dialect.handshake(ClientIdentity()).approvalsNegotiated(result("rpc/client.capabilities.json")))
        assertEquals(false, dialect.handshake(ClientIdentity()).approvalsNegotiated(JsonObject(mapOf("server_requests" to kotlinx.serialization.json.JsonArray(emptyList())))))

        val runtime = dialect.decodeRuntime(result("rpc/runtime.describe.json"))
        assertEquals(setOf("event-replay-v1", "session-transcript-v1", "plugin-rpc-v1"), runtime.capabilities)
        assertNull(runtime.version)

        val sessions = dialect.decodeSessions(result("rpc/session.list.json"))
        assertEquals(listOf("sess-fixture-1", "sess-fixture-2"), sessions.map { it.id })
        assertEquals("What is on my calendar today?", sessions[0].preview)
        assertEquals(1_765_500_000_500L, sessions[0].updatedAtEpochMs)
        assertNull("A blank preview is no preview", sessions[1].preview)

        assertEquals("sess-fixture-3", dialect.decodeCreatedSession(result("rpc/session.create.json")))
        assertNull("1.0.3 sends the turn id in message.start", dialect.decodeTurnId(result("rpc/prompt.submit.json")))
        assertEquals(
            "Malformed session.create result",
            runCatching { dialect.decodeCreatedSession(JsonObject(emptyMap())) }.exceptionOrNull()?.message,
        )
        assertTrue(runCatching { dialect.decodeTurnId(JsonPrimitive(3)) }.exceptionOrNull() is GatewayException)
    }

    @Test
    fun notificationsDecodeFromTheEventEnvelope() {
        val ready = contract.json("rpc/gateway.ready.json").jsonObject
        assertEquals(
            GatewayNotification.Ready(GatewayHello(replayEpoch = "epoch-fixture")),
            dialect.decodeNotification(ready["method"]!!.jsonPrimitive.content, ready["params"]),
        )
        val cancelled = contract.json("rpc/approval.cancelled.json").jsonObject
        assertEquals(
            GatewayNotification.ApprovalCancelled("sess-fixture-1", listOf("apr-fixture-1")),
            dialect.decodeNotification("event", cancelled["params"]),
        )
        val withdrawn = contract.frames("rpc/turn-cancel.jsonl").single { it.type() == "request.cancel" }
        assertEquals(
            GatewayNotification.RequestCancelled("sess-fixture-1", "srq-1a2b3c4d5e6f"),
            dialect.decodeNotification("event", withdrawn["params"]),
        )
        assertNull("Only `event` is a notification", dialect.decodeNotification("turn.event", ready["params"]))
        assertNull(dialect.decodeNotification("event", JsonObject(emptyMap())))
    }

    @Test
    fun turnEventsMapToTheAppsTurnEvents() {
        val events = ContractFixtures.TURN_FILES.flatMap(contract::frames)
            .filter { it["method"]?.jsonPrimitive?.content == "event" }
            .mapNotNull { (dialect.decodeNotification("event", it["params"]) as? GatewayNotification.Turn)?.event }
        val mapped = events.associate { "${it.seq}:${it.type}" to dialect.toTurnEvent(it, approvalsActionable = true, replayEpoch = "ep") }

        assertEquals(TurnEvent.TurnStarted("sess-fixture-1", "turn-fixture-1", 1, "ep"), mapped["1:message.start"])
        assertEquals("Thinking", (mapped["2:status.update"] as TurnEvent.Commentary).text)
        assertEquals("Let me check your calendar.", (mapped["3:message.interim"] as TurnEvent.Commentary).text)
        assertEquals(
            TurnEvent.ToolStarted("sess-fixture-1", null, "call-fixture-1", "calendar_list", "calendar_list today", 4, "ep"),
            mapped["4:tool.start"],
        )
        assertNull(mapped["5:tool.progress"])
        assertEquals(
            TurnEvent.ToolFinished("sess-fixture-1", null, "call-fixture-1", "calendar_list", true, "2 events", 6, "ep"),
            mapped["6:tool.complete"],
        )
        assertEquals(TurnEvent.TextDelta("sess-fixture-1", "turn-fixture-1", "You have two meetings: ", 9, "ep"), mapped["9:message.delta"])
        assertEquals(
            "You have two meetings: standup at 09:30 and a review at 14:00.",
            (mapped["11:message.complete"] as TurnEvent.TurnCompleted).finalText,
        )
        val interrupted = mapped["24:message.complete"] as TurnEvent.TurnFailed
        assertTrue(interrupted.cancelled)
        val failed = mapped["31:message.complete"] as TurnEvent.TurnFailed
        assertEquals("The model provider returned HTTP 529", failed.message)
        assertEquals(false, failed.cancelled)
        assertEquals("Model switch failed: unknown model", (mapped["32:error"] as TurnEvent.TurnFailed).message)
    }

    /** 1.0.3 has no failure flag on tool.complete: the `result` says whether the call failed. */
    @Test
    fun failedToolCallsAreReportedAsFailed() {
        fun finish(result: String, summary: String? = null): TurnEvent.ToolFinished {
            val payload = buildString {
                append("""{"tool_id":"c","name":"terminal","result":$result""")
                summary?.let { append(""","summary":"$it"""") }
                append("}")
            }
            val wire = (dialect.decodeNotification(
                "event",
                kotlinx.serialization.json.Json.parseToJsonElement("""{"type":"tool.complete","session_id":"s","seq":1,"payload":$payload}"""),
            ) as GatewayNotification.Turn).event
            return dialect.toTurnEvent(wire, approvalsActionable = true, replayEpoch = null) as TurnEvent.ToolFinished
        }
        assertEquals(true, finish("""{"output":"ok","exit_code":0,"error":null}""", "2 files").success)
        assertEquals(true, finish(""""plain text"""").success)
        val exit = finish("""{"output":"","exit_code":1,"error":null}""")
        assertEquals(false, exit.success)
        assertEquals("exit code 1", exit.summary)
        val error = finish("""{"error":"permission denied"}""", "terminal failed")
        assertEquals(false, error.success)
        assertEquals("terminal failed", error.summary)
        assertEquals("permission denied", finish("""{"error":"permission denied"}""").summary)
        assertEquals(false, finish("""{"success":false}""").success)
        assertNull(finish("""{"ok":false}""").summary)
    }

    @Test
    fun replayPageDecodes() {
        val page = dialect.decodeReplay(result("rpc/session.events.since.json"))!!
        assertEquals(9L, page.latestSeq)
        assertEquals("epoch-fixture", page.epoch)
        assertEquals(listOf("srq-0a1b2c3d4e5f"), page.openRequests.map { it.id })
        assertTrue(page.openRequests.all { dialect.isApprovalRequest(it.method) })
        val events = page.events.map { dialect.toTurnEvent(it, approvalsActionable = true, replayEpoch = null) }
        assertEquals(TurnEvent.TextDelta("sess-fixture-1", "turn-fixture-1", "Two meetings ", 8), events[0])
        assertEquals(TurnEvent.TurnCompleted("sess-fixture-1", null, "Two meetings today.", 9), events[1])
        assertNull(dialect.decodeReplay(JsonPrimitive("nope")))
    }

    @Test
    fun approvalRequestDecodesAndItsAnswersMatchTheContract() {
        val frame = contract.json("rpc/approval.json").jsonObject
        assertTrue(dialect.isApprovalRequest(frame["method"]!!.jsonPrimitive.content))
        val approval = dialect.decodeApprovalRequest(frame["id"]!!, frame["params"])
        assertEquals("apr-fixture-1", approval.requestId)
        assertEquals("sess-fixture-1", approval.sessionId)
        assertEquals("terminal", approval.toolName)
        assertEquals("rm -rf build/", approval.summary)
        assertNull(approval.turnId)

        val fallback = dialect.decodeApprovalRequest(JsonPrimitive("srq-9"), JsonObject(mapOf("access" to JsonPrimitive("read"), "path" to JsonPrimitive("/tmp/x"))))
        assertEquals("srq-9", fallback.requestId)
        assertEquals("read /tmp/x", fallback.summary)

        val schema = contract.schema("server_request/approval", "result")
        val choices = ApprovalDecision.entries.associateWith { dialect.approvalResult(it, emptyList()) }
        choices.values.forEach { assertEquals(emptyList<String>(), SchemaCheck.violations(schema, it)) }
        assertEquals(listOf("once", "session", "deny"), choices.values.map { it.jsonObject["choice"]!!.jsonPrimitive.content })
    }

    /** Every request the dialect sends is valid on both versions, by name and by params. */
    @Test
    fun requestsMatchTheContract() {
        val calls = mapOf(
            "method/client.capabilities" to dialect.handshake(ClientIdentity()).capabilities,
            "canonical/runtime.describe" to dialect.describe(),
            "method/session.list" to dialect.listSessions(20),
            "method/session.create" to dialect.createSession("From the watch"),
            "method/prompt.submit" to dialect.submitPrompt("sess-fixture-1", "hi", "hermes-agent"),
            "method/session.interrupt" to dialect.cancel("sess-fixture-1"),
            "method/session.events.since" to dialect.eventsSince(ReplayCheckpoint("sess-fixture-1", 7, "epoch-fixture")),
        )
        calls.forEach { (key, call) ->
            assertEquals(key.substringAfter('/'), call.method)
            assertTrue(call.method in contract.allNames)
            assertEquals(key, emptyList<String>(), SchemaCheck.violations(contract.schema(key, "params"), call.params ?: JsonObject(emptyMap())))
        }
        assertEquals(dialect.subprotocol, "hermes-gateway-v1")
    }

    /**
     * On a gateway with a session authority (the owner's 1.0.3 gateway), session verbs are checked
     * against `x-canonical-methods`, and `prompt.submit` also needs a non-empty `submission_id`
     * (`gateway/session_controls.py`). The older `methods` shapes failed live with 4001 invalid_params.
     */
    @Test
    fun authorityRequestsMatchTheCanonicalContract() {
        val calls = mapOf(
            "canonical/session.create" to dialect.createSession("From the watch"),
            "canonical/session.resume" to dialect.subscribe("sess-fixture-1"),
            "canonical/session.list" to dialect.listSessions(20),
            "canonical/session.events.since" to dialect.eventsSince(ReplayCheckpoint("sess-fixture-1", 7, "epoch-fixture")),
            "canonical/session.interrupt" to dialect.cancel("sess-fixture-1", executionGeneration = 3),
            "canonical/prompt.submit" to dialect.submitPrompt("sess-fixture-1", "hi", "hermes-agent", submissionId = "sub-1"),
        )
        calls.forEach { (key, call) ->
            assertEquals(key.substringAfter('/'), call!!.method)
            assertEquals(key, emptyList<String>(), SchemaCheck.violations(contract.schema(key, "params"), call.params ?: JsonObject(emptyMap())))
        }
        val submit = calls.getValue("canonical/prompt.submit")!!.params!!.jsonObject
        assertEquals("sub-1", submit["submission_id"]!!.jsonPrimitive.content)
        val interrupt = contract.schema("canonical/session.interrupt", "params")
        assertTrue(
            "the authority needs the generation to cancel",
            SchemaCheck.violations(interrupt, dialect.cancel("s").params!!).any { it.contains("execution_generation") },
        )
        // The older dispatcher refuses the authority's key, so it is sent only to an authority.
        assertEquals(
            listOf("$.submission_id is not allowed"),
            SchemaCheck.violations(contract.schema("method/prompt.submit", "params"), submit),
        )
        assertEquals(3L, dialect.executionGeneration(kotlinx.serialization.json.Json.parseToJsonElement("""{"execution_generation":3,"x":1}""")))
        assertNull(dialect.executionGeneration(result("rpc/prompt.submit.json")))
    }

    @Test
    fun gatewayReadySaysWhenASessionAuthorityAnswers() {
        val ready = kotlinx.serialization.json.Json.parseToJsonElement(
            """{"type":"gateway.ready","payload":{"replay_epoch":"ep","session_authority":true,"resumed_handshake":true}}""",
        )
        assertEquals(
            GatewayNotification.Ready(GatewayHello(replayEpoch = "ep", sessionAuthority = true)),
            dialect.decodeNotification("event", ready),
        )
    }

    /** `cron.manage` requests and recorded results, checked against the pinned 1.0.3 shapes. */
    @Test
    fun routineRequestsAndResultsMatchThe103Contract() {
        val calls = listOf(
            dialect.listRoutines(),
            dialect.setRoutinePaused("job-fixture-1", paused = true),
            dialect.setRoutinePaused("job-fixture-1", paused = false),
            dialect.removeRoutine("job-fixture-2"),
        )
        calls.forEach { call ->
            assertEquals("cron.manage", call.method)
            assertEquals(emptyList<String>(), SchemaCheck.violations(contract.schema("method/cron.manage", "params"), call.params!!))
        }
        assertEquals(listOf("list", "pause", "resume", "remove"), calls.map { it.params!!.jsonObject["action"]!!.jsonPrimitive.content })
        // Only the job ID goes with a change: no schedule, prompt or profile.
        calls.drop(1).forEach { assertEquals(setOf("action", "name"), it.params!!.jsonObject.keys) }

        listOf("list", "pause", "remove").forEach { action ->
            val violations = SchemaCheck.violations(contract.schema("method/cron.manage", "result"), result("rpc/cron.manage.$action.json")!!)
            assertEquals(action, emptyList<String>(), violations)
        }
        val routines = dialect.decodeRoutines(result("rpc/cron.manage.list.json"))
        assertEquals(listOf("job-fixture-1", "job-fixture-2"), routines.map { it.jobId })
        assertEquals("0 17 * * 5", routines[0].schedule)
        assertEquals(RoutineStatus.PAUSED, routines[1].status)
        assertNull(routines[1].nextRunAt)
        assertEquals(false, dialect.decodeRoutineToggle(result("rpc/cron.manage.pause.json"), "job-fixture-1", paused = true).enabled)
        dialect.decodeRoutineRemoval(result("rpc/cron.manage.remove.json"), "job-fixture-2")
    }

    /**
     * Attachment requests and acknowledgements. A session authority answers `image.attach_bytes` with
     * its canonical result, and takes the image back in the canonical `prompt.submit`.
     */
    @Test
    fun attachmentRequestsAndResultsMatchThe103Contract() {
        val file = dialect.attachDocument("sess-fixture-1", "agenda.txt", "text/plain", "hi".toByteArray())
        val image = dialect.attachImage("sess-fixture-1", "trail.png", byteArrayOf(1, 2, 3))
        assertEquals("file.attach", file.method)
        assertEquals("image.attach_bytes", image.method)
        assertEquals(emptyList<String>(), SchemaCheck.violations(contract.schema("method/file.attach", "params"), file.params!!))
        assertEquals(emptyList<String>(), SchemaCheck.violations(contract.schema("canonical/image.attach_bytes", "params"), image.params!!))
        assertEquals(
            emptyList<String>(),
            SchemaCheck.violations(contract.schema("method/file.attach", "result"), result("rpc/file.attach.json")!!),
        )
        assertEquals(
            emptyList<String>(),
            SchemaCheck.violations(contract.schema("canonical/image.attach_bytes", "result"), result("rpc/image.attach_bytes.json")!!),
        )
        val document = dialect.decodeDocumentAttachment(result("rpc/file.attach.json"), "sess-fixture-1")
        assertEquals("@file:attachments/agenda.txt", document.reference)
        val staged = dialect.decodeImageAttachment(result("rpc/image.attach_bytes.json"), "sess-fixture-1", "trail.png")
        assertEquals("image/png", staged.mimeType)
        val submit = dialect.submitPrompt("sess-fixture-1", "hi", null, submissionId = "sub-1", images = listOf(staged))
        assertEquals(emptyList<String>(), SchemaCheck.violations(contract.schema("canonical/prompt.submit", "params"), submit.params!!))
    }

    /** The `skills.manage` request and recorded result, checked against the pinned 1.0.3 shapes. */
    @Test
    fun skillListRequestAndResultMatchThe103Contract() {
        val call = dialect.listSkills()
        assertEquals("skills.manage", call.method)
        assertEquals(emptyList<String>(), SchemaCheck.violations(contract.schema("method/skills.manage", "params"), call.params!!))
        assertEquals(mapOf("action" to "list"), call.params!!.jsonObject.mapValues { it.value.jsonPrimitive.content })

        val recorded = result("rpc/skills.manage.list.json")!!
        assertEquals(emptyList<String>(), SchemaCheck.violations(contract.schema("method/skills.manage", "result"), recorded))
        assertEquals(
            GatewaySkill("meeting-notes", "general"),
            dialect.decodeSkills(recorded).first(),
        )
    }

    /** The `connectors.list` request and recorded result, checked against the pinned 1.0.3 shapes. */
    @Test
    fun connectorListRequestAndResultMatchThe103Contract() {
        val call = dialect.listConnectors("sess-fixture-1")
        assertEquals("connectors.list", call.method)
        assertEquals(emptyList<String>(), SchemaCheck.violations(contract.schema("method/connectors.list", "params"), call.params!!))

        val recorded = result("rpc/connectors.list.json")!!
        assertEquals(emptyList<String>(), SchemaCheck.violations(contract.schema("method/connectors.list", "result"), recorded))
        assertEquals(
            listOf(
                GatewayConnector("gmail", ConnectorStatus.CONNECTED),
                GatewayConnector("google-calendar", ConnectorStatus.EXPIRED),
                GatewayConnector("notion", ConnectorStatus.NOT_CONNECTED),
            ),
            dialect.decodeConnectors(recorded).connectors,
        )
    }

    /** The phone and watch modules talk to the gateway only through the root package. */
    @Test
    fun appModulesNeverImportADialect() {
        val root = generateSequence(File("").absoluteFile) { it.parentFile }.first { File(it, "settings.gradle.kts").exists() }
        val offenders = listOf("app", "mobile").flatMap { module ->
            File(root, "$module/src").walkTopDown()
                .filter { it.isFile && it.extension in setOf("kt", "kts", "java") }
                .filter { it.readText().contains("com.hermes.watch.protocol.gateway.") }
                .map { it.relativeTo(root).path }
                .toList()
        }
        assertEquals(emptyList<String>(), offenders)
    }

    private fun JsonObject.type(): String? = (this["params"] as? JsonObject)?.get("type")?.jsonPrimitive?.content

    companion object {
        @JvmStatic
        @Parameterized.Parameters(name = "{0}")
        fun contracts() = listOf("openrpc-pinned.json", "openrpc-minimum.json")
    }
}
