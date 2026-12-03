package com.fastshare.android.qr

/** Error correction level. [formatBits] is the two-bit value the format information carries. */
enum class QrLevel(val formatBits: Int) { L(1), M(0), Q(3), H(2) }

/** Fixed facts of the QR code standard (ISO/IEC 18004), shared by the encoder and the decoder. */
internal object QrSpec {
    const val MIN_VERSION = 1
    const val MAX_VERSION = 40

    /** Side length in modules. */
    fun size(version: Int): Int = 17 + 4 * version

    /** The version with this side length, or -1. */
    fun versionForSize(size: Int): Int {
        if (size < 21 || (size - 17) % 4 != 0) return -1
        return ((size - 17) / 4).takeIf { it in MIN_VERSION..MAX_VERSION } ?: -1
    }

    /** How the codewords of one version and level are split into Reed-Solomon blocks. */
    class Blocks(val ecPerBlock: Int, private val group1: Int, private val data1: Int, group2: Int, private val data2: Int) {
        val count = group1 + group2
        val dataCodewords = group1 * data1 + group2 * data2
        val totalCodewords = dataCodewords + count * ecPerBlock
        val maxDataLength = if (group2 > 0) data2 else data1
        fun dataLength(block: Int): Int = if (block < group1) data1 else data2
    }

    // Per version 1..40, for L, M, Q, H: EC words per block, group 1 blocks, data words each, group 2 blocks, data words each.
    private val BLOCK_TABLE = intArrayOf(
        7, 1, 19, 0, 0, 10, 1, 16, 0, 0, 13, 1, 13, 0, 0, 17, 1, 9, 0, 0, // 1
        10, 1, 34, 0, 0, 16, 1, 28, 0, 0, 22, 1, 22, 0, 0, 28, 1, 16, 0, 0, // 2
        15, 1, 55, 0, 0, 26, 1, 44, 0, 0, 18, 2, 17, 0, 0, 22, 2, 13, 0, 0, // 3
        20, 1, 80, 0, 0, 18, 2, 32, 0, 0, 26, 2, 24, 0, 0, 16, 4, 9, 0, 0, // 4
        26, 1, 108, 0, 0, 24, 2, 43, 0, 0, 18, 2, 15, 2, 16, 22, 2, 11, 2, 12, // 5
        18, 2, 68, 0, 0, 16, 4, 27, 0, 0, 24, 4, 19, 0, 0, 28, 4, 15, 0, 0, // 6
        20, 2, 78, 0, 0, 18, 4, 31, 0, 0, 18, 2, 14, 4, 15, 26, 4, 13, 1, 14, // 7
        24, 2, 97, 0, 0, 22, 2, 38, 2, 39, 22, 4, 18, 2, 19, 26, 4, 14, 2, 15, // 8
        30, 2, 116, 0, 0, 22, 3, 36, 2, 37, 20, 4, 16, 4, 17, 24, 4, 12, 4, 13, // 9
        18, 2, 68, 2, 69, 26, 4, 43, 1, 44, 24, 6, 19, 2, 20, 28, 6, 15, 2, 16, // 10
        20, 4, 81, 0, 0, 30, 1, 50, 4, 51, 28, 4, 22, 4, 23, 24, 3, 12, 8, 13, // 11
        24, 2, 92, 2, 93, 22, 6, 36, 2, 37, 26, 4, 20, 6, 21, 28, 7, 14, 4, 15, // 12
        26, 4, 107, 0, 0, 22, 8, 37, 1, 38, 24, 8, 20, 4, 21, 22, 12, 11, 4, 12, // 13
        30, 3, 115, 1, 116, 24, 4, 40, 5, 41, 20, 11, 16, 5, 17, 24, 11, 12, 5, 13, // 14
        22, 5, 87, 1, 88, 24, 5, 41, 5, 42, 30, 5, 24, 7, 25, 24, 11, 12, 7, 13, // 15
        24, 5, 98, 1, 99, 28, 7, 45, 3, 46, 24, 15, 19, 2, 20, 30, 3, 15, 13, 16, // 16
        28, 1, 107, 5, 108, 28, 10, 46, 1, 47, 28, 1, 22, 15, 23, 28, 2, 14, 17, 15, // 17
        30, 5, 120, 1, 121, 26, 9, 43, 4, 44, 28, 17, 22, 1, 23, 28, 2, 14, 19, 15, // 18
        28, 3, 113, 4, 114, 26, 3, 44, 11, 45, 26, 17, 21, 4, 22, 26, 9, 13, 16, 14, // 19
        28, 3, 107, 5, 108, 26, 3, 41, 13, 42, 30, 15, 24, 5, 25, 28, 15, 15, 10, 16, // 20
        28, 4, 116, 4, 117, 26, 17, 42, 0, 0, 28, 17, 22, 6, 23, 30, 19, 16, 6, 17, // 21
        28, 2, 111, 7, 112, 28, 17, 46, 0, 0, 30, 7, 24, 16, 25, 24, 34, 13, 0, 0, // 22
        30, 4, 121, 5, 122, 28, 4, 47, 14, 48, 30, 11, 24, 14, 25, 30, 16, 15, 14, 16, // 23
        30, 6, 117, 4, 118, 28, 6, 45, 14, 46, 30, 11, 24, 16, 25, 30, 30, 16, 2, 17, // 24
        26, 8, 106, 4, 107, 28, 8, 47, 13, 48, 30, 7, 24, 22, 25, 30, 22, 15, 13, 16, // 25
        28, 10, 114, 2, 115, 28, 19, 46, 4, 47, 28, 28, 22, 6, 23, 30, 33, 16, 4, 17, // 26
        30, 8, 122, 4, 123, 28, 22, 45, 3, 46, 30, 8, 23, 26, 24, 30, 12, 15, 28, 16, // 27
        30, 3, 117, 10, 118, 28, 3, 45, 23, 46, 30, 4, 24, 31, 25, 30, 11, 15, 31, 16, // 28
        30, 7, 116, 7, 117, 28, 21, 45, 7, 46, 30, 1, 23, 37, 24, 30, 19, 15, 26, 16, // 29
        30, 5, 115, 10, 116, 28, 19, 47, 10, 48, 30, 15, 24, 25, 25, 30, 23, 15, 25, 16, // 30
        30, 13, 115, 3, 116, 28, 2, 46, 29, 47, 30, 42, 24, 1, 25, 30, 23, 15, 28, 16, // 31
        30, 17, 115, 0, 0, 28, 10, 46, 23, 47, 30, 10, 24, 35, 25, 30, 19, 15, 35, 16, // 32
        30, 17, 115, 1, 116, 28, 14, 46, 21, 47, 30, 29, 24, 19, 25, 30, 11, 15, 46, 16, // 33
        30, 13, 115, 6, 116, 28, 14, 46, 23, 47, 30, 44, 24, 7, 25, 30, 59, 16, 1, 17, // 34
        30, 12, 121, 7, 122, 28, 12, 47, 26, 48, 30, 39, 24, 14, 25, 30, 22, 15, 41, 16, // 35
        30, 6, 121, 14, 122, 28, 6, 47, 34, 48, 30, 46, 24, 10, 25, 30, 2, 15, 64, 16, // 36
        30, 17, 122, 4, 123, 28, 29, 46, 14, 47, 30, 49, 24, 10, 25, 30, 24, 15, 46, 16, // 37
        30, 4, 122, 18, 123, 28, 13, 46, 32, 47, 30, 48, 24, 14, 25, 30, 42, 15, 32, 16, // 38
        30, 20, 117, 4, 118, 28, 40, 47, 7, 48, 30, 43, 24, 22, 25, 30, 10, 15, 67, 16, // 39
        30, 19, 118, 6, 119, 28, 18, 47, 31, 48, 30, 34, 24, 34, 25, 30, 20, 15, 61, 16, // 40
    )

    private val ALIGNMENT = arrayOf(
        intArrayOf(), intArrayOf(6, 18), intArrayOf(6, 22), intArrayOf(6, 26), intArrayOf(6, 30), // 1-5
        intArrayOf(6, 34), intArrayOf(6, 22, 38), intArrayOf(6, 24, 42), intArrayOf(6, 26, 46), intArrayOf(6, 28, 50), // 6-10
        intArrayOf(6, 30, 54), intArrayOf(6, 32, 58), intArrayOf(6, 34, 62), intArrayOf(6, 26, 46, 66), // 11-14
        intArrayOf(6, 26, 48, 70), intArrayOf(6, 26, 50, 74), intArrayOf(6, 30, 54, 78), intArrayOf(6, 30, 56, 82), // 15-18
        intArrayOf(6, 30, 58, 86), intArrayOf(6, 34, 62, 90), intArrayOf(6, 28, 50, 72, 94), // 19-21
        intArrayOf(6, 26, 50, 74, 98), intArrayOf(6, 30, 54, 78, 102), intArrayOf(6, 28, 54, 80, 106), // 22-24
        intArrayOf(6, 32, 58, 84, 110), intArrayOf(6, 30, 58, 86, 114), intArrayOf(6, 34, 62, 90, 118), // 25-27
        intArrayOf(6, 26, 50, 74, 98, 122), intArrayOf(6, 30, 54, 78, 102, 126), intArrayOf(6, 26, 52, 78, 104, 130), // 28-30
        intArrayOf(6, 30, 56, 82, 108, 134), intArrayOf(6, 34, 60, 86, 112, 138), intArrayOf(6, 30, 58, 86, 114, 142), // 31-33
        intArrayOf(6, 34, 62, 90, 118, 146), intArrayOf(6, 30, 54, 78, 102, 126, 150), // 34-35
        intArrayOf(6, 24, 50, 76, 102, 128, 154), intArrayOf(6, 28, 54, 80, 106, 132, 158), // 36-37
        intArrayOf(6, 32, 58, 84, 110, 136, 162), intArrayOf(6, 26, 54, 82, 110, 138, 166), // 38-39
        intArrayOf(6, 30, 58, 86, 114, 142, 170), // 40
    )

    fun blocks(version: Int, level: QrLevel): Blocks {
        val at = ((version - 1) * 4 + level.ordinal) * 5
        val t = BLOCK_TABLE
        return Blocks(t[at], t[at + 1], t[at + 2], t[at + 3], t[at + 4])
    }

    /**
     * Most codeword errors one block may have corrected. In a few small symbols the standard keeps some error
     * correction words for detection only (1-L: 3, 1-M: 2, 2-L: 2, 1-Q, 1-H and 3-L: 1), so a damaged code is
     * refused rather than "corrected" into the wrong text; elsewhere it is half the error correction words.
     */
    fun maxCorrectable(version: Int, level: QrLevel): Int {
        val ec = blocks(version, level).ecPerBlock
        val detectionOnly = when {
            version == 1 && level == QrLevel.L -> 3
            version == 1 && level == QrLevel.M -> 2
            version == 2 && level == QrLevel.L -> 2
            version == 1 || (version == 3 && level == QrLevel.L) -> 1
            else -> 0
        }
        return (ec - detectionOnly) / 2
    }

    /** Row and column centres of the alignment patterns (empty for version 1). */
    fun alignmentCenters(version: Int): IntArray = ALIGNMENT[version - 1]

    /** Whether an alignment pattern sits at this centre (none on top of the three finders). */
    fun hasAlignmentAt(centers: IntArray, cx: Int, cy: Int): Boolean {
        val first = centers.first()
        val last = centers.last()
        return !((cx == first && cy == first) || (cx == last && cy == first) || (cx == first && cy == last))
    }

    /** The 15-bit format information: level and mask, BCH(15,5) check bits, then the fixed XOR mask. */
    fun formatBits(level: QrLevel, mask: Int): Int {
        val data = (level.formatBits shl 3) or mask
        return ((data shl 10) or bchRemainder(data shl 10, 0x537)) xor 0x5412
    }

    /** The 18-bit version information (versions 7 and up): version then 12 Golay check bits. */
    fun versionBits(version: Int): Int = (version shl 12) or bchRemainder(version shl 12, 0x1F25)

    private fun bchRemainder(value: Int, generator: Int): Int {
        val degree = 31 - Integer.numberOfLeadingZeros(generator)
        var rest = value
        while (rest != 0 && 31 - Integer.numberOfLeadingZeros(rest) >= degree) {
            rest = rest xor (generator shl (31 - Integer.numberOfLeadingZeros(rest) - degree))
        }
        return rest
    }

    /** Copy 1 of format bit [index] (0 = most significant), next to the top-left finder: (x, y). */
    fun formatPosition1(index: Int): Pair<Int, Int> = when {
        index <= 5 -> index to 8
        index == 6 -> 7 to 8
        index == 7 -> 8 to 8
        index == 8 -> 8 to 7
        else -> 8 to 14 - index
    }

    /** Copy 2 of format bit [index]: up the left of the bottom-left finder, then under the top-right one. */
    fun formatPosition2(index: Int, size: Int): Pair<Int, Int> =
        if (index <= 6) 8 to size - 1 - index else size - 15 + index to 8

    /** Version bit [bit] (0 = least significant) in the block above the bottom-left finder: (x, y). */
    fun versionPositionBottomLeft(bit: Int, size: Int): Pair<Int, Int> = bit / 3 to size - 11 + bit % 3

    /** Version bit [bit] in the block left of the top-right finder: (x, y). */
    fun versionPositionTopRight(bit: Int, size: Int): Pair<Int, Int> = size - 11 + bit % 3 to bit / 3

    /** Whether mask [mask] flips the module at row [y], column [x]. */
    fun masked(mask: Int, x: Int, y: Int): Boolean = when (mask) {
        0 -> (y + x) % 2 == 0
        1 -> y % 2 == 0
        2 -> x % 3 == 0
        3 -> (y + x) % 3 == 0
        4 -> (y / 2 + x / 3) % 2 == 0
        5 -> (y * x) % 2 + (y * x) % 3 == 0
        6 -> ((y * x) % 2 + (y * x) % 3) % 2 == 0
        7 -> ((y + x) % 2 + (y * x) % 3) % 2 == 0
        else -> throw IllegalArgumentException("mask $mask")
    }

    private val functionAreas = arrayOfNulls<BitMatrix>(MAX_VERSION + 1)

    /** Modules that are not data: finders, separators, timing, alignment, format and version areas. */
    fun functionArea(version: Int): BitMatrix = synchronized(functionAreas) {
        functionAreas[version] ?: buildFunctionArea(version).also { functionAreas[version] = it }
    }

    private fun buildFunctionArea(version: Int): BitMatrix {
        val size = size(version)
        val area = BitMatrix(size)
        fun fill(x0: Int, y0: Int, w: Int, h: Int) {
            for (y in y0 until y0 + h) for (x in x0 until x0 + w) area[x, y] = true
        }
        fill(0, 0, 9, 9) // top-left finder, separator and format bits
        fill(size - 8, 0, 8, 9) // top-right
        fill(0, size - 8, 9, 8) // bottom-left, with the dark module
        fill(6, 0, 1, size) // timing
        fill(0, 6, size, 1)
        val centers = alignmentCenters(version)
        for (cy in centers) for (cx in centers) {
            if (hasAlignmentAt(centers, cx, cy)) fill(cx - 2, cy - 2, 5, 5)
        }
        if (version >= 7) {
            fill(0, size - 11, 6, 3)
            fill(size - 11, 0, 3, 6)
        }
        return area
    }

    /** Data modules left over after the last whole codeword (always light before masking). */
    fun remainderBits(version: Int): Int = dataOrder(version).size - blocks(version, QrLevel.L).totalCodewords * 8

    private val dataOrders = arrayOfNulls<IntArray>(MAX_VERSION + 1)

    /**
     * Every data module as y * size + x, in the order bits are placed: two-module-wide columns from the
     * right edge, going up then down in turn, right module before left, skipping the vertical timing column.
     */
    fun dataOrder(version: Int): IntArray = synchronized(dataOrders) {
        dataOrders[version] ?: buildDataOrder(version).also { dataOrders[version] = it }
    }

    private fun buildDataOrder(version: Int): IntArray {
        val size = size(version)
        val area = functionArea(version)
        val order = ArrayList<Int>(size * size)
        var right = size - 1
        var upward = true
        while (right > 0) {
            if (right == 6) right-- // the vertical timing pattern
            for (step in 0 until size) {
                val y = if (upward) size - 1 - step else step
                for (x in intArrayOf(right, right - 1)) if (!area[x, y]) order.add(y * size + x)
            }
            upward = !upward
            right -= 2
        }
        return order.toIntArray()
    }

    /** Bits of the character count field for a data mode (1 numeric, 2 alphanumeric, 4 byte, 8 kanji). */
    fun countBits(mode: Int, version: Int): Int {
        val band = when {
            version <= 9 -> 0
            version <= 26 -> 1
            else -> 2
        }
        return when (mode) {
            MODE_NUMERIC -> intArrayOf(10, 12, 14)[band]
            MODE_ALPHANUMERIC -> intArrayOf(9, 11, 13)[band]
            MODE_BYTE -> intArrayOf(8, 16, 16)[band]
            MODE_KANJI -> intArrayOf(8, 10, 12)[band]
            else -> throw IllegalArgumentException("mode $mode")
        }
    }

    const val MODE_TERMINATOR = 0
    const val MODE_NUMERIC = 1
    const val MODE_ALPHANUMERIC = 2
    const val MODE_STRUCTURED_APPEND = 3
    const val MODE_BYTE = 4
    const val MODE_FNC1_FIRST = 5
    const val MODE_ECI = 7
    const val MODE_KANJI = 8
    const val MODE_FNC1_SECOND = 9

    const val ALPHANUMERIC_CHARS = "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZ $%*+-./:"
}
