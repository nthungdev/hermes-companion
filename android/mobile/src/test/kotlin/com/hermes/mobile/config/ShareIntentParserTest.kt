package com.hermes.mobile.config

import android.app.Application
import android.content.Intent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class ShareIntentParserTest {
    private fun send(text: String?, type: String? = "text/plain", action: String = Intent.ACTION_SEND) =
        Intent(action).apply {
            this.type = type
            if (text != null) putExtra(Intent.EXTRA_TEXT, text)
        }

    @Test
    fun acceptsPlainTextShare() {
        val draft = ShareIntentParser.parse(send("  hello\r\nworld  "))
        assertEquals("hello\nworld", draft?.text)
        assertFalse(draft!!.wasTruncated)
    }

    @Test
    fun rejectsOtherActionsMimeTypesAndEmptyText() {
        assertNull(ShareIntentParser.parse(null))
        assertNull(ShareIntentParser.parse(send("x", action = Intent.ACTION_VIEW)))
        assertNull(ShareIntentParser.parse(send("x", type = "image/png")))
        assertNull(ShareIntentParser.parse(send("x", type = null)))
        assertNull(ShareIntentParser.parse(send(null)))
        assertNull(ShareIntentParser.parse(send("   \n ")))
    }

    @Test
    fun acceptsMimeTypeWithParameters() {
        assertEquals("x", ShareIntentParser.parse(send("x", type = "text/plain; charset=utf-8"))?.text)
    }

    @Test
    fun fallsBackToSubjectWhenTextMissing() {
        val intent = send(null).putExtra(Intent.EXTRA_SUBJECT, "Subject line")
        assertEquals("Subject line", ShareIntentParser.parse(intent)?.text)
    }

    @Test
    fun capsLengthAndFlagsTruncation() {
        val draft = ShareIntentParser.parse(send("a".repeat(ShareIntentParser.MAX_SHARED_TEXT_LENGTH + 500)))!!
        assertEquals(ShareIntentParser.MAX_SHARED_TEXT_LENGTH, draft.text.length)
        assertTrue(draft.wasTruncated)
    }

    @Test
    fun doesNotSplitSurrogatePairWhenTruncating() {
        val draft = ShareIntentParser.sanitize("ab🚀cd", maxLength = 3)!!
        assertEquals("ab", draft.text)
        assertTrue(draft.wasTruncated)
    }

    @Test
    fun stripsControlCharactersButKeepsNewlinesAndTabs() {
        val draft = ShareIntentParser.sanitize("a\u0000b\u0007\tc\nd")!!
        assertEquals("ab\tc\nd", draft.text)
    }
}
