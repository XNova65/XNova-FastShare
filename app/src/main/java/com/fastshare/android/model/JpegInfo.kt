package com.fastshare.android.model

import java.io.InputStream

/**
 * What a JPEG holds besides its main image, read with a few small reads: its EXIF GPS section, its other images (MPF:
 * an Ultra HDR gain map, a depth map) and what is stored after it (a Samsung trailer, padding, other data). Decides
 * whether a photo must be cut to its main image before it is sent without location. Pure, so it is easy to test.
 * Anything that can't be read counts as possibly holding a location (fail closed): such a photo is cut.
 */
object JpegInfo {
    /** Random access to the photo's bytes: a few small reads at given places. */
    interface Photo {
        val size: Long
        /** [count] bytes from [position], or null when they can't be read. */
        fun readAt(position: Long, count: Int): ByteArray?
        /** The photo's bytes from [position] on, or null. */
        fun openAt(position: Long): InputStream?
    }

    /** What follows the main image (or the last image) at the end of the file. */
    enum class Trailer { None, Padding, Harmless, Video, Unknown }

    private val exifId = "Exif".toByteArray(Charsets.US_ASCII) + byteArrayOf(0, 0)
    private val mpfId = "MPF".toByteArray(Charsets.US_ASCII) + byteArrayOf(0)
    private val seft = "SEFT".toByteArray(Charsets.US_ASCII)
    private val sefh = "SEFH".toByteArray(Charsets.US_ASCII)

    /** Samsung trailer blocks known to say nothing about where the photo was taken. */
    private val harmlessSamsung = setOf(
        "Image_UTC_Data", "Camera_Capture_Mode_Info", "Photo_HDR_Info", "Color_Display_P3", "Burst_Shot_Info",
        "Camera_Scene_Info", "Original_Path_Hash_Key",
    )

    fun isExif(app1: ByteArray) = startsWith(app1, exifId)
    fun isMpf(app2: ByteArray) = startsWith(app2, mpfId)

    /** Little- or big-endian reads inside a TIFF block (EXIF and MPF are both TIFF). */
    private class Tiff(val data: ByteArray, val base: Int) {
        val little = data.size >= base + 2 && data[base] == 'I'.code.toByte() && data[base + 1] == 'I'.code.toByte()
        val valid = data.size >= base + 8 && (little || (data[base] == 'M'.code.toByte() && data[base + 1] == 'M'.code.toByte())) && u16(2) == 42
        fun u16(at: Int): Int {
            val i = base + at
            if (at < 0 || i + 2 > data.size) throw IndexOutOfBoundsException()
            val a = data[i].toInt() and 0xFF; val b = data[i + 1].toInt() and 0xFF
            return if (little) a or (b shl 8) else (a shl 8) or b
        }
        fun u32(at: Int): Long {
            val i = base + at
            if (at < 0 || i + 4 > data.size) throw IndexOutOfBoundsException()
            val v = (0 until 4).map { data[i + it].toLong() and 0xFF }
            return if (little) v[0] or (v[1] shl 8) or (v[2] shl 16) or (v[3] shl 24) else (v[0] shl 24) or (v[1] shl 16) or (v[2] shl 8) or v[3]
        }
        /** The entries of the IFD at [offset]: tag to (type, count, value or offset). */
        fun ifd(offset: Long): Map<Int, Triple<Int, Long, Long>> {
            if (offset < 8 || offset > Int.MAX_VALUE) throw IndexOutOfBoundsException()
            val at = offset.toInt()
            val count = u16(at)
            if (count > 500) throw IndexOutOfBoundsException()
            return (0 until count).associate { i ->
                val e = at + 2 + i * 12
                u16(e) to Triple(u16(e + 2), u32(e + 4), u32(e + 8))
            }
        }
    }

    /**
     * Whether an EXIF block ("Exif\0\0" + TIFF) has a GPS section with a position in it. A block that can't be read
     * counts as yes.
     */
    fun exifHasGps(app1: ByteArray): Boolean = runCatching {
        val tiff = Tiff(app1, exifId.size)
        if (!tiff.valid) return true
        val gpsPointer = tiff.ifd(tiff.u32(4))[0x8825] ?: return false
        val gps = tiff.ifd(gpsPointer.third)
        // Latitude, longitude, or where the photo was pointed at.
        listOf(0x0002, 0x0004, 0x0014, 0x0016).any { it in gps }
    }.getOrDefault(true)

    /**
     * Where the JPEG's other images start in the file (all but the first, which is the main image), from an MPF segment
     * ("MPF\0" + TIFF) whose TIFF part starts at [tiffStart] in the file. Null when the index can't be read.
     */
    fun mpfImageOffsets(app2: ByteArray, tiffStart: Long): List<Long>? = runCatching {
        val tiff = Tiff(app2, mpfId.size)
        if (!tiff.valid) return null
        val entries = tiff.ifd(tiff.u32(4))[0xB002] ?: return null
        val (_, length, offset) = entries
        if (length % 16 != 0L || length / 16 > 32) return null
        (0 until (length / 16).toInt()).mapNotNull { i ->
            val imageOffset = tiff.u32(offset.toInt() + i * 16 + 8)
            if (imageOffset == 0L) null else tiffStart + imageOffset
        }
    }.getOrNull()

    /** The names of the blocks in a Samsung trailer ("SEFH" directory, then its size and "SEFT"), or null when broken. */
    fun samsungEntries(photo: Photo): List<String>? = runCatching {
        val end = photo.readAt(photo.size - 8, 8) ?: return null
        if (!startsWith(end.copyOfRange(4, 8), seft)) return null
        val dirLength = le32(end, 0)
        val dirPos = photo.size - 8 - dirLength
        if (dirLength < 12 || dirLength > 64 * 1024 || dirPos < 0) return null
        val dir = photo.readAt(dirPos, dirLength.toInt()) ?: return null
        if (!startsWith(dir, sefh)) return null
        val count = le32(dir, 8)
        if (count > 200 || 12 + count * 12 > dir.size) return null
        (0 until count.toInt()).map { i ->
            val blockPos = dirPos - le32(dir, 12 + i * 12 + 4)
            if (blockPos < 0) return null
            val head = photo.readAt(blockPos, 8) ?: return null
            val nameLength = le32(head, 4)
            if (nameLength <= 0 || nameLength > 256) return null
            val name = photo.readAt(blockPos + 8, nameLength.toInt()) ?: return null
            String(name, Charsets.US_ASCII)
        }
    }.getOrNull()

    /** What is stored at the end of the photo: nothing more, padding, a Samsung trailer (with a video or not), or else. */
    fun trailer(photo: Photo): Trailer {
        if (photo.size < 2) return Trailer.Unknown
        val last = photo.readAt(photo.size - 2, 2) ?: return Trailer.Unknown
        if (last[0] == 0xFF.toByte() && last[1] == 0xD9.toByte()) return Trailer.None
        if (photo.size >= 4 && photo.readAt(photo.size - 4, 4)?.let { startsWith(it, seft) } == true) {
            val names = samsungEntries(photo) ?: return Trailer.Unknown
            return when {
                names.any { it.contains("MotionPhoto") || it.contains("Video", ignoreCase = true) } -> Trailer.Video
                names.all { it in harmlessSamsung } -> Trailer.Harmless
                else -> Trailer.Unknown
            }
        }
        // Zeros or 0xFF after the end marker: just padding.
        val tailSize = minOf(photo.size, 64L * 1024).toInt()
        val tail = photo.readAt(photo.size - tailSize, tailSize) ?: return Trailer.Unknown
        var end = tail.size
        while (end > 0 && (tail[end - 1] == 0.toByte() || tail[end - 1] == 0xFF.toByte())) end--
        val padded = end >= 2 && tail[end - 2] == 0xFF.toByte() && tail[end - 1] == 0xD9.toByte()
        return if (padded) Trailer.Padding else Trailer.Unknown
    }

    /**
     * Whether a JPEG must be cut to its main image before it goes without location: when the main image has a location,
     * a video is inside, another image has a location (or can't be read), or something unknown follows it. A plain
     * photo, an Ultra HDR photo without location, padding and harmless Samsung blocks go as they are.
     */
    fun needsCut(main: PhotoPrivacy.Scan, mainLocation: Boolean, photo: Photo): Boolean {
        if (mainLocation || main.exifGps || main.xmpLocation || main.video || main.mpfBroken || main.malformed) return true
        for (offset in main.secondaryImages) {
            val second = runCatching { photo.openAt(offset)?.use(PhotoPrivacy::scanMetadata) }.getOrNull() ?: return true
            if (!second.jpeg || second.malformed || second.exifGps || second.xmpLocation || second.video) return true
        }
        return when (trailer(photo)) {
            Trailer.None, Trailer.Padding, Trailer.Harmless -> false
            Trailer.Video, Trailer.Unknown -> true
        }
    }

    private fun le32(data: ByteArray, at: Int): Long {
        if (at < 0 || at + 4 > data.size) throw IndexOutOfBoundsException()
        return (0 until 4).fold(0L) { acc, i -> acc or ((data[at + i].toLong() and 0xFF) shl (8 * i)) }
    }

    private fun startsWith(data: ByteArray, prefix: ByteArray): Boolean =
        data.size >= prefix.size && prefix.indices.all { data[it] == prefix[it] }
}
