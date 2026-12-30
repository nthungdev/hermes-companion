package com.hermes.watch.protocol.contract

import com.hermes.watch.protocol.ApprovalDecision
import com.hermes.watch.protocol.ApprovalPromptEvent
import com.hermes.watch.protocol.GatewayException
import com.hermes.watch.protocol.GatewayNotification
import com.hermes.watch.protocol.PromptRef
import com.hermes.watch.protocol.WireApproval
import com.hermes.watch.protocol.gateway.v1.V1Dialect
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The approval frames in `contract/v1/approvals/<version>/`, recorded from local 1.0.3, 1.1.1 and 1.1.2
 * gateways (`prompt-connector.json` is written from source). The 1.0.3 frames must match the minimum schema and
 * the later ones the pinned schema, which only added optional fields. Every answer the dialect gives must match too.
 */
class ApprovalContractTest {
    private val minimum = Version("1.0.3", ContractFixtures("v1", "openrpc-minimum.json"), listOf("command"))
    private val pinned = Version("1.1.1", ContractFixtures("v1"), listOf("command", "jobs"))
    private val latest = Version("1.1.2", ContractFixtures("v1"), listOf("command", "write"))
    private val versions = listOf(minimum, pinned, latest)

    private class Version(val name: String, val contract: ContractFixtures, val kinds: List<String>) {
        fun fixture(file: String): JsonObject = contract.json("approvals/$name/$file.json").jsonObject

        fun params(file: String): JsonElement = fixture(file)["params"]!!

        fun prompt(file: String): JsonObject = params(file).jsonObject["payload"]!!.jsonObject

        /** The contract has no `approval.request` notification. Its payload is a `session.resume` prompt. */
        val promptSchema: JsonElement = contract.schema("canonical/session.resume", "result")
            .jsonObject["properties"]!!.jsonObject["prompts"]!!.jsonObject.let { it["items"] ?: it["anyOf"]!!.jsonArray[0].jsonObject["items"]!! }
    }

    @Test
    fun fixturesMatchTheSchemaOfTheirVersion() {
        val violations = versions.flatMap { v ->
            v.kinds.flatMap { kind ->
                SchemaCheck.violations(v.contract.schema("server_request/approval", "params"), v.params("request-$kind")) +
                    SchemaCheck.violations(v.promptSchema, v.prompt("prompt-$kind").documented()) +
                    v.fixture("resume-$kind")["result"]!!.jsonObject["prompts"]!!.jsonArray.flatMap {
                        SchemaCheck.violations(v.promptSchema, it.jsonObject.documented())
                    }
            } + listOf("respond-resolved", "respond-already-resolved").flatMap {
                SchemaCheck.violations(v.contract.schema("canonical/approval.respond", "result"), v.fixture(it)["result"]!!)
            }
        } + SchemaCheck.violations(pinned.promptSchema, pinned.prompt("prompt-connector"))
        assertEquals(emptyList<String>(), violations)
    }

    /** 1.1.1 and 1.1.2 send two keys their own published prompt schema does not list. If that changes, drop [documented]. */
    @Test
    fun theOnlyUndocumentedPromptKeysAreRunsOnAndBoundary() {
        assertEquals(emptyList<String>(), SchemaCheck.violations(minimum.promptSchema, minimum.prompt("prompt-command")))
        for (v in listOf(pinned, latest)) {
            assertEquals(
                setOf("$.runs_on is not allowed", "$.boundary is not allowed"),
                SchemaCheck.violations(v.promptSchema, v.prompt("prompt-command")).toSet(),
            )
        }
    }

    @Test
    fun the111ShapesAreNot103Shapes() {
        // The request schema allows extra keys, so only the new `schedule` kind stands out there.
        assertEquals(
            listOf("$.kind matches no anyOf option"),
            SchemaCheck.violations(minimum.contract.schema("server_request/approval", "params"), pinned.params("request-jobs")),
        )
        assertTrue(SchemaCheck.violations(minimum.promptSchema, pinned.prompt("prompt-jobs")).any { "jobs" in it })
    }

    @Test
    fun everyAnswerMatchesTheSchemaOfItsVersion() {
        for (v in versions) for (kind in v.kinds) for (decision in ApprovalDecision.entries) {
            val label = "${v.name} $kind $decision"
            val opened = opened(v, "prompt-$kind")
            val call = V1Dialect.answerPrompt("sess-fixture-1", opened.prompt, decision, opened.approval.jobs)
            assertEquals("approval.respond", call.method)
            assertEquals(label, emptyList<String>(), SchemaCheck.violations(v.contract.schema("canonical/approval.respond", "params"), call.params!!))
            val response = V1Dialect.approvalResult(decision, request(v, "request-$kind").jobs)
            assertEquals(label, emptyList<String>(), SchemaCheck.violations(v.contract.schema("server_request/approval", "result"), response))
        }
    }

    @Test
    fun aCommandPromptDecodesTheSameOnEveryVersion() {
        for (v in versions) {
            val opened = opened(v, "prompt-command")
            assertEquals(PromptRef("apr-fixture-1", 1), opened.prompt)
            assertEquals("rm -rf /tmp/build", opened.approval.summary)
            assertNull("the gateway names no tool", opened.approval.toolName)
            assertEquals(ApprovalDecision.entries.toSet(), opened.approval.decisions)
            assertEquals(
                json("""{"session_id":"s","execution_generation":1,"prompt_id":"apr-fixture-1","choice":"once"}"""),
                V1Dialect.answerPrompt("s", opened.prompt, ApprovalDecision.ALLOW_ONCE, opened.approval.jobs).params,
            )
            val resumed = V1Dialect.openApprovalPrompts(v.fixture("resume-command")["result"])
            assertEquals(listOf(opened.prompt), resumed.map { it.prompt })
            assertEquals(ApprovalPromptEvent.Settled("apr-fixture-1"), prompt(v.params("prompt-settled")))
        }
    }

    /** 1.1.1 refuses an allow of a card with jobs that does not name them, so all shown jobs are named. */
    @Test
    fun anAllowNamesEveryJobAndADenyNamesNone() {
        for (approval in listOf(opened(pinned, "prompt-jobs").approval, request(pinned, "request-jobs"))) {
            assertEquals("scheduled job", approval.toolName)
            assertEquals(listOf(1, 2), approval.jobs.map { it.index })
            approval.jobs.forEach { assertTrue(it.summary in approval.summary) }
            assertEquals(json("""{"choice":"once","include":[1,2]}"""), V1Dialect.approvalResult(ApprovalDecision.ALLOW_ONCE, approval.jobs))
            assertEquals(json("""{"choice":"deny"}"""), V1Dialect.approvalResult(ApprovalDecision.DECLINE, approval.jobs))
        }
    }

    /** 1.1.1 sent only `<write to AGENTS.md>`. The change must be on screen before the user answers. */
    @Test
    fun aGuardedFileWriteShowsItsChangeAndOffersOnlyOnce() {
        for (approval in listOf(opened(latest, "prompt-write").approval, request(latest, "request-write"))) {
            assertTrue(approval.summary, approval.summary.startsWith("patch (replace) /tmp/project/AGENTS.md\n"))
            assertTrue(approval.summary, "\n-- Use tabs for indentation.\n+- Use four spaces for indentation.\n" in approval.summary)
            assertEquals(setOf(ApprovalDecision.ALLOW_ONCE, ApprovalDecision.DECLINE), approval.decisions)
        }
        val resumed = V1Dialect.openApprovalPrompts(latest.fixture("resume-write")["result"]).single()
        assertEquals(opened(latest, "prompt-write").approval.summary, resumed.approval.summary)
    }

    @Test
    fun aJobTheDescriptionLeavesOutIsAddedToTheSummary() {
        val approval = pinnedPromptWith("prompt-jobs") { it + ("description" to JsonPrimitive("Schedule jobs")) }
        approval.jobs.forEach { assertTrue(approval.summary, "${it.index}. ${it.summary}" in approval.summary) }
    }

    @Test
    fun aConnectorPromptShowsWhoItReachesAndOffersOnlyWhatTheGatewayOffers() {
        val approval = opened(pinned, "prompt-connector").approval
        assertTrue(approval.summary, "Action: send (cannot be undone)\nTo: pat, sam\nAccount: work" in approval.summary)
        assertEquals(setOf(ApprovalDecision.ALLOW_ONCE, ApprovalDecision.DECLINE), approval.decisions)
    }

    @Test
    fun anUnknownKindOrShapeCanOnlyBeDeclined() {
        val declineOnly = setOf(ApprovalDecision.DECLINE)
        fun decisions(file: String, vararg change: Pair<String, String>) =
            pinnedPromptWith(file) { it + change.associate { (k, v) -> k to json(v) } }.decisions
        assertEquals(declineOnly, decisions("prompt-command", "approval_kind" to "\"payment\""))
        assertEquals(declineOnly, decisions("prompt-command", "choices" to """["approve_all","deny"]"""))
        assertEquals(declineOnly, decisions("prompt-command", "choices" to "[]"))
        assertEquals(declineOnly, decisions("prompt-command", "choices" to "\"once\""))
        assertEquals(declineOnly, decisions("prompt-jobs", "jobs" to """[{"index":1,"name":"A"},{"index":1,"name":"B"}]"""))
        assertEquals(declineOnly, decisions("prompt-jobs", "jobs" to """[{"index":1}]"""))
        assertEquals(declineOnly, decisions("prompt-jobs", "jobs" to """{"1":"A"}"""))
        assertEquals(declineOnly, decisions("prompt-connector", "effect" to """{"recipients":["pat"]}"""))
        // The older server request takes the same path.
        val request = JsonObject(pinned.params("request-command").jsonObject + ("kind" to JsonPrimitive("payment")))
        assertEquals(declineOnly, V1Dialect.decodeApprovalRequest(JsonPrimitive("srq-1"), request).decisions)
        assertEquals(declineOnly, V1Dialect.decodeApprovalRequest(JsonPrimitive("srq-1"), null).decisions)
    }

    @Test
    fun aPromptThatCannotBeNamedOrIsNotAnApprovalIsIgnored() {
        val payload = pinned.prompt("prompt-command")
        for (bad in listOf(payload - "prompt_id", payload - "execution_generation", payload + ("kind" to JsonPrimitive("clarify")))) {
            assertNull(prompt(envelope(JsonObject(bad))))
        }
    }

    @Test
    fun onlyAResolvedReplyCountsAsAnswered() {
        for (v in versions) {
            assertTrue(V1Dialect.decodePromptAnswer(v.fixture("respond-resolved")["result"]))
            assertFalse(V1Dialect.decodePromptAnswer(v.fixture("respond-already-resolved")["result"]))
        }
        for (bad in listOf("""{"status":"accepted","prompt_id":"p"}""", "{}", "null", "[]")) {
            assertThrows(bad, GatewayException::class.java) { V1Dialect.decodePromptAnswer(json(bad)) }
        }
    }

    private fun JsonObject.documented() = JsonObject(this - "runs_on" - "boundary")

    private fun request(v: Version, file: String): WireApproval =
        V1Dialect.decodeApprovalRequest(v.fixture(file)["id"]!!, v.params(file))

    private fun opened(v: Version, file: String) = prompt(v.params(file)) as ApprovalPromptEvent.Opened

    private fun pinnedPromptWith(file: String, change: (Map<String, JsonElement>) -> Map<String, JsonElement>): WireApproval =
        (prompt(envelope(JsonObject(change(pinned.prompt(file))))) as ApprovalPromptEvent.Opened).approval

    private fun envelope(payload: JsonObject) = JsonObject(
        mapOf("type" to JsonPrimitive("approval.request"), "session_id" to JsonPrimitive("s"), "seq" to JsonPrimitive(1), "payload" to payload),
    )

    private fun prompt(params: JsonElement): ApprovalPromptEvent? =
        V1Dialect.approvalPrompt((V1Dialect.decodeNotification("event", params) as GatewayNotification.Turn).event)

    private fun json(text: String): JsonElement = Json.parseToJsonElement(text)
}
