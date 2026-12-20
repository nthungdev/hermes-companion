package com.hermes.watch.voice

import kotlinx.coroutines.flow.StateFlow

enum class SpeechOutputState {
    IDLE,
    SPEAKING,

    /** Audio focus was lost (phone call, alarm, notification). Queued text waits for [SpeechOutput.resume]. */
    INTERRUPTED,
}

data class VoiceOption(val name: String, val label: String)

/** Text-to-speech sink that accepts sentence chunks while a reply is still streaming. */
interface SpeechOutput {
    val state: StateFlow<SpeechOutputState>

    /** Queues one chunk (usually a sentence) behind anything already queued. */
    fun speak(text: String)

    /** Drops the queue and stops talking. */
    fun stop()

    /** Speaks the queue again from the chunk that was cut off by an interruption. */
    fun resume()

    fun setSpeed(speed: Float)
    fun setVoice(name: String?)
    suspend fun voices(): List<VoiceOption>
}

/**
 * Splits streamed text into speakable sentences so TTS can start before the reply finishes.
 *
 * A sentence ends at `.`, `!`, `?` or `…` followed by whitespace, or at a line break. Very long runs
 * without punctuation are cut at the last space before [maxChunk] characters.
 */
class SentenceChunker(private val maxChunk: Int = 220) {
    private val buffer = StringBuilder()

    fun push(delta: String): List<String> {
        buffer.append(delta)
        val out = mutableListOf<String>()
        while (true) {
            val end = findBoundary() ?: break
            val sentence = buffer.substring(0, end).trim()
            buffer.delete(0, end)
            if (sentence.isNotEmpty()) out += clean(sentence)
        }
        while (buffer.length > maxChunk) {
            val cut = buffer.lastIndexOf(" ", maxChunk).takeIf { it > 0 } ?: maxChunk
            val piece = buffer.substring(0, cut).trim()
            buffer.delete(0, cut)
            if (piece.isNotEmpty()) out += clean(piece)
        }
        return out.filter { it.isNotBlank() }
    }

    /** Returns whatever is left once the turn completes. */
    fun flush(): List<String> {
        val rest = clean(buffer.toString().trim())
        buffer.clear()
        return if (rest.isBlank()) emptyList() else listOf(rest)
    }

    fun reset() = buffer.clear()

    private fun findBoundary(): Int? {
        for (i in buffer.indices) {
            val c = buffer[i]
            if (c == '\n') return i + 1
            if (c == '.' || c == '!' || c == '?' || c == '…') {
                val next = buffer.getOrNull(i + 1) ?: return null
                // "1. " starts a numbered list item rather than ending a sentence.
                if (next.isWhitespace() && !LIST_NUMBER.matches(buffer.substring(lineStart(i), i + 1).trim())) return i + 1
            }
        }
        return null
    }

    private fun lineStart(index: Int): Int = buffer.lastIndexOf("\n", index).let { if (it < 0) 0 else it + 1 }

    // Markdown symbols and list markers read badly aloud.
    private fun clean(text: String): String =
        text.replace(Regex("""\[(.*?)]\(.*?\)"""), "$1")
            .replace(Regex("""[*_`#>]+"""), "")
            .replace(LIST_MARKER, "")
            .trim()

    private companion object {
        val LIST_NUMBER = Regex("""\d{1,3}[.)]""")
        val LIST_MARKER = Regex("""^\s*([-•]|\d{1,3}[.)])\s+""")
    }
}
