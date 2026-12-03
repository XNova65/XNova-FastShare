package com.fastshare.android.qr

/**
 * Working memory for [QrDecoder.decode], kept between camera frames so a frame allocates almost nothing.
 * Use one per thread; it grows to the largest frame seen.
 */
class QrScratch {
    internal var sums = IntArray(0)
    internal var cells = BooleanArray(0)
}

/**
 * Turns a luminance image into dark and light pixels with a local threshold: a pixel is dark when it is
 * clearly darker than the average of the square around it. A running-sum table (integral image) makes
 * each average four lookups, so uneven light, glare and shadows across the frame do not matter.
 */
internal object Binarizer {
    /** A pixel must be this many percent below its neighbourhood average to count as dark. */
    private const val MARGIN_PERCENT = 12

    fun binarize(luminance: ByteArray, width: Int, height: Int, rowStride: Int = width, scratch: QrScratch = QrScratch()): BitMatrix {
        require(width > 0 && height > 0 && rowStride >= width) { "bad image size" }
        require(luminance.size >= (height - 1) * rowStride + width) { "image buffer too small" }
        val radius = maxOf(8, minOf(width, height) / 12)
        val stride = width + 1
        val sumsNeeded = stride * (height + 1)
        if (scratch.sums.size < sumsNeeded) scratch.sums = IntArray(sumsNeeded)
        if (scratch.cells.size < width * height) scratch.cells = BooleanArray(width * height)
        val sums = scratch.sums
        val cells = scratch.cells
        // Row 0 and column 0 of the table stay zero.
        java.util.Arrays.fill(sums, 0, stride, 0)
        for (y in 0 until height) {
            var rowSum = 0
            val src = y * rowStride
            val above = y * stride
            val here = above + stride
            sums[here] = 0
            for (x in 0 until width) {
                rowSum += luminance[src + x].toInt() and 0xFF
                sums[here + x + 1] = sums[above + x + 1] + rowSum
            }
        }
        val keep = 100 - MARGIN_PERCENT
        for (y in 0 until height) {
            val top = maxOf(0, y - radius) * stride
            val bottom = minOf(height, y + radius + 1) * stride
            val rows = (bottom - top) / stride
            val src = y * rowStride
            val out = y * width
            for (x in 0 until width) {
                val left = maxOf(0, x - radius)
                val right = minOf(width, x + radius + 1)
                val sum = sums[bottom + right] - sums[top + right] - sums[bottom + left] + sums[top + left]
                val area = (right - left) * rows
                val value = luminance[src + x].toInt() and 0xFF
                cells[out + x] = value.toLong() * area * 100 < sum.toLong() * keep
            }
        }
        return BitMatrix(width, height, cells)
    }
}
