package com.hermes.watch.protocol.sse

import okio.BufferedSource
import java.io.IOException

/** One server-sent event. [event] defaults to `message` when the block has no `event:` line. */
data class SseEvent(val event: String, val data: String, val id: String? = null)

/** Thrown when an SSE line or event is larger than the configured cap. */
class SseLimitExceededException(message: String) : IOException(message)

/**
 * Line-based Server-Sent Events parser. Feed it one line at a time (without the line terminator)
 * and call [finish] at end of stream. Handles comments, multi-line `data:` and the optional space
 * after the colon.
 *
 * A line longer than [maxLineLength] characters or an event whose data exceeds [maxEventLength]
 * characters throws [SseLimitExceededException], so a hostile server cannot grow memory without bound.
 */
class SseParser(
    private val maxLineLength: Int = DEFAULT_MAX_LINE,
    private val maxEventLength: Int = DEFAULT_MAX_EVENT,
    private val onEvent: (SseEvent) -> Unit,
) {

    private var eventName: String? = null
    private var id: String? = null
    private val data = StringBuilder()
    private var hasData = false

    fun feedLine(line: String) {
        if (line.length > maxLineLength) throw SseLimitExceededException("SSE line exceeds $maxLineLength characters")
        if (line.isEmpty()) {
            dispatch()
            return
        }
        if (line.startsWith(":")) return
        val idx = line.indexOf(':')
        val field = if (idx == -1) line else line.substring(0, idx)
        var value = if (idx == -1) "" else line.substring(idx + 1)
        if (value.startsWith(" ")) value = value.substring(1)
        when (field) {
            "event" -> eventName = value
            "data" -> {
                if (data.length + value.length + 1 > maxEventLength) {
                    throw SseLimitExceededException("SSE event exceeds $maxEventLength characters")
                }
                if (hasData) data.append('\n')
                data.append(value)
                hasData = true
            }
            "id" -> id = value
        }
    }

    /** Feeds a chunk that may contain several lines. Trailing partial lines are kept until the next chunk. */
    private val pending = StringBuilder()

    fun feedChunk(chunk: String) {
        pending.append(chunk)
        if (pending.indexOf("\n") == -1 && pending.length > maxLineLength) {
            throw SseLimitExceededException("SSE line exceeds $maxLineLength characters")
        }
        while (true) {
            val nl = pending.indexOf("\n")
            if (nl == -1) break
            var line = pending.substring(0, nl)
            if (line.endsWith("\r")) line = line.dropLast(1)
            pending.delete(0, nl + 1)
            feedLine(line)
        }
    }

    fun finish() {
        if (pending.isNotEmpty()) {
            feedLine(pending.toString().removeSuffix("\r"))
            pending.setLength(0)
        }
        dispatch()
    }

    /**
     * Reads [source] to the end, feeding each line. Never buffers more than [maxLineLength] bytes
     * (plus one) of an unterminated line, unlike `readUtf8Line`.
     */
    fun readAll(source: BufferedSource) {
        val scanLimit = maxLineLength.toLong() + 1
        while (true) {
            val nl = source.indexOf('\n'.code.toByte(), 0, scanLimit)
            val line = if (nl != -1L) {
                source.readUtf8(nl).also { source.skip(1) }
            } else {
                if (source.request(scanLimit)) throw SseLimitExceededException("SSE line exceeds $maxLineLength bytes")
                if (source.exhausted()) break
                source.readUtf8()
            }
            feedLine(line.removeSuffix("\r"))
        }
        finish()
    }

    private fun dispatch() {
        if (hasData) {
            onEvent(SseEvent(eventName?.ifEmpty { null } ?: "message", data.toString(), id))
        }
        eventName = null
        data.setLength(0)
        hasData = false
    }
}

const val DEFAULT_MAX_LINE: Int = 1 shl 20
const val DEFAULT_MAX_EVENT: Int = 4 shl 20
