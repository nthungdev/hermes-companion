package com.hermes.watch.protocol.gateway.legacy

import com.hermes.watch.protocol.ApprovalDecision
import com.hermes.watch.protocol.GatewayException
import com.hermes.watch.protocol.ReplayCheckpoint
import com.hermes.watch.protocol.contract.ContractFixtures
import com.hermes.watch.protocol.contract.SchemaCheck
import com.hermes.watch.protocol.transport.ClientIdentity
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * What the legacy dialect, which the app speaks today, makes of the recorded Hermes 1.0.3 frames.
 * Each "gap" assertion pins down a way it does not understand 1.0.3; the `v1` dialect closes them
 * and gets its own test over the same fixtures. These come from fixtures written from source, not
 * from a live gateway.
 */
class LegacyDialectContractTest {
    private val contract = ContractFixtures("v1")
    private val dialect = LegacyDialect

    private fun result(file: String) = contract.json(file).jsonObject["result"]

    @Test
    fun resultsTheLegacyDialectReads() {
        assertEquals(true, dialect.handshake(ClientIdentity()).approvalsNegotiated(result("rpc/client.capabilities.json")))

        val runtime = dialect.decodeRuntime(result("rpc/runtime.describe.json"))
        assertEquals(setOf("event-replay-v1", "session-transcript-v1", "plugin-rpc-v1"), runtime.capabilities)
        // 1.0.3's runtime.describe has no version or model list.
        assertNull(runtime.version)
        assertEquals(emptyList<String>(), runtime.models)

        val sessions = dialect.decodeSessions(result("rpc/session.list.json"))
        assertEquals(listOf("sess-fixture-1", "sess-fixture-2"), sessions.map { it.id })
        assertEquals("What is on my calendar today?", sessions.first().preview)

        assertEquals("sess-fixture-3", dialect.decodeCreatedSession(result("rpc/session.create.json")))
    }

    @Test
    fun approvalServerRequestDecodes() {
        val frame = contract.json("rpc/approval.json").jsonObject
        assertTrue(dialect.isApprovalRequest(frame["method"]!!.jsonPrimitive.content))
        val approval = dialect.decodeApprovalRequest(frame["id"]!!, frame["params"])
        assertEquals("apr-fixture-1", approval.requestId)
        assertEquals("sess-fixture-1", approval.sessionId)
        assertEquals("terminal", approval.toolName)
        assertEquals("rm -rf build/", approval.summary)
    }

    @Test
    fun approvalAnswersMatchThe103Result() {
        val schema = contract.schema("server_request/approval", "result")
        ApprovalDecision.entries.forEach { decision ->
            assertEquals(decision.name, emptyList<String>(), SchemaCheck.violations(schema, dialect.approvalResult(decision)))
        }
    }

    @Test
    fun replayPageDecodesButItsEventTypesDoNot() {
        val page = dialect.decodeReplay(result("rpc/session.events.since.json"))!!
        assertEquals(9L, page.latestSeq)
        assertEquals("epoch-fixture", page.epoch)
        assertEquals(listOf("approval"), page.openRequests.map { it.method })
        assertEquals(listOf("message.delta", "message.complete"), page.events.map { it.type })
        // Gap: 1.0.3 turn events are message.*, which the legacy event mapper does not know.
        page.events.forEach { assertNull(dialect.toTurnEvent(it, approvalsActionable = true, replayEpoch = null)) }
    }

    /** Gap: 1.0.3 sends every notification as `method: "event"`, so gateway.ready is never seen. */
    @Test
    fun gapEventEnvelopeIsNotUnderstood() {
        val frames = listOf(contract.json("rpc/gateway.ready.json").jsonObject, contract.json("rpc/approval.cancelled.json").jsonObject) +
            ContractFixtures.TURN_FILES.flatMap(contract::frames).filter { it["method"]?.jsonPrimitive?.content == "event" }
        assertTrue(frames.size > 10)
        frames.forEach { frame ->
            assertEquals("event", frame["method"]!!.jsonPrimitive.content)
            assertNull(frame.toString(), dialect.decodeNotification("event", frame["params"]))
        }
    }

    /** Gap: 1.0.3's prompt.submit result has no turn id, so a WebSocket turn cannot start. */
    @Test
    fun gapPromptSubmitHasNoTurnId() {
        val error = runCatching { dialect.decodeTurnId(result("rpc/prompt.submit.json")) }.exceptionOrNull()
        assertTrue(error is GatewayException)
        assertEquals("prompt.submit returned no turn_id", error!!.message)
    }

    /**
     * The params the legacy dialect sends, checked against 1.0.3. Gaps: `session.create` sends a
     * `title` and `prompt.submit` a `model`, which 1.0.3 rejects as unknown properties, and
     * `turn.cancel` is not a 1.0.3 method.
     */
    @Test
    fun requestParamsAgainstThe103Contract() {
        val calls = mapOf(
            "method/client.capabilities" to dialect.handshake(ClientIdentity()).capabilities,
            "method/session.list" to dialect.listSessions(20),
            "method/session.create" to dialect.createSession("From the watch"),
            "method/prompt.submit" to dialect.submitPrompt("sess-fixture-1", "hi", "hermes-agent"),
            "method/session.events.since" to dialect.eventsSince(ReplayCheckpoint("sess-fixture-1", 7, "epoch-fixture")),
            "canonical/runtime.describe" to dialect.describe(),
        )
        val violations = calls.mapValues { (key, call) ->
            assertEquals(key.substringAfter('/'), call.method)
            SchemaCheck.violations(contract.schema(key, "params"), call.params ?: JsonObject(emptyMap()))
        }.filterValues { it.isNotEmpty() }
        assertEquals(
            mapOf(
                "method/session.create" to listOf("$.title is not allowed"),
                "method/prompt.submit" to listOf("$.model is not allowed"),
            ),
            violations,
        )
        assertTrue(dialect.cancel("sess-fixture-1").method !in contract.allNames)
        // Without a model or title the same calls are valid 1.0.3 params.
        assertEquals(emptyList<String>(), SchemaCheck.violations(contract.schema("method/session.create", "params"), dialect.createSession(null).params!!))
        assertEquals(emptyList<String>(), SchemaCheck.violations(contract.schema("method/prompt.submit", "params"), dialect.submitPrompt("s", "hi", null).params!!))
    }
}
