package com.fastshare.android.qr

/** A finished QR symbol: [modules] is the square grid without the quiet zone, true = dark. */
class QrCode(val version: Int, val level: QrLevel, val mask: Int, val modules: BitMatrix) {
    val size: Int get() = modules.width
}

/**
 * FastShare's own QR code maker, written from the public description of ISO/IEC 18004.
 * Text that is all digits uses numeric mode, text in the 45-character set uses alphanumeric mode,
 * anything else is UTF-8 in byte mode. The smallest version that fits is used.
 */
object QrEncoder {

    fun encode(
        text: String,
        level: QrLevel = QrLevel.M,
        minVersion: Int = QrSpec.MIN_VERSION,
        maxVersion: Int = QrSpec.MAX_VERSION,
        mask: Int = -1,
    ): QrCode {
        require(mask in -1..7) { "mask $mask" }
        val segment = Segment.of(text)
        val version = (minVersion..maxVersion).firstOrNull { segment.bitLength(it) <= QrSpec.blocks(it, level).dataCodewords * 8 }
            ?: throw IllegalArgumentException("Text of ${text.length} characters does not fit a version $maxVersion-$level code")
        val message = finalMessage(dataCodewords(segment, version, level), version, level)
        val base = baseMatrix(version)
        placeMessage(base, message, version)

        val masks = if (mask >= 0) intArrayOf(mask) else IntArray(8) { it }
        var best: BitMatrix? = null
        var bestMask = -1
        var bestPenalty = Int.MAX_VALUE
        for (candidate in masks) {
            val matrix = base.copy()
            applyMask(matrix, version, candidate)
            drawFormat(matrix, level, candidate)
            val score = if (masks.size == 1) 0 else penalty(matrix)
            if (score < bestPenalty) {
                best = matrix
                bestMask = candidate
                bestPenalty = score
            }
        }
        return QrCode(version, level, bestMask, best!!)
    }

    // ---- Data ----

    private class Segment(val mode: Int, val count: Int, private val writeData: (BitBuffer) -> Unit) {
        val dataBits: Int = BitBuffer().also(writeData).size

        fun bitLength(version: Int): Int = 4 + QrSpec.countBits(mode, version) + dataBits

        fun write(buffer: BitBuffer, version: Int) {
            buffer.append(mode, 4)
            buffer.append(count, QrSpec.countBits(mode, version))
            writeData(buffer)
        }

        companion object {
            fun of(text: String): Segment = when {
                text.isNotEmpty() && text.all { it in '0'..'9' } -> Segment(QrSpec.MODE_NUMERIC, text.length) { b ->
                    var i = 0
                    while (i < text.length) {
                        val chunk = text.substring(i, minOf(i + 3, text.length))
                        b.append(chunk.toInt(), chunk.length * 3 + 1) // 3 digits -> 10 bits, 2 -> 7, 1 -> 4
                        i += 3
                    }
                }
                text.isNotEmpty() && text.all { it in QrSpec.ALPHANUMERIC_CHARS } -> Segment(QrSpec.MODE_ALPHANUMERIC, text.length) { b ->
                    var i = 0
                    while (i + 1 < text.length) {
                        b.append(QrSpec.ALPHANUMERIC_CHARS.indexOf(text[i]) * 45 + QrSpec.ALPHANUMERIC_CHARS.indexOf(text[i + 1]), 11)
                        i += 2
                    }
                    if (i < text.length) b.append(QrSpec.ALPHANUMERIC_CHARS.indexOf(text[i]), 6)
                }
                else -> {
                    val bytes = text.toByteArray(Charsets.UTF_8)
                    Segment(QrSpec.MODE_BYTE, bytes.size) { b -> for (byte in bytes) b.append(byte.toInt() and 0xFF, 8) }
                }
            }
        }
    }

    internal fun dataCodewords(text: String, version: Int, level: QrLevel): IntArray =
        dataCodewords(Segment.of(text), version, level)

    private fun dataCodewords(segment: Segment, version: Int, level: QrLevel): IntArray {
        val capacity = QrSpec.blocks(version, level).dataCodewords * 8
        val buffer = BitBuffer()
        segment.write(buffer, version)
        require(buffer.size <= capacity) { "data too long for version $version" }
        buffer.append(0, minOf(4, capacity - buffer.size)) // terminator
        if (buffer.size % 8 != 0) buffer.append(0, 8 - buffer.size % 8)
        var pad = 0
        while (buffer.size < capacity) buffer.append(if (pad++ % 2 == 0) 0xEC else 0x11, 8)
        return buffer.toBytes()
    }

    /** Splits the data into blocks, adds each block's error correction words and interleaves them. */
    internal fun finalMessage(data: IntArray, version: Int, level: QrLevel): IntArray {
        val blocks = QrSpec.blocks(version, level)
        val dataBlocks = ArrayList<IntArray>(blocks.count)
        var offset = 0
        for (b in 0 until blocks.count) {
            val length = blocks.dataLength(b)
            dataBlocks.add(data.copyOfRange(offset, offset + length))
            offset += length
        }
        val ecBlocks = dataBlocks.map { ReedSolomon.encode(it, blocks.ecPerBlock) }
        val out = IntArray(blocks.totalCodewords)
        var at = 0
        for (i in 0 until blocks.maxDataLength) for (block in dataBlocks) if (i < block.size) out[at++] = block[i]
        for (i in 0 until blocks.ecPerBlock) for (block in ecBlocks) out[at++] = block[i]
        return out
    }

    // ---- Matrix ----

    /** Finders, separators, timing, alignment patterns, dark module and version information. */
    private fun baseMatrix(version: Int): BitMatrix {
        val size = QrSpec.size(version)
        val m = BitMatrix(size)
        for ((fx, fy) in listOf(0 to 0, size - 7 to 0, 0 to size - 7)) {
            for (dy in 0 until 7) for (dx in 0 until 7) {
                val ring = maxOf(kotlin.math.abs(dx - 3), kotlin.math.abs(dy - 3))
                m[fx + dx, fy + dy] = ring != 2
            }
        }
        for (i in 8 until size - 8) {
            m[i, 6] = i % 2 == 0
            m[6, i] = i % 2 == 0
        }
        val centers = QrSpec.alignmentCenters(version)
        for (cy in centers) for (cx in centers) {
            if (!QrSpec.hasAlignmentAt(centers, cx, cy)) continue
            for (dy in -2..2) for (dx in -2..2) {
                m[cx + dx, cy + dy] = maxOf(kotlin.math.abs(dx), kotlin.math.abs(dy)) != 1
            }
        }
        m[8, size - 8] = true
        if (version >= 7) {
            val bits = QrSpec.versionBits(version)
            for (bit in 0 until 18) {
                val dark = (bits shr bit) and 1 == 1
                val (x1, y1) = QrSpec.versionPositionBottomLeft(bit, size)
                val (x2, y2) = QrSpec.versionPositionTopRight(bit, size)
                m[x1, y1] = dark
                m[x2, y2] = dark
            }
        }
        return m
    }

    private fun placeMessage(m: BitMatrix, message: IntArray, version: Int) {
        val order = QrSpec.dataOrder(version)
        val size = m.width
        val bits = message.size * 8
        for (i in 0 until bits) {
            val dark = (message[i ushr 3] shr (7 - (i and 7))) and 1 == 1
            m[order[i] % size, order[i] / size] = dark
        }
        // Remainder bits stay light.
    }

    private fun applyMask(m: BitMatrix, version: Int, mask: Int) {
        val size = m.width
        for (p in QrSpec.dataOrder(version)) {
            val x = p % size
            val y = p / size
            if (QrSpec.masked(mask, x, y)) m.flip(x, y)
        }
    }

    private fun drawFormat(m: BitMatrix, level: QrLevel, mask: Int) {
        val bits = QrSpec.formatBits(level, mask)
        for (index in 0 until 15) {
            val dark = (bits shr (14 - index)) and 1 == 1
            val (x1, y1) = QrSpec.formatPosition1(index)
            val (x2, y2) = QrSpec.formatPosition2(index, m.width)
            m[x1, y1] = dark
            m[x2, y2] = dark
        }
    }

    /**
     * The standard's four penalty rules over the whole symbol: runs of five or more alike (3 + extra length),
     * every 2x2 block alike (3), finder-like 1:1:3:1:1 with four light modules on either side (40),
     * and 10 for every full 5% the dark share is away from half.
     */
    internal fun penalty(m: BitMatrix): Int {
        val n = m.width
        var score = 0
        for (horizontal in booleanArrayOf(true, false)) {
            for (line in 0 until n) {
                fun at(i: Int) = if (horizontal) m[i, line] else m[line, i]
                var run = 1
                for (i in 1..n) {
                    if (i < n && at(i) == at(i - 1)) {
                        run++
                    } else {
                        if (run >= 5) score += 3 + (run - 5)
                        run = 1
                    }
                }
                for (i in 0..n - 11) {
                    if (matches(i, FINDER_LIGHT_AFTER) { at(it) } || matches(i, FINDER_LIGHT_BEFORE) { at(it) }) score += 40
                }
            }
        }
        var dark = 0
        for (y in 0 until n) for (x in 0 until n) {
            if (m[x, y]) dark++
            if (x < n - 1 && y < n - 1) {
                val c = m[x, y]
                if (m[x + 1, y] == c && m[x, y + 1] == c && m[x + 1, y + 1] == c) score += 3
            }
        }
        val percentTimes = dark * 100
        val total = n * n
        // Distance of the dark percentage from 50, in whole steps of 5 (floor).
        val distance = kotlin.math.abs(percentTimes - 50 * total)
        score += (distance / (5 * total)) * 10
        return score
    }

    private val FINDER_LIGHT_AFTER = booleanArrayOf(true, false, true, true, true, false, true, false, false, false, false)
    private val FINDER_LIGHT_BEFORE = booleanArrayOf(false, false, false, false, true, false, true, true, true, false, true)

    private inline fun matches(start: Int, pattern: BooleanArray, at: (Int) -> Boolean): Boolean {
        for (k in pattern.indices) if (at(start + k) != pattern[k]) return false
        return true
    }

    private class BitBuffer {
        private var data = IntArray(64)
        var size = 0
            private set

        fun append(value: Int, bits: Int) {
            for (i in bits - 1 downTo 0) {
                if (size == data.size * 32) data = data.copyOf(data.size * 2)
                if ((value shr i) and 1 == 1) data[size ushr 5] = data[size ushr 5] or (1 shl (31 - (size and 31)))
                size++
            }
        }

        fun toBytes(): IntArray = IntArray(size / 8) { i ->
            var byte = 0
            for (b in 0 until 8) {
                val bit = i * 8 + b
                byte = (byte shl 1) or ((data[bit ushr 5] ushr (31 - (bit and 31))) and 1)
            }
            byte
        }
    }
}
