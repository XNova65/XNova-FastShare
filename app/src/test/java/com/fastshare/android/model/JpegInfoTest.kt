package com.fastshare.android.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.InputStream

class JpegInfoTest {
    private fun bytes(vararg v: Int) = ByteArray(v.size) { v[it].toByte() }
    private fun le16(v: Int) = bytes(v and 0xFF, (v shr 8) and 0xFF)
    private fun le32(v: Int) = bytes(v and 0xFF, (v shr 8) and 0xFF, (v shr 16) and 0xFF, (v shr 24) and 0xFF)
    private fun seg(marker: Int, data: ByteArray): ByteArray {
        val length = data.size + 2
        return bytes(0xFF, marker, length shr 8, length and 0xFF) + data
    }

    private val soi = bytes(0xFF, 0xD8)
    private val eoi = bytes(0xFF, 0xD9)
    private val dqt = seg(0xDB, ByteArray(65) { 3 })
    private val sos = seg(0xDA, ByteArray(10) { 4 })
    private val image = bytes(0x12, 0x34, 0xFF, 0x00, 0x56)

    /** An EXIF block; with [gps], IFD0 points to a GPS section holding a latitude. */
    private fun exif(gps: Boolean): ByteArray {
        val tiff = ByteArrayOutputStream()
        tiff.write("II".toByteArray()); tiff.write(le16(42)); tiff.write(le32(8))
        if (gps) {
            tiff.write(le16(1)); tiff.write(le16(0x8825)); tiff.write(le16(4)); tiff.write(le32(1)); tiff.write(le32(26)); tiff.write(le32(0))
            tiff.write(le16(1)); tiff.write(le16(0x0002)); tiff.write(le16(5)); tiff.write(le32(3)); tiff.write(le32(44)); tiff.write(le32(0))
            tiff.write(ByteArray(24) { 1 })
        } else {
            tiff.write(le16(1)); tiff.write(le16(0x010F)); tiff.write(le16(2)); tiff.write(le32(4)); tiff.write("Cam".toByteArray() + bytes(0)); tiff.write(le32(0))
        }
        return seg(0xE1, "Exif".toByteArray() + bytes(0, 0) + tiff.toByteArray())
    }

    private val ultraHdrXmp = seg(0xE1, "http://ns.adobe.com/xap/1.0/".toByteArray() + bytes(0) +
        "<x:xmpmeta><Container:Directory><Item:Semantic>GainMap</Item:Semantic></Container:Directory></x:xmpmeta>".toByteArray())
    private val motionXmp = seg(0xE1, "http://ns.adobe.com/xap/1.0/".toByteArray() + bytes(0) +
        "<x:xmpmeta GCamera:MotionPhoto=\"1\"/>".toByteArray())

    private fun secondaryImage(gps: Boolean) = soi + exif(gps) + dqt + sos + image + eoi

    /** A main image with an MPF index pointing at [second], which follows it. */
    private fun withMpf(mainExifGps: Boolean, second: ByteArray, xmp: ByteArray? = null): ByteArray {
        // The MPF segment has a fixed size, so the second image's place is known before it is written.
        fun mpf(secondOffset: Int): ByteArray {
            val tiff = ByteArrayOutputStream()
            tiff.write("II".toByteArray()); tiff.write(le16(42)); tiff.write(le32(8))
            tiff.write(le16(1)); tiff.write(le16(0xB002)); tiff.write(le16(7)); tiff.write(le32(32)); tiff.write(le32(26)); tiff.write(le32(0))
            tiff.write(le32(0)); tiff.write(le32(100)); tiff.write(le32(0)); tiff.write(le32(0))
            tiff.write(le32(0)); tiff.write(le32(second.size)); tiff.write(le32(secondOffset)); tiff.write(le32(0))
            return seg(0xE2, "MPF".toByteArray() + bytes(0) + tiff.toByteArray())
        }
        val before = soi + exif(mainExifGps) + (xmp ?: ByteArray(0))
        val tiffStart = before.size + 4 + 4 // segment marker and length, then "MPF\0"
        val main = before + mpf(0) + dqt + sos + image + eoi
        return before + mpf(main.size - tiffStart) + dqt + sos + image + eoi + second
    }

    /** A Samsung trailer holding blocks named [names]. */
    private fun samsungTrailer(vararg names: String): ByteArray {
        val out = ByteArrayOutputStream()
        val starts = mutableListOf<Int>()
        names.forEach { name ->
            starts += out.size()
            out.write(bytes(0, 0)); out.write(le16(0x0A01)); out.write(le32(name.length)); out.write(name.toByteArray()); out.write(ByteArray(8) { 6 })
        }
        val dirPos = out.size()
        val dir = ByteArrayOutputStream()
        dir.write("SEFH".toByteArray()); dir.write(le32(106)); dir.write(le32(names.size))
        starts.forEachIndexed { i, start ->
            dir.write(bytes(0, 0)); dir.write(le16(0x0A01)); dir.write(le32(dirPos - start)); dir.write(le32(16 + names[i].length))
        }
        out.write(dir.toByteArray()); out.write(le32(dir.size())); out.write("SEFT".toByteArray())
        return out.toByteArray()
    }

    private class Bytes(val data: ByteArray) : JpegInfo.Photo {
        override val size: Long get() = data.size.toLong()
        override fun readAt(position: Long, count: Int): ByteArray? =
            if (position < 0 || position + count > data.size) null else data.copyOfRange(position.toInt(), position.toInt() + count)
        override fun openAt(position: Long): InputStream? =
            if (position < 0 || position > data.size) null else data.inputStream(position.toInt(), data.size - position.toInt())
    }

    private fun needsCut(photo: ByteArray): Boolean {
        val scan = PhotoPrivacy.scanMetadata(photo.inputStream())
        return JpegInfo.needsCut(scan, mainLocation = false, photo = Bytes(photo))
    }

    @Test
    fun anUltraHdrPhotoWithoutLocationGoesAsItIs() {
        val photo = withMpf(mainExifGps = false, second = secondaryImage(gps = false), xmp = ultraHdrXmp)
        val scan = PhotoPrivacy.scanMetadata(photo.inputStream())
        assertEquals(1, scan.secondaryImages.size)
        assertFalse(scan.video || scan.exifGps || scan.malformed || scan.mpfBroken)
        assertFalse(needsCut(photo))
    }

    @Test
    fun aSecondImageWithALocationIsCut() {
        assertTrue(needsCut(withMpf(mainExifGps = false, second = secondaryImage(gps = true))))
        // The second image isn't where the index says: can't be checked, so it is cut.
        assertTrue(needsCut(withMpf(mainExifGps = false, second = ByteArray(40) { 9 })))
    }

    @Test
    fun theMainImageLocationIsFoundInItsExif() {
        val photo = soi + exif(gps = true) + dqt + sos + image + eoi
        val scan = PhotoPrivacy.scanMetadata(photo.inputStream())
        assertTrue(scan.exifGps)
        assertTrue(needsCut(photo))
        assertFalse(PhotoPrivacy.scanMetadata((soi + exif(gps = false) + dqt + sos + image + eoi).inputStream()).exifGps)
    }

    @Test
    fun aMotionPhotoIsCut() {
        val mp4 = bytes(0, 0, 0, 24) + "ftypmp42".toByteArray() + ByteArray(12)
        assertTrue(needsCut(soi + exif(false) + motionXmp + dqt + sos + image + eoi + mp4))
    }

    @Test
    fun aSamsungTrailerWithAVideoIsCutAndOneWithoutGoesAsItIs() {
        val plain = soi + exif(false) + dqt + sos + image + eoi
        assertEquals(listOf("MotionPhoto_Data"), JpegInfo.samsungEntries(Bytes(plain + samsungTrailer("MotionPhoto_Data"))))
        assertTrue(needsCut(plain + samsungTrailer("Image_UTC_Data", "MotionPhoto_Data")))
        assertFalse(needsCut(plain + samsungTrailer("Image_UTC_Data")))
        // A block the app doesn't know might hold anything: cut.
        assertTrue(needsCut(plain + samsungTrailer("Something_New")))
        // A broken directory: cut.
        assertTrue(needsCut(plain + bytes(1, 2, 3) + le32(5000) + "SEFT".toByteArray()))
    }

    @Test
    fun paddingGoesAsItIsAndUnknownDataIsCut() {
        val plain = soi + exif(false) + dqt + sos + image + eoi
        assertFalse(needsCut(plain))
        assertFalse(needsCut(plain + ByteArray(300)))
        assertFalse(needsCut(plain + ByteArray(30) { 0xFF.toByte() }))
        assertTrue(needsCut(plain + "some appended data".toByteArray()))
        assertEquals(JpegInfo.Trailer.None, JpegInfo.trailer(Bytes(plain)))
        assertEquals(JpegInfo.Trailer.Padding, JpegInfo.trailer(Bytes(plain + ByteArray(10))))
        assertEquals(JpegInfo.Trailer.Unknown, JpegInfo.trailer(Bytes(ByteArray(1))))
    }

    @Test
    fun brokenExifAndMpfCountAsLocation() {
        assertTrue(JpegInfo.exifHasGps("Exif".toByteArray() + bytes(0, 0) + "XX".toByteArray()))
        assertNull(JpegInfo.mpfImageOffsets("MPF".toByteArray() + bytes(0) + ByteArray(4), tiffStart = 0))
    }
}
