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
}
