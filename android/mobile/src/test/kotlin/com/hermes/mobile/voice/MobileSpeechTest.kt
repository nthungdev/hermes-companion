package com.hermes.mobile.voice

import android.speech.SpeechRecognizer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MobileSpeechTest {
    @Test
    fun shortTextIsOneChunk() {
        assertEquals(listOf("hello"), AndroidMobileSpeechOutput.chunkForTts(" hello "))
        assertTrue(AndroidMobileSpeechOutput.chunkForTts("   ").isEmpty())
    }

    @Test
    fun longTextSplitsOnSentenceBoundariesWithinLimit() {
        val text = (1..200).joinToString(" ") { "Sentence number $it ends here." }
        val chunks = AndroidMobileSpeechOutput.chunkForTts(text, maxChars = 500)
        assertTrue(chunks.size > 1)
        assertTrue(chunks.all { it.length <= 500 })
        assertEquals(text.replace(" ", ""), chunks.joinToString("").replace(" ", "").replace("\n", ""))
    }

    @Test
    fun unbrokenTextStillSplitsWithoutSplittingSurrogates() {
        val text = "🚀".repeat(100)
        val chunks = AndroidMobileSpeechOutput.chunkForTts(text, maxChars = 51)
        assertTrue(chunks.all { it.length % 2 == 0 })
        assertEquals(text, chunks.joinToString(""))
    }

    @Test
    fun mapsRecognizerErrors() {
        assertEquals(MobileSpeechErrorKind.PERMISSION, AndroidMobileSpeechInput.kindFor(SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS))
        assertEquals(MobileSpeechErrorKind.NO_MATCH, AndroidMobileSpeechInput.kindFor(SpeechRecognizer.ERROR_NO_MATCH))
        assertEquals(MobileSpeechErrorKind.NETWORK, AndroidMobileSpeechInput.kindFor(SpeechRecognizer.ERROR_NETWORK))
        assertEquals(MobileSpeechErrorKind.OTHER, AndroidMobileSpeechInput.kindFor(SpeechRecognizer.ERROR_AUDIO))
    }
}
