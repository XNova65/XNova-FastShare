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
    class Prepared(val size: Long, val regions: List<Region>) : Result() {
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
    private const val MAX_SAMPLES = 4L * 1024 * 1024
    private const val MAX_DEPTH = 12

    private fun code(text: String): Int = text.toByteArray(Charsets.ISO_8859_1).let { int(it, 0) }

    private val MOOV = code("moov"); private val TRAK = code("trak"); private val MDIA = code("mdia")
    private val MINF = code("minf"); private val STBL = code("stbl"); private val UDTA = code("udta")
    private val META = code("meta"); private val UUID = code("uuid"); private val HDLR = code("hdlr")
    private val KEYS = code("keys"); private val ILST = code("ilst"); private val STSD = code("stsd")
    private val MDAT = code("mdat"); private val FREE = code("free"); private val SKIP = code("skip"); private val WIDE = code("wide")
    private val XML = code("xml "); private val XMP_ = code("XMP_")
    private val LOCI = code("loci"); private val GPS_ = code("gps "); private val GPS0 = code("gps0")
    private val XYZ = 0xA978797A.toInt() // ©xyz (the © is the single byte 0xA9)
    private val CONTAINERS = setOf(MOOV, MDIA, MINF, STBL, UDTA, code("edts"), code("dinf"), code("moof"), code("traf"), code("mvex"), code("mfra"))
    /** Tables of numbers (sample sizes, offsets, times): never read as text. */
    private val BINARY = listOf("stts", "stss", "stsz", "stz2", "stsc", "stco", "co64", "ctts", "sdtp", "sbgp", "sgpd", "subs",
        "saiz", "saio", "stps", "cslg", "elst", "trun", "tfhd", "tfdt", "senc", "sidx", "tfra", "mfhd").map(::code).toSet()
    /** Track kinds that hold pictures and sound only. */
    private val MEDIA_HANDLERS = listOf("vide", "soun", "hint", "tmcd", "auxv").map(::code).toSet()
    /** Track kinds whose samples are read and checked like the details: metadata and text (subtitles, captions). */
    private val READ_HANDLERS = listOf("meta", "text", "sbtl", "subt", "clcp").map(::code).toSet()
    private val MEBX = code("mebx")
    private val STSZ = code("stsz"); private val STZ2 = code("stz2"); private val STSC = code("stsc")
    private val STCO = code("stco"); private val CO64 = code("co64")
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
        val samples = ArrayList<LongRange>()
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
                    regions.add(details(header + rest, position, header.size, type, samples))
                }
            }
            position += size
        }
        if (moovs != 1) throw Malformed("$moovs moov boxes")
        if (source.readAt(end, 1) != null) throw Malformed("longer than its size")
        if (samples.isNotEmpty()) regions.addAll(checkedSamples(open, end, samples, regions))
        return Prepared(end, regions.sortedBy { it.start })
    }

    /**
     * The samples of metadata and text tracks, read in a second pass and checked like the details: a place in them and the
     * video is not sent. Each part becomes a region, so the send checks it is still the same.
     */
    private fun checkedSamples(open: () -> Source, end: Long, ranges: List<LongRange>, details: List<Region>): List<Region> {
        val merged = ArrayList<LongRange>()
        ranges.sortedBy { it.first }.forEach { range ->
            val last = merged.lastOrNull()
            if (last != null && range.first <= last.last + 1) merged[merged.size - 1] = last.first..maxOf(last.last, range.last)
            else merged.add(range)
        }
        if (merged.sumOf { it.last - it.first + 1 } > MAX_SAMPLES) throw Malformed("too many samples to check")
        merged.forEach { range ->
            if (range.first < 0 || range.last >= end) throw Malformed("a sample outside the file")
            if (details.any { it.start <= range.last && range.first < it.start + it.length }) throw Malformed("a sample inside the details")
        }
        val source = open()
        if (source.size != end) throw Malformed("the size changed")
        return merged.map { range ->
            val bytes = source.readAt(range.first, (range.last - range.first + 1).toInt()) ?: throw Malformed("cut short")
            located(bytes, emptyList())?.let { throw Malformed("a track's samples: $it") }
            Region(range.first, bytes.size.toLong(), false, sha256(bytes), emptyList())
        }
    }

    /** One box outside the media: patched in memory, walked again, then checked byte by byte. */
    private fun details(bytes: ByteArray, base: Long, headerSize: Int, type: Int, samples: MutableList<LongRange>): Region {
        val digest = sha256(bytes)
        val first = Walk(bytes, base)
        first.box(0, bytes.size, headerSize, type, 0, 0)
        samples.addAll(first.checkTracks())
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
            /** Its sample tables (sizes, chunks, offsets) by type, read only if its samples must be checked. */
            val tables = HashMap<Int, IntRange>()
            var sizes: LongArray? = null
            var chunkRuns: List<Pair<Long, Long>>? = null // (first chunk, samples per chunk)
            var offsets: LongArray? = null
        }
        private val tracks = ArrayList<Track>()
        private var track: Track? = null

        /** Handles the box at [start] that ends at [end], whose header (already checked) is [headerSize] long. */
        fun box(start: Int, end: Int, headerSize: Int, type: Int, depth: Int, parent: Int) {
            if (depth > MAX_DEPTH) throw Malformed("boxes nested too deep")
            val payload = start + headerSize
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
                    forEachChild(payload + 8, end, type) { _, _, _, entry -> track?.entries?.add(entry) }
                }
                in BINARY -> {
                    if (end > payload) binary.add(payload until end)
                    if (parent == STBL) track?.tables?.put(type, payload until end)
                }
            }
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
                    t.sizes = if (fixed != 0L) {
                        if (count > MAX_SAMPLES) throw Malformed("too many samples")
                        LongArray(count.toInt()) { fixed }
                    } else {
                        need(12 + count * 4)
                        LongArray(count.toInt()) { u32(payload + 12 + it * 4) }
                    }
                }
                STZ2 -> {
                    need(12)
                    val bits = bytes[payload + 7].toInt() and 0xFF
                    val count = u32(payload + 8)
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
                    need(8 + count * 12)
                    t.chunkRuns = List(count.toInt()) { u32(payload + 8 + it * 12) to u32(payload + 12 + it * 12) }
                }
                STCO -> {
                    need(8)
                    val count = u32(payload + 4)
                    need(8 + count * 4)
                    t.offsets = LongArray(count.toInt()) { u32(payload + 8 + it * 4) }
                }
                CO64 -> {
                    need(8)
                    val count = u32(payload + 4)
                    need(8 + count * 8)
                    t.offsets = LongArray(count.toInt()) { long(bytes.copyOfRange(payload + 8 + it * 8, payload + 16 + it * 8)) }
                }
            }
        }

        /** Where a track's samples are in the file: for each chunk, its offset and the sizes of its samples. */
        fun sampleRanges(t: Track): List<LongRange> {
            t.tables.forEach { (type, range) -> sampleTable(t, type, range.first, range.last + 1) }
            val sizes = t.sizes ?: throw Malformed("a track without sample sizes")
            val runs = t.chunkRuns ?: throw Malformed("a track without chunks")
            val offsets = t.offsets ?: throw Malformed("a track without chunk offsets")
            val ranges = ArrayList<LongRange>()
            var sample = 0
            for (chunk in offsets.indices) {
                val number = chunk + 1L
                val perChunk = runs.lastOrNull { it.first <= number }?.second ?: throw Malformed("a chunk without samples")
                var length = 0L
                repeat(perChunk.coerceAtMost(sizes.size.toLong()).toInt()) {
                    if (sample >= sizes.size) return@repeat
                    length += sizes[sample++]
                }
                if (length > MAX_SAMPLES) throw Malformed("too many samples")
                if (length > 0) ranges.add(offsets[chunk] until offsets[chunk] + length)
                if (sample >= sizes.size) break
            }
            if (sample < sizes.size) throw Malformed("samples without a chunk")
            return ranges
        }

        /**
         * Tracks that could carry a place in their samples. GPS samples (GoPro, camera motion) and unknown track kinds: never
         * sent. Apple's 'mebx' metadata is judged by the key names in its description (checked with the details). Other
         * metadata and text tracks: where their samples are, to be read and checked.
         */
        fun checkTracks(): List<LongRange> = tracks.flatMap { t ->
            if (t.entries.any { it in GPS_SAMPLES }) throw Malformed("a GPS track")
            when (t.handler) {
                in MEDIA_HANDLERS -> emptyList()
                in READ_HANDLERS -> if (t.entries.isNotEmpty() && t.entries.all { it == MEBX }) emptyList() else sampleRanges(t)
                else -> throw Malformed("a track of an unknown kind")
            }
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
    private fun located(bytes: ByteArray, skip: List<IntRange>): String? {
        val copy = bytes.copyOf()
        skip.forEach { java.util.Arrays.fill(copy, it.first, it.last + 1, 0) }
        val text = String(copy, Charsets.ISO_8859_1)
        if (text.contains("\u00A9xyz") || text.contains("loci")) return "a place box is left"
        val lower = text.lowercase()
        for (word in listOf("gps", "location", "iso6709")) if (lower.contains(word)) return "\"$word\" is left in the details"
        if (ISO6709.containsMatchIn(text)) return "a place written as text is left"
        return null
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
