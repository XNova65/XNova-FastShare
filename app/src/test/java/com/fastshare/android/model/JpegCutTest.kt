package com.fastshare.android.model

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream

class JpegCutTest {
    private fun seg(marker: Int, data: ByteArray): ByteArray {
        val length = data.size + 2
        return byteArrayOf(0xFF.toByte(), marker.toByte(), (length shr 8).toByte(), length.toByte()) + data
    }

    private fun bytes(vararg values: Int) = ByteArray(values.size) { values[it].toByte() }

    private val soi = bytes(0xFF, 0xD8)
    private val eoi = bytes(0xFF, 0xD9)
    private val exif = seg(0xE1, "Exif".toByteArray() + bytes(0, 0) + ByteArray(30) { 1 })
    private val xmp = seg(0xE1, "http://ns.adobe.com/xap/1.0/".toByteArray() + bytes(0) +
        "<x:xmpmeta GCamera:MotionPhoto=\"1\" Container:Directory=\"x\" exif:GPSLatitude=\"51,30N\"/>".toByteArray())
    private val mpf = seg(0xE2, "MPF".toByteArray() + bytes(0) + ByteArray(40) { 2 })
    private val dqt = seg(0xDB, ByteArray(65) { 3 })
    private val sos = seg(0xDA, ByteArray(10) { 4 })
    // Image data with a stuffed FF 00 and a restart marker, which are part of the data.
    private val scanData = bytes(0x12, 0x34, 0xFF, 0x00, 0x56, 0xFF, 0xD0, 0x78, 0xFF, 0xFF, 0xD3, 0x9A)
    private val mp4 = byteArrayOf(0, 0, 0, 24) + "ftypmp42".toByteArray() + ByteArray(12) + "©xyz+51.5074-000.1278/".toByteArray()

    private fun motionPhoto(): ByteArray {
        val out = ByteArrayOutputStream()
        listOf(soi, exif, xmp, mpf, dqt, sos, scanData, eoi, soi, sos, scanData, eoi, mp4, "SEFT".toByteArray()).forEach(out::write)
        return out.toByteArray()
    }

    private fun cut(input: ByteArray): ByteArray? {
        val out = ByteArrayOutputStream()
        return if (JpegCut.cut(input.inputStream(), out)) out.toByteArray() else null
    }

    @Test
    fun aMotionPhotoIsCutAtTheEndOfItsMainImage() {
        val result = cut(motionPhoto())!!
        val expected = ByteArrayOutputStream().apply { listOf(soi, exif, dqt, sos, scanData, eoi).forEach(::write) }.toByteArray()
        assertArrayEquals(expected, result)
        // No video, no XMP, no second image: nothing with a place in it is left.
        val text = String(result, Charsets.ISO_8859_1)
        assertFalse(text.contains("ftyp"))
        assertFalse(text.contains("xyz"))
        assertFalse(text.contains("GPSLatitude"))
        assertFalse(text.contains("MPF"))
        assertEquals(result.size.toLong(), JpegCut.endOfImage(result.inputStream()))
    }

    @Test
    fun progressiveScansWithTablesBetweenThemAreKept() {
        val dht = seg(0xC4, ByteArray(20) { 5 })
        val photo = ByteArrayOutputStream().apply { listOf(soi, exif, dqt, sos, scanData, dht, sos, scanData, eoi, mp4).forEach(::write) }.toByteArray()
        val expected = ByteArrayOutputStream().apply { listOf(soi, exif, dqt, sos, scanData, dht, sos, scanData, eoi).forEach(::write) }.toByteArray()
        assertArrayEquals(expected, cut(photo))
    }

    @Test
    fun brokenFilesAreNotCut() {
        // A segment length running past the end, a length below 2, and a file with no end marker.
        assertNull(cut(soi + bytes(0xFF, 0xE1, 0x7F, 0xFF) + ByteArray(10)))
        assertNull(cut(soi + bytes(0xFF, 0xE1, 0x00, 0x01) + dqt + sos + scanData + eoi))
        assertNull(cut(soi + exif + sos + scanData))
        assertNull(cut("not a jpeg".toByteArray()))
        assertNull(JpegCut.endOfImage((soi + exif + sos + scanData).inputStream()))
    }

    @Test
    fun endOfImageShowsDataAfterTheMainImage() {
        val photo = motionPhoto()
        val end = JpegCut.endOfImage(photo.inputStream())!!
        assertTrue(end < photo.size)
        assertEquals((soi + exif + xmp + mpf + dqt + sos + scanData + eoi).size.toLong(), end)
    }

    @Test
    fun scanSeesMotionPhotoSignsAndBrokenHeaders() {
        val photo = motionPhoto()
        val scan = PhotoPrivacy.scanMetadata(photo.inputStream())
        assertTrue(scan.jpeg)
        assertTrue(scan.motion)
        assertTrue(scan.xmpLocation)
        assertFalse(scan.malformed)
        val onlyMpf = PhotoPrivacy.scanMetadata((soi + exif + mpf + dqt + sos + scanData + eoi).inputStream())
        assertTrue(onlyMpf.motion)
        val plain = PhotoPrivacy.scanMetadata((soi + exif + dqt + sos + scanData + eoi).inputStream())
        assertFalse(plain.motion || plain.malformed)
        // A length that jumps past the end: the header walk can't be trusted.
        val broken = PhotoPrivacy.scanMetadata((soi + bytes(0xFF, 0xE1, 0x7F, 0xFF) + ByteArray(10)).inputStream())
        assertTrue(broken.malformed)
        val tooShort = PhotoPrivacy.scanMetadata((soi + bytes(0xFF, 0xE1, 0x00, 0x01) + dqt + sos + eoi).inputStream())
        assertTrue(tooShort.malformed)
    }

    @Test
    fun theLastBytesShowATrailer() {
        assertFalse(PhotoPrivacy.hasTrailer(ByteArray(14) + eoi))
        assertTrue(PhotoPrivacy.hasTrailer(ByteArray(12) + "SEFT".toByteArray()))
        assertTrue(PhotoPrivacy.hasTrailer(ByteArray(16) { 7 }))
        assertTrue(PhotoPrivacy.hasTrailer(ByteArray(0)))
    }
}
