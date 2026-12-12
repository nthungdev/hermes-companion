package com.hermes.watch.voice

import com.hermes.watch.data.SpeechRate
import com.hermes.watch.ui.conversation.GlanceSummary
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VoiceHelpersTest {
    @Test
    fun chunker_emitsSentencesAsDeltasArrive() {
        val chunker = SentenceChunker()
        assertEquals(emptyList<String>(), chunker.push("All six contai"))
        assertEquals(emptyList<String>(), chunker.push("ners are running."))
        assertEquals(listOf("All six containers are running."), chunker.push(" Jellyfin rest"))
        assertEquals(listOf("Jellyfin restarted!"), chunker.push("arted! Disk is at 61"))
        assertEquals(listOf("Disk is at 61.5 percent"), chunker.push(".5 percent") + chunker.flush())
        assertEquals(emptyList<String>(), chunker.flush())
    }

    @Test
    fun chunker_splitsOnNewlinesAndStripsMarkdown() {
        val chunker = SentenceChunker()
        assertEquals(listOf("Status", "All good"), chunker.push("**Status**\n- All good\n"))
        assertEquals(listOf("See docs"), chunker.push("See [docs](https://x.y)") + chunker.flush())
    }

    @Test
    fun chunker_cutsLongRunsAtSpaces() {
        val chunker = SentenceChunker(maxChunk = 20)
        val out = chunker.push("one two three four five six seven eight")
        assertTrue(out.all { it.length <= 20 })
        assertEquals("one two three four five six seven eight", (out + chunker.flush()).joinToString(" "))
    }

    @Test
    fun silenceDetector_firesOnceAfterSpeechThenQuiet() {
        val detector = SilenceDetector(speechDb = 4f, silenceDb = 2f, silenceMs = 1_000)
        assertFalse(detector.onRms(0f, 0)) // quiet before speech never fires
        assertFalse(detector.onRms(0f, 5_000))
        assertFalse(detector.onRms(7f, 5_100))
        assertFalse(detector.onRms(1f, 5_200))
        assertFalse(detector.onRms(3f, 5_700)) // mid level resets the quiet window
        assertFalse(detector.onRms(1f, 5_800))
        assertTrue(detector.onRms(1f, 6_800))
        assertFalse(detector.onRms(1f, 9_000))
        detector.reset()
        assertFalse(detector.onRms(1f, 10_000))
    }

    @Test
    fun approvalVoiceParser() {
        assertEquals(ApprovalVoiceParser.Answer.ALLOW_ONCE, ApprovalVoiceParser.parse("Yes"))
        assertEquals(ApprovalVoiceParser.Answer.ALLOW_ONCE, ApprovalVoiceParser.parse("okay go ahead"))
        assertEquals(ApprovalVoiceParser.Answer.ALWAYS_ALLOW, ApprovalVoiceParser.parse("always allow"))
        assertEquals(ApprovalVoiceParser.Answer.DECLINE, ApprovalVoiceParser.parse("no"))
        assertEquals(ApprovalVoiceParser.Answer.DECLINE, ApprovalVoiceParser.parse("don't allow that"))
        assertEquals(ApprovalVoiceParser.Answer.DECLINE, ApprovalVoiceParser.parse("no, never always"))
        assertNull(ApprovalVoiceParser.parse("what does it do"))
        assertNull(ApprovalVoiceParser.parse(""))
    }

    @Test
    fun glanceSummary() {
        assertEquals("", GlanceSummary.of("   "))
        assertEquals("All good.", GlanceSummary.of("All good. Details follow."))
        assertEquals("Disk at 61.5 percent.", GlanceSummary.of("Disk at 61.5 percent. More."))
        val long = "word ".repeat(40)
        val summary = GlanceSummary.of(long)
        assertTrue(summary.endsWith("…"))
        assertTrue(summary.length <= 90)
    }

    @Test
    fun speechRateSteps() {
        assertEquals(8, SpeechRate.STEPS.size)
        assertEquals(1.1f, SpeechRate.step(1.0f, 1))
        assertEquals(1.5f, SpeechRate.step(1.5f, 1))
        assertEquals(0.8f, SpeechRate.step(0.8f, -1))
        assertEquals(1.5f, SpeechRate.clamp(3f))
        assertEquals("1.2x", SpeechRate.label(1.2f))
    }
}
