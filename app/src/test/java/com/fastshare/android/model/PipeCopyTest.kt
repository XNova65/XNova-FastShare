package com.fastshare.android.model

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PipeCopyTest {
    private val notes = ArrayList<String>()
    private val warnings = ArrayList<String>()
    private fun copy(source: InputStream, out: OutputStream) =
        PipeCopy.run(source, out, note = { notes += it }, warn = { message, _ -> warnings += message }, buffer = 8)

    /** A reader that takes [keep] bytes, then closes its end: the next write fails as Android's pipe does. */
    private class ClosesEarly(private val keep: Int) : OutputStream() {
        var taken = 0
        override fun write(b: Int) {
            if (taken >= keep) throw IOException("write failed: EPIPE (Broken pipe)")
            taken++
        }
    }

    @Test fun theWholeVideoIsCopied() {
        val video = ByteArray(100) { it.toByte() }
        val out = ByteArrayOutputStream()
        assertEquals(PipeCopy.End.Done, copy(video.inputStream(), out).end)
        assertArrayEquals(video, out.toByteArray())
        assertTrue(warnings.isEmpty())
    }

    @Test fun aThumbnailReaderThatStopsAfterTheHeaderIsNotAWarning() {
        // Redmi 9 Power: the preview's reader closed early and "couldn't be read" was logged, with no picture shown.
        val result = copy(ByteArray(10_000).inputStream(), ClosesEarly(keep = 32))
        assertEquals(PipeCopy.End.ReaderLeft, result.end)
        assertTrue("no warning: $warnings", warnings.isEmpty())
        assertEquals("only a debug note", 1, notes.size)
    }

    @Test fun aRealReadFailureIsAWarningAndReachesTheReader() {
        val broken = object : InputStream() {
            var n = 0
            override fun read(): Int = if (n++ < 20) 1 else throw IOException("The video changed since it was chosen")
        }
        val result = copy(broken, ByteArrayOutputStream())
        assertEquals("so the pipe is closed with an error, never as a short clean end", PipeCopy.End.Failed, result.end)
        assertEquals(listOf("A video without location couldn't be read"), warnings)
        assertEquals("The video changed since it was chosen", result.error?.message)
    }
}
