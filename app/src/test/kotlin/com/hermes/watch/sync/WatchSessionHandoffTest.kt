package com.hermes.watch.sync

import com.hermes.watch.protocol.WatchSyncContract
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WatchSessionHandoffTest {
    @Test
    fun pairedNodeWithValidV1PayloadOpensSession() = runTest {
        val opened = mutableListOf<String>()
        val handler = WatchSessionHandoffHandler(
            isPairedNode = { it == "paired-phone" },
            onOpenSession = { opened += it },
        )

        val payload = WatchSyncContract.encodeContinueOnWatch(
            WatchSyncContract.ContinueOnWatchPayload(sessionId = "session-123"),
        )
        assertTrue(handler.handle("paired-phone", payload))
        assertEquals(listOf("session-123"), opened)

        val additiveV1 = """{"version":1,"sessionId":"session:2","extra":"ignored"}""".toByteArray()
        assertTrue(handler.handle("paired-phone", additiveV1))
        assertEquals(listOf("session-123", "session:2"), opened)
    }

    @Test
    fun unpairedOrBlankNodeIsRejectedWithoutOpeningSession() = runTest {
        val opened = mutableListOf<String>()
        var verifierCalls = 0
        val handler = WatchSessionHandoffHandler(
            isPairedNode = { node ->
                verifierCalls++
                node == "paired-phone"
            },
            onOpenSession = { opened += it },
        )

        val payload = WatchSyncContract.encodeContinueOnWatch(
            WatchSyncContract.ContinueOnWatchPayload(sessionId = "session-123"),
        )
        assertFalse(handler.handle("rogue-node", payload))
        assertFalse(handler.handle("   ", payload))
        assertEquals(1, verifierCalls)
        assertTrue(opened.isEmpty())
    }

    @Test
    fun unknownVersionIsIgnored() = runTest {
        val opened = mutableListOf<String>()
        val handler = WatchSessionHandoffHandler(
            isPairedNode = { true },
            onOpenSession = { opened += it },
        )

        val payloads = listOf(
            """{"version":2,"sessionId":"session-1"}""",
            """{"version":0,"sessionId":"session-1"}""",
            """{"version":"1","sessionId":"session-1"}""",
            """{"sessionId":"session-1"}""",
        )
        for (raw in payloads) {
            assertFalse(handler.handle("paired-phone", raw.toByteArray()))
        }
        assertTrue(opened.isEmpty())
    }

    @Test
    fun oversizedPayloadAndInvalidIdsAreRejected() = runTest {
        val opened = mutableListOf<String>()
        val handler = WatchSessionHandoffHandler(
            isPairedNode = { true },
            onOpenSession = { opened += it },
        )

        val oversized = ByteArray(WatchSyncContract.MAX_HANDOFF_PAYLOAD_BYTES + 1) { 'x'.code.toByte() }
        assertFalse(handler.handle("paired-phone", oversized))
        assertFalse(handler.handle("paired-phone", "not-json".toByteArray()))

        val badIds = listOf("", " ", "../etc", "a/b", "bad\nid", ".", "..", "x".repeat(WatchSyncContract.MAX_ID_LENGTH + 1))
        for (bad in badIds) {
            assertFalse(handler.handle("paired-phone", """{"version":1,"sessionId":"$bad"}""".toByteArray()))
        }
        assertTrue(opened.isEmpty())
    }

    @Test
    fun profileMismatch_nullWatchProfileIsMismatchWhenPhoneNamesOne() {
        assertTrue(isHandoffProfileMismatch(watchProfileId = null, payloadProfileId = "p1"))
        assertTrue(isHandoffProfileMismatch(watchProfileId = "p2", payloadProfileId = "p1"))
        assertFalse(isHandoffProfileMismatch(watchProfileId = "p1", payloadProfileId = "p1"))
        assertFalse(isHandoffProfileMismatch(watchProfileId = "p1", payloadProfileId = null))
        assertFalse(isHandoffProfileMismatch(watchProfileId = null, payloadProfileId = null))
    }

    @Test
    fun payloadCallbackRunsOnlyAfterSenderIsVerified() = runTest {
        var stateReads = 0
        val handler = WatchSessionHandoffHandler(
            isPairedNode = { it == "paired-phone" },
            onOpenPayload = { stateReads++ },
        )
        val payload = WatchSyncContract.encodeContinueOnWatch(
            WatchSyncContract.ContinueOnWatchPayload(sessionId = "session-123", profileId = "p1"),
        )
        assertFalse(handler.handle("rogue-node", payload))
        assertEquals(0, stateReads)
        assertTrue(handler.handle("paired-phone", payload))
        assertEquals(1, stateReads)
    }
}
