package com.hermes.watch.sync

import com.hermes.watch.protocol.WatchSyncContract
import com.hermes.watch.testing.InMemoryQuickPrompts
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WatchConfigListenerServiceTest {
    @Test
    fun savesValidQuickPromptsAndSendsAcceptedAck() = runTest {
        val repo = InMemoryQuickPrompts()
        val acks = mutableListOf<Triple<String, String, ByteArray>>()
        val handler = WatchQuickPromptsSyncHandler(repo) { nodeId, path, payload ->
            acks += Triple(nodeId, path, payload)
        }

        val bytes = WatchSyncContract.encodeQuickPrompts(
            WatchSyncContract.QuickPromptsSyncPayload(listOf("Morning brief", "Check pods")),
        )
        handler.handle("phone-node", bytes)

        assertEquals(listOf("Morning brief", "Check pods"), repo.prompts.first())
        assertEquals(1, acks.size)
        val (nodeId, path, ackBytes) = acks.single()
        assertEquals("phone-node", nodeId)
        assertEquals(WatchSyncContract.QUICK_PROMPTS_ACK_PATH, path)
        val ack = WatchSyncContract.decodeQuickPromptsAck(ackBytes)
        assertNotNull(ack)
        assertTrue(ack!!.accepted)
        assertEquals(2, ack.count)
    }

    @Test
    fun rejectsInvalidQuickPromptsAndKeepsExistingPrompts() = runTest {
        val repo = InMemoryQuickPrompts()
        repo.setPrompts(listOf("Existing prompt"))
        val acks = mutableListOf<Triple<String, String, ByteArray>>()
        val handler = WatchQuickPromptsSyncHandler(repo) { nodeId, path, payload ->
            acks += Triple(nodeId, path, payload)
        }

        val oversized = ByteArray(WatchSyncContract.MAX_PAYLOAD_BYTES + 1) { 'x'.code.toByte() }
        handler.handle("phone-node", oversized)

        assertEquals(listOf("Existing prompt"), repo.prompts.first())
        assertEquals(1, acks.size)
        val ack = WatchSyncContract.decodeQuickPromptsAck(acks.single().third)
        assertNotNull(ack)
        assertFalse(ack!!.accepted)
        assertNotNull(ack.reason)
    }

    @Test
    fun rejectsQuickPromptsFromUnpairedNode() = runTest {
        val repo = InMemoryQuickPrompts()
        repo.setPrompts(listOf("Existing prompt"))
        val acks = mutableListOf<Triple<String, String, ByteArray>>()
        val handler = WatchQuickPromptsSyncHandler(
            quickPromptsRepository = repo,
            sendAck = { nodeId, path, payload -> acks += Triple(nodeId, path, payload) },
            isPairedNode = { it == "trusted-phone" },
        )

        val bytes = WatchSyncContract.encodeQuickPrompts(
            WatchSyncContract.QuickPromptsSyncPayload(listOf("Spoofed prompt")),
        )
        handler.handle("rogue-node", bytes)

        assertEquals(listOf("Existing prompt"), repo.prompts.first())
        assertTrue(acks.isEmpty())
    }

    @Test
    fun acceptsStaticConfigFromPairedNodeWithoutSendingRejectionAck() = runTest {
        val acks = mutableListOf<Triple<String, String, ByteArray>>()
        val accepted = mutableListOf<Pair<String, WatchSyncContract.ConfigSyncPayload>>()
        val handler = WatchConfigSyncHandler(
            isPairedNode = { it == "trusted-phone" },
            sendAck = { nodeId, path, payload -> acks += Triple(nodeId, path, payload) },
            onAccepted = { nodeId, payload -> accepted += nodeId to payload },
        )

        val payload = WatchSyncContract.ConfigSyncPayload(
            url = "https://gateway.example.test",
            token = "static-token",
            ticketEndpoint = "/api/auth/ws-ticket",
            profileId = "profile-1",
        )
        assertTrue(handler.handle("trusted-phone", WatchSyncContract.encodeConfig(payload)))
        assertEquals(listOf("trusted-phone" to payload), accepted)
        assertTrue(acks.isEmpty())
    }

    @Test
    fun rejectsConfigFromUnpairedOrBlankNodeWithoutAckOrLaunch() = runTest {
        val acks = mutableListOf<Triple<String, String, ByteArray>>()
        val accepted = mutableListOf<WatchSyncContract.ConfigSyncPayload>()
        var verifierCalls = 0
        val handler = WatchConfigSyncHandler(
            isPairedNode = {
                verifierCalls++
                it == "trusted-phone"
            },
            sendAck = { nodeId, path, payload -> acks += Triple(nodeId, path, payload) },
            onAccepted = { _, payload -> accepted += payload },
        )

        val bytes = WatchSyncContract.encodeConfig(
            WatchSyncContract.ConfigSyncPayload(url = "https://gateway.example.test", token = "secret"),
        )
        assertFalse(handler.handle("rogue-node", bytes))
        assertFalse(handler.handle("  ", bytes))
        assertEquals(1, verifierCalls)
        assertTrue(acks.isEmpty())
        assertTrue(accepted.isEmpty())
    }

    @Test
    fun rejectsInvalidConfigVersionsAndKindsWithSpecificReasons() = runTest {
        val cases = listOf(
            ByteArray(WatchSyncContract.MAX_PAYLOAD_BYTES + 1) { 'x'.code.toByte() } to "Payload too large",
            """{"url":"https://g.test","token":"t","version":2}""".toByteArray() to "Unsupported config version",
            """{"url":"https://g.test","token":"t","authKind":"oauth-device"}""".toByteArray() to "Unsupported sign-in kind",
            """{"url":"https://g.test","token":"t","authKind":"native"}""".toByteArray() to "Incomplete sign-in grant",
            "not-json".toByteArray() to "Invalid payload",
        )

        for ((bytes, expectedReason) in cases) {
            val acks = mutableListOf<Triple<String, String, ByteArray>>()
            val accepted = mutableListOf<WatchSyncContract.ConfigSyncPayload>()
            val handler = WatchConfigSyncHandler(
                isPairedNode = { true },
                sendAck = { nodeId, path, payload -> acks += Triple(nodeId, path, payload) },
                onAccepted = { _, payload -> accepted += payload },
            )
            assertFalse(handler.handle("trusted-phone", bytes))
            assertTrue(accepted.isEmpty())
            assertEquals(1, acks.size)
            assertEquals(WatchSyncContract.CONFIG_ACK_PATH, acks.single().second)
            val ack = WatchSyncContract.decodeAck(acks.single().third)
            assertNotNull(ack)
            assertFalse(ack!!.accepted)
            assertEquals(expectedReason, ack.reason)
        }
    }

    @Test
    fun rejectsNativeGrantConfigInsteadOfDowngradingToStaticToken() = runTest {
        val acks = mutableListOf<Triple<String, String, ByteArray>>()
        val accepted = mutableListOf<WatchSyncContract.ConfigSyncPayload>()
        val handler = WatchConfigSyncHandler(
            isPairedNode = { true },
            sendAck = { nodeId, path, payload -> acks += Triple(nodeId, path, payload) },
            onAccepted = { _, payload -> accepted += payload },
        )

        val native = WatchSyncContract.ConfigSyncPayload(
            url = "https://gateway.example.test",
            token = "access-token",
            authKind = WatchSyncContract.AUTH_KIND_NATIVE,
            refreshToken = "refresh-token",
            expiresAt = 1_800_000_000_000L,
        )
        assertFalse(handler.handle("trusted-phone", WatchSyncContract.encodeConfig(native)))
        assertTrue(accepted.isEmpty())
        assertEquals(1, acks.size)
        val ack = WatchSyncContract.decodeAck(acks.single().third)
        assertNotNull(ack)
        assertFalse(ack!!.accepted)
        assertEquals("Watch does not support native sign-in grants yet", ack.reason)
    }

    @Test
    fun swallowsNonCancellationAckFailureWithoutLaunchingConfig() = runTest {
        val accepted = mutableListOf<WatchSyncContract.ConfigSyncPayload>()
        val handler = WatchConfigSyncHandler(
            isPairedNode = { true },
            sendAck = { _, _, _ -> throw IllegalStateException("node disconnected") },
            onAccepted = { _, payload -> accepted += payload },
        )

        val native = WatchSyncContract.ConfigSyncPayload(
            url = "https://gateway.example.test",
            token = "access-token",
            authKind = WatchSyncContract.AUTH_KIND_NATIVE,
            refreshToken = "refresh-token",
            expiresAt = 1_800_000_000_000L,
        )
        assertFalse(handler.handle("trusted-phone", WatchSyncContract.encodeConfig(native)))
        assertFalse(handler.handle("trusted-phone", "not-json".toByteArray()))
        assertTrue(accepted.isEmpty())
    }
}
