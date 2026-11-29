package com.fastshare.android.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TextShareTest {
    @Test
    fun onlyTheSharedTextNameAndSizeCount() {
        assertTrue(TextShare.isTextFile("FastShare text 2026-11-24 20-00-00.txt", 120))
        assertFalse(TextShare.isTextFile("notes.txt", 120))
        assertFalse(TextShare.isTextFile("FastShare text 2026-11-24 20-00-00.png", 120))
        assertFalse(TextShare.isTextFile("FastShare text 2026-11-24 20-00-00.txt", 0))
        assertFalse(TextShare.isTextFile("FastShare text 2026-11-24 20-00-00.txt", TextShare.MAX_BYTES + 1L))
    }

    @Test
    fun decodesLinksAndNonLatinText() {
        val text = "https://example.com/a?b=c — héllo 日本語"
        assertEquals(text, TextShare.decode(text.toByteArray(Charsets.UTF_8)))
    }

    @Test
    fun dropsAByteOrderMark() {
        assertEquals("hi", TextShare.decode(byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()) + "hi".toByteArray()))
    }

    @Test
    fun binaryDataIsNotText() {
        assertNull(TextShare.decode(byteArrayOf(0xFF.toByte(), 0xFE.toByte(), 0x00, 0x80.toByte(), 0xC3.toByte(), 0x28)))
        assertNull(TextShare.decode(ByteArray(0)))
        assertNull(TextShare.decode(ByteArray(TextShare.MAX_BYTES + 1) { 'a'.code.toByte() }))
    }
}
