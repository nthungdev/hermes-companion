package com.hermes.mobile.notifications

import org.junit.Assert.assertEquals
import org.junit.Test

class NotificationPreviewTest {
    @Test
    fun trimsOuterWhitespaceAndOmitsLinesAfterTheSecond() {
        assertEquals("", notificationPreview(" \n\t "))
        assertEquals("First\nSecond", notificationPreview(" \nFirst\nSecond\n "))
        assertEquals("First\nSecond\n…", notificationPreview("First\nSecond\nThird\nFourth"))
    }

    @Test
    fun truncatesAtTheCharacterLimitWithoutSplittingASurrogatePair() {
        val fullLength = "a".repeat(240)
        assertEquals(fullLength, notificationPreview(fullLength))
        assertEquals("$fullLength…", notificationPreview("${fullLength}b"))

        val prefix = "a".repeat(239)
        assertEquals("$prefix…", notificationPreview("$prefix\uD83D\uDE80"))
    }
}
