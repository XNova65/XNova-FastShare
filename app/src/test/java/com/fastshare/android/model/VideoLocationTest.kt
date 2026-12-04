package com.fastshare.android.model

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream

class VideoLocationTest {
    // ---- Small ISO BMFF files built by hand ----

    private fun latin1(text: String) = text.toByteArray(Charsets.ISO_8859_1)
    private fun int32(value: Long) = byteArrayOf((value ushr 24).toByte(), (value ushr 16).toByte(), (value ushr 8).toByte(), value.toByte())
    private fun int64(value: Long) = int32(value ushr 32) + int32(value and 0xFFFFFFFFL)
    private fun join(parts: Array<out ByteArray>): ByteArray = ByteArrayOutputStream().apply { parts.forEach { write(it) } }.toByteArray()

    /** The © box types are one byte, 0xA9, never the two bytes UTF-8 would give. */
    private val xyz = byteArrayOf(0xA9.toByte(), 'x'.code.toByte(), 'y'.code.toByte(), 'z'.code.toByte())

    private fun box(type: ByteArray, vararg parts: ByteArray): ByteArray {
        val payload = join(parts)
        return int32(8L + payload.size) + type + payload
    }
    private fun box(type: String, vararg parts: ByteArray) = box(latin1(type), *parts)
    /** A box with size 1 and a 64-bit largesize after the type. */
    private fun box64(type: String, vararg parts: ByteArray): ByteArray {
        val payload = join(parts)
        return int32(1) + latin1(type) + int64(16L + payload.size) + payload
    }
    /** A last box with size 0: it runs to the end of the file. */
    private fun boxToEnd(type: String, payload: ByteArray) = int32(0) + latin1(type) + payload

    private val ftyp = box("ftyp", latin1("isom"), int32(0), latin1("isommp42"))
    private val mvhd = box("mvhd", ByteArray(100))
    private val mdat = box("mdat", ByteArray(64) { (it * 7).toByte() })
    private val place = "+37.7749-122.4194/"
    private fun xyzBox(value: String = place) = box(xyz, int32(value.length.toLong()).copyOfRange(2, 4), int32(0x15C7).copyOfRange(2, 4), latin1(value))
    private fun hdlr(kind: String) = box("hdlr", ByteArray(4), ByteArray(4), latin1(kind), ByteArray(12), byteArrayOf(0))
    private fun data(value: String) = box("data", int32(1), int32(0), latin1(value))
    private fun keys(vararg names: String) = box("keys", ByteArray(4), int32(names.size.toLong()),
        *names.map { int32(8L + it.length) + latin1("mdta") + latin1(it) }.toTypedArray())
    private fun item(index: Int, value: String) = box(int32(index.toLong()), data(value))

    private class Bytes(val data: ByteArray) : VideoLocation.Source {
        override val size: Long get() = data.size.toLong()
        override fun readAt(position: Long, count: Int): ByteArray? =
            if (position < 0 || count < 0 || position + count > data.size) null else data.copyOfRange(position.toInt(), position.toInt() + count)
    }

    private fun plan(file: ByteArray) = VideoLocation.plan(Bytes(file))

    private fun applied(file: ByteArray): ByteArray {
        val plan = plan(file)
        assertFalse("the file should be readable", plan.malformed)
        val out = file.copyOf()
        plan.patches.forEach { it.bytes.copyInto(out, it.position.toInt()) }
        return out
    }

    private fun contains(haystack: ByteArray, needle: ByteArray): Boolean =
        (0..haystack.size - needle.size).any { i -> needle.indices.all { haystack[i + it] == needle[it] } }

    private fun assertCleanAfter(file: ByteArray): ByteArray {
        assertTrue("a location should be found", plan(file).patches.isNotEmpty())
        val out = applied(file)
        assertEquals("the size never changes", file.size, out.size)
        val again = plan(out)
        assertFalse(again.malformed)
        assertTrue("nothing is left to remove", again.patches.isEmpty())
        return out
    }

    // ---- Which files are videos ----

    @Test fun videosAreKnownByNameOrType() {
        assertTrue(VideoLocation.isVideo("VID_1.mp4", ""))
        assertTrue(VideoLocation.isVideo("clip.MOV", ""))
        assertTrue(VideoLocation.isVideo("a.3gp", ""))
        assertTrue(VideoLocation.isVideo("a.m4v", ""))
        assertTrue(VideoLocation.isVideo("video", "video/quicktime"))
        assertTrue(VideoLocation.isVideo("video", "video/3gpp"))
        assertTrue(VideoLocation.isVideo("video", "VIDEO/MP4"))
        assertFalse(VideoLocation.isVideo("a.jpg", "image/jpeg"))
        assertFalse(VideoLocation.isVideo("a.mkv", "video/x-matroska"))
        assertFalse(VideoLocation.isVideo("a.webm", "video/webm"))
    }

    // ---- Location boxes ----

    @Test fun aPhoneVideosPlaceInMoovUdtaBecomesAnEmptyFreeBox() {
        val udta = box("udta", xyzBox())
        val file = ftyp + mdat + box("moov", mvhd, udta)
        val out = assertCleanAfter(file)
        val at = file.size - udta.size + 8
        assertArrayEquals("renamed to free", latin1("free"), out.copyOfRange(at + 4, at + 8))
        assertFalse("the place itself is gone", contains(out, latin1("37.7749")))
        assertTrue("the rest of the box is zeros", out.copyOfRange(at + 8, at + xyzBox().size).all { it == 0.toByte() })
        assertArrayEquals("the media before it is untouched", (ftyp + mdat), out.copyOfRange(0, ftyp.size + mdat.size))
    }

    @Test fun aTwoByteUtf8TypeIsNotTakenForAPlace() {
        val wrong = box("©xyz".toByteArray(Charsets.UTF_8).copyOfRange(0, 4), latin1(place))
        val plan = plan(ftyp + box("moov", mvhd, box("udta", wrong)))
        assertFalse(plan.malformed)
        assertTrue(plan.patches.isEmpty())
    }

    @Test fun a3gppLociInTrakUdtaIsRemoved() {
        val loci = box("loci", ByteArray(4), int32(0x15C7).copyOfRange(2, 4), latin1("Home"), byteArrayOf(0), ByteArray(1), int32(0x00250000), int32(0x00140000), int32(0))
        val file = ftyp + box("moov", mvhd, box("trak", box("tkhd", ByteArray(84)), box("udta", loci))) + mdat
        val out = assertCleanAfter(file)
        assertFalse(contains(out, latin1("loci")))
        assertFalse(contains(out, latin1("Home")))
    }

    @Test fun anIphoneLocationInQuickTimeMetadataIsBlankedAndTheMakeKept() {
        val meta = box("meta", hdlr("mdta"), keys("com.apple.quicktime.make", "com.apple.quicktime.location.ISO6709"),
            box("ilst", item(1, "Apple"), item(2, "+37.3349-122.0090+010.000/")))
        val out = assertCleanAfter(ftyp + mdat + box("moov", mvhd, meta))
        assertFalse(contains(out, latin1("37.3349")))
        assertTrue("other details stay", contains(out, latin1("Apple")))
    }

    @Test fun keysAfterIlstAreStillMatched() {
        val meta = box("meta", hdlr("mdta"), box("ilst", item(1, "+12.0000+034.0000/"), item(2, "iPhone")),
            keys("com.apple.quicktime.location.ISO6709", "com.apple.quicktime.model"))
        val out = assertCleanAfter(ftyp + box("moov", mvhd, meta) + mdat)
        assertFalse(contains(out, latin1("+12.0000")))
        assertTrue(contains(out, latin1("iPhone")))
    }

    @Test fun anIsoMetaWithVersionBytesAndAnIlstPlaceIsCleaned() {
        val meta = box("meta", ByteArray(4), hdlr("mdir"), box("ilst", box(xyz, data(place))))
        val out = assertCleanAfter(ftyp + box("moov", mvhd, box("udta", meta)) + mdat)
        assertFalse(contains(out, latin1("37.7749")))
    }

    @Test fun xmpInUdtaLosesOnlyItsLocationFields() {
        val xmp = "<x:xmpmeta><rdf:RDF><rdf:Description xmp:CreateDate=\"2026-01-02\" exif:GPSLatitude=\"37,46.494N\" " +
            "exif:GPSLongitude='122,25.164W'><exif:GPSAltitude>12/1</exif:GPSAltitude><photoshop:City>Paris</photoshop:City>" +
            "</rdf:Description></rdf:RDF></x:xmpmeta>"
        val out = assertCleanAfter(ftyp + box("moov", mvhd, box("udta", box("XMP_", latin1(xmp)))) + mdat)
        val text = String(out, Charsets.ISO_8859_1)
        assertFalse(text.contains("GPS"))
        assertFalse(text.contains("46.494"))
        assertFalse(text.contains("Paris"))
        assertTrue("other XMP stays", text.contains("xmp:CreateDate=\"2026-01-02\""))
        assertTrue("still well-formed", text.contains("<rdf:Description xmp:CreateDate=\"2026-01-02\" "))
    }

    @Test fun xmpInATopLevelUuidBoxIsCleaned() {
        val uuid = VideoLocation.XMP_UUID
        val xmp = "<rdf:Description exif:GPSLatitude=\"1,2N\" exif:GPSLongitude=\"3,4E\"/>"
        val out = assertCleanAfter(ftyp + box("moov", mvhd) + box("uuid", uuid, latin1(xmp)) + mdat)
        assertFalse(String(out, Charsets.ISO_8859_1).contains("GPSLatitude"))
    }

    @Test fun xmpWithALocationThatCantBeBlankedFailsClosed() {
        val xmp = "<rdf:Description><exif:GPSLatitude>37,46N</rdf:Description>"
        assertTrue(plan(ftyp + box("moov", mvhd, box("udta", box("XMP_", latin1(xmp)))) + mdat).malformed)
    }

    @Test fun xmpThatIsNotUtf8FailsClosed() {
        val utf16 = "<rdf:Description exif:GPSLatitude=\"1,2N\"/>".toByteArray(Charsets.UTF_16LE)
        assertTrue(plan(ftyp + box("moov", mvhd, box("udta", box("XMP_", utf16)))).malformed)
        val utf16be = "<rdf:Description exif:GPSLatitude=\"1,2N\"/>".toByteArray(Charsets.UTF_16BE)
        assertTrue(plan(ftyp + box("moov", mvhd) + box("uuid", VideoLocation.XMP_UUID, utf16be)).malformed)
    }

    // ---- Box sizes ----

    @Test fun sixtyFourBitSizesAreFollowed() {
        val file = ftyp + box64("mdat", ByteArray(40)) + box64("moov", mvhd, box("udta", xyzBox()))
        val out = assertCleanAfter(file)
        assertFalse(contains(out, latin1("37.7749")))
        assertArrayEquals("the largesize itself is kept", file.copyOfRange(0, ftyp.size + 56), out.copyOfRange(0, ftyp.size + 56))
    }

    @Test fun moovAtTheStartAndALastBoxRunningToTheEnd() {
        val file = ftyp + box("moov", mvhd, box("udta", xyzBox())) + boxToEnd("mdat", ByteArray(500))
        assertCleanAfter(file)
    }

    @Test fun aVideoWithoutLocationNeedsNothing() {
        val plan = plan(ftyp + mdat + box("moov", mvhd, box("udta", box("name", latin1("Holiday")))))
        assertFalse(plan.malformed)
        assertTrue(plan.patches.isEmpty())
    }

    // ---- Fail closed ----

    @Test fun filesThatCantBeWalkedFailClosed() {
        assertTrue("box past the end", plan(ftyp + int32(9999) + latin1("moov") + mvhd).malformed)
        assertTrue("box smaller than its header", plan(ftyp + int32(4) + latin1("moov")).malformed)
        assertTrue("no moov", plan(ftyp + mdat).malformed)
        assertTrue("two moov", plan(ftyp + box("moov", mvhd) + box("moov", mvhd)).malformed)
        assertTrue("trailing bytes", plan(ftyp + box("moov", mvhd) + byteArrayOf(1, 2, 3)).malformed)
        assertTrue("empty", plan(ByteArray(0)).malformed)
        val badChild = int32(500) + latin1("udta") + xyzBox()
        assertTrue("child past its parent", plan(ftyp + box("moov", mvhd, badChild)).malformed)
        val zeroChild = boxToEnd("udta", xyzBox())
        assertTrue("size 0 inside a box", plan(ftyp + box("moov", mvhd, zeroChild)).malformed)
        val badKeys = box("meta", hdlr("mdta"), box("keys", ByteArray(4), int32(3), int32(4) + latin1("mdta")))
        assertTrue("broken keys", plan(ftyp + box("moov", mvhd, badKeys)).malformed)
        assertTrue("negative largesize", plan(ftyp + int32(1) + latin1("moov") + int64(-5)).malformed)
    }
}
