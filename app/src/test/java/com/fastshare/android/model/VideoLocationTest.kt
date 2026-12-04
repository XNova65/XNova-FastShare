package com.fastshare.android.model

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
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

    /** Reads only forwards, as a stream from another app can: a read behind the last one fails the test. */
    private class Bytes(val data: ByteArray) : VideoLocation.Source {
        private var at = 0L
        override val size: Long get() = data.size.toLong()
        override fun readAt(position: Long, count: Int): ByteArray? {
            check(position >= at) { "read backwards from $at to $position" }
            if (position < 0 || count < 0 || position + count > data.size) return null
            at = position + count
            return data.copyOfRange(position.toInt(), position.toInt() + count)
        }
    }

    private fun plan(file: ByteArray) = VideoLocation.plan { Bytes(file) }
    private fun prepare(file: ByteArray, maxDetails: Long = 64L * 1024 * 1024) = VideoLocation.prepare({ Bytes(file) }, maxDetails)

    private fun handlerBox(kind: String) = box("hdlr", ByteArray(4), ByteArray(4), latin1(kind), ByteArray(12), byteArrayOf(0))
    private fun stsd(vararg entries: ByteArray) = box("stsd", ByteArray(4), int32(entries.size.toLong()), *entries)
    private fun trak(handler: String, vararg entries: ByteArray, extra: ByteArray = ByteArray(0)) =
        box("trak", box("tkhd", ByteArray(84)), box("mdia", box("mdhd", ByteArray(24)), handlerBox(handler),
            box("minf", box("stbl", stsd(*entries), box("stco", ByteArray(4), int32(1), int32(4096))))), extra)
    private val videoTrak = trak("vide", box("avc1", ByteArray(78)))

    /** Everything [file] sends as, read through the patched stream [chunk] bytes at a time. */
    private fun streamed(file: ByteArray, original: ByteArray = file, chunk: Int = 7): ByteArray {
        val prepared = prepare(file) as VideoLocation.Prepared
        val out = java.io.ByteArrayOutputStream()
        VideoLocation.PatchedStream(original.inputStream(), prepared).use { input ->
            val buffer = ByteArray(chunk)
            while (true) {
                val n = input.read(buffer, 0, chunk)
                if (n < 0) break
                assertTrue("read never returns 0", n > 0)
                out.write(buffer, 0, n)
            }
        }
        return out.toByteArray()
    }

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

    // ---- What is sent versus what is pictured ----

    /**
     * A video chosen with location off: its picture is drawn from the original (ReadFrom.preview), which still has the
     * place; what is sent is the cleaned stream, which never does. Guards against the preview's source being reused to send.
     */
    @Test fun theCleanedStreamSentForAVideoNeverCarriesThePlace() {
        val file = ftyp + mdat + box("moov", mvhd, box("udta", xyzBox()))
        assertTrue("the original keeps it: it is only pictured on this phone", contains(file, latin1("37.7749")))
        val sent = streamed(file)
        assertEquals("the same size as announced", file.size, sent.size)
        assertFalse("the place is not in what is sent", contains(sent, latin1("37.7749")))
        assertEquals("the address it is chosen as goes without location", LocationSetting.Open.WithoutLocation,
            ReadFrom.send("content://com.fastshare.android.nolocation/id/VID.mp4", sendLocation = true, stillOriginal = false))
        assertEquals("the picture comes from the original address", "content://media/external/video/media/7",
            ReadFrom.preview("content://com.fastshare.android.nolocation/id/VID.mp4") { "content://media/external/video/media/7" })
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
        assertTrue("not taken for a place box, but the place in it is still caught", plan.malformed)
        assertTrue(plan.patches.isEmpty())
    }

    @Test fun a3gppLociInTrakUdtaIsRemoved() {
        val loci = box("loci", ByteArray(4), int32(0x15C7).copyOfRange(2, 4), latin1("Home"), byteArrayOf(0), ByteArray(1), int32(0x00250000), int32(0x00140000), int32(0))
        val file = ftyp + box("moov", mvhd, trak("vide", box("avc1", ByteArray(78)), extra = box("udta", loci))) + mdat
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

    // ---- Review fixes: more places a location can be ----

    @Test fun gpsBoxesAreFreedToo() {
        val out = assertCleanAfter(ftyp + box("moov", mvhd, box("udta", box("gps ", latin1("N 48.8577 E 2.2950")), box("gps0", latin1("x")))) + mdat)
        assertFalse(contains(out, latin1("48.8577")))
        assertFalse(contains(out, latin1("gps")))
    }

    @Test fun anIphoneVideoKeepsNoLocationKeyName() {
        val meta = box("meta", hdlr("mdta"), keys("com.apple.quicktime.location.ISO6709", "com.apple.quicktime.location.accuracy.horizontal", "com.apple.quicktime.make"),
            box("ilst", item(1, "+37.3349-122.0090+010.000/"), item(2, "14.2"), item(3, "Apple")))
        val out = assertCleanAfter(ftyp + mdat + box("moov", mvhd, meta))
        assertFalse(String(out, Charsets.ISO_8859_1).contains("location"))
        assertTrue(contains(out, latin1("com.apple.quicktime.make")))
    }

    @Test fun anOldMoovLeftInAFreeBoxIsZeroedWhenSent() {
        val stale = box("moov", mvhd, box("udta", xyzBox()))
        val file = ftyp + box("free", stale) + box("moov", mvhd) + mdat
        assertFalse(plan(file).malformed)
        val sent = streamed(file)
        assertEquals(file.size, sent.size)
        assertFalse(contains(sent, latin1("37.7749")))
        assertTrue(sent.copyOfRange(ftyp.size + 8, ftyp.size + 8 + stale.size).all { it == 0.toByte() })
    }

    @Test fun xmlInAnIsoMetaIsBlanked() {
        val xml = "<rdf:Description exif:GPSLatitude=\"48,51.46N\" xmp:Rating=\"3\"/>"
        val meta = box("meta", ByteArray(4), hdlr("mdir"), box("xml ", ByteArray(4), latin1(xml)))
        val out = assertCleanAfter(ftyp + box("moov", mvhd, meta) + mdat)
        val text = String(out, Charsets.ISO_8859_1)
        assertFalse(text.contains("GPS"))
        assertTrue(text.contains("xmp:Rating=\"3\""))
    }

    @Test fun xmpWithANestedLocationStructureIsBlanked() {
        val xmp = "<rdf:Description><Iptc4xmpExt:LocationCreated><rdf:Bag><rdf:li Iptc4xmpExt:City=\"Paris\"/></rdf:Bag>" +
            "</Iptc4xmpExt:LocationCreated><dc:title>Trip</dc:title></rdf:Description>"
        val out = assertCleanAfter(ftyp + box("moov", mvhd, box("udta", box("XMP_", latin1(xmp)))) + mdat)
        val text = String(out, Charsets.ISO_8859_1)
        assertFalse(text.contains("Paris"))
        assertFalse(text.contains("Location"))
        assertTrue(text.contains("<dc:title>Trip</dc:title>"))
    }

    @Test fun twoKeysBoxesInOneMetaFailClosed() {
        val meta = box("meta", hdlr("mdta"), keys("com.apple.quicktime.make"), keys("com.apple.quicktime.location.ISO6709"),
            box("ilst", item(1, "+1.0000+002.0000/")))
        assertTrue(plan(ftyp + box("moov", mvhd, meta) + mdat).malformed)
    }

    @Test fun aQuickTimeUdtaMayEndInFourZeroBytes() {
        val plan = plan(ftyp + box("moov", mvhd, box("udta", box("name", latin1("Holiday")), int32(0))) + mdat)
        assertFalse(plan.malformed)
        assertTrue(plan.patches.isEmpty())
    }

    @Test fun aSixtyFourBitSizeInsideMoovIsFollowed() {
        val out = assertCleanAfter(ftyp + box("moov", mvhd, box64("udta", xyzBox())) + mdat)
        assertFalse(contains(out, latin1("37.7749")))
    }

    @Test fun tooDeepOrTooBigFailsClosed() {
        var nested = box("udta", xyzBox())
        repeat(20) { nested = box("udta", nested) }
        assertTrue("too deep", plan(ftyp + box("moov", mvhd, nested) + mdat).malformed)
        val file = ftyp + box("moov", mvhd, box("udta", box("name", ByteArray(2000)))) + mdat
        assertTrue("details bigger than the cap", prepare(file, maxDetails = 1000) is VideoLocation.Refused)
        assertTrue(prepare(file, maxDetails = 100_000) is VideoLocation.Prepared)
    }

    @Test fun xmpOverFourMegabytesFailsClosed() {
        val big = "<x:xmpmeta>" + " ".repeat(4 * 1024 * 1024) + "</x:xmpmeta>"
        assertTrue(plan(ftyp + box("moov", mvhd, box("udta", box("XMP_", latin1(big)))) + mdat).malformed)
    }

    // ---- The final check: anything that still looks like a location ----

    @Test fun aPlaceInABoxThisDoesNotKnowFailsClosed() {
        assertTrue("ISO 6709 text", plan(ftyp + box("moov", mvhd, box("udta", box("smrd", latin1("pos=+48.8577+002.2950/")))) + mdat).malformed)
        // Samsung's smta that doesn't hold boxes is sent as zeros: the place doesn't go, and neither is the video held back.
        val smta = ftyp + box("moov", mvhd, box("udta", box("smta", latin1("pos=+48.8577+002.2950/")))) + mdat
        val text = latin1("pos=+48.8577+002.2950/")
        val at = indexOf(smta, text)
        assertArrayEquals(smta.copyOf().also { java.util.Arrays.fill(it, at, at + text.size, 0) }, streamed(smta))
        assertTrue("a location word", plan(ftyp + box("moov", mvhd, box("udta", box("auth", latin1("Location: home")))) + mdat).malformed)
        assertTrue("a vendor box at the top", plan(ftyp + box("moov", mvhd) + box("sefd", latin1("GPS_Data")) + mdat).malformed)
        assertTrue("a uuid that isn't XMP", plan(ftyp + box("moov", mvhd) + box("uuid", ByteArray(16) { 7 }, latin1("gps fix")) + mdat).malformed)
    }

    @Test fun aUuidThatIsNotXmpAndHoldsNoLocationIsFine() {
        val plan = plan(ftyp + box("moov", mvhd) + box("uuid", ByteArray(16) { 7 }, latin1("lens: 26mm")) + mdat)
        assertFalse(plan.malformed)
        assertTrue(plan.patches.isEmpty())
    }

    @Test fun sampleTablesAreNotTakenForText() {
        // "GPS" as plain numbers in a chunk-offset table is not a location.
        val stco = box("stco", ByteArray(4), int32(2), latin1("xGPS"), latin1("loca"))
        val track = box("trak", box("tkhd", ByteArray(84)), box("mdia", handlerBox("vide"), box("minf", box("stbl", stsd(box("avc1", ByteArray(78))), stco))))
        val plan = plan(ftyp + box("moov", mvhd, track) + mdat)
        assertFalse(plan.malformed)
    }

    // ---- Tracks that carry a location as samples ----

    @Test fun gpsTracksFailClosed() {
        assertTrue("GoPro", plan(ftyp + box("moov", mvhd, videoTrak, trak("meta", box("gpmd", ByteArray(8)))) + mdat).malformed)
        assertTrue("camera motion", plan(ftyp + box("moov", mvhd, videoTrak, trak("camm", box("camm", ByteArray(8)))) + mdat).malformed)
        assertTrue("an unknown kind", plan(ftyp + box("moov", mvhd, videoTrak, trak("xyzw", box("abcd", ByteArray(8)))) + mdat).malformed)
        assertTrue("no handler", plan(ftyp + box("moov", mvhd, box("trak", box("tkhd", ByteArray(84)))) + mdat).malformed)
    }

    @Test fun ordinaryTracksAreFine() {
        val audio = trak("soun", box("mp4a", ByteArray(28)))
        val faces = trak("meta", box("mebx", ByteArray(8), keys("com.apple.quicktime.detected-face")))
        val plan = plan(ftyp + box("moov", mvhd, videoTrak, audio, faces) + mdat)
        assertFalse(plan.malformed)
        val located = trak("meta", box("mebx", ByteArray(8), keys("com.apple.quicktime.location.ISO6709")))
        assertTrue("timed location", plan(ftyp + box("moov", mvhd, videoTrak, located) + mdat).malformed)
    }

    /** A timed metadata entry as ISO writes it: reserved bytes, data reference 1, an empty encoding, then the [mime] type. */
    private fun mettEntry(mime: String) = box("mett", ByteArray(6), byteArrayOf(0, 1), byteArrayOf(0), latin1(mime), byteArrayOf(0))

    /** A file whose [handler] track has one chunk of samples, [samples], in its mdat. A "mett" entry holds plain text. */
    private fun withSampleTrack(handler: String, entry: String, vararg samples: String): ByteArray =
        withSamples(handler, if (entry == "mett") mettEntry("text/plain") else box(entry, ByteArray(8)), samples.map(::latin1), moovExtra = ByteArray(0))

    private fun withSamples(handler: String, entry: ByteArray, samples: List<ByteArray>, moovExtra: ByteArray = ByteArray(0), after: ByteArray = ByteArray(0)): ByteArray {
        val sizes = samples.map { it.size.toLong() }
        fun track(offset: Long) = box("trak", box("tkhd", ByteArray(84)), box("mdia", handlerBox(handler), box("minf", box("stbl",
            stsd(entry),
            box("stsz", ByteArray(4), int32(0), int32(sizes.size.toLong()), *sizes.map { int32(it) }.toTypedArray()),
            box("stsc", ByteArray(4), int32(1), int32(1), int32(sizes.size.toLong()), int32(1)),
            box("stco", ByteArray(4), int32(1), int32(offset))))))
        val moovSize = box("moov", mvhd, videoTrak, track(0), moovExtra).size
        val offset = (ftyp.size + moovSize + 8).toLong()
        return ftyp + box("moov", mvhd, videoTrak, track(offset), moovExtra) + box("mdat", join(samples.toTypedArray()), ByteArray(32)) + after
    }

    /** Android's own binary metadata sample, as in the real recording: a 16-byte mark, a count, then 8-byte values. */
    private fun androidSample(values: Int, random: java.util.Random = java.util.Random(1)): ByteArray {
        val count = byteArrayOf(values.toByte(), (values shr 8).toByte(), (values shr 16).toByte(), (values shr 24).toByte())
        return latin1("#VV1NSC0PET1ME!#") + count + ByteArray(values * 8).also { random.nextBytes(it) }
    }
    private val octetStream = "application/octet-stream"

    @Test fun androidBinaryMetadataIsCheckedByItsShapeNotBySearchingItsBytes() {
        // 4 MB of random values: a byte search would find "gps" or ISO 6709 in it by chance; the shape is what counts.
        val big = withSamples("meta", mettEntry(octetStream), listOf(androidSample((4 * 1024 * 1024 - 20) / 8)))
        val result = prepare(big)
        assertTrue("refused: " + (result as? VideoLocation.Refused)?.reason, result is VideoLocation.Prepared)
        // The same values with words in them are still only numbers to the shape check.
        val words = androidSample(4).also { latin1("gps location").copyInto(it, 20) }
        assertFalse(plan(withSamples("meta", mettEntry(octetStream), listOf(words))).malformed)
        // Binary data that isn't that shape is a format not known here: never sent.
        val other = ByteArray(64).also { java.util.Random(2).nextBytes(it) }
        assertBlanked("unknown binary", withSamples("meta", mettEntry(octetStream), listOf(other)), other.size)
        val counted = androidSample(4).copyOf(20 + 8 * 3)
        assertBlanked("count doesn't match the size", withSamples("meta", mettEntry(octetStream), listOf(counted)), counted.size)
    }

    /**
     * [file] is sent, not left out, with its sample track's last [blanked] bytes of samples (they end 32 bytes before the end
     * of the mdat, [after] bytes from the end of the file) as zeros, and every other byte as it is.
     */
    private fun assertBlanked(what: String, file: ByteArray, blanked: Int, after: Int = 0) {
        val result = prepare(file)
        assertTrue("$what refused: " + (result as? VideoLocation.Refused)?.reason, result is VideoLocation.Prepared)
        assertTrue("$what: said to be blanked", (result as VideoLocation.Prepared).blankedSamples)
        val end = file.size - after - 32
        val expected = file.copyOf().also { java.util.Arrays.fill(it, end - blanked, end, 0) }
        assertArrayEquals(what, expected, streamed(file))
    }

    @Test fun unknownMetadataIsSentAsZeros() {
        val coordinates = latin1("N22.5431 E113.9500 alt 40")
        assertBlanked("DJI-like metadata with coordinates", withSamples("meta", box("djmd", ByteArray(8)), listOf(coordinates, latin1("frame"))), coordinates.size + 5)
        assertBlanked("an unknown mime", withSamples("meta", mettEntry("application/x-drone"), listOf(latin1("frame"))), 5)
        assertBlanked("no mime", withSamples("meta", box("mett", ByteArray(8)), listOf(latin1("frame"))), 5)
        val gopro = ByteArray(40) { (it * 13).toByte() }
        assertBlanked("GoPro GPS, its samples found exactly", withSamples("meta", box("gpmd", ByteArray(8)), listOf(gopro)), gopro.size)
        // Known formats without a place go as they are.
        assertFalse(prepare(withSamples("meta", mettEntry("text/plain"), listOf(latin1("frame 1")))).let { (it as VideoLocation.Prepared).blankedSamples })
    }

    @Test fun onlyKnownMetadataFormatsAreReadAsTheyAre() {
        assertFalse("plain text", plan(withSamples("meta", mettEntry("text/plain"), listOf(latin1("frame 1")))).malformed)
        assertFalse("WebVTT", plan(withSamples("text", box("wvtt", ByteArray(8)), listOf(latin1("Hello")))).malformed)
    }

    @Test fun latitudeAndLongitudeInTextAreFound() {
        for (text in listOf("lat=22.54 lon=113.95", "Latitude: 22.54")) assertBlanked(text, withSampleTrack("meta", "mett", text), text.length)
        for (text in listOf("longitude 113.95", "GPSLatitude")) assertBlanked(text, withSampleTrack("text", "tx3g", text), text.length)
        // Only the sample with the place: the one before it goes as it is.
        assertBlanked("one of two", withSampleTrack("text", "tx3g", "Hello", "lat=22.54"), "lat=22.54".length)
    }

    @Test fun wordsCountOnlyWhole() {
        assertFalse("velocity, allocation", plan(withSampleTrack("text", "tx3g", "Velocity and allocation")).malformed)
        // A speed cue is not a place: 'loci' counts only as a whole word in samples too, so it goes as it is.
        val speed = withSampleTrack("text", "tx3g", "Velocity 12 km/h", "VELOCITY 14")
        assertFalse("not blanked", (prepare(speed) as VideoLocation.Prepared).blankedSamples)
        assertArrayEquals("sent unchanged", speed, streamed(speed))
        val comment = box("udta", box(byteArrayOf(0xA9.toByte()) + latin1("cmt"), latin1("velocity and allocation")))
        val result = prepare(ftyp + box("moov", mvhd, videoTrak, comment) + mdat)
        assertTrue("refused: " + (result as? VideoLocation.Refused)?.reason, result is VideoLocation.Prepared)
        assertTrue("whole words are still found", plan(ftyp + box("moov", mvhd, videoTrak, box("udta", box("note", latin1("my location")))) + mdat).malformed)
    }

    private val mvex = box("mvex", box("trex", ByteArray(24)))
    private val moof = box("moof", box("mfhd", ByteArray(8)), box("traf", box("tfhd", ByteArray(8)), box("trun", ByteArray(12))))

    @Test fun sampleTablesThatDontAddUpAreStillRefused() {
        // Two samples listed, one chunk that holds one: where the second is can't be known, so nothing can be blanked.
        val track = box("trak", box("tkhd", ByteArray(84)), box("mdia", handlerBox("meta"), box("minf", box("stbl",
            stsd(box("djmd", ByteArray(8))),
            box("stsz", ByteArray(4), int32(0), int32(2), int32(4), int32(4)),
            box("stsc", ByteArray(4), int32(1), int32(1), int32(1), int32(1)),
            box("stco", ByteArray(4), int32(1), int32(200))))))
        assertTrue(plan(ftyp + box("moov", mvhd, videoTrak, track) + box("mdat", ByteArray(400))).malformed)
        val gps = withSamples("meta", box("gpmd", ByteArray(8)), listOf(ByteArray(8)), moovExtra = mvex, after = moof + mdat)
        assertTrue("GPS in a fragmented video", plan(gps).malformed)
    }

    @Test fun aFragmentedVideoWithTextOrMetadataIsLeftOut() {
        val fragmented = withSamples("text", box("tx3g", ByteArray(8)), listOf(latin1("Hello")), moovExtra = mvex, after = moof + mdat)
        assertTrue("its samples are in fragments, not checked", plan(fragmented).malformed)
        val sound = trak("soun", box("mp4a", ByteArray(28)))
        val plain = ftyp + box("moov", mvhd, videoTrak, sound, mvex) + moof + mdat
        val result = prepare(plain)
        assertTrue("refused: " + (result as? VideoLocation.Refused)?.reason, result is VideoLocation.Prepared)
    }

    @Test fun numberTablesAreSkippedOnlyWhereTheyBelong() {
        // An "stco" in udta is not a chunk table: its bytes are checked like any others.
        val fake = box("udta", box("stco", ByteArray(4), int32(1), latin1(" location here")))
        assertTrue(plan(ftyp + box("moov", mvhd, videoTrak, fake) + mdat).malformed)
    }

    @Test fun textAndMetadataTracksAreReadAndChecked() {
        assertFalse("subtitles without a place", plan(withSampleTrack("sbtl", "tx3g", "Hello", "there")).malformed)
        assertBlanked("a dash cam's GPS text", withSampleTrack("text", "text", "N48.8577 E2.2950 GPS"), "N48.8577 E2.2950 GPS".length)
        assertBlanked("ISO 6709 samples", withSampleTrack("meta", "mett", "+48.8577+002.2950/"), "+48.8577+002.2950/".length)
        val fine = withSampleTrack("meta", "mett", "frame 1", "frame 2")
        assertFalse(plan(fine).malformed)
        assertArrayEquals("sent as it is", fine, streamed(fine))
        val changed = fine.copyOf().also { it[it.size - 40] = 'G'.code.toByte(); it[it.size - 39] = 'P'.code.toByte() }
        assertThrows("a sample changed after the check", java.io.IOException::class.java) { streamed(fine, original = changed) }
    }

    // ---- Joined words, wide text, and the sample tables in full ----

    @Test fun joinedLowercaseWordsAreFound() {
        // In samples any match only zeroes that sample, so words are matched anywhere.
        for (text in listOf("{\"gpslatitude\": 48.85, \"gpslongitude\": 2.29}", "geolocation 48.85,2.29", "gpsinfo", "userlocation", "MYGPS")) {
            assertBlanked(text, withSampleTrack("text", "tx3g", text), text.length)
        }
        // Outside the media a match leaves the video out; only loci and location keep to whole words there.
        for (text in listOf("gpsinfo", "gpslatitude 48.85", "MYGPS", "geolatitude", "geolocation", "userGeolocation")) {
            assertTrue(text, plan(ftyp + box("moov", mvhd, videoTrak, box("udta", box("note", latin1(text)))) + mdat).malformed)
        }
    }

    @Test fun wideTextSamplesAreSentAsZeros() {
        val utf16 = "Location: home".toByteArray(Charsets.UTF_16BE)
        assertBlanked("UTF-16 without a mark", withSamples("text", box("tx3g", ByteArray(8)), listOf(utf16)), utf16.size)
        val marked = byteArrayOf(0xFE.toByte(), 0xFF.toByte()) + "Hi".toByteArray(Charsets.UTF_16BE)
        assertBlanked("UTF-16 with a mark", withSamples("text", box("tx3g", ByteArray(8)), listOf(marked)), marked.size)
        val digits = "+48.8577-002.2950".toByteArray(Charsets.UTF_16BE)
        assertBlanked("UTF-16 digits only, no mark", withSamples("text", box("tx3g", ByteArray(8)), listOf(digits)), digits.size)
    }

    @Test fun aPlaceSplitBetweenTwoSamplesIsFound() {
        assertBlanked("split", withSampleTrack("text", "tx3g", "at +48.8577", "+002.2950/ now"), "at +48.8577".length + "+002.2950/ now".length)
    }

    /** A file with one sample track whose samples are laid out in [media] (mdat's payload) as [tables] say, from mdat's payload start. */
    private fun laidOut(entry: ByteArray, media: ByteArray, handler: String = "text", tables: (Long) -> List<ByteArray>): ByteArray {
        fun track(base: Long) = box("trak", box("tkhd", ByteArray(84)), box("mdia", handlerBox(handler), box("minf", box("stbl", stsd(entry), *tables(base).toTypedArray()))))
        val base = (ftyp.size + box("moov", mvhd, videoTrak, track(0)).size + 8).toLong()
        return ftyp + box("moov", mvhd, videoTrak, track(base)) + box("mdat", media)
    }
    private fun stsz(vararg sizes: Int) = box("stsz", ByteArray(4), int32(0), int32(sizes.size.toLong()), *sizes.map { int32(it.toLong()) }.toTypedArray())
    private fun stsc(vararg runs: Pair<Int, Int>) = box("stsc", ByteArray(4), int32(runs.size.toLong()), *runs.map { int32(it.first.toLong()) + int32(it.second.toLong()) + int32(1) }.toTypedArray())
    private fun stco(vararg offsets: Long) = box("stco", ByteArray(4), int32(offsets.size.toLong()), *offsets.map { int32(it) }.toTypedArray())
    private val tx3g = box("tx3g", ByteArray(8))

    /** [file] sent with exactly the bytes from [zeroFrom] (for [count]) as zeros and the rest as it is. */
    private fun assertSentWithZeros(what: String, file: ByteArray, zeroFrom: Int, count: Int) {
        val expected = file.copyOf().also { java.util.Arrays.fill(it, zeroFrom, zeroFrom + count, 0) }
        assertArrayEquals(what, expected, streamed(file))
    }

    @Test fun severalChunksWithGapsAndSeveralRuns() {
        // Chunk 1 (two samples), video, chunk 2 (one sample, with a place), video, chunk 3 (two samples).
        val video = ByteArray(10) { 7 }
        val media = video + latin1("HelloWorld") + video + latin1("lat=1") + video + latin1("FineDone")
        val file = laidOut(tx3g, media) { base ->
            listOf(stsz(5, 5, 5, 4, 4), stsc(1 to 2, 2 to 1, 3 to 2), stco(base + 10, base + 30, base + 45))
        }
        val mediaAt = file.size - media.size
        assertSentWithZeros("only the sample with a place", file, mediaAt + 30, 5)
    }

    @Test fun compactAndFixedSampleSizes() {
        val media = latin1("Hellolat=1")
        val sizes = mapOf(
            4 to byteArrayOf(0x55),
            8 to byteArrayOf(5, 5),
            16 to byteArrayOf(0, 5, 0, 5),
        )
        for ((bits, entries) in sizes) {
            val file = laidOut(tx3g, media) { base ->
                listOf(box("stz2", ByteArray(4), ByteArray(3), byteArrayOf(bits.toByte()), int32(2), entries), stsc(1 to 2), stco(base))
            }
            assertSentWithZeros("stz2 at $bits bits", file, file.size - 5, 5)
        }
        val fixed = laidOut(tx3g, media) { base -> listOf(box("stsz", ByteArray(4), int32(5), int32(2)), stsc(1 to 2), stco(base)) }
        assertSentWithZeros("one size for all", fixed, fixed.size - 5, 5)
    }

    @Test fun aKeptTextSampleChangedAfterTheCheckIsCaught() {
        val file = withSampleTrack("text", "tx3g", "Hello", "there")
        val changed = file.copyOf().also { it[it.size - 33] = 'X'.code.toByte() }
        assertThrows(java.io.IOException::class.java) { streamed(file, original = changed) }
    }

    @Test fun sampleTablesThatCantBeTrustedAreRefused() {
        val media = ByteArray(30) { 'a'.code.toByte() }
        fun refused(what: String, tables: (Long) -> List<ByteArray>) = assertTrue(what, plan(laidOut(tx3g, media, tables = tables)).malformed)
        refused("runs out of order") { b -> listOf(stsz(1, 1, 1), stsc(1 to 1, 3 to 1, 2 to 1), stco(b, b + 10, b + 20)) }
        refused("the same run twice") { b -> listOf(stsz(1, 1), stsc(1 to 1, 1 to 1), stco(b, b + 10)) }
        refused("chunk 0") { b -> listOf(stsz(1), stsc(0 to 1), stco(b)) }
        refused("two size tables") { b -> listOf(stsz(1), stsz(2), stsc(1 to 1), stco(b)) }
        refused("stsz and stz2") { b -> listOf(stsz(1), box("stz2", ByteArray(7), byteArrayOf(8), int32(1), byteArrayOf(1)), stsc(1 to 1), stco(b)) }
        refused("stco and co64") { b -> listOf(stsz(1), stsc(1 to 1), stco(b), box("co64", ByteArray(4), int32(1), int64(b))) }
        refused("a width of 0") { b -> listOf(box("stz2", ByteArray(7), byteArrayOf(0), int32(0x7FFFFFFF)), stsc(1 to 1), stco(b)) }
        // Never read (a format not known here) but still placed: an offset at the very end of the numbers is refused.
        val djmd = box("djmd", ByteArray(8))
        assertTrue("an offset that overflows", plan(laidOut(djmd, media, handler = "meta") { _ ->
            listOf(stsz(5), stsc(1 to 1), box("co64", ByteArray(4), int32(1), int64(Long.MAX_VALUE - 2)))
        }).malformed)
        val many = 1_000_001
        assertTrue("more than a million samples", plan(laidOut(djmd, ByteArray(many), handler = "meta") { b ->
            listOf(box("stsz", ByteArray(4), int32(1), int32(many.toLong())), stsc(1 to many), stco(b))
        }).malformed)
    }

    // ---- Samsung's preview picture (moov/udta/smta/sthm/stjp), built here: never a real video ----

    private fun u16(value: Int) = byteArrayOf((value shr 8).toByte(), value.toByte())
    private fun segment(marker: Int, payload: ByteArray) = byteArrayOf(0xFF.toByte(), marker.toByte()) + u16(payload.size + 2) + payload
    private fun ifdEntry(tag: Int, type: Int, count: Long, value: ByteArray) = u16(tag) + u16(type) + int32(count) + value

    /** An Exif block (big-endian): IFD0 with an orientation, and with [gps] a GPS IFD holding a latitude reference. */
    private fun exif(gps: Boolean): ByteArray {
        val entries = if (gps) 2 else 1
        val gpsAt = 8L + 2 + 12 * entries + 4
        val ifd0 = u16(entries) + ifdEntry(0x0112, 3, 1, u16(1) + u16(0)) +
            (if (gps) ifdEntry(0x8825, 4, 1, int32(gpsAt)) else ByteArray(0)) + int32(0)
        val gpsIfd = if (gps) u16(1) + ifdEntry(0x0001, 2, 2, latin1("N") + ByteArray(3)) + int32(0) else ByteArray(0)
        return latin1("Exif") + ByteArray(2) + latin1("MM") + u16(42) + int32(8) + ifd0 + gpsIfd
    }

    private val probe = "GPS 48.8577 2.2950 Location"

    /** An Exif block (big-endian) whose IFD0 has an ImageDescription of [text], and no GPS pointer. */
    private fun exifDescribed(text: String): ByteArray {
        val ifd0 = u16(1) + ifdEntry(0x010E, 2, text.length + 1L, int32(8L + 2 + 12 + 4)) + int32(0)
        return latin1("Exif") + ByteArray(2) + latin1("MM") + u16(42) + int32(8) + ifd0 + latin1(text) + byteArrayOf(0)
    }

    /**
     * A small JPEG: Exif, a quantisation table, a frame header, one scan whose coded data holds the bytes "gPs", then the
     * end. [dqt] replaces the table's bytes, [extra] goes before the scan (any segment), [afterScan] after its coded data.
     */
    private fun jpeg(exif: ByteArray, comment: String? = null, end: Boolean = true, dqt: ByteArray = ByteArray(65) { if (it == 0) 0 else 1 },
                     extra: ByteArray = ByteArray(0), afterScan: ByteArray = ByteArray(0), afterEnd: ByteArray = ByteArray(0)): ByteArray =
        byteArrayOf(0xFF.toByte(), 0xD8.toByte()) +
            segment(0xE1, exif) +
            (comment?.let { segment(0xFE, latin1(it)) } ?: ByteArray(0)) +
            segment(0xDB, dqt) +
            segment(0xC0, byteArrayOf(8) + u16(16) + u16(16) + byteArrayOf(1, 1, 0x11, 0)) +
            extra +
            segment(0xDA, byteArrayOf(1, 1, 0, 0, 63, 0)) +
            byteArrayOf(0x12, 0x34) + latin1("gPs") + byteArrayOf(0xFF.toByte(), 0, 0x56, 0xFF.toByte(), 0xD0.toByte(), 0x78) + afterScan +
            (if (end) byteArrayOf(0xFF.toByte(), 0xD9.toByte()) else ByteArray(0)) + afterEnd

    /**
     * moov with Samsung's smta (4 bytes of version first, as Samsung writes it) holding [preview] in sthm/stjp (sthm with
     * its own 4 version bytes if [sthmVersion]), and a ©xyz place.
     */
    private fun samsung(preview: ByteArray, sthmVersion: Boolean = false): ByteArray {
        val sthm = box("sthm", if (sthmVersion) ByteArray(4) else ByteArray(0), box("sttp", ByteArray(4)), box("stjp", preview))
        val smta = box("smta", ByteArray(4), box("saut", ByteArray(6)), sthm, box("mdln", latin1("SM-M356B")))
        return ftyp + box("moov", mvhd, videoTrak, box("udta", xyzBox(), smta, box("cami", ByteArray(8)))) + mdat
    }

    private fun indexOf(haystack: ByteArray, needle: ByteArray): Int =
        (0..haystack.size - needle.size).first { i -> needle.indices.all { haystack[i + it] == needle[it] } }

    /** [file] with its ©xyz box sent as an empty 'free' box. */
    private fun withPlaceFreed(file: ByteArray): ByteArray = file.copyOf().also { out ->
        val at = indexOf(file, xyz)
        latin1("free").copyInto(out, at)
        val size = xyzBox().size
        java.util.Arrays.fill(out, at + 4, at - 4 + size, 0)
    }

    /** [preview] in Samsung's boxes: the video is sent, its place cleaned and the whole preview as zeros, same size. */
    private fun assertPreviewZeroed(what: String, preview: ByteArray, sthmVersion: Boolean = false) {
        val file = samsung(preview, sthmVersion)
        val result = prepare(file)
        assertTrue("$what refused: " + (result as? VideoLocation.Refused)?.reason, result is VideoLocation.Prepared)
        val at = indexOf(file, preview)
        val expected = withPlaceFreed(file).also { java.util.Arrays.fill(it, at, at + preview.size, 0) }
        assertArrayEquals(what, expected, streamed(file))
    }

    @Test fun samsungsPreviewIsSentAsZerosNotSearched() {
        // The M35's case: "gPs" by chance in the coded picture. The preview goes blank; the video isn't held back.
        assertPreviewZeroed("chance letters in the picture", jpeg(exif(gps = false)))
        assertPreviewZeroed("GPS in its Exif", jpeg(exif(gps = true)))
        assertPreviewZeroed("not a whole JPEG", jpeg(exif(gps = false), end = false))
        assertPreviewZeroed("bytes after its end", jpeg(exif(gps = false), afterEnd = latin1("trailer")))
        assertPreviewZeroed("sthm with version bytes", jpeg(exif(gps = false)), sthmVersion = true)
    }

    @Test fun textAnywhereInThePreviewDoesntGo() {
        assertPreviewZeroed("Exif description", jpeg(exifDescribed(probe)))
        assertPreviewZeroed("a comment", jpeg(exif(gps = false), comment = probe))
        assertPreviewZeroed("a quantisation table", jpeg(exif(gps = false), dqt = latin1(probe.padEnd(65, ' '))))
        assertPreviewZeroed("a reserved marker", jpeg(exif(gps = false), extra = segment(0x02, latin1(probe))))
        assertPreviewZeroed("after the scan", jpeg(exif(gps = false), afterScan = latin1(probe)))
    }

    @Test fun aJpegInAnyOtherBoxIsCheckedLikeAnyOtherBytes() {
        val jpegShaped = byteArrayOf(0xFF.toByte(), 0xD8.toByte()) + segment(0x02, latin1(probe)) + byteArrayOf(0xFF.toByte(), 0xD9.toByte())
        for (name in listOf("auth", "smrd")) {
            val result = prepare(ftyp + box("moov", mvhd, videoTrak, box("udta", box(name, jpegShaped))) + mdat)
            assertTrue(name, result is VideoLocation.Refused)
            assertEquals(name, "\"gps\" is left", (result as VideoLocation.Refused).reason)
        }
    }

    // ---- A real recording (made with the emulator's screenrecord, so MPEG4Writer's own layout) ----

    private val recording: ByteArray get() = javaClass.getResourceAsStream("/video/screenrecord.mp4")!!.use { it.readBytes() }

    @Test fun aRealRecordingWithoutLocationIsNotRefused() {
        val file = recording
        val result = prepare(file)
        assertTrue("refused: " + (result as? VideoLocation.Refused)?.reason, result is VideoLocation.Prepared)
        assertFalse((result as VideoLocation.Prepared).hadLocation)
        // Sent as it is, but for its free space, which goes as zeros.
        val sent = streamed(file)
        val free = result.regions.single { it.zero }
        val expected = file.copyOf().also { java.util.Arrays.fill(it, free.start.toInt(), (free.start + free.length).toInt(), 0) }
        assertArrayEquals(expected, sent)
    }

    @Test fun aRealRecordingWithAPlaceAddedIsCleaned() {
        // Room for a udta is taken from the free box right after moov, so no media offset moves.
        val file = recording
        fun u32(at: Int) = ((file[at].toLong() and 0xFF) shl 24) or ((file[at + 1].toLong() and 0xFF) shl 16) or ((file[at + 2].toLong() and 0xFF) shl 8) or (file[at + 3].toLong() and 0xFF)
        val moovAt = u32(0).toInt()
        val moovSize = u32(moovAt).toInt()
        val freeAt = moovAt + moovSize
        assertArrayEquals(latin1("free"), file.copyOfRange(freeAt + 4, freeAt + 8))
        val freeSize = u32(freeAt).toInt()
        val udta = box("udta", xyzBox())
        val moov = int32((moovSize + udta.size).toLong()) + file.copyOfRange(moovAt + 4, moovAt + moovSize) + udta
        val free = int32((freeSize - udta.size).toLong()) + latin1("free") + ByteArray(freeSize - udta.size - 8)
        val edited = file.copyOfRange(0, moovAt) + moov + free + file.copyOfRange(freeAt + freeSize, file.size)
        assertEquals(file.size, edited.size)
        val sent = streamed(edited)
        assertFalse(contains(sent, latin1("37.7749")))
        assertEquals(edited.size, sent.size)
        assertTrue((prepare(edited) as VideoLocation.Prepared).hadLocation)
        assertArrayEquals("the media is untouched", edited.copyOfRange(freeAt + freeSize, edited.size), sent.copyOfRange(freeAt + freeSize, sent.size))
    }

    // ---- The patched stream ----

    @Test fun theStreamSendsThePatchedBytesInAnyChunkSize() {
        val file = ftyp + mdat + box("moov", mvhd, box("udta", xyzBox()))
        val expected = applied(file)
        for (chunk in listOf(1, 3, 7, 64, 4096)) assertArrayEquals("chunk $chunk", expected, streamed(file, chunk = chunk))
    }

    @Test fun aVideoWithoutLocationIsSentByteForByte() {
        val file = ftyp + box("moov", mvhd, videoTrak) + mdat
        assertArrayEquals(file, streamed(file))
    }

    @Test fun aVideoThatChangedAfterTheCheckIsNotSent() {
        val file = ftyp + mdat + box("moov", mvhd, box("udta", xyzBox()))
        val changed = file.copyOf().also { it[it.size - 3] = 'X'.code.toByte() }
        assertThrows(java.io.IOException::class.java) { streamed(file, original = changed) }
        assertThrows(java.io.IOException::class.java) { streamed(file, original = file + byteArrayOf(1)) }
        assertThrows(java.io.IOException::class.java) { streamed(file, original = file.copyOf(file.size - 1)) }
    }

    /** A file stream that can seek: skip() moves without reading, read() counts what it reads. */
    private class Counting(data: ByteArray) : java.io.ByteArrayInputStream(data) {
        var readBytes = 0L
        override fun read(b: ByteArray, off: Int, len: Int): Int = super.read(b, off, len).also { if (it > 0) readBytes += it }
        override fun read(): Int = super.read().also { if (it >= 0) readBytes++ }
    }

    @Test fun planningSkipsTheMediaInsteadOfReadingIt() {
        val media = ByteArray(1024 * 1024) { (it % 251).toByte() }
        val file = ftyp + box("mdat", media) + box("moov", mvhd, videoTrak, box("udta", xyzBox()))
        val streams = ArrayList<Counting>()
        val result = VideoLocation.prepare({ VideoLocation.StreamSource(Counting(file).also { streams.add(it) }, file.size.toLong()) })
        assertTrue(result is VideoLocation.Prepared)
        assertTrue("read ${streams.sumOf { it.readBytes }} bytes", streams.sumOf { it.readBytes } < 64 * 1024)
    }

    @Test fun aLongerVideoIsCaughtEvenWhenOnlyItsSizeIsRead() {
        // The senders read exactly the announced size and never ask for more.
        val file = ftyp + box("moov", mvhd, videoTrak) + mdat
        val prepared = prepare(file) as VideoLocation.Prepared
        assertThrows(java.io.IOException::class.java) {
            VideoLocation.PatchedStream((file + byteArrayOf(9)).inputStream(), prepared).use { input ->
                val buffer = ByteArray(file.size)
                var filled = 0
                while (filled < file.size) filled += input.read(buffer, filled, file.size - filled).also { check(it > 0) }
            }
        }
    }

    @Test fun theStreamIsCheckedBeforeAnyPlaceIsSent() {
        // moov first: the changed moov is caught before a single byte of it goes out.
        val file = ftyp + box("moov", mvhd, box("udta", xyzBox())) + mdat
        val changed = file.copyOf().also { it[ftyp.size + 8 + mvhd.size + 20] = '1'.code.toByte() }
        val prepared = prepare(file) as VideoLocation.Prepared
        val sent = java.io.ByteArrayOutputStream()
        runCatching { VideoLocation.PatchedStream(changed.inputStream(), prepared).use { it.copyTo(sent) } }
        assertTrue(sent.size() <= ftyp.size)
    }
}
