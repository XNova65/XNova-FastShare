package com.fastshare.android.model

import java.io.InputStream

/** "Remove location from photos" and the recent photos strip: the rules, kept pure so they are easy to test. */
object PhotoPrivacy {
    private val extensions = setOf("jpg", "jpeg", "heic", "heif", "png", "webp", "dng")
    private val types = setOf("image/jpeg", "image/jpg", "image/heic", "image/heif", "image/png", "image/webp", "image/x-adobe-dng")
    private val inPlaceExtensions = setOf("heic", "heif", "dng")
    private val inPlaceTypes = setOf("image/heic", "image/heif", "image/x-adobe-dng")

    /** Shown when a folder is chosen while the switch is on: its photos are sent as they are. */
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

    /** What a photo's bytes show: an EXIF block, and a location written as text (XMP). */
    data class Scan(val exifMarker: Boolean, val xmpLocation: Boolean)

    private val exifPattern = byteArrayOf('E'.code.toByte(), 'x'.code.toByte(), 'i'.code.toByte(), 'f'.code.toByte(), 0, 0)
    private val gpsPatterns = listOf("GPSLatitude", "GPSLongitude").map { it.toByteArray(Charsets.US_ASCII) }

    /**
     * Reads [input] to the end looking for an EXIF block and for "GPSLatitude"/"GPSLongitude" as text. In EXIF those are
     * numbered tags, never words, so as text they can only be XMP. Matches that cross a read boundary are found too.
     */
    fun scan(input: InputStream): Scan {
        val longest = (gpsPatterns.map { it.size } + exifPattern.size).max()
        val buffer = ByteArray(64 * 1024 + longest)
        var kept = 0
        var exif = false
        var xmp = false
        while (true) {
            val n = input.read(buffer, kept, buffer.size - kept)
            if (n < 0) break
            val end = kept + n
            if (!exif && contains(buffer, end, exifPattern)) exif = true
            if (!xmp && gpsPatterns.any { contains(buffer, end, it) }) xmp = true
            if (exif && xmp) break
            // The last few bytes go round again, in case a word starts at the end of this read.
            kept = minOf(longest - 1, end)
            System.arraycopy(buffer, end - kept, buffer, 0, kept)
        }
        return Scan(exif, xmp)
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
                scan(jpegMetadata(java.io.DataInputStream(rest)).inputStream())
            }
            got == 8 && head.contentEquals(pngSignature) -> {
                rest.skip(8)
                scan(pngMetadata(java.io.DataInputStream(rest)).inputStream())
            }
            else -> scan(rest)
        }
    }

    /** The JPEG's APPn and comment segments, read until the image data starts. */
    private fun jpegMetadata(input: java.io.DataInputStream): ByteArray {
        val meta = java.io.ByteArrayOutputStream()
        try {
            while (meta.size() < MAX_METADATA) {
                if (input.readUnsignedByte() != 0xFF) continue
                var marker = input.readUnsignedByte()
                while (marker == 0xFF) marker = input.readUnsignedByte()
                when {
                    marker == 0xD8 || marker == 0x01 || marker in 0xD0..0xD7 || marker == 0x00 -> continue
                    marker == 0xDA || marker == 0xD9 -> break
                }
                val length = input.readUnsignedShort() - 2
                if (length < 0) break
                if (marker in 0xE0..0xEF || marker == 0xFE) {
                    val data = ByteArray(length)
                    input.readFully(data)
                    meta.write(data)
                } else skipFully(input, length.toLong())
            }
        } catch (_: java.io.EOFException) {
        }
        return meta.toByteArray()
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
    fun sendMustWait(phoneSends: Boolean, cleaning: Boolean, switchOn: Boolean, uncleaned: Boolean): Boolean =
        phoneSends && (cleaning || (switchOn && uncleaned))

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

    /** A photo that still had its location after cleaning is never sent: this says so. */
    fun leftOutNotice(count: Int): String =
        if (count == 1) "Couldn't remove location from 1 photo, so it was left out."
        else "Couldn't remove location from $count photos, so they were left out."
}
