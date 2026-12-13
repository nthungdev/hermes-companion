package com.hermes.watch.ui

import com.hermes.watch.ui.conversation.ReplyChunks
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ReplyChunksTest {
    @Test
    fun groupsSentencesAndKeepsParagraphs() {
        val chunks = ReplyChunks.split("One. Two!\n\nThree? " + "Long sentence here. ".repeat(10).trim())
        assertEquals("One. Two!", chunks.first())
        assertTrue(chunks.drop(1).all { it.length <= 140 })
        assertEquals("Three?", chunks[1].substringBefore(' '))
        assertEquals(listOf("Streaming partial text"), ReplyChunks.split("  Streaming partial text "))
        assertTrue(ReplyChunks.split("   ").isEmpty())
    }

    @Test
    fun splitsLongSentencesWithoutDroppingText() {
        val text = "A long paragraph without sentence breaks ".repeat(15).trim()
        val chunks = ReplyChunks.split(text)
        assertTrue(chunks.size > 1)
        assertTrue(chunks.all { it.length <= 140 })
        assertEquals(text, chunks.joinToString(" "))
    }
}
