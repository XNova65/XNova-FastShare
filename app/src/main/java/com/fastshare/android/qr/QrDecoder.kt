package com.fastshare.android.qr

import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction

/**
 * FastShare's own QR code reader, written from the public description of ISO/IEC 18004.
 *
 * [decode] takes a camera frame's luminance (the Y plane) and finds, straightens and reads a code in it,
 * dark-on-light or light-on-dark, at any rotation. Mirror images are refused. [decodeModules] reads an
 * already sampled module grid.
 */
object QrDecoder {

    /**
     * Time the search may take per frame, counted after thresholding (which is a fixed cost per pixel).
     * A camera sends another frame a moment later, so a hopeless frame is dropped rather than finished.
     */
    const val DEFAULT_TIME_BUDGET_NANOS = 50_000_000L

    /**
     * The text of the first QR code found in the frame, or null. Pass the same [scratch] for every frame
     * of a camera stream to avoid allocating per frame. The search after thresholding stops after [timeBudgetNanos].
     */
    fun decode(
        luminance: ByteArray,
        width: Int,
        height: Int,
        rowStride: Int = width,
        scratch: QrScratch = QrScratch(),
        timeBudgetNanos: Long = DEFAULT_TIME_BUDGET_NANOS,
    ): String? {
        val image = Binarizer.binarize(luminance, width, height, rowStride, scratch)
        return Detector(image, System.nanoTime() + timeBudgetNanos).detectAndDecode()
    }

    /** Reads a module grid (true = dark, no quiet zone). Null when it is not a readable code. */
    fun decodeModules(modules: BitMatrix): String? {
        if (modules.width != modules.height) return null
        val version = QrSpec.versionForSize(modules.width).takeIf { it > 0 } ?: return null
        if (version >= 7) {
            val stated = readVersion(modules)
            if (stated > 0 && stated != version) return null
        }
        val (level, mask) = readFormat(modules) ?: return null
        val data = readData(modules, version, level, mask) ?: return null
        return parse(data, version)
    }

    /** The version written in the version information blocks (versions 7 and up), or -1. */
    internal fun readVersion(modules: BitMatrix): Int {
        val size = modules.width
        if (size < QrSpec.size(7)) return -1
        var best = -1
        var bestDistance = 4 // up to 3 wrong bits can be corrected
        for (block in 0..1) {
            var raw = 0
            for (bit in 0 until 18) {
                val (x, y) = if (block == 0) QrSpec.versionPositionBottomLeft(bit, size) else QrSpec.versionPositionTopRight(bit, size)
                if (modules[x, y]) raw = raw or (1 shl bit)
            }
            for (version in 7..QrSpec.MAX_VERSION) {
                val distance = Integer.bitCount(raw xor QrSpec.versionBits(version))
                if (distance < bestDistance) {
                    bestDistance = distance
                    best = version
                }
            }
        }
        return best
    }

    /** Level and mask from the better of the two format information copies. */
    internal fun readFormat(modules: BitMatrix): Pair<QrLevel, Int>? {
        val size = modules.width
        var raw1 = 0
        var raw2 = 0
        for (index in 0 until 15) {
            val (x1, y1) = QrSpec.formatPosition1(index)
            val (x2, y2) = QrSpec.formatPosition2(index, size)
            raw1 = (raw1 shl 1) or (if (modules[x1, y1]) 1 else 0)
            raw2 = (raw2 shl 1) or (if (modules[x2, y2]) 1 else 0)
        }
        var best: Pair<QrLevel, Int>? = null
        var bestDistance = 4
        for (level in QrLevel.entries) for (mask in 0..7) {
            val bits = QrSpec.formatBits(level, mask)
            val distance = minOf(Integer.bitCount(raw1 xor bits), Integer.bitCount(raw2 xor bits))
            if (distance < bestDistance) {
                bestDistance = distance
                best = level to mask
            }
        }
        return best
    }

    /** Unmasks, de-interleaves and error-corrects the codewords; returns the data codewords. */
    private fun readData(modules: BitMatrix, version: Int, level: QrLevel, mask: Int): IntArray? {
        val size = modules.width
        val blocks = QrSpec.blocks(version, level)
        val order = QrSpec.dataOrder(version)
        val message = IntArray(blocks.totalCodewords)
        for (i in 0 until blocks.totalCodewords * 8) {
            val x = order[i] % size
            val y = order[i] / size
            if (modules[x, y] != QrSpec.masked(mask, x, y)) message[i ushr 3] = message[i ushr 3] or (0x80 ushr (i and 7))
        }
        val words = Array(blocks.count) { IntArray(blocks.dataLength(it) + blocks.ecPerBlock) }
        var at = 0
        for (i in 0 until blocks.maxDataLength) for (b in 0 until blocks.count) {
            if (i < blocks.dataLength(b)) words[b][i] = message[at++]
        }
        for (i in 0 until blocks.ecPerBlock) for (b in 0 until blocks.count) {
            words[b][blocks.dataLength(b) + i] = message[at++]
        }
        val data = IntArray(blocks.dataCodewords)
        val maxErrors = QrSpec.maxCorrectable(version, level)
        var out = 0
        for (b in 0 until blocks.count) {
            if (!ReedSolomon.correct(words[b], blocks.ecPerBlock, maxErrors)) return null
            for (i in 0 until blocks.dataLength(b)) data[out++] = words[b][i]
        }
        return data
    }

    private fun parse(data: IntArray, version: Int): String? {
        val reader = BitReader(data)
        val text = StringBuilder()
        // Bytes of consecutive byte segments are decoded together, so a character split between two
        // segments survives. ECI 3 means Latin-1, ECI 26 UTF-8; with no ECI, UTF-8 is tried first.
        val pending = java.io.ByteArrayOutputStream()
        var charset: Charset? = null
        fun flush() {
            if (pending.size() == 0) return
            text.append(bytesToText(pending.toByteArray(), charset))
            pending.reset()
        }
        while (reader.left >= 4) {
            val mode = reader.read(4)
            if (mode != QrSpec.MODE_BYTE) flush()
            when (mode) {
                QrSpec.MODE_TERMINATOR -> break
                QrSpec.MODE_NUMERIC -> {
                    var count = reader.readOrNull(QrSpec.countBits(mode, version)) ?: return null
                    while (count > 0) {
                        val digits = minOf(3, count)
                        val value = reader.readOrNull(digits * 3 + 1) ?: return null
                        val chunk = value.toString().padStart(digits, '0')
                        if (chunk.length != digits) return null
                        text.append(chunk)
                        count -= digits
                    }
                }
                QrSpec.MODE_ALPHANUMERIC -> {
                    var count = reader.readOrNull(QrSpec.countBits(mode, version)) ?: return null
                    val chars = QrSpec.ALPHANUMERIC_CHARS
                    while (count >= 2) {
                        val value = reader.readOrNull(11) ?: return null
                        if (value >= 45 * 45) return null
                        text.append(chars[value / 45]).append(chars[value % 45])
                        count -= 2
                    }
                    if (count == 1) {
                        val value = reader.readOrNull(6) ?: return null
                        if (value >= 45) return null
                        text.append(chars[value])
                    }
                }
                QrSpec.MODE_BYTE -> {
                    val count = reader.readOrNull(QrSpec.countBits(mode, version)) ?: return null
                    repeat(count) { pending.write(reader.readOrNull(8) ?: return null) }
                }
                QrSpec.MODE_KANJI -> {
                    val count = reader.readOrNull(QrSpec.countBits(mode, version)) ?: return null
                    val bytes = ByteArray(count * 2)
                    for (i in 0 until count) {
                        val value = reader.readOrNull(13) ?: return null
                        val packed = (value / 0xC0 shl 8) or (value % 0xC0)
                        val sjis = if (packed + 0x8140 <= 0x9FFC) packed + 0x8140 else packed + 0xC140
                        bytes[i * 2] = (sjis shr 8).toByte()
                        bytes[i * 2 + 1] = sjis.toByte()
                    }
                    text.append(String(bytes, Charset.forName("Shift_JIS")))
                }
                QrSpec.MODE_ECI -> {
                    // FastShare's own codes never carry ECI. The designator is 1, 2 or 3 bytes, told by its leading bits.
                    val first = reader.readOrNull(8) ?: return null
                    val designator = when {
                        first and 0x80 == 0 -> first
                        first and 0xC0 == 0x80 -> ((first and 0x3F) shl 8) or (reader.readOrNull(8) ?: return null)
                        else -> ((first and 0x1F) shl 16) or (reader.readOrNull(16) ?: return null)
                    }
                    charset = when (designator) {
                        1, 3 -> Charsets.ISO_8859_1
                        26 -> Charsets.UTF_8
                        else -> null
                    }
                }
                QrSpec.MODE_STRUCTURED_APPEND -> reader.readOrNull(16) ?: return null
                QrSpec.MODE_FNC1_FIRST -> Unit
                QrSpec.MODE_FNC1_SECOND -> reader.readOrNull(8) ?: return null
                else -> return null
            }
        }
        flush()
        return text.toString()
    }

    private fun bytesToText(bytes: ByteArray, charset: Charset?): String {
        if (charset != null) return String(bytes, charset)
        return try {
            Charsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(bytes)).toString()
        } catch (_: CharacterCodingException) {
            String(bytes, Charsets.ISO_8859_1)
        }
    }

    private class BitReader(private val bytes: IntArray) {
        private var position = 0
        val left: Int get() = bytes.size * 8 - position

        fun read(bits: Int): Int {
            var value = 0
            repeat(bits) {
                value = (value shl 1) or ((bytes[position ushr 3] shr (7 - (position and 7))) and 1)
                position++
            }
            return value
        }

        fun readOrNull(bits: Int): Int? = if (bits > left) null else read(bits)
    }
}
