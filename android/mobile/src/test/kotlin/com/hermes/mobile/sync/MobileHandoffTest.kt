package com.hermes.mobile.sync

import com.hermes.watch.protocol.WatchSyncContract
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MobileHandoffTest {
    @Test
    fun pairedNodeWithValidV1PayloadEnqueuesHandoff() = runTest {
        val coordinator = MobileHandoffCoordinator()
        val handler = MobileSessionHandoffHandler(
            isPairedNode = { it == "watch-1" },
            coordinator = coordinator,
        )

        val payload = WatchSyncContract.encodeContinueOnPhone(
            WatchSyncContract.ContinueOnPhonePayload(sessionId = "session-1", profileId = "work-profile"),
        )
        assertTrue(handler.handle("watch-1", payload))
        val pending = coordinator.pending.value
        assertNotNull(pending)
        assertEquals("session-1", pending!!.sessionId)
        assertEquals("work-profile", pending.profileId)

        val noProfileJson = """{"version":1,"sessionId":"session-2","extra":true}""".toByteArray()
        assertTrue(handler.handle("watch-1", noProfileJson))
        assertEquals("session-2", coordinator.pending.value?.sessionId)
        assertNull(coordinator.pending.value?.profileId)
    }

    @Test
    fun unpairedOrBlankNodeIsRejectedWithoutEnqueuing() = runTest {
        val coordinator = MobileHandoffCoordinator()
        var checks = 0
        val handler = MobileSessionHandoffHandler(
            isPairedNode = { node ->
                checks++
                node == "watch-1"
            },
            coordinator = coordinator,
        )

        val payload = WatchSyncContract.encodeContinueOnPhone(
            WatchSyncContract.ContinueOnPhonePayload(sessionId = "session-1", profileId = "p1"),
        )
        assertFalse(handler.handle("rogue-node", payload))
        assertFalse(handler.handle("", payload))
        assertEquals(1, checks)
        assertNull(coordinator.pending.value)
    }

    @Test
    fun unknownVersionIsIgnored() = runTest {
        val coordinator = MobileHandoffCoordinator()
        val handler = MobileSessionHandoffHandler(isPairedNode = { true }, coordinator = coordinator)

        val payloads = listOf(
            """{"version":2,"sessionId":"s1"}""",
            """{"version":0,"sessionId":"s1"}""",
            """{"version":"1","sessionId":"s1"}""",
            """{"sessionId":"s1"}""",
        )
        for (raw in payloads) {
            assertFalse(handler.handle("watch-1", raw.toByteArray()))
        }
        assertNull(coordinator.pending.value)
    }

    @Test
    fun oversizedAndInvalidIdsAreRejected() = runTest {
        val coordinator = MobileHandoffCoordinator()
        val handler = MobileSessionHandoffHandler(isPairedNode = { true }, coordinator = coordinator)

        val oversized = ByteArray(WatchSyncContract.MAX_HANDOFF_PAYLOAD_BYTES + 1) { 'a'.code.toByte() }
        assertFalse(handler.handle("watch-1", oversized))
        assertFalse(handler.handle("watch-1", "not-json".toByteArray()))

        val badIds = listOf("", " ", "../evil", "a/b", ".", "..", "x".repeat(WatchSyncContract.MAX_ID_LENGTH + 1))
        for (bad in badIds) {
            assertFalse(handler.handle("watch-1", """{"version":1,"sessionId":"$bad"}""".toByteArray()))
            assertFalse(handler.handle("watch-1", """{"version":1,"sessionId":"ok","profileId":"$bad"}""".toByteArray()))
        }
        assertNull(coordinator.pending.value)
    }

    @Test
    fun coordinatorConsecutiveEnqueuesAndMarkHandled() {
        val coordinator = MobileHandoffCoordinator()
        assertNull(coordinator.pending.value)

        coordinator.enqueue("s1", "p1")
        val first = coordinator.pending.value!!
        coordinator.enqueue("s2", null)
        val second = coordinator.pending.value!!

        assertTrue(second.id > first.id)
        assertEquals("s2", second.sessionId)
        assertNull(second.profileId)

        // Marking an older id handled does not clear the newer pending handoff.
        coordinator.markHandled(first.id)
        assertEquals(second, coordinator.pending.value)

        coordinator.markHandled(second.id)
        assertNull(coordinator.pending.value)
    }
}
