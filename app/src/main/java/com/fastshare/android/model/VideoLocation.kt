package com.fastshare.android.model

import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.security.MessageDigest

/**
 * Where a video was taken, found and blanked in MP4, MOV and 3GP files (the ISO base media file format, ISO/IEC 14496-12,
 * and the QuickTime file format). Written from the public box structure only.
 *
 * A file is a list of boxes: a 32-bit size (1 = a 64-bit size follows the type, 0 = to the end of the file) and a
 * four-byte type. Every box but the media (mdat) is read, in file order, so a stream that can't seek works too. Location
 * boxes are renamed 'free' and zeroed, location keys and XMP fields are blanked, and top-level free space is zeroed, so
 * every box keeps its size and no media offset changes. Then a last check looks at every byte outside the media and the
 * sample tables for anything that still reads like a place; if it finds one, the video is not sent.
 *
 * Nothing is copied: [PatchedStream] sends the original with the changes laid over it, and checks while sending that the
 * file is still the one that was checked.
 */
object VideoLocation {
    private val extensions = setOf("mp4", "m4v", "mov", "qt", "3gp", "3g2")
    private val types = setOf("video/mp4", "video/quicktime", "video/3gpp", "video/3gpp2", "video/x-m4v")

    /** Videos whose location can be taken out of what is sent. */
    fun isVideo(name: String, mime: String): Boolean =
        mime.lowercase() in types || name.substringAfterLast('.', "").lowercase() in extensions

    /** The video's bytes. The planner only ever reads forwards, so a plain stream can stand behind it. */
    interface Source {
        val size: Long
        /** [count] bytes at [position], or null when the file ends first. */
        fun readAt(position: Long, count: Int): ByteArray?
    }

    /** A [Source] over a stream that can only go forwards, [size] long as its app reports it. */
    class StreamSource(private val input: InputStream, override val size: Long) : Source {
        private var at = 0L
        private var canSkip = true
        private val scratch = ByteArray(64 * 1024)

        override fun readAt(position: Long, count: Int): ByteArray? {
            if (position < at || count < 0) return null
            // The media is passed over with skip() (a seek on a file), read only when the stream can't skip. Skipping past
            // the end of a file is harmless: the next read finds the end, and the video is left out.
            var skip = position - at
            while (skip > 0) {
                val skipped = if (canSkip) runCatching { input.skip(skip) }.getOrElse { canSkip = false; 0L } else 0L
                if (skipped > 0) {
                    skip -= skipped
                    continue
                }
                val n = input.read(scratch, 0, minOf(skip, scratch.size.toLong()).toInt())
                if (n < 0) return null
                skip -= n
            }
            val bytes = ByteArray(count)
            var filled = 0
            while (filled < count) {
                val n = input.read(bytes, filled, count - filled)
                if (n < 0) return null
                filled += n
            }
            at = position + count
            return bytes
        }
    }

    /** Bytes to write over the file at [position]. */
    class Patch(val position: Long, val bytes: ByteArray)

    /** A part of the file sent changed: either zeros ([zero], free space) or the checked bytes ([digest]) with [patches]. */
    class Region(val start: Long, val length: Long, val zero: Boolean, val digest: ByteArray?, val patches: List<Patch>)

    sealed class Result
    /** The video can't be sent without its location: it couldn't be read, or something in it still looks like a place. */
    class Refused(val reason: String) : Result()
    /** The video, [size] bytes, can be sent without its location through [PatchedStream]. */
    class Prepared(val size: Long, val regions: List<Region>, val blankedSamples: Boolean = false) : Result() {
        val hadLocation: Boolean get() = regions.any { it.patches.isNotEmpty() }
    }

    /** The location patches only, or [malformed] when the video is refused. Kept for checks and tests. */
    class Plan(val malformed: Boolean, val patches: List<Patch>, val reason: String? = null)

    fun plan(open: () -> Source): Plan = when (val result = prepare(open)) {
        is Refused -> Plan(true, emptyList(), result.reason)
        is Prepared -> Plan(false, result.regions.flatMap { it.patches })
    }

    /** The UUID of an XMP box (from the XMP specification, part 3). */
    val XMP_UUID: ByteArray = byteArrayOf(
        0xBE.toByte(), 0x7A, 0xCF.toByte(), 0xCB.toByte(), 0x97.toByte(), 0xA9.toByte(), 0x42, 0xE8.toByte(),
        0x9C.toByte(), 0x71, 0x99.toByte(), 0x94.toByte(), 0x91.toByte(), 0xE3.toByte(), 0xAF.toByte(), 0xAC.toByte(),
    )

    /** Everything outside the media bigger than this is not read: such a video is left out rather than sent unchecked. */
    const val MAX_DETAILS = 64L * 1024 * 1024
    private const val MAX_XMP = 4 * 1024 * 1024
    /** Samples of text and metadata tracks bigger than this in all are not read: such a video is left out. */
    private const val MAX_SAMPLES = 16L * 1024 * 1024
    private const val MAX_DEPTH = 12
    /** Samples in one track above this: not listed (each is held in memory), and the video is left out. */
    private const val MAX_SAMPLE_COUNT = 1_000_000L
    /** Bytes either side of where two text samples meet, checked together for a place split between them. */
    private const val SEAM = 32

    private fun code(text: String): Int = text.toByteArray(Charsets.ISO_8859_1).let { int(it, 0) }

    private val MOOV = code("moov"); private val TRAK = code("trak"); private val MDIA = code("mdia")
    private val MINF = code("minf"); private val STBL = code("stbl"); private val UDTA = code("udta")
    private val META = code("meta"); private val UUID = code("uuid"); private val HDLR = code("hdlr")
    private val KEYS = code("keys"); private val ILST = code("ilst"); private val STSD = code("stsd")
    private val MDAT = code("mdat"); private val FREE = code("free"); private val SKIP = code("skip"); private val WIDE = code("wide")
    private val XML = code("xml "); private val XMP_ = code("XMP_")
    private val LOCI = code("loci"); private val GPS_ = code("gps "); private val GPS0 = code("gps0")
    private val XYZ = 0xA978797A.toInt() // ©xyz (the © is the single byte 0xA9)
    /** Samsung's boxes in udta: smta holds sthm, which holds the preview picture, a JPEG, in stjp. */
    private val SMTA = code("smta"); private val STHM = code("sthm"); private val STJP = code("stjp")
    private val EXIF_HEADER = byteArrayOf('E'.code.toByte(), 'x'.code.toByte(), 'i'.code.toByte(), 'f'.code.toByte(), 0, 0)
    private val XMP_HEADER = "http://ns.adobe.com/xap/1.0/\u0000".toByteArray(Charsets.ISO_8859_1)
    private val EDTS = code("edts"); private val MOOF = code("moof"); private val TRAF = code("traf")
    private val MVEX = code("mvex"); private val MFRA = code("mfra")
    private val CONTAINERS = setOf(MOOV, MDIA, MINF, STBL, UDTA, EDTS, code("dinf"), MOOF, TRAF, MVEX, MFRA)
    /**
     * Tables of numbers (sample sizes, offsets, times), each by the boxes it belongs in (0: the top of the file): never
     * read as text there. The same name anywhere else is checked like any other box.
     */
    private val BINARY: Map<Int, Set<Int>> = HashMap<Int, Set<Int>>().apply {
        fun add(parent: Int, vararg names: String) = names.forEach { name -> merge(code(name), setOf(parent)) { a, b -> a + b } }
        add(STBL, "stts", "stss", "stsz", "stz2", "stsc", "stco", "co64", "ctts", "sdtp", "sbgp", "sgpd", "subs", "saiz", "saio", "stps", "cslg")
        add(TRAF, "trun", "tfhd", "tfdt", "senc", "sdtp", "sbgp", "sgpd", "subs", "saiz", "saio")
        add(EDTS, "elst")
        add(MOOF, "mfhd")
        add(MFRA, "tfra")
        add(0, "sidx")
    }
    /** Track kinds that hold pictures and sound only. */
    private val MEDIA_HANDLERS = listOf("vide", "soun", "hint", "tmcd", "auxv").map(::code).toSet()
    /** Track kinds whose samples are read and checked like the details: metadata and text (subtitles, captions). */
    private val READ_HANDLERS = listOf("meta", "text", "sbtl", "subt", "clcp").map(::code).toSet()
    private val MEBX = code("mebx")
    private val METT = code("mett")
    /** Sample formats of text: subtitles, captions, WebVTT, TTML, XML metadata. Read and checked as text. */
    private val TEXT_ENTRIES = listOf("tx3g", "text", "wvtt", "stpp", "c608", "metx").map(::code).toSet()
    /**
     * Android's own binary timed metadata (MIME application/octet-stream), as its recorder writes it: a 16-byte mark,
     * then a count and that many 8-byte values; the second kind has a 4-byte number and an 8-byte value before the count.
     */
    private val ANDROID_ONE = "#VV1NSC0PET1ME!#".toByteArray(Charsets.ISO_8859_1)
    private val ANDROID_TWO = "#VV1NSC0PET1ME2#".toByteArray(Charsets.ISO_8859_1)

    /**
     * How a metadata or text track's samples are checked: read as text, judged by Android's shape, or (a format not known
     * here, or GPS) sent as zeros without being read. A sample that fails its check is sent as zeros too.
     */
    private enum class Kind { TEXT, ANDROID, ZERO }
    private class Sample(val range: LongRange, val kind: Kind)
    /** What the walk of the details found, across all of them. */
    private class Found {
        val samples = ArrayList<Sample>()
        var sampleTracks = 0
        var fragmented = false
    }
    private val STSZ = code("stsz"); private val STZ2 = code("stz2"); private val STSC = code("stsc")
    private val STCO = code("stco"); private val CO64 = code("co64")
    /** The tables that say where a track's samples are. */
    private val LOCATING_TABLES = setOf(STSZ, STZ2, STSC, STCO, CO64)
    /** Sample kinds that carry GPS: GoPro's metadata and camera motion metadata. */
    private val GPS_SAMPLES = setOf(code("gpmd"), code("camm"))
    private val FREE_NAME = "free".toByteArray(Charsets.ISO_8859_1)
    private const val LOCATION_KEY = "com.apple.quicktime.location"

    private class Malformed(val reason: String) : Exception(reason)

    /**
     * Reads the video through [open] (once, and a second time only when a metadata or text track's samples have to be
     * checked; both times from start to end) and says how to send it without its location, or why it can't be.
     */
    fun prepare(open: () -> Source, maxDetails: Long = MAX_DETAILS): Result = try {
        walkFile(open, maxDetails)
    } catch (error: Malformed) {
        Refused(error.reason)
    }

    private fun walkFile(open: () -> Source, maxDetails: Long): Prepared {
        val source = open()
        val end = source.size
        if (end <= 0) throw Malformed("empty")
        val regions = ArrayList<Region>()
        val found = Found()
        var position = 0L
        var moovs = 0
        var detailBytes = 0L
        while (position < end) {
            if (end - position < 8) throw Malformed("bytes after the last box")
            var header = source.readAt(position, 8) ?: throw Malformed("cut short")
            val size32 = int(header, 0).toLong() and 0xFFFFFFFFL
            val type = int(header, 4)
            val size = when (size32) {
                0L -> end - position
                1L -> {
                    val large = source.readAt(position + 8, 8) ?: throw Malformed("cut short")
                    header += large
                    long(large)
                }
                else -> size32
            }
            if (size < header.size || size > end - position) throw Malformed("a box size doesn't fit")
            when (type) {
                MDAT -> Unit
                // Free space can hold anything, even an old moov: it is sent as zeros, without being read.
                FREE, SKIP, WIDE -> if (size > header.size) regions.add(Region(position + header.size, size - header.size, true, null, emptyList()))
                else -> {
                    detailBytes += size
                    if (detailBytes > maxDetails) throw Malformed("too much outside the media")
                    if (type == MOOV) moovs++
                    val rest = if (size > header.size) source.readAt(position + header.size, (size - header.size).toInt()) ?: throw Malformed("cut short") else ByteArray(0)
                    regions.add(details(header + rest, position, header.size, type, found))
                }
            }
            position += size
        }
        if (moovs != 1) throw Malformed("$moovs moov boxes")
        if (source.readAt(end, 1) != null) throw Malformed("longer than its size")
        // In a fragmented video the samples are listed in the fragments, which this doesn't follow: a text or metadata
        // track there can't be checked, so the video is left out. Pictures and sound only still go.
        if (found.fragmented && found.sampleTracks > 0) throw Malformed("a fragmented video with text or metadata")
        var blanked = false
        if (found.samples.isNotEmpty()) {
            val (sampleRegions, anyBlanked) = checkedSamples(open, end, found.samples, regions)
            regions.addAll(sampleRegions)
            blanked = anyBlanked
        }
        return Prepared(end, regions.sortedBy { it.start }, blanked)
    }

    /**
     * The samples of metadata and text tracks, read in a second pass and checked like the details: a place in them and the
     * video is not sent. Each part becomes a region, so the send checks it is still the same.
     */
    private fun checkedSamples(open: () -> Source, end: Long, samples: List<Sample>, details: List<Region>): Pair<List<Region>, Boolean> {
        val sorted = samples.sortedBy { it.range.first }
        sorted.forEach { sample ->
            val range = sample.range
            if (range.first < 0 || range.last >= end) throw Malformed("a sample outside the file")
            if (details.any { it.start <= range.last && range.first < it.start + it.length }) throw Malformed("a sample inside the details")
        }
        sorted.zipWithNext().forEach { (a, b) -> if (b.range.first <= a.range.last) throw Malformed("samples overlap") }
        val toRead = sorted.filter { it.kind != Kind.ZERO }
        if (toRead.sumOf { it.range.last - it.range.first + 1 } > MAX_SAMPLES) throw Malformed("too many samples to check")
        val blank = sorted.filter { it.kind == Kind.ZERO }.mapTo(ArrayList()) { it.range }
        val kept = ArrayList<Region>()
        // Samples next to each other are read together and checked one by one. Those that pass are kept as they are
        // (checked again when sent); those that don't are sent as zeros.
        val runs = ArrayList<MutableList<Sample>>()
        toRead.forEach { sample ->
            val run = runs.lastOrNull()
            if (run != null && run.last().range.last + 1 == sample.range.first) run.add(sample) else runs.add(mutableListOf(sample))
        }
        /** A run read and judged, held until the seam with the next run is checked. */
        class Judged(val start: Long, val bytes: ByteArray, val run: List<Sample>, val fine: BooleanArray) {
            fun from(i: Int) = (run[i].range.first - start).toInt()
            fun length(i: Int) = (run[i].range.last - run[i].range.first + 1).toInt()
            fun head(i: Int) = bytes.copyOfRange(from(i), from(i) + minOf(SEAM, length(i)))
            fun tail(i: Int) = bytes.copyOfRange(from(i) + length(i) - minOf(SEAM, length(i)), from(i) + length(i))
        }
        /**
         * Two text samples that follow each other among the samples read (in file order: touching within a run, or the last
         * of one run and the first of the next, even with media between them), both fine alone: the last [SEAM] bytes of
         * the first and the first [SEAM] of the second are checked together, and a place split between them zeroes both.
         */
        fun seam(a: Judged, i: Int, b: Judged, j: Int) {
            if (a.run[i].kind != Kind.TEXT || b.run[j].kind != Kind.TEXT || !a.fine[i] || !b.fine[j]) return
            if (located(a.tail(i) + b.head(j), emptyList(), sample = true) != null) {
                a.fine[i] = false
                b.fine[j] = false
            }
        }
        fun finish(judged: Judged) {
            var keptFrom = -1
            var keptTo = -1
            fun keep() {
                if (keptFrom >= 0) kept.add(Region(judged.start + keptFrom, (keptTo - keptFrom).toLong(), false, sha256(judged.bytes.copyOfRange(keptFrom, keptTo)), emptyList()))
                keptFrom = -1
            }
            judged.run.indices.forEach { i ->
                if (judged.fine[i]) {
                    if (keptFrom < 0) keptFrom = judged.from(i)
                    keptTo = judged.from(i) + judged.length(i)
                } else {
                    keep()
                    blank.add(judged.run[i].range)
                }
            }
            keep()
        }
        if (runs.isNotEmpty()) {
            val source = open()
            var held: Judged? = null
            runs.forEach { run ->
                val start = run.first().range.first
                val bytes = source.readAt(start, (run.last().range.last - start + 1).toInt()) ?: throw Malformed("cut short")
                val fine = BooleanArray(run.size)
                val judged = Judged(start, bytes, run, fine)
                run.forEachIndexed { i, sample ->
                    val from = judged.from(i)
                    val length = judged.length(i)
                    fine[i] = when (sample.kind) {
                        Kind.TEXT -> !wide(bytes, from, length) && located(bytes.copyOfRange(from, from + length), emptyList(), sample = true) == null
                        Kind.ANDROID -> androidShape(bytes, from, length)
                        Kind.ZERO -> false
                    }
                }
                for (i in 1 until run.size) seam(judged, i - 1, judged, i)
                held?.let { previous ->
                    seam(previous, previous.run.lastIndex, judged, 0)
                    finish(previous)
                }
                held = judged
            }
            held?.let(::finish)
        }
        val zeros = ArrayList<LongRange>()
        blank.sortedBy { it.first }.forEach { range ->
            val last = zeros.lastOrNull()
            if (last != null && last.last + 1 == range.first) zeros[zeros.size - 1] = last.first..range.last else zeros.add(range)
        }
        return kept + zeros.map { Region(it.first, it.last - it.first + 1, true, null, emptyList()) } to zeros.isNotEmpty()
    }

    /**
     * Android's binary metadata, judged by its shape: the mark, then exactly as many 8-byte values as the count says.
     * Numbers only, so not searched for words (random values would match by chance). By design any 8-byte values pass:
     * an app writing the same mark could carry coordinates this way, and they would be sent.
     */
    private fun androidShape(bytes: ByteArray, from: Int, length: Int): Boolean {
        fun starts(mark: ByteArray) = length >= mark.size && mark.indices.all { bytes[from + it] == mark[it] }
        fun le32(at: Int) = (0..3).fold(0L) { value, i -> value or ((bytes[from + at + i].toLong() and 0xFF) shl (8 * i)) }
        return when {
            starts(ANDROID_ONE) && length >= 20 -> length.toLong() == 20 + 8 * le32(16)
            starts(ANDROID_TWO) && length >= 32 -> length.toLong() == 32 + 8 * le32(28)
            else -> false
        }
    }

    /** One box outside the media: patched in memory, walked again, then checked byte by byte. */
    private fun details(bytes: ByteArray, base: Long, headerSize: Int, type: Int, found: Found): Region {
        val digest = sha256(bytes)
        val first = Walk(bytes, base)
        first.box(0, bytes.size, headerSize, type, 0, 0)
        first.checkTracks(found)
        if (first.fragmented) found.fragmented = true
        val patched = bytes.copyOf()
        first.patches.forEach { it.bytes.copyInto(patched, (it.position - base).toInt()) }
        val again = Walk(patched, base)
        again.box(0, patched.size, headerSize, type, 0, 0)
        if (again.patches.isNotEmpty()) throw Malformed("a location is left after cleaning")
        located(patched, again.binary)?.let { throw Malformed(it) }
        return Region(base, bytes.size.toLong(), false, digest, first.patches)
    }

    /** One box held in memory, [base] its place in the file. */
    private class Walk(val bytes: ByteArray, val base: Long) {
        val patches = ArrayList<Patch>()
        /** Number tables, by place in [bytes]: left out of the last check. */
        val binary = ArrayList<IntRange>()
        class Track {
            var handler = 0
            val entries = ArrayList<Int>()
            /** For each entry, the MIME type it names, if any (timed metadata, 'mett'). */
            val mimes = ArrayList<String?>()
            /** Its sample tables (sizes, chunks, offsets) by type, read only if its samples must be checked. */
            val tables = HashMap<Int, IntRange>()
            var sizes: LongArray? = null
            var chunkRuns: List<Pair<Long, Long>>? = null // (first chunk, samples per chunk)
            var offsets: LongArray? = null
        }
        private val tracks = ArrayList<Track>()
        private var track: Track? = null
        /** A movie in fragments: moov has mvex, or this is a fragment (moof). */
        var fragmented = false

        /** Handles the box at [start] that ends at [end], whose header (already checked) is [headerSize] long. */
        fun box(start: Int, end: Int, headerSize: Int, type: Int, depth: Int, parent: Int) {
            if (depth > MAX_DEPTH) throw Malformed("boxes nested too deep")
            val payload = start + headerSize
            if (type == MVEX || type == MOOF) fragmented = true
            when (type) {
                TRAK -> {
                    val outer = track
                    val current = Track()
                    track = current
                    children(payload, end, depth, type)
                    track = outer
                    tracks.add(current)
                }
                in CONTAINERS -> children(payload, end, depth, type)
                META -> meta(payload, end, depth)
                XYZ, LOCI, GPS_, GPS0 -> free(start, end, headerSize)
                XMP_ -> xmp(payload, end)
                UUID -> if (end - payload >= 16 && bytes.copyOfRange(payload, payload + 16).contentEquals(XMP_UUID)) xmp(payload + 16, end)
                HDLR -> if (parent == MDIA) {
                    if (end - payload < 12) throw Malformed("a handler cut short")
                    track?.handler = int(bytes, payload + 8)
                }
                STSD -> if (parent == STBL) {
                    if (end - payload < 8) throw Malformed("a sample description cut short")
                    forEachChild(payload + 8, end, type) { entryStart, entryEnd, entryHeader, entry ->
                        track?.entries?.add(entry)
                        track?.mimes?.add(if (entry == METT) mime(entryStart + entryHeader, entryEnd) else null)
                    }
                }
                // Samsung's boxes: smta starts with 4 bytes of version, sthm may too. Ones that don't hold boxes go as zeros.
                SMTA, STHM -> {
                    val from = when {
                        holdsBoxes(payload, end) -> payload
                        end - payload >= 4 && holdsBoxes(payload + 4, end) -> payload + 4
                        else -> -1
                    }
                    if (from >= 0) children(from, end, depth, type) else zero(payload, end)
                }
                // The preview picture: read as a JPEG, or sent as zeros (a blank preview rather than the video held back).
                STJP -> if (!jpeg(payload, end)) zero(payload, end)
                else -> if (looksJpeg(payload, end) && BINARY[type]?.contains(parent) != true) {
                    // Any other box holding a whole JPEG is read as one too; if it doesn't read, the last check decides.
                    jpeg(payload, end)
                } else if (BINARY[type]?.contains(parent) == true) {
                    if (end > payload) binary.add(payload until end)
                    if (parent == STBL) track?.let { t ->
                        // One table of each: a second one (or stsz with stz2, stco with co64) leaves which one counts unclear.
                        val same = when (type) {
                            STSZ, STZ2 -> listOf(STSZ, STZ2)
                            STCO, CO64 -> listOf(STCO, CO64)
                            else -> listOf(type)
                        }
                        if (type in LOCATING_TABLES && same.any { it in t.tables }) throw Malformed("a sample table twice")
                        t.tables[type] = payload until end
                    }
                }
            }
        }

        /**
         * The MIME type a 'mett' entry names: its last text. ISO puts 6 reserved bytes and a data reference first; Android's
         * recorder writes the two texts straight away.
         */
        fun mime(from: Int, to: Int): String? {
            var at = from
            if (to - from >= 8 && (0 until 6).all { bytes[from + it].toInt() == 0 }) at += 8
            val texts = String(bytes, at, to - at, Charsets.ISO_8859_1).split('\u0000')
            return texts.lastOrNull { it.isNotEmpty() }?.takeIf { text -> text.all { it in ' '..'~' } }
        }

        /** Reads a track's sample sizes, samples per chunk and chunk offsets, to find its samples when they must be checked. */
        fun sampleTable(t: Track, type: Int, payload: Int, end: Int) {
            fun need(count: Long) { if (count < 0 || count > end - payload) throw Malformed("a sample table cut short") }
            fun u32(at: Int) = int(bytes, at).toLong() and 0xFFFFFFFFL
            when (type) {
                STSZ -> {
                    need(12)
                    val fixed = u32(payload + 4)
                    val count = u32(payload + 8)
                    if (count > MAX_SAMPLE_COUNT) throw Malformed("too many samples")
                    t.sizes = if (fixed != 0L) {
                        LongArray(count.toInt()) { fixed }
                    } else {
                        need(12 + count * 4)
                        LongArray(count.toInt()) { u32(payload + 12 + it * 4) }
                    }
                }
                STZ2 -> {
                    need(12)
                    val bits = bytes[payload + 7].toInt() and 0xFF
                    if (bits != 4 && bits != 8 && bits != 16) throw Malformed("a sample size width")
                    val count = u32(payload + 8)
                    if (count > MAX_SAMPLE_COUNT) throw Malformed("too many samples")
                    need(12 + (count * bits + 7) / 8)
                    t.sizes = LongArray(count.toInt()) { i ->
                        when (bits) {
                            4 -> { val b = bytes[payload + 12 + i / 2].toInt() and 0xFF; (if (i % 2 == 0) b shr 4 else b and 0x0F).toLong() }
                            8 -> (bytes[payload + 12 + i].toInt() and 0xFF).toLong()
                            16 -> (((bytes[payload + 12 + i * 2].toInt() and 0xFF) shl 8) or (bytes[payload + 13 + i * 2].toInt() and 0xFF)).toLong()
                            else -> throw Malformed("a sample size width")
                        }
                    }
                }
                STSC -> {
                    need(8)
                    val count = u32(payload + 4)
                    if (count > MAX_SAMPLE_COUNT) throw Malformed("too many chunk runs")
                    need(8 + count * 12)
                    val runs = List(count.toInt()) { u32(payload + 8 + it * 12) to u32(payload + 12 + it * 12) }
                    // Runs start at chunk 1 and go strictly up; any other order would be read differently by a player.
                    if (runs.firstOrNull()?.first?.let { it != 1L } == true) throw Malformed("chunk runs don't start at 1")
                    if (runs.zipWithNext().any { (a, b) -> b.first <= a.first }) throw Malformed("chunk runs out of order")
                    t.chunkRuns = runs
                }
                STCO -> {
                    need(8)
                    val count = u32(payload + 4)
                    if (count > MAX_SAMPLE_COUNT) throw Malformed("too many chunks")
                    need(8 + count * 4)
                    t.offsets = LongArray(count.toInt()) { u32(payload + 8 + it * 4) }
                }
                CO64 -> {
                    need(8)
                    val count = u32(payload + 4)
                    if (count > MAX_SAMPLE_COUNT) throw Malformed("too many chunks")
                    need(8 + count * 8)
                    t.offsets = LongArray(count.toInt()) { long(bytes.copyOfRange(payload + 8 + it * 8, payload + 16 + it * 8)) }
                }
            }
        }

        /** Where each of a track's samples is in the file, from its chunk offsets, samples per chunk and sample sizes. */
        fun sampleRanges(t: Track): List<LongRange> {
            t.tables.forEach { (type, range) -> sampleTable(t, type, range.first, range.last + 1) }
            val sizes = t.sizes ?: throw Malformed("a track without sample sizes")
            val runs = t.chunkRuns ?: throw Malformed("a track without chunks")
            val offsets = t.offsets ?: throw Malformed("a track without chunk offsets")
            val ranges = ArrayList<LongRange>()
            var sample = 0
            var run = -1 // the runs go strictly up (checked when read), so the one for each chunk is found going forwards
            for (chunk in offsets.indices) {
                val number = chunk + 1L
                while (run + 1 < runs.size && runs[run + 1].first <= number) run++
                val perChunk = runs.getOrNull(run)?.second ?: throw Malformed("a chunk without samples")
                var at = offsets[chunk]
                if (at < 0) throw Malformed("a chunk outside the file")
                repeat(perChunk.coerceAtMost(sizes.size.toLong()).toInt()) {
                    if (sample >= sizes.size) return@repeat
                    val size = sizes[sample++]
                    if (size > MAX_SAMPLES) throw Malformed("too many samples")
                    val next = try { Math.addExact(at, size) } catch (_: ArithmeticException) { throw Malformed("a sample past the largest place") }
                    if (size > 0) ranges.add(at until next)
                    at = next
                }
                if (sample >= sizes.size) break
            }
            if (sample < sizes.size) throw Malformed("samples without a chunk")
            return ranges
        }

        /**
         * Tracks that could carry a place in their samples. GPS samples (GoPro, camera motion) and unknown track kinds: never
         * sent. Apple's 'mebx' metadata is judged by the key names in its description (checked with the details). Other
         * metadata and text tracks: only formats known here, their samples to be read and checked; any other format, and
         * the video is left out.
         */
        fun checkTracks(found: Found) = tracks.forEach { t ->
            fun samples(kind: Kind) {
                found.sampleTracks++
                // Sample tables that don't add up throw here: then where the samples are isn't known, and nothing is sent.
                sampleRanges(t).forEach { found.samples.add(Sample(it, kind)) }
            }
            when {
                t.entries.any { it in GPS_SAMPLES } -> samples(Kind.ZERO)
                t.handler in MEDIA_HANDLERS -> Unit
                t.handler in READ_HANDLERS -> if (t.entries.isEmpty() || !t.entries.all { it == MEBX }) {
                    // One known format for the whole track, or its samples go as zeros.
                    samples(t.entries.indices.map { kindOf(t.entries[it], t.mimes[it]) }.toSet().singleOrNull() ?: Kind.ZERO)
                }
                else -> throw Malformed("a track of an unknown kind")
            }
        }

        private fun kindOf(entry: Int, mime: String?): Kind = when {
            entry in TEXT_ENTRIES -> Kind.TEXT
            entry == METT && mime != null && (mime.startsWith("text/") || mime == "application/xml") -> Kind.TEXT
            entry == METT && mime == "application/octet-stream" -> Kind.ANDROID
            else -> Kind.ZERO
        }

        /** Walks the boxes from [from] to [to] inside a box of type [parent], calling [each] with (start, end, header size, type). */
        inline fun forEachChild(from: Int, to: Int, parent: Int, each: (Int, Int, Int, Int) -> Unit) {
            var at = from
            while (at < to) {
                // QuickTime lets a udta list end in a 32-bit zero.
                if (parent == UDTA && to - at == 4 && int(bytes, at) == 0) break
                if (to - at < 8) throw Malformed("a box cut short")
                val size32 = int(bytes, at).toLong() and 0xFFFFFFFFL
                val type = int(bytes, at + 4)
                var headerSize = 8
                val size = when (size32) {
                    0L -> throw Malformed("size 0 inside a box") // "to the end" is only for the last box of the file
                    1L -> {
                        if (to - at < 16) throw Malformed("a box cut short")
                        headerSize = 16
                        long(bytes.copyOfRange(at + 8, at + 16))
                    }
                    else -> size32
                }
                if (size < headerSize || size > to - at) throw Malformed("a box size doesn't fit")
                each(at, at + size.toInt(), headerSize, type)
                at += size.toInt()
            }
        }

        fun children(from: Int, to: Int, depth: Int, parent: Int) =
            forEachChild(from, to, parent) { start, end, headerSize, type -> box(start, end, headerSize, type, depth + 1, parent) }

        /** A meta box: ISO's has four bytes of version and flags before its boxes, QuickTime's doesn't. */
        fun meta(payload: Int, end: Int, depth: Int) {
            val from = when {
                end - payload >= 8 && int(bytes, payload + 4) == HDLR -> payload
                end - payload >= 12 && int(bytes, payload + 8) == HDLR -> payload + 4
                end - payload >= 4 && int(bytes, payload) == 0 -> payload + 4
                else -> payload
            }
            // QuickTime metadata: ilst items are numbered by their key, and the keys may come after the items.
            var locationKeys = emptySet<Int>()
            var keyBoxes = 0
            forEachChild(from, end, META) { start, childEnd, headerSize, type ->
                if (type == KEYS) {
                    if (++keyBoxes > 1) throw Malformed("two keys boxes")
                    locationKeys = locationKeys(start + headerSize, childEnd)
                }
            }
            forEachChild(from, end, META) { start, childEnd, headerSize, type ->
                when (type) {
                    ILST -> forEachChild(start + headerSize, childEnd, ILST) { itemStart, itemEnd, itemHeader, item ->
                        if (item == XYZ || item in locationKeys) free(itemStart, itemEnd, itemHeader)
                    }
                    KEYS -> Unit
                    // ISO's XML box: four bytes of version and flags, then the text (often XMP).
                    XML -> if (childEnd - (start + headerSize) >= 4) xmp(start + headerSize + 4, childEnd)
                    else -> box(start, childEnd, headerSize, type, depth + 1, META)
                }
            }
        }

        /** The 1-based numbers of the keys that name a location (com.apple.quicktime.location.*); their names are blanked. */
        fun locationKeys(payload: Int, end: Int): Set<Int> {
            if (end - payload < 8) throw Malformed("keys cut short")
            val count = int(bytes, payload + 4).toLong() and 0xFFFFFFFFL
            val found = HashSet<Int>()
            var at = payload + 8
            for (index in 1..count) {
                if (end - at < 8) throw Malformed("keys cut short")
                val size = int(bytes, at).toLong() and 0xFFFFFFFFL
                if (size < 8 || size > end - at) throw Malformed("a key size doesn't fit")
                val name = String(bytes, at + 8, size.toInt() - 8, Charsets.ISO_8859_1)
                if (name.startsWith(LOCATION_KEY)) {
                    found.add(index.toInt())
                    patches.add(Patch(base + at + 8, ByteArray(size.toInt() - 8)))
                }
                at += size.toInt()
            }
            return found
        }

        /** Whether [from] to [to] is a list of boxes whose sizes add up exactly (32-bit sizes only). */
        fun holdsBoxes(from: Int, to: Int): Boolean {
            var at = from
            while (at < to) {
                if (to - at < 8) return false
                val size = int(bytes, at).toLong() and 0xFFFFFFFFL
                if (size < 8 || size > to - at) return false
                at += size.toInt()
            }
            return true
        }

        /** Sends [from] to [to] as zeros, same size (nothing to do if it already is). */
        fun zero(from: Int, to: Int) {
            if ((from until to).any { bytes[it].toInt() != 0 }) patches.add(Patch(base + from, ByteArray(to - from)))
        }

        fun looksJpeg(from: Int, to: Int) = to - from >= 4 && u8(from) == 0xFF && u8(from + 1) == 0xD8 && u8(from + 2) == 0xFF

        private fun u8(at: Int) = bytes[at].toInt() and 0xFF
        private fun u16(at: Int) = (u8(at) shl 8) or u8(at + 1)

        /**
         * A JPEG from [from] to [to] (a preview picture): its marker segments are followed to its end. Only its text is
         * left for the last check: APPn and COM segments. Its tables, frame headers and coded picture are numbers and
         * never searched for words. Exif with a GPS IFD (or Exif that can't be read) is sent as zeros, same size; XMP is
         * blanked like any other. False if it isn't a whole, well-formed JPEG; then nothing is changed here.
         */
        fun jpeg(from: Int, to: Int): Boolean {
            if (!looksJpeg(from, to)) return false
            val skipped = ArrayList<IntRange>()
            val zeroed = ArrayList<IntRange>()
            val xmps = ArrayList<IntRange>()
            var at = from + 2
            while (true) {
                if (to - at < 2 || u8(at) != 0xFF) return false
                while (at + 1 < to && u8(at + 1) == 0xFF) at++ // fill bytes
                if (to - at < 2) return false
                val marker = u8(at + 1)
                at += 2
                if (marker == 0xD9) break
                if (marker in 0xD0..0xD7 || marker == 0x01) continue
                if (marker == 0x00 || to - at < 2) return false
                val length = u16(at)
                if (length < 2 || length > to - at) return false
                val segment = (at + 2) until (at + length)
                when (marker) {
                    0xE1 -> when {
                        startsWith(segment.first, segment.last + 1, EXIF_HEADER) ->
                            if (exifHasGps(segment.first + EXIF_HEADER.size, segment.last + 1) != false) zeroed.add(segment) else skipped.add(segment)
                        startsWith(segment.first, segment.last + 1, XMP_HEADER) -> xmps.add((segment.first + XMP_HEADER.size)..segment.last)
                    }
                    in 0xE0..0xEF, 0xFE -> Unit // text and other application data: left for the last check
                    else -> skipped.add(segment)
                }
                at += length
                if (marker == 0xDA) {
                    // The coded picture runs to the next marker that isn't a stuffed 0xFF00 or a restart marker.
                    val scan = at
                    while (true) {
                        if (to - at < 2) return false
                        if (u8(at) == 0xFF && u8(at + 1) != 0x00 && u8(at + 1) !in 0xD0..0xD7) break
                        at++
                    }
                    if (at > scan) skipped.add(scan until at)
                }
            }
            // After the end, only zero padding.
            if ((at until to).any { bytes[it].toInt() != 0 }) return false
            binary.addAll(skipped)
            zeroed.forEach { binary.add(it); zero(it.first, it.last + 1) }
            xmps.forEach { xmp(it.first, it.last + 1) }
            return true
        }

        private fun startsWith(from: Int, to: Int, prefix: ByteArray) = to - from >= prefix.size && prefix.indices.all { bytes[from + it] == prefix[it] }

        /** Whether the TIFF block (Exif) from [from] to [to] has a GPS IFD in IFD0; null if it can't be read. */
        fun exifHasGps(from: Int, to: Int): Boolean? {
            if (to - from < 8) return null
            val little = when {
                u8(from) == 0x49 && u8(from + 1) == 0x49 -> true
                u8(from) == 0x4D && u8(from + 1) == 0x4D -> false
                else -> return null
            }
            fun u16At(at: Int) = if (little) u8(at) or (u8(at + 1) shl 8) else u16(at)
            fun u32At(at: Int): Long = if (little) (u16At(at).toLong() or (u16At(at + 2).toLong() shl 16)) else ((u16(at).toLong() shl 16) or u16(at + 2).toLong())
            if (u16At(from + 2) != 42) return null
            val ifd0 = u32At(from + 4)
            if (ifd0 < 8 || ifd0 > to - from - 2) return null
            val entriesAt = from + ifd0.toInt()
            val count = u16At(entriesAt)
            if (to - entriesAt - 2 < count * 12) return null
            return (0 until count).any { u16At(entriesAt + 2 + it * 12) == 0x8825 }
        }

        /** Renames the box at [start] to 'free' and zeroes what was in it. A 64-bit size stays as it is. */
        fun free(start: Int, end: Int, headerSize: Int) {
            patches.add(Patch(base + start + 4, FREE_NAME))
            if (end > start + headerSize) patches.add(Patch(base + start + headerSize, ByteArray(end - start - headerSize)))
        }

        fun xmp(from: Int, to: Int) {
            if (to - from > MAX_XMP) throw Malformed("XMP too big")
            val text = String(bytes, from, to - from, Charsets.ISO_8859_1)
            // XMP in UTF-16 or UTF-32 can't be matched as text here: such a video is never sent unchecked.
            if (WIDE_TEXT.any { text.contains(it) }) throw Malformed("XMP not in UTF-8")
            val blanked = blankXmp(text)
            // A location left after blanking is written in a way this doesn't follow: never sent.
            if (STILL_LOCATED.containsMatchIn(blanked)) throw Malformed("XMP location that can't be blanked")
            if (blanked != text) patches.add(Patch(base + from, blanked.toByteArray(Charsets.ISO_8859_1)))
        }
    }

    /** XMP property names that say where: exif:GPS…, and the place names of IPTC and Photoshop. */
    private const val NAMES = "(?:GPS[A-Za-z]*|LocationCreated|LocationShown|Location|Sublocation|City|State|ProvinceState|Country|CountryName|CountryCode)"
    private const val PREFIX = "[A-Za-z_][\\w.-]*"
    private val ELEMENT = Regex("<($PREFIX):($NAMES)\\b[^>]*?(?:/>|>.*?</\\1:\\2\\s*>)", RegexOption.DOT_MATCHES_ALL)
    private val ATTRIBUTE = Regex("(?<=\\s)$PREFIX:$NAMES\\s*=\\s*(?:\"[^\"]*\"|'[^']*')")
    /** Byte-order marks of UTF-16/32, and "GPS" written two or four bytes a letter (UTF-8 XMP never has these). */
    private val WIDE_TEXT = listOf("\u00FE\u00FF", "\u00FF\u00FE", "G\u0000P\u0000S", "G\u0000\u0000\u0000P")
    private val STILL_LOCATED = Regex("GPS(?:Latitude|Longitude|Position|Altitude|Coordinates)")
    /** A place as ISO 6709 text, like +48.8577+002.2950/. */
    private val ISO6709 = Regex("[+-]\\d{2}(?:\\.\\d+)?[+-]\\d{3}(?:\\.\\d+)?")

    /** Overwrites location properties (elements and attributes, name included) with spaces: same length, still valid XML. */
    private fun blankXmp(text: String): String {
        var out = text
        for (pattern in listOf(ELEMENT, ATTRIBUTE)) out = pattern.replace(out) { " ".repeat(it.value.length) }
        return out
    }

    /**
     * The last check, after cleaning: anything outside the number tables that still looks like a place (a place box, the
     * words GPS, location or ISO6709, or ISO 6709 text). Says what it found, or null.
     */
    /**
     * [sample]: a text sample, where a match only zeroes that sample, so every word is matched anywhere (gpsinfo,
     * geolocation). Otherwise the details, where a match leaves the video out: there 'loci' and 'location' count only as
     * whole words, so velocity and allocation don't.
     */
    private fun located(bytes: ByteArray, skip: List<IntRange>, sample: Boolean = false): String? {
        val copy = bytes.copyOf()
        skip.forEach { java.util.Arrays.fill(copy, it.first, it.last + 1, 0) }
        val text = String(copy, Charsets.ISO_8859_1)
        if (text.contains("\u00A9xyz")) return "a place box is left"
        val lower = text.lowercase()
        (if (sample) SAMPLE_WORDS else DETAIL_WORDS).firstOrNull { lower.contains(it) }?.let { return "\"$it\" is left" }
        (if (sample) WHOLE_IN_SAMPLES else WHOLE_WORD).findAll(text).firstOrNull { whole(text, it.range) }?.let { return "\"${it.value}\" is left" }
        if (LAT_LON.containsMatchIn(text)) return "a latitude or longitude is left"
        if (ISO6709.containsMatchIn(text)) return "a place written as text is left"
        return null
    }

    private val SAMPLE_WORDS = listOf("gps", "location", "iso6709", "latitude", "longitude")
    private val DETAIL_WORDS = listOf("gps", "iso6709", "latitude", "longitude", "geolocation")
    /** In the details, 'loci' and 'location' only as whole words (see [whole]). */
    private val WHOLE_WORD = Regex("(?i)(?:location|loci)s?")
    /** In samples, 'loci' only as a whole word, so a speed cue ("Velocity") goes as it is. */
    private val WHOLE_IN_SAMPLES = Regex("(?i)locis?")

    /** Text that isn't one byte a letter (UTF-16 with or without its mark) can't be matched as words: sent as zeros. */
    private fun wide(bytes: ByteArray, from: Int, length: Int): Boolean {
        // Digits and the signs of a coordinate count too, so UTF-16 numbers without a mark are caught.
        fun letter(at: Int) = bytes[at].toInt().toChar().let { it in 'A'..'Z' || it in 'a'..'z' || it in '0'..'9' || it == '+' || it == '-' || it == '.' }
        for (i in from until from + length) {
            val b = bytes[i].toInt() and 0xFF
            if (i + 1 < from + length) {
                val next = bytes[i + 1].toInt() and 0xFF
                if ((b == 0xFE && next == 0xFF) || (b == 0xFF && next == 0xFE)) return true
            }
            if (b == 0 && i > from && i + 1 < from + length && letter(i - 1) && letter(i + 1)) return true
        }
        return false
    }
    private val LAT_LON = Regex("(?i)(?<![a-z])(?:lat|lon|lng)\\s*[=:]\\s*[+-]?\\d")

    /**
     * Whether [range] is a word of its own in [text], not part of a longer one ("loci" in "velocity", "location" in
     * "allocation"). A word may start a new part of a joined name, as in GPSLatitude or myLocation.
     */
    private fun whole(text: String, range: IntRange): Boolean {
        val first = text[range.first]
        val before = text.getOrNull(range.first - 1)
        val after = text.getOrNull(range.last + 1)
        val startsWord = before == null || !before.isLetter() || (first.isUpperCase() && before.isLowerCase())
        val endsWord = after == null || !after.isLowerCase()
        return startsWord && endsWord
    }

    /**
     * The video as it is sent: the original, read once from start to end, with free space zeroed and each checked box
     * read whole, compared with what was checked, patched, and only then passed on. A video that changed since it was
     * checked (a box differs, or it got shorter or longer) stops with an error; its location is never sent.
     */
    class PatchedStream(private val original: InputStream, private val prepared: Prepared) : InputStream() {
        private val regions = prepared.regions.sortedBy { it.start }
        private var next = 0
        private var position = 0L
        private var held: ByteArray? = null
        private var heldStart = 0L
        private var zeroEnd = 0L
        private var finished = false

        override fun read(): Int {
            val one = ByteArray(1)
            return if (read(one, 0, 1) < 0) -1 else one[0].toInt() and 0xFF
        }

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (len == 0) return 0
            while (true) {
                held?.let { bytes ->
                    val at = (position - heldStart).toInt()
                    val n = minOf(len, bytes.size - at)
                    System.arraycopy(bytes, at, b, off, n)
                    position += n
                    if (at + n == bytes.size) held = null
                    return handedOut(n)
                }
                if (position < zeroEnd) {
                    val n = minOf(len.toLong(), zeroEnd - position).toInt()
                    java.util.Arrays.fill(b, off, off + n, 0)
                    position += n
                    return handedOut(n)
                }
                if (position >= prepared.size) {
                    finish()
                    return -1
                }
                val region = regions.getOrNull(next)
                if (region != null && region.start == position) {
                    next++
                    if (region.zero) {
                        discard(region.length)
                        zeroEnd = position + region.length
                    } else {
                        held = verified(region)
                        heldStart = position
                    }
                    continue
                }
                val limit = region?.start ?: prepared.size
                val n = original.read(b, off, minOf(len.toLong(), limit - position).toInt())
                if (n < 0) throw EOFException("The video is shorter than when it was checked")
                if (n == 0) continue
                position += n
                return handedOut(n)
            }
        }

        private fun verified(region: Region): ByteArray {
            val bytes = ByteArray(region.length.toInt())
            var filled = 0
            while (filled < bytes.size) {
                val n = original.read(bytes, filled, bytes.size - filled)
                if (n < 0) throw EOFException("The video is shorter than when it was checked")
                filled += n
            }
            if (!MessageDigest.isEqual(sha256(bytes), region.digest)) throw IOException("The video changed after it was checked")
            region.patches.forEach { it.bytes.copyInto(bytes, (it.position - region.start).toInt()) }
            return bytes
        }

        private fun discard(count: Long) {
            val scratch = ByteArray(64 * 1024)
            var left = count
            while (left > 0) {
                val n = original.read(scratch, 0, minOf(left, scratch.size.toLong()).toInt())
                if (n < 0) throw EOFException("The video is shorter than when it was checked")
                left -= n
            }
        }

        /**
         * Hands out [n] bytes. With the last ones, the original must end too: the senders read exactly the size they
         * announced and never ask past it, so a longer file is caught here, before its last bytes go.
         */
        private fun handedOut(n: Int): Int {
            if (position >= prepared.size) finish()
            return n
        }

        private fun finish() {
            if (finished) return
            finished = true
            if (original.read() >= 0) throw IOException("The video is longer than when it was checked")
        }

        override fun close() = original.close()
    }

    private fun sha256(bytes: ByteArray): ByteArray = MessageDigest.getInstance("SHA-256").digest(bytes)

    private fun int(b: ByteArray, at: Int): Int =
        (b[at].toInt() and 0xFF shl 24) or (b[at + 1].toInt() and 0xFF shl 16) or (b[at + 2].toInt() and 0xFF shl 8) or (b[at + 3].toInt() and 0xFF)

    private fun long(b: ByteArray): Long = (int(b, 0).toLong() shl 32) or (int(b, 4).toLong() and 0xFFFFFFFFL)
}
