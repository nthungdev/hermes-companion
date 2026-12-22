package com.hermes.watch.sync

import com.hermes.watch.protocol.WatchSyncContract
import com.hermes.watch.testing.InMemoryQuickPrompts
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Verifies standalone watch sync parsing, rejection reasons, and handoff decoding against the exact
 * JSON payloads exported by Assignment H in the read-only reference file:
 * `android/mobile/src/test/kotlin/com/hermes/mobile/sync/WatchSyncContractFixtures.kt`.
 */
class WatchSyncContractFixturesVerificationTest {
    private object RefFixtures {
        const val SAMPLE_HOST = "studio.example.test"
        const val SAMPLE_URL = "https://studio.example.test"
        const val SAMPLE_TOKEN = "tok_fixture_static_001"
        const val SAMPLE_PROFILE_ID = "profile-studio"
        const val SAMPLE_SESSION_ID = "session-fixture-1"
        const val SAMPLE_MODEL = "hermes-default"
        const val SAMPLE_TICKET_ENDPOINT = "/api/auth/ws-ticket"

        const val VALID_STATIC_CONFIG_JSON =
            """{"url":"https://studio.example.test","token":"tok_fixture_static_001","ticketEndpoint":"/api/auth/ws-ticket","model":"hermes-default","profileId":"profile-studio","authKind":null,"refreshToken":null,"expiresAt":null,"version":1}"""

        const val EXPLICIT_STATIC_CONFIG_JSON =
            """{"url":"https://studio.example.test","token":"tok_fixture_static_001","ticketEndpoint":"/api/auth/ws-ticket","model":"hermes-default","profileId":"profile-studio","authKind":"static","refreshToken":null,"expiresAt":null,"version":1}"""

        const val NATIVE_GRANT_CONFIG_JSON =
            """{"url":"https://studio.example.test","token":"access_fixture_native_001","ticketEndpoint":null,"model":null,"profileId":"profile-studio","authKind":"native","refreshToken":"refresh_fixture_native_001","expiresAt":1800000000000,"version":1}"""

        const val INCOMPLETE_NATIVE_GRANT_JSON =
            """{"url":"https://studio.example.test","token":"access_fixture_native_001","authKind":"native","version":1}"""

        const val UNSUPPORTED_VERSION_CONFIG_JSON =
            """{"url":"https://studio.example.test","token":"tok_fixture_static_001","version":2}"""

        const val UNSUPPORTED_AUTH_KIND_CONFIG_JSON =
            """{"url":"https://studio.example.test","token":"tok_fixture_static_001","authKind":"oauth-device","version":1}"""

        const val MALFORMED_CONFIG_JSON = "not-json"

        val OVERSIZED_CONFIG_BYTES = ByteArray(WatchSyncContract.MAX_PAYLOAD_BYTES + 1) { 'x'.code.toByte() }

        const val CONFIG_ACK_ACCEPTED_JSON =
            """{"accepted":true,"host":"studio.example.test","reason":null}"""

        const val CONFIG_ACK_REJECTED_NATIVE_GRANT_JSON =
            """{"accepted":false,"host":null,"reason":"Watch does not support native sign-in grants yet"}"""

        const val QUICK_PROMPTS_JSON =
            """{"prompts":["Status check","Summarize inbox","Check homelab"]}"""

        const val CONTINUE_ON_WATCH_JSON =
            """{"sessionId":"session-fixture-1","profileId":"profile-studio","version":1}"""

        const val CONTINUE_ON_PHONE_JSON =
            """{"sessionId":"session-fixture-1","profileId":"profile-studio","version":1}"""
    }

    @Test
    fun acceptsLegacyAndExplicitStaticTokenConfigFixturesFromPairedNode() = runTest {
        for (raw in listOf(RefFixtures.VALID_STATIC_CONFIG_JSON, RefFixtures.EXPLICIT_STATIC_CONFIG_JSON)) {
            val acks = mutableListOf<Triple<String, String, ByteArray>>()
            val accepted = mutableListOf<WatchSyncContract.ConfigSyncPayload>()
            val handler = WatchConfigSyncHandler(
                isPairedNode = { it == "paired-phone" },
                sendAck = { nodeId, path, bytes -> acks += Triple(nodeId, path, bytes) },
                onAccepted = { _, payload -> accepted += payload },
            )
            assertTrue(handler.handle("paired-phone", raw.toByteArray(Charsets.UTF_8)))
            assertEquals(1, accepted.size)
            val payload = accepted.single()
            assertEquals(RefFixtures.SAMPLE_URL, payload.url)
            assertEquals(RefFixtures.SAMPLE_TOKEN, payload.token)
            assertEquals(RefFixtures.SAMPLE_TICKET_ENDPOINT, payload.ticketEndpoint)
            assertEquals(RefFixtures.SAMPLE_MODEL, payload.model)
            assertEquals(RefFixtures.SAMPLE_PROFILE_ID, payload.profileId)
            assertFalse(payload.isNativeGrant)
            assertTrue(acks.isEmpty())
            assertFalse(payload.toString().contains(RefFixtures.SAMPLE_TOKEN))
        }
    }

    @Test
    fun rejectsPhoneNativeGrantFixtureWithoutDowngrading() = runTest {
        val acks = mutableListOf<Triple<String, String, ByteArray>>()
        val accepted = mutableListOf<WatchSyncContract.ConfigSyncPayload>()
        val handler = WatchConfigSyncHandler(
            isPairedNode = { it == "paired-phone" },
            sendAck = { nodeId, path, bytes -> acks += Triple(nodeId, path, bytes) },
            onAccepted = { _, payload -> accepted += payload },
        )

        assertFalse(handler.handle("paired-phone", RefFixtures.NATIVE_GRANT_CONFIG_JSON.toByteArray(Charsets.UTF_8)))
        assertTrue(accepted.isEmpty())
        assertEquals(1, acks.size)
        val (nodeId, path, ackBytes) = acks.single()
        assertEquals("paired-phone", nodeId)
        assertEquals(WatchSyncContract.CONFIG_ACK_PATH, path)
        val decoded = WatchSyncContract.decodeAck(ackBytes)
        val expectedAck = WatchSyncContract.decodeAck(RefFixtures.CONFIG_ACK_REJECTED_NATIVE_GRANT_JSON.toByteArray(Charsets.UTF_8))
        assertEquals(expectedAck, decoded)
        assertEquals("Watch does not support native sign-in grants yet", decoded!!.reason)
    }

    @Test
    fun rejectsInvalidConfigFixturesWithExactReasonsAndRedactsPayloads() = runTest {
        val cases = listOf(
            RefFixtures.INCOMPLETE_NATIVE_GRANT_JSON.toByteArray(Charsets.UTF_8) to "Incomplete sign-in grant",
            RefFixtures.UNSUPPORTED_VERSION_CONFIG_JSON.toByteArray(Charsets.UTF_8) to "Unsupported config version",
            RefFixtures.UNSUPPORTED_AUTH_KIND_CONFIG_JSON.toByteArray(Charsets.UTF_8) to "Unsupported sign-in kind",
            RefFixtures.MALFORMED_CONFIG_JSON.toByteArray(Charsets.UTF_8) to "Invalid payload",
            RefFixtures.OVERSIZED_CONFIG_BYTES to "Payload too large",
        )
        for ((bytes, expectedReason) in cases) {
            val acks = mutableListOf<ByteArray>()
            val accepted = mutableListOf<WatchSyncContract.ConfigSyncPayload>()
            val handler = WatchConfigSyncHandler(
                isPairedNode = { true },
                sendAck = { _, _, payload -> acks += payload },
                onAccepted = { _, payload -> accepted += payload },
            )
            assertFalse(handler.handle("paired-phone", bytes))
            assertTrue(accepted.isEmpty())
            val ack = WatchSyncContract.decodeAck(acks.single())
            assertNotNull(ack)
            assertFalse(ack!!.accepted)
            assertNull(ack.host)
            assertEquals(expectedReason, ack.reason)
            assertFalse(ack.reason!!.contains(RefFixtures.SAMPLE_HOST))
            assertFalse(ack.reason!!.contains(RefFixtures.SAMPLE_TOKEN))
        }
    }

    @Test
    fun rejectsDisconnectedOrUnpairedNodeOnConfigAndHandoffFixtures() = runTest {
        val configAcks = mutableListOf<ByteArray>()
        val configAccepted = mutableListOf<WatchSyncContract.ConfigSyncPayload>()
        val configHandler = WatchConfigSyncHandler(
            isPairedNode = { false },
            sendAck = { _, _, bytes -> configAcks += bytes },
            onAccepted = { _, payload -> configAccepted += payload },
        )
        assertFalse(configHandler.handle("disconnected-node", RefFixtures.VALID_STATIC_CONFIG_JSON.toByteArray(Charsets.UTF_8)))
        assertTrue(configAccepted.isEmpty())
        assertTrue(configAcks.isEmpty())

        val opened = mutableListOf<WatchSyncContract.ContinueOnWatchPayload>()
        val handoffHandler = WatchSessionHandoffHandler(
            isPairedNode = { false },
            onOpenPayload = { opened += it },
        )
        assertFalse(handoffHandler.handle("disconnected-node", RefFixtures.CONTINUE_ON_WATCH_JSON.toByteArray(Charsets.UTF_8)))
        assertTrue(opened.isEmpty())
    }

    @Test
    fun quickPromptsAndHandoffFixturesRoundTripWithV1Semantics() = runTest {
        val repo = InMemoryQuickPrompts()
        val acks = mutableListOf<ByteArray>()
        val promptsHandler = WatchQuickPromptsSyncHandler(
            quickPromptsRepository = repo,
            isPairedNode = { it == "paired-phone" },
            sendAck = { _, _, bytes -> acks += bytes },
        )
        promptsHandler.handle("paired-phone", RefFixtures.QUICK_PROMPTS_JSON.toByteArray(Charsets.UTF_8))
        assertEquals(listOf("Status check", "Summarize inbox", "Check homelab"), repo.prompts.first())
        val promptAck = WatchSyncContract.decodeQuickPromptsAck(acks.single())
        assertEquals(WatchSyncContract.QuickPromptsAckPayload(accepted = true, count = 3), promptAck)

        val opened = mutableListOf<WatchSyncContract.ContinueOnWatchPayload>()
        val handoffHandler = WatchSessionHandoffHandler(
            isPairedNode = { it == "paired-phone" },
            onOpenPayload = { opened += it },
        )
        assertTrue(handoffHandler.handle("paired-phone", RefFixtures.CONTINUE_ON_WATCH_JSON.toByteArray(Charsets.UTF_8)))
        assertEquals(
            WatchSyncContract.ContinueOnWatchPayload(
                sessionId = RefFixtures.SAMPLE_SESSION_ID,
                profileId = RefFixtures.SAMPLE_PROFILE_ID,
                version = WatchSyncContract.HANDOFF_VERSION,
            ),
            opened.single(),
        )

        val decodedToPhone = WatchSyncContract.decodeContinueOnPhone(RefFixtures.CONTINUE_ON_PHONE_JSON.toByteArray(Charsets.UTF_8))
        assertEquals(
            WatchSyncContract.ContinueOnPhonePayload(
                sessionId = RefFixtures.SAMPLE_SESSION_ID,
                profileId = RefFixtures.SAMPLE_PROFILE_ID,
                version = WatchSyncContract.HANDOFF_VERSION,
            ),
            decodedToPhone,
        )

        val acceptedAck = WatchSyncContract.decodeAck(RefFixtures.CONFIG_ACK_ACCEPTED_JSON.toByteArray(Charsets.UTF_8))
        assertEquals(WatchSyncContract.ConfigAckPayload(accepted = true, host = RefFixtures.SAMPLE_HOST), acceptedAck)
    }

    @Test
    fun ackSendFailureDuringDisconnectDoesNotAcceptNativeGrant() = runTest {
        val accepted = mutableListOf<WatchSyncContract.ConfigSyncPayload>()
        val handler = WatchConfigSyncHandler(
            isPairedNode = { true },
            sendAck = { _, _, _ -> throw IllegalStateException("peer disconnected") },
            onAccepted = { _, payload -> accepted += payload },
        )
        assertFalse(handler.handle("paired-phone", RefFixtures.NATIVE_GRANT_CONFIG_JSON.toByteArray(Charsets.UTF_8)))
        assertTrue(accepted.isEmpty())
    }
}
