package com.fastshare.android.model

import java.io.InputStream

/** "Remove location from photos" and the recent photos strip: the rules, kept pure so they are easy to test. */
object PhotoPrivacy {
    private val extensions = setOf("jpg", "jpeg", "heic", "heif", "png", "webp", "dng")
    private val types = setOf("image/jpeg", "image/jpg", "image/heic", "image/heif", "image/png", "image/webp", "image/x-adobe-dng")
    private val inPlaceExtensions = setOf("heic", "heif", "dng")
    private val inPlaceTypes = setOf("image/heic", "image/heif", "image/x-adobe-dng")

    /** Shown when a folder is chosen (location not included): its photos are sent as they are. */
    const val FOLDER_NOTICE = "Photos in a folder keep their location."

    /** Photos whose location is taken out of the copy that is sent. Videos and the rest go as they are. */
    fun isCleanable(name: String, mime: String): Boolean =
        mime.lowercase() in types || extension(name) in extensions

    /** HEIC and DNG can't be written again, so their GPS values are overwritten with zeros in place. */
    fun blanksInPlace(name: String, mime: String): Boolean =
        mime.lowercase() in inPlaceTypes || extension(name) in inPlaceExtensions

    /** Whether the phone can read the photo's details at all: HEIC only from Android 9. A photo that can't be read is left out. */
    fun canRead(name: String, mime: String, sdk: Int): Boolean {
        val heif = mime.lowercase() in setOf("image/heic", "image/heif") || extension(name) in setOf("heic", "heif")
        return !heif || sdk >= 28
    }

    private fun extension(name: String) = name.substringAfterLast('.', "").lowercase()

    /**
     * What a photo's bytes show.
     * [exifMarker]: an EXIF block. [xmpLocation]: a location written as text (XMP). [video]: XMP says a video is inside
     * (Motion Photo, micro video). [jpeg]: it is a JPEG. [malformed]: its header couldn't be walked.
     * For a JPEG also: [exifGps], its EXIF has a GPS section with a position; [secondaryImages], where its other images
     * (MPF: Ultra HDR gain map, depth) start in the file; [mpfBroken], it has an MPF index that couldn't be read.
     */
    data class Scan(
        val exifMarker: Boolean,
        val xmpLocation: Boolean,
        val video: Boolean = false,
        val jpeg: Boolean = false,
        val malformed: Boolean = false,
        val exifGps: Boolean = false,
        val secondaryImages: List<Long> = emptyList(),
        val mpfBroken: Boolean = false,
    )

    private fun ascii(text: String) = text.toByteArray(Charsets.US_ASCII)

    /** XMP words that say a video is part of the photo. */
    private val videoPatterns = listOf("MotionPhoto", "MicroVideo").map(::ascii)
    private val exifPattern = ascii("Exif") + byteArrayOf(0, 0)
    private val gpsPatterns = listOf("GPSLatitude", "GPSLongitude").map(::ascii)

    /**
     * Reads [input] to the end looking for an EXIF block, "GPSLatitude"/"GPSLongitude" as text (in EXIF those are
     * numbered tags, never words, so as text they can only be XMP) and video words. Matches across reads are found too.
     */
    fun scan(input: InputStream): Scan {
        val longest = (gpsPatterns + videoPatterns + listOf(exifPattern)).maxOf { it.size }
        val buffer = ByteArray(64 * 1024 + longest)
        var kept = 0
        var exif = false
        var xmp = false
        var video = false
        while (true) {
            val n = input.read(buffer, kept, buffer.size - kept)
            if (n < 0) break
            val end = kept + n
            if (!exif && contains(buffer, end, exifPattern)) exif = true
            if (!xmp && gpsPatterns.any { contains(buffer, end, it) }) xmp = true
            if (!video && videoPatterns.any { contains(buffer, end, it) }) video = true
            if (exif && xmp && video) break
            // The last few bytes go round again, in case a word starts at the end of this read.
            kept = minOf(longest - 1, end)
            System.arraycopy(buffer, end - kept, buffer, 0, kept)
        }
        return Scan(exif, xmp, video)
    }

    private val pngSignature = byteArrayOf(0x89.toByte(), 'P'.code.toByte(), 'N'.code.toByte(), 'G'.code.toByte(), 0x0D, 0x0A, 0x1A, 0x0A)
    /** No metadata worth reading is anywhere near this big; more is not kept. */
    private const val MAX_METADATA = 8 * 1024 * 1024

    /**
     * Like [scan], but reads only where a photo keeps its details: a JPEG up to its image data (the start-of-scan marker),
     * a PNG's chunks without the image data. Other kinds (HEIC, DNG, WebP) are read whole.
     */
    fun scanMetadata(input: InputStream): Scan {
        // Pushed back after a look at the first bytes; skipping then skips in the file itself instead of reading.
        val rest = java.io.PushbackInputStream(input, 8)
        val head = ByteArray(8)
        var got = 0
        while (got < head.size) {
            val n = rest.read(head, got, head.size - got)
            if (n < 0) break
            got += n
        }
        rest.unread(head, 0, got)
        return when {
            got >= 2 && head[0] == 0xFF.toByte() && head[1] == 0xD8.toByte() -> {
                rest.skip(2)
                jpegHeader(Positioned(rest, 2))
            }
            got == 8 && head.contentEquals(pngSignature) -> {
                rest.skip(8)
                scan(pngMetadata(java.io.DataInputStream(rest)).inputStream())
            }
            else -> scan(rest)
        }
    }

    /** Knows how far into the file it is, so the MPF index's offsets can be turned into places in the file. */
    private class Positioned(val input: InputStream, var position: Long) {
        fun byte(): Int = input.read().also { if (it < 0) throw java.io.EOFException() }.also { position++ }
        fun bytes(count: Int): ByteArray {
            val data = ByteArray(count)
            var got = 0
            while (got < count) {
                val n = input.read(data, got, count - got)
                if (n < 0) throw java.io.EOFException()
                got += n
            }
            position += count
            return data
        }
        fun skip(count: Long) { skipFully(input, count); position += count }
    }

    /**
     * Walks a JPEG's segments until its image data starts, reading the APPn and comment segments. A failed walk (a wrong
     * segment length, a missing marker or the end of the file first) can't be trusted to have seen every segment, so it
     * is [Scan.malformed] and such a photo is never sent as checked.
     */
    private fun jpegHeader(r: Positioned): Scan {
        val meta = java.io.ByteArrayOutputStream()
        var exifGps = false
        val secondary = mutableListOf<Long>()
        var mpfBroken = false
        fun result(malformed: Boolean): Scan = scan(meta.toByteArray().inputStream()).copy(
            jpeg = true, malformed = malformed, exifGps = exifGps, secondaryImages = secondary.toList(), mpfBroken = mpfBroken,
        )
        try {
            while (true) {
                if (meta.size() > MAX_METADATA) return result(true)
                if (r.byte() != 0xFF) return result(true)
                var marker = r.byte()
                while (marker == 0xFF) marker = r.byte()
                when {
                    marker == 0x01 || marker in 0xD0..0xD7 -> continue
                    marker == 0xDA -> return result(false)
                    marker == 0xD8 || marker == 0xD9 || marker == 0x00 -> return result(true)
                }
                val length = ((r.byte() shl 8) or r.byte()) - 2
                if (length < 0) return result(true)
                if (marker in 0xE0..0xEF || marker == 0xFE) {
                    val start = r.position
                    val data = r.bytes(length)
                    meta.write(data)
                    if (marker == 0xE1 && JpegInfo.isExif(data) && JpegInfo.exifHasGps(data)) exifGps = true
                    if (marker == 0xE2 && JpegInfo.isMpf(data)) {
                        val offsets = JpegInfo.mpfImageOffsets(data, tiffStart = start + 4)
                        if (offsets == null) mpfBroken = true else secondary += offsets
                    }
                } else r.skip(length.toLong())
            }
        } catch (_: java.io.EOFException) {
            return result(true)
        }
    }

    /** The PNG's chunks except the image data (IDAT), up to the end chunk. */
    private fun pngMetadata(input: java.io.DataInputStream): ByteArray {
        val meta = java.io.ByteArrayOutputStream()
        try {
            while (true) {
                val length = input.readInt().toLong() and 0xFFFFFFFFL
                val type = ByteArray(4).also(input::readFully).toString(Charsets.US_ASCII)
                if (type == "IDAT" || meta.size() + length > MAX_METADATA) skipFully(input, length)
                else ByteArray(length.toInt()).also(input::readFully).let(meta::write)
                skipFully(input, 4)
                if (type == "IEND") break
            }
        } catch (_: java.io.EOFException) {
        }
        return meta.toByteArray()
    }

    private fun skipFully(input: InputStream, count: Long) {
        var left = count
        while (left > 0) {
            val skipped = input.skip(left)
            if (skipped > 0) { left -= skipped; continue }
            if (input.read() < 0) throw java.io.EOFException()
            left--
        }
    }

    /**
     * Whether a send has to wait for the chosen photos to be cleaned. Only when this phone sends: receiving (a PC calling,
     * an accepted offer) never waits.
     */
    fun sendMustWait(phoneSends: Boolean, cleaning: Boolean, removing: Boolean, uncleaned: Boolean): Boolean =
        phoneSends && (cleaning || (removing && uncleaned))

    /** A chosen file as far as the location tick cares: its name, its type and whether it came in a folder. */
    data class Chosen(val name: String, val mime: String, val inFolder: Boolean)

    /**
     * Whether the Send tab shows "Include location": only when the chosen files include photos whose location would be
     * removed (photos in a folder are sent as they are, so they don't count).
     */
    fun showsLocationTick(files: List<Chosen>): Boolean = files.any { !it.inFolder && isCleanable(it.name, it.mime) }

    private fun contains(buffer: ByteArray, end: Int, pattern: ByteArray): Boolean {
        var i = 0
        while (i + pattern.size <= end) {
            var j = 0
            while (j < pattern.size && buffer[i + j] == pattern[j]) j++
            if (j == pattern.size) return true
            i++
        }
        return false
    }

    /** What to ask for to show the newest photos; on Android 14+ "Allow limited access" is enough. */
    fun recentPhotosPermissions(sdk: Int): List<String> = when {
        sdk >= 34 -> listOf("android.permission.READ_MEDIA_IMAGES", "android.permission.READ_MEDIA_VISUAL_USER_SELECTED")
        sdk >= 33 -> listOf("android.permission.READ_MEDIA_IMAGES")
        else -> listOf("android.permission.READ_EXTERNAL_STORAGE")
    }

    /**
     * The one rule for every send: a photo leaves the phone uncleaned only if "Include location" is ticked at the moment it
     * is sent. When [removing] (not ticked), files that [needsCleaning] are [clean]ed first (photos swapped for copies, those that can't be
     * cleaned left out); if cleaning fails outright, every file that still needs it is left out, never sent unchecked.
     * Returns the files to send and how many were left out for their location.
     */
    fun <F> beforeSending(files: List<F>, removing: Boolean, needsCleaning: (F) -> Boolean, clean: (List<F>) -> Pair<List<F>, Int>): Pair<List<F>, Int> {
        if (!removing || files.none(needsCleaning)) return files to 0
        return runCatching { clean(files) }.getOrElse {
            val kept = files.filterNot(needsCleaning)
            kept to files.size - kept.size
        }
    }

    /** A photo that still had its location after cleaning is never sent: this says so. */
    fun leftOutNotice(count: Int): String =
        if (count == 1) "Couldn't remove location from 1 photo, so it was left out."
        else "Couldn't remove location from $count photos, so they were left out."
}
