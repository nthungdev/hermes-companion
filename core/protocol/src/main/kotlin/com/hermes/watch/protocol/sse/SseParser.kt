package com.hermes.watch.protocol.sse

/** One server-sent event. [event] defaults to `message` when the block has no `event:` line. */
data class SseEvent(val event: String, val data: String, val id: String? = null)

/**
 * Line-based Server-Sent Events parser. Feed it one line at a time (without the line terminator)
 * and call [finish] at end of stream. Handles comments, multi-line `data:` and the optional space
 * after the colon.
 */
class SseParser(private val onEvent: (SseEvent) -> Unit) {
    private var eventName: String? = null
    private var id: String? = null
    private val data = StringBuilder()
    private var hasData = false

    fun feedLine(line: String) {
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

    private fun dispatch() {
        if (hasData) {
            onEvent(SseEvent(eventName?.ifEmpty { null } ?: "message", data.toString(), id))
        }
        eventName = null
        data.setLength(0)
        hasData = false
    }
}
