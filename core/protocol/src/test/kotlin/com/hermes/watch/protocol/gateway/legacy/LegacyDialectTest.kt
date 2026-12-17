package com.hermes.watch.protocol.gateway.legacy

import com.hermes.watch.protocol.ApprovalDecision
import com.hermes.watch.protocol.GatewayException
import com.hermes.watch.protocol.GatewayHello
import com.hermes.watch.protocol.GatewayNotification
import com.hermes.watch.protocol.ReplayCheckpoint
import com.hermes.watch.protocol.TurnEvent
import com.hermes.watch.protocol.WireTurnEvent
import com.hermes.watch.protocol.transport.ClientIdentity
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.File

class LegacyDialectTest {
    private val dialect = LegacyDialect

    private fun json(text: String): JsonElement = Json.parseToJsonElement(text)

    @Test
    fun notificationsAreNamedByMethod() {
        assertEquals(
            GatewayNotification.Ready(GatewayHello("hermes-gateway-v1", "1.0.3", "ep")),
            dialect.decodeNotification(
                "gateway.ready",
                json("""{"protocol":"hermes-gateway-v1","server_version":"1.0.3","replay_epoch":"ep"}"""),
            ),
        )
        assertEquals(GatewayNotification.Ready(GatewayHello()), dialect.decodeNotification("gateway.ready", null))
        assertEquals(
            GatewayNotification.Turn(WireTurnEvent("s", "t", 3, null, "assistant.delta", json("""{"delta":"x"}""").jsonObject)),
            dialect.decodeNotification(
                "turn.event",
                json("""{"session_id":"s","turn_id":"t","seq":3,"type":"assistant.delta","payload":{"delta":"x"}}"""),
            ),
        )
        assertEquals(
            GatewayNotification.ApprovalCancelled("s", listOf("a", "b")),
            dialect.decodeNotification("approval.cancelled", json("""{"session_id":"s","request_ids":["a","b"]}""")),
        )
        assertNull(dialect.decodeNotification("turn.event", json("""{"seq":1}""")))
        assertNull(dialect.decodeNotification("event", json("""{"type":"gateway.ready"}""")))
    }

    @Test
    fun turnEventsMapThroughTheSharedEventMapper() {
        val event = WireTurnEvent("s", "t", 4, null, "assistant.delta", json("""{"delta":"hi"}""").jsonObject)
        assertEquals(TurnEvent.TextDelta("s", "t", "hi", 4, "ep"), dialect.toTurnEvent(event, approvalsActionable = true, replayEpoch = "ep"))
        assertNull(dialect.toTurnEvent(event.copy(type = "unknown"), approvalsActionable = true, replayEpoch = null))
    }

    @Test
    fun requestsKeepTodaysWireShapes() {
        val caps = dialect.handshake(ClientIdentity()).capabilities
        assertEquals("client.capabilities", caps.method)
        assertEquals(
            json("""{"server_requests":true,"client":{"name":"hermes-watch","version":"0.1.0","kind":"wear-os"}}"""),
            caps.params,
        )
        val cancel = dialect.cancel("s1")
        assertEquals("turn.cancel", cancel.method)
        assertEquals(json("""{"session_id":"s1"}"""), cancel.params)
        assertEquals(json("""{"session_id":"s1","last_seen":7,"replay_epoch":"ep"}"""), dialect.eventsSince(ReplayCheckpoint("s1", 7, "ep")).params)
        assertEquals("once", dialect.approvalResult(ApprovalDecision.ALLOW_ONCE).jsonObject["choice"]!!.jsonPrimitive.content)
        assertEquals("session", dialect.approvalResult(ApprovalDecision.ALWAYS_ALLOW_SESSION).jsonObject["choice"]!!.jsonPrimitive.content)
        assertEquals("deny", dialect.approvalResult(ApprovalDecision.DECLINE).jsonObject["choice"]!!.jsonPrimitive.content)
    }

    @Test
    fun approvalsNegotiateOnlyWhenTheServerListsThem() {
        val negotiated = dialect.handshake(ClientIdentity()).approvalsNegotiated
        assertEquals(true, negotiated(json("""{"server_requests":["approval"]}""")))
        assertEquals(false, negotiated(json("""{"server_requests":[]}""")))
        assertNull(negotiated(json("[]")))
        assertNull(negotiated(null))
    }

    @Test
    fun approvalRequestsFallBackToTheRpcId() {
        assertTrue(dialect.isApprovalRequest("approval"))
        assertTrue(dialect.isApprovalRequest("approval.request"))
        val wire = dialect.decodeApprovalRequest(JsonPrimitive("rpc-9"), json("""{"access":"write","path":"/tmp/x"}"""))
        assertEquals("rpc-9", wire.requestId)
        assertNull(wire.sessionId)
        assertEquals("tool", wire.toolName)
        assertEquals("write /tmp/x", wire.summary)
        assertEquals("Tool action", dialect.decodeApprovalRequest(JsonPrimitive(1), null).summary)
    }

    @Test
    fun malformedResultsKeepTheirErrors() {
        assertMessage("Malformed runtime.describe result") { dialect.decodeRuntime(json("[]")) }
        assertMessage("session.create returned no session_id") { dialect.decodeCreatedSession(json("{}")) }
        assertMessage("prompt.submit returned no turn_id") { dialect.decodeTurnId(json("{}")) }
        assertNull(dialect.decodeReplay(json("""{"events":[{"seq":1}]}""")))
        assertEquals(
            listOf("a", "b"),
            dialect.decodeRuntime(json("""{"models":["a",{"id":"b"},3.5,[]]}""")).models.take(2),
        )
        assertEquals(1_000L, dialect.decodeSessions(json("""{"sessions":[{"id":"x","updated_at":1}]}""")).single().updatedAtEpochMs)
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

    private fun assertMessage(expected: String, block: () -> Unit) {
        try {
            block()
            fail("Expected $expected")
        } catch (e: GatewayException) {
            assertEquals(expected, e.message)
        }
    }
}
