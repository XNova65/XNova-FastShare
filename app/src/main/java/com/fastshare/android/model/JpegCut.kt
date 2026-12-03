package com.fastshare.android.model

import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.EOFException
import java.io.InputStream
import java.io.OutputStream

/**
 * Cuts a JPEG at the end of its main image. A Motion Photo's video, a second image (MPF, Ultra HDR) and a Samsung
 * trailer all sit after that end, and any of them can say where the photo was taken; the cut copy is a plain still.
 * XMP (which describes those parts, and can hold a location as text) and the MPF index are left out too.
 * Pure, so it is easy to test. A file whose structure doesn't add up is not cut (null): it is never sent half-checked.
 */
object JpegCut {
    private const val XMP_ID = "http://ns.adobe.com/xap/1.0/"
    private const val XMP_EXTENDED_ID = "http://ns.adobe.com/xmp/extension/"

    /**
     * Writes the main image of [input] to [output] and returns how many bytes were written (the cut ends with the end
     * marker); null when the file is not a JPEG or is broken.
     */
    fun cut(input: InputStream, output: OutputStream): Long? {
        val counted = Counting(output)
        val out = BufferedOutputStream(counted, 64 * 1024)
        val ok = walk(BufferedInputStream(input, 64 * 1024), out)
        out.flush()
        return if (ok != null) counted.written else null
    }

    private class Counting(val out: OutputStream) : OutputStream() {
        var written = 0L
        override fun write(b: Int) { out.write(b); written++ }
        override fun write(b: ByteArray, off: Int, len: Int) { out.write(b, off, len); written += len }
        override fun flush() = out.flush()
    }

    /** Where the main image ends (just after its end marker), or null when the file is broken. */
    fun endOfImage(input: InputStream): Long? = walk(BufferedInputStream(input, 64 * 1024), null)

    private class Reader(val input: InputStream) {
        var position = 0L
        fun byte(): Int {
            val b = input.read()
            if (b < 0) throw EOFException()
            position++
            return b
        }
        fun bytes(count: Int): ByteArray {
            val data = ByteArray(count)
            var got = 0
            while (got < count) {
                val n = input.read(data, got, count - got)
                if (n < 0) throw EOFException()
                got += n
            }
            position += count
            return data
        }
    }

    private fun walk(input: InputStream, out: OutputStream?): Long? {
        val r = Reader(input)
        return try {
            if (r.byte() != 0xFF || r.byte() != 0xD8) return null
            out?.write(0xFF); out?.write(0xD8)
            var inScan = false
            while (true) {
                if (inScan) {
                    // Image data: FF 00 and restart markers belong to it; FF FF is fill before a marker.
                    val b = r.byte()
                    if (b != 0xFF) { out?.write(b); continue }
                    var next = r.byte()
                    while (next == 0xFF) { out?.write(0xFF); next = r.byte() }
                    if (next == 0x00 || next in 0xD0..0xD7) { out?.write(0xFF); out?.write(next); continue }
                    if (next == 0xD9) { out?.write(0xFF); out?.write(0xD9); return r.position }
                    if (!segment(r, next, out)) return null
                } else {
                    if (r.byte() != 0xFF) return null
                    var marker = r.byte()
                    while (marker == 0xFF) marker = r.byte()
                    when (marker) {
                        0xD9 -> return null // the end before any image data
                        0x01, in 0xD0..0xD7 -> { out?.write(0xFF); out?.write(marker) }
                        else -> {
                            if (!segment(r, marker, out)) return null
                            if (marker == 0xDA) inScan = true
                        }
                    }
                }
            }
            null
        } catch (_: EOFException) {
            null
        }
    }

    /** Copies one segment (its length is checked), leaving out XMP and the MPF index. False when the length is wrong. */
    private fun segment(r: Reader, marker: Int, out: OutputStream?): Boolean {
        val length = (r.byte() shl 8) or r.byte()
        if (length < 2) return false
        val data = r.bytes(length - 2)
        if (out == null || dropped(marker, data)) return true
        out.write(0xFF); out.write(marker); out.write(length shr 8); out.write(length and 0xFF)
        out.write(data)
        return true
    }

    private fun dropped(marker: Int, data: ByteArray): Boolean = when (marker) {
        0xE1 -> startsWith(data, XMP_ID) || startsWith(data, XMP_EXTENDED_ID)
        0xE2 -> startsWith(data, "MPF")
        else -> false
    }

    private fun startsWith(data: ByteArray, prefix: String): Boolean {
        val p = prefix.toByteArray(Charsets.US_ASCII)
        if (data.size < p.size) return false
        for (i in p.indices) if (data[i] != p[i]) return false
        return true
    }
}
