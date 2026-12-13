package com.hermes.watch.protocol

import com.hermes.watch.protocol.sse.SseEvent
import com.hermes.watch.protocol.sse.SseLimitExceededException
import com.hermes.watch.protocol.sse.SseParser
import com.hermes.watch.protocol.transport.BoundedLruMap
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LimitsTest {
    private fun parser(events: MutableList<SseEvent> = mutableListOf()) = SseParser(maxLineLength = 16, maxEventLength = 24) { events += it }

    @Test(expected = SseLimitExceededException::class)
    fun lineOverCapThrows() {
        parser().feedLine("data: " + "x".repeat(20))
    }

    @Test(expected = SseLimitExceededException::class)
    fun unterminatedChunkOverCapThrows() {
        parser().feedChunk("data: " + "x".repeat(20))
    }

    @Test(expected = SseLimitExceededException::class)
    fun eventOverCapThrows() {
        val p = parser()
        repeat(3) { p.feedLine("data: 0123456789") }
    }

    @Test
    fun readAllStopsBeforeBufferingAHugeLine() {
        val source = Buffer().writeUtf8("data: ok\n\n" + "x".repeat(1_000))
        val events = mutableListOf<SseEvent>()
        val failure = runCatching { parser(events).readAll(source) }.exceptionOrNull()
        assertTrue(failure is SseLimitExceededException)
        assertEquals(listOf(SseEvent("message", "ok")), events)
        // Only the scan window was pulled into memory, not the whole line.
        assertTrue(source.size > 900)
    }

    @Test
    fun readAllHandlesCrLfAndUnterminatedLastLine() {
        val events = mutableListOf<SseEvent>()
        parser(events).readAll(Buffer().writeUtf8("event: a\r\ndata: 1\r\n\r\ndata: 2"))
        assertEquals(listOf(SseEvent("a", "1"), SseEvent("message", "2")), events)
    }

    @Test
    fun lruDropsLeastRecentlyUsed() {
        val lru = BoundedLruMap<String, Long>(2)
        lru.put("a", 1)
        lru.put("b", 2)
        lru.get("a")
        lru.put("c", 3)
        assertEquals(2, lru.size)
        assertNull(lru.get("b"))
        assertEquals(1L, lru.get("a"))
        assertTrue(lru.containsKey("c"))
        assertFalse(lru.containsKey("b"))
    }
}
