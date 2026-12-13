package com.hermes.mobile.ui.markdown

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class MarkdownPlainTextTest {
    @Test
    fun stripsInlineSyntax() {
        assertEquals(
            "Bold italic code link strike",
            MarkdownPlainText.strip("**Bold** *italic* `code` [link](https://x.com) ~~strike~~"),
        )
    }

    @Test
    fun stripsBlockSyntax() {
        val out = MarkdownPlainText.strip("## Title\n\n- one\n- two\n1. three\n> quoted\n\n---\nend")
        assertEquals("Title\n\none\ntwo\nthree\nquoted\n\nend", out)
    }

    @Test
    fun keepsFencedCodeBodyWithoutFenceMarkers() {
        val out = MarkdownPlainText.strip("Run:\n```sh\nls -la\n```\nDone")
        assertEquals("Run:\nls -la\nDone", out)
        assertFalse(out.contains("```"))
    }

    @Test
    fun flattensTables() {
        val out = MarkdownPlainText.strip("| A | B |\n| :-- | --- |\n| 1 | **2** |")
        assertEquals("A, B\n1, 2", out)
    }

    @Test
    fun blankAndPlainInputs() {
        assertEquals("", MarkdownPlainText.strip("  \n "))
        assertEquals("just text", MarkdownPlainText.strip("just text"))
    }

    @Test
    fun imageUsesAltText() {
        assertEquals("diagram", MarkdownPlainText.strip("![diagram](https://x.com/a.png)"))
    }
}
