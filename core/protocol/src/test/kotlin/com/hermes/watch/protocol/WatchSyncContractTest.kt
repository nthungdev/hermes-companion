package com.hermes.watch.protocol

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WatchSyncContractTest {
    @Test
    fun configPayloadRoundTripsAndRedactsTokenInToString() {
        val payload = WatchSyncContract.ConfigSyncPayload(
            url = "https://hermes-api.hungnguyen.app",
            token = "secret-bearer-token",
            ticketEndpoint = "/api/ws/ticket",
            model = "hermes-agent",
        )

        val encoded = WatchSyncContract.encodeConfig(payload)
        val decoded = WatchSyncContract.decodeConfig(encoded)

        assertEquals(payload, decoded)
        val text = payload.toString()
        assertFalse(text.contains("secret-bearer-token"))
        assertTrue(text.contains("<redacted>"))
    }

    @Test
    fun ackPayloadRoundTrips() {
        val ack = WatchSyncContract.ConfigAckPayload(accepted = true, host = "hermes-api.hungnguyen.app")
        val decoded = WatchSyncContract.decodeAck(WatchSyncContract.encodeAck(ack))
        assertEquals(ack, decoded)
    }

    @Test
    fun rejectsOversizedAndInvalidPayloads() {
        val oversized = ByteArray(WatchSyncContract.MAX_PAYLOAD_BYTES + 1) { 'a'.code.toByte() }
        assertNull(WatchSyncContract.decodeConfig(oversized))
        assertNull(WatchSyncContract.decodeAck(oversized))
        assertNull(WatchSyncContract.decodeConfig("not-json".toByteArray()))
        assertNull(WatchSyncContract.decodeAck("{}".toByteArray()))
        assertNotNull(WatchSyncContract.decodeAck("""{"accepted":false}""".toByteArray()))
    }
}
