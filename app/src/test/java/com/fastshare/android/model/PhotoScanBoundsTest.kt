package com.fastshare.android.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.InputStream

class PhotoScanBoundsTest {
    private val gps = "<rdf:Description exif:GPSLatitude=\"51,30.5N\"/>".toByteArray()
    private val exif = "Exif".toByteArray() + byteArrayOf(0, 0) + ByteArray(20)

    private fun jpegSegment(marker: Int, data: ByteArray): ByteArray {
        val length = data.size + 2
        return byteArrayOf(0xFF.toByte(), marker.toByte(), (length shr 8).toByte(), length.toByte()) + data
    }

    private fun jpeg(vararg before: ByteArray, after: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(byteArrayOf(0xFF.toByte(), 0xD8.toByte()))
        before.forEach { out.write(it) }
        out.write(jpegSegment(0xDA, ByteArray(10)))
        out.write(after)
        out.write(byteArrayOf(0xFF.toByte(), 0xD9.toByte()))
        return out.toByteArray()
    }

    private fun pngChunk(type: String, data: ByteArray): ByteArray {
        val n = data.size
        return byteArrayOf((n shr 24).toByte(), (n shr 16).toByte(), (n shr 8).toByte(), n.toByte()) + type.toByteArray() + data + ByteArray(4)
    }

    private fun png(vararg chunks: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(byteArrayOf(0x89.toByte(), 'P'.code.toByte(), 'N'.code.toByte(), 'G'.code.toByte(), 0x0D, 0x0A, 0x1A, 0x0A))
        chunks.forEach { out.write(it) }
        out.write(pngChunk("IEND", ByteArray(0)))
        return out.toByteArray()
    }

    /** Counts what is read, to prove the image data after the header is not. */
    private class Counting(bytes: ByteArray) : InputStream() {
        private val inner = bytes.inputStream()
        var read = 0L
        override fun read(): Int = inner.read().also { if (it >= 0) read++ }
        override fun read(b: ByteArray, off: Int, len: Int): Int = inner.read(b, off, len).also { if (it > 0) read += it }
        override fun skip(n: Long): Long = inner.skip(n)
    }

    @Test
    fun jpegIsReadOnlyUpToTheImageData() {
        val image = ByteArray(5_000_000) { 3 }
        val bytes = jpeg(jpegSegment(0xE1, exif), jpegSegment(0xE1, gps), after = image + gps)
        val input = Counting(bytes)
        val scan = PhotoPrivacy.scanMetadata(input)
        assertTrue(scan.exifMarker)
        assertTrue(scan.xmpLocation)
        assertTrue("read ${input.read} bytes", input.read < 100_000)
    }

    @Test
    fun jpegTextAfterTheImageStartIsNotALocation() {
        val bytes = jpeg(jpegSegment(0xE1, exif), after = gps)
        val scan = PhotoPrivacy.scanMetadata(bytes.inputStream())
        assertTrue(scan.exifMarker)
        assertFalse(scan.xmpLocation)
    }

    @Test
    fun pngSkipsImageDataButReadsTextChunks() {
        val image = ByteArray(5_000_000) { 9 }
        val withText = Counting(png(pngChunk("IHDR", ByteArray(13)), pngChunk("iTXt", gps), pngChunk("IDAT", image)))
        assertTrue(PhotoPrivacy.scanMetadata(withText).xmpLocation)
        assertTrue("read ${withText.read} bytes", withText.read < 100_000)
        val onlyInImage = png(pngChunk("IHDR", ByteArray(13)), pngChunk("IDAT", gps + image))
        assertFalse(PhotoPrivacy.scanMetadata(onlyInImage.inputStream()).xmpLocation)
    }

    @Test
    fun otherFormatsAreReadWhole() {
        val heic = ByteArray(100) + "ftypheic".toByteArray() + ByteArray(70_000) + gps
        assertTrue(PhotoPrivacy.scanMetadata(heic.inputStream()).xmpLocation)
        assertEquals(PhotoPrivacy.Scan(false, false), PhotoPrivacy.scanMetadata(ByteArray(10).inputStream()))
    }

    @Test
    fun onlySendsWaitForCleaning() {
        // Receiving (a PC calling, an accepted offer) never waits and never starts cleaning.
        assertFalse(PhotoPrivacy.sendMustWait(phoneSends = false, cleaning = true, switchOn = true, uncleaned = true))
        assertTrue(PhotoPrivacy.sendMustWait(phoneSends = true, cleaning = true, switchOn = false, uncleaned = false))
        assertTrue(PhotoPrivacy.sendMustWait(phoneSends = true, cleaning = false, switchOn = true, uncleaned = true))
        assertFalse(PhotoPrivacy.sendMustWait(phoneSends = true, cleaning = false, switchOn = false, uncleaned = true))
        assertFalse(PhotoPrivacy.sendMustWait(phoneSends = true, cleaning = false, switchOn = true, uncleaned = false))
    }
}
