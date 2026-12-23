package com.hermes.watch.protocol

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AttachmentRulesTest {
    private fun bytes(vararg values: Int) = ByteArray(values.size) { values[it].toByte() }

    @Test
    fun imagesAreRecognisedByTheirBytes() {
        assertEquals("image/png", AttachmentRules.imageType(bytes(0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)))
        assertEquals("image/jpeg", AttachmentRules.imageType(bytes(0xFF, 0xD8, 0xFF, 0xE0)))
        assertEquals("image/gif", AttachmentRules.imageType("GIF89a..".toByteArray()))
        assertEquals("image/webp", AttachmentRules.imageType("RIFF0000WEBPVP8 ".toByteArray()))
        assertNull(AttachmentRules.imageType("RIFF0000WAVE".toByteArray()))
        assertNull(AttachmentRules.imageType("<svg/>".toByteArray()))
        assertNull(AttachmentRules.imageType(bytes(0x89)))
    }

    @Test
    fun documentTypesFollowTheDeclaredTypeOrTheExtension() {
        assertEquals("text/x-python", AttachmentRules.documentType("a.py", "text/x-python; charset=utf-8"))
        assertEquals("application/pdf", AttachmentRules.documentType("a", "application/pdf"))
        assertEquals("text/markdown", AttachmentRules.documentType("README.MD", "application/octet-stream"))
        assertEquals("application/json", AttachmentRules.documentType("a.json", null))
        assertNull(AttachmentRules.documentType("a.zip", "application/zip"))
        assertNull(AttachmentRules.documentType("a.txt", "video/mp4"))
        assertNull(AttachmentRules.documentType("noextension", null))
        // A provider's type goes into a data URL, so an odd one is not passed through.
        assertNull(AttachmentRules.documentType("x", "text/plain,evil"))
    }

    @Test
    fun sizeLimitIsInclusive() {
        val name = "a.txt"
        val largest = ByteArray(AttachmentRules.MAX_BYTES) { 'a'.code.toByte() }
        assertNull(AttachmentRules.rejection(AttachmentKind.DOCUMENT, name, null, largest))
        assertEquals(
            AttachmentRejection.TOO_LARGE,
            AttachmentRules.rejection(AttachmentKind.DOCUMENT, name, null, ByteArray(AttachmentRules.MAX_BYTES + 1)),
        )
        assertEquals(AttachmentRejection.EMPTY, AttachmentRules.rejection(AttachmentKind.IMAGE, name, null, ByteArray(0)))
    }

    @Test
    fun namesLoseDirectoriesAndHiddenCharacters() {
        assertEquals("agenda.txt", AttachmentRules.displayName("/sdcard/../agenda.txt"))
        assertEquals("b.txt", AttachmentRules.displayName("C:\\a\\b.txt"))
        // U+202E reverses the text after it, which would disguise the extension.
        assertEquals("invoicetxt.exe", AttachmentRules.displayName("invoice‮txt.exe"))
        assertEquals("ab.txt", AttachmentRules.displayName("a\n\u0000b.txt"))
        assertEquals("attachment", AttachmentRules.displayName("..."))
        assertEquals("attachment", AttachmentRules.displayName(null))
        val long = AttachmentRules.displayName("x".repeat(400) + ".pdf")
        assertEquals(120, long.length)
        assertTrue(long.endsWith(".pdf"))
    }
}
