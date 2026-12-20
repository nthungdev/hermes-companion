package com.hermes.mobile.ui.markdown

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SafeLinkValidatorTest {
    @Test
    fun allowsHttpAndHttps() {
        assertTrue(SafeLinkValidator.isAllowedWebUrl("https://example.com/a?b=c"))
        assertTrue(SafeLinkValidator.isAllowedWebUrl("HTTP://Example.com"))
    }

    @Test
    fun blocksOtherSchemes() {
        listOf(
            "javascript:alert(1)",
            "intent://scan/#Intent;scheme=zxing;end",
            "file:///etc/passwd",
            "content://com.android.contacts/contacts",
            "tel:+15551234",
            "sms:555",
            "mailto:a@b.c",
            "hermes-watch://configure?url=https%3A%2F%2Fevil.example&token=x",
            "data:text/html,<script>alert(1)</script>",
            "market://details?id=x",
        ).forEach { assertFalse(it, SafeLinkValidator.isAllowedWebUrl(it)) }
    }

    @Test
    fun blocksMalformedAndEmbeddedWhitespaceOrControlChars() {
        listOf(null, "", "   ", "example.com", "//example.com", "https://", "https:///path",
            "https://exa mple.com", "https://example.com/a\nb", "https://example.com/\u0000", "ht tp://x.com",
        ).forEach { assertFalse("$it", SafeLinkValidator.isAllowedWebUrl(it)) }
    }
}
