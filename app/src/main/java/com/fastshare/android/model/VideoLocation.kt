package com.fastshare.android.model

/**
 * Where a video was taken, found and blanked in MP4, MOV and 3GP files (the ISO base media file format, ISO/IEC 14496-12,
 * and the QuickTime file format). Written from the public box structure only.
 *
 * A file is a list of boxes: a 32-bit size (1 = a 64-bit size follows the type, 0 = to the end of the file) and a
 * four-byte type. Only the small boxes that hold details are read (moov, and top-level meta, udta and XMP uuid boxes);
 * the media itself (mdat) is skipped by its size. A location box is renamed 'free' and its contents zeroed, and XMP
 * location fields are overwritten with spaces, so every box keeps its size and no media offset changes.
 */
object VideoLocation {
    private val extensions = setOf("mp4", "m4v", "mov", "qt", "3gp", "3g2")
    private val types = setOf("video/mp4", "video/quicktime", "video/3gpp", "video/3gpp2", "video/x-m4v")

    /** Videos whose location can be taken out of the copy that is sent. */
    fun isVideo(name: String, mime: String): Boolean =
        mime.lowercase() in types || name.substringAfterLast('.', "").lowercase() in extensions

    /** The video's bytes, read at given places (a few small reads, never the whole file). */
    interface Source {
        val size: Long
        fun readAt(position: Long, count: Int): ByteArray?
    }

    /** Bytes to write over the file at [position]. */
    class Patch(val position: Long, val bytes: ByteArray)

    /**
     * What has to change: [patches] that take every location out, or [malformed] when the file couldn't be walked (then
     * nothing is known about it and it is never sent). No patches and not malformed: the video has no location.
     */
    class Plan(val malformed: Boolean, val patches: List<Patch>)

    /** The UUID of an XMP box (from the XMP specification, part 3). */
    val XMP_UUID: ByteArray = byteArrayOf(
        0xBE.toByte(), 0x7A, 0xCF.toByte(), 0xCB.toByte(), 0x97.toByte(), 0xA9.toByte(), 0x42, 0xE8.toByte(),
        0x9C.toByte(), 0x71, 0x99.toByte(), 0x94.toByte(), 0x91.toByte(), 0xE3.toByte(), 0xAF.toByte(), 0xAC.toByte(),
    )

    /** A details box bigger than this is not read: such a video is left out rather than sent unchecked. */
    private const val MAX_DETAILS = 64L * 1024 * 1024
    private const val MAX_DEPTH = 12

    private const val MOOV = 0x6D6F6F76 // moov
    private const val TRAK = 0x7472616B // trak
    private const val UDTA = 0x75647461 // udta
    private const val META = 0x6D657461 // meta
    private const val UUID = 0x75756964 // uuid
    private const val HDLR = 0x68646C72 // hdlr
    private const val KEYS = 0x6B657973 // keys
    private const val ILST = 0x696C7374 // ilst
    private const val LOCI = 0x6C6F6369 // loci (3GPP location)
    private const val XMP_ = 0x584D505F // XMP_ (QuickTime XMP)
    private const val XYZ = 0xA978797A.toInt() // ©xyz (the © is the single byte 0xA9)
    private val FREE = "free".toByteArray(Charsets.ISO_8859_1)
    private const val LOCATION_KEY = "com.apple.quicktime.location"

    private class Malformed : Exception()

    fun plan(source: Source): Plan = try {
        Plan(false, walkFile(source))
    } catch (_: Malformed) {
        Plan(true, emptyList())
    }

    private fun walkFile(source: Source): List<Patch> {
        val patches = ArrayList<Patch>()
        val end = source.size
        if (end <= 0) throw Malformed()
        var position = 0L
        var moovs = 0
        while (position < end) {
            val header = source.readAt(position, 8) ?: throw Malformed()
            val size32 = int(header, 0).toLong() and 0xFFFFFFFFL
            val type = int(header, 4)
            var headerSize = 8
            val size = when (size32) {
                0L -> end - position
                1L -> {
                    headerSize = 16
                    long(source.readAt(position + 8, 8) ?: throw Malformed())
                }
                else -> size32
            }
            if (size < headerSize || size > end - position) throw Malformed()
            when (type) {
                MOOV, META, UDTA, UUID -> {
                    if (type == MOOV) moovs++
                    val keep = type != UUID || (size >= headerSize + 16 &&
                        source.readAt(position + headerSize, 16)?.contentEquals(XMP_UUID) == true)
                    if (keep) {
                        if (size > MAX_DETAILS) throw Malformed()
                        val bytes = source.readAt(position, size.toInt()) ?: throw Malformed()
                        Walk(bytes, position, patches).box(0, bytes.size, headerSize, type, 0)
                    }
                }
            }
            position += size
        }
        if (moovs != 1) throw Malformed()
        return patches
    }

    /** One details box held in memory, [base] its place in the file. */
    private class Walk(val bytes: ByteArray, val base: Long, val patches: MutableList<Patch>) {

        /** Handles the box at [start] that ends at [end], whose header (already checked) is [headerSize] long. */
        fun box(start: Int, end: Int, headerSize: Int, type: Int, depth: Int) {
            if (depth > MAX_DEPTH) throw Malformed()
            val payload = start + headerSize
            when (type) {
                MOOV, TRAK, UDTA -> children(payload, end, depth)
                META -> meta(payload, end, depth)
                XYZ, LOCI -> free(start, end, headerSize)
                XMP_ -> xmp(payload, end)
                UUID -> if (end - payload >= 16 && bytes.copyOfRange(payload, payload + 16).contentEquals(XMP_UUID)) xmp(payload + 16, end)
            }
        }

        /** Walks the boxes from [from] to [to], calling [each] with (start, end, header size, type). */
        inline fun forEachChild(from: Int, to: Int, each: (Int, Int, Int, Int) -> Unit) {
            var at = from
            while (at < to) {
                if (to - at < 8) throw Malformed()
                val size32 = int(bytes, at).toLong() and 0xFFFFFFFFL
                val type = int(bytes, at + 4)
                var headerSize = 8
                val size = when (size32) {
                    0L -> throw Malformed() // "to the end" is only for the last box of the file
                    1L -> {
                        if (to - at < 16) throw Malformed()
                        headerSize = 16
                        long(bytes.copyOfRange(at + 8, at + 16))
                    }
                    else -> size32
                }
                if (size < headerSize || size > to - at) throw Malformed()
                each(at, at + size.toInt(), headerSize, type)
                at += size.toInt()
            }
        }

        fun children(from: Int, to: Int, depth: Int) =
            forEachChild(from, to) { start, end, headerSize, type -> box(start, end, headerSize, type, depth + 1) }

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
            forEachChild(from, end) { start, childEnd, headerSize, type ->
                if (type == KEYS) locationKeys = locationKeys(start + headerSize, childEnd)
            }
            forEachChild(from, end) { start, childEnd, headerSize, type ->
                when (type) {
                    ILST -> forEachChild(start + headerSize, childEnd) { itemStart, itemEnd, itemHeader, item ->
                        if (item == XYZ || item in locationKeys) free(itemStart, itemEnd, itemHeader)
                    }
                    KEYS -> Unit
                    else -> box(start, childEnd, headerSize, type, depth + 1)
                }
            }
        }

        /** The 1-based numbers of the keys that name a location (com.apple.quicktime.location.*). */
        fun locationKeys(payload: Int, end: Int): Set<Int> {
            if (end - payload < 8) throw Malformed()
            val count = int(bytes, payload + 4).toLong() and 0xFFFFFFFFL
            val found = HashSet<Int>()
            var at = payload + 8
            for (index in 1..count) {
                if (end - at < 8) throw Malformed()
                val size = int(bytes, at).toLong() and 0xFFFFFFFFL
                if (size < 8 || size > end - at) throw Malformed()
                val name = String(bytes, at + 8, size.toInt() - 8, Charsets.ISO_8859_1)
                if (name.startsWith(LOCATION_KEY)) found.add(index.toInt())
                at += size.toInt()
            }
            return found
        }

        /** Renames the box at [start] to 'free' and zeroes what was in it. A 64-bit size stays as it is. */
        fun free(start: Int, end: Int, headerSize: Int) {
            patches.add(Patch(base + start + 4, FREE))
            if (end > start + headerSize) patches.add(Patch(base + start + headerSize, ByteArray(end - start - headerSize)))
        }

        fun xmp(from: Int, to: Int) {
            val text = String(bytes, from, to - from, Charsets.ISO_8859_1)
            // XMP in UTF-16 or UTF-32 can't be matched as text here: such a video is never sent unchecked.
            if (WIDE_TEXT.any { text.contains(it) }) throw Malformed()
            val blanked = blankXmp(text)
            // A location left after blanking is written in a way this doesn't follow: never sent.
            if (STILL_LOCATED.containsMatchIn(blanked)) throw Malformed()
            if (blanked != text) patches.add(Patch(base + from, blanked.toByteArray(Charsets.ISO_8859_1)))
        }
    }

    /** XMP property names that say where: exif:GPS…, and the place names of IPTC and Photoshop. */
    private const val NAMES = "(?:GPS[A-Za-z]*|LocationCreated|LocationShown|Location|Sublocation|City|State|ProvinceState|Country|CountryName|CountryCode)"
    private const val PREFIX = "[A-Za-z_][\\w.-]*"
    private val ELEMENT = Regex("<($PREFIX):($NAMES)\\b[^>]*?(?:/>|>.*?</\\1:\\2\\s*>)", RegexOption.DOT_MATCHES_ALL)
    private val ATTRIBUTE = Regex("(?<=\\s)$PREFIX:$NAMES\\s*=\\s*(?:\"[^\"]*\"|'[^']*')")
    /** Byte-order marks of UTF-16/32, and "GPS" written two or four bytes a letter (UTF-8 XMP never has these). */
    private val WIDE_TEXT = listOf("þÿ", "ÿþ", "G\u0000P\u0000S", "G\u0000\u0000\u0000P")
    private val STILL_LOCATED =Regex("GPS(?:Latitude|Longitude|Position|Altitude|Coordinates)")

    /** Overwrites location properties (elements and attributes, name included) with spaces: same length, still valid XML. */
    private fun blankXmp(text: String): String {
        var out = text
        for (pattern in listOf(ELEMENT, ATTRIBUTE)) out = pattern.replace(out) { " ".repeat(it.value.length) }
        return out
    }

    private fun int(b: ByteArray, at: Int): Int =
        (b[at].toInt() and 0xFF shl 24) or (b[at + 1].toInt() and 0xFF shl 16) or (b[at + 2].toInt() and 0xFF shl 8) or (b[at + 3].toInt() and 0xFF)

    private fun long(b: ByteArray): Long = (int(b, 0).toLong() shl 32) or (int(b, 4).toLong() and 0xFFFFFFFFL)
}
