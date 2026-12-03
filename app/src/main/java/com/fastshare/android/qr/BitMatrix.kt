package com.fastshare.android.qr

/** A grid of on/off cells: QR modules (true = dark) or a thresholded camera image (true = dark pixel). */
class BitMatrix(val width: Int, val height: Int = width) {
    private val cells = BooleanArray(width * height)

    operator fun get(x: Int, y: Int): Boolean = cells[y * width + x]

    operator fun set(x: Int, y: Int, value: Boolean) {
        cells[y * width + x] = value
    }

    fun flip(x: Int, y: Int) {
        val i = y * width + x
        cells[i] = !cells[i]
    }

    fun copy(): BitMatrix = BitMatrix(width, height).also { System.arraycopy(cells, 0, it.cells, 0, cells.size) }

    /** Rows of '1' (dark) and '0' (light), one string per row. */
    fun toRows(): List<String> = (0 until height).map { y ->
        buildString(width) { for (x in 0 until width) append(if (get(x, y)) '1' else '0') }
    }

    override fun equals(other: Any?): Boolean =
        other is BitMatrix && other.width == width && other.height == height && other.cells.contentEquals(cells)

    override fun hashCode(): Int = cells.contentHashCode() * 31 + width

    override fun toString(): String = toRows().joinToString("\n")

    companion object {
        fun fromRows(rows: List<String>): BitMatrix {
            val matrix = BitMatrix(rows.first().length, rows.size)
            rows.forEachIndexed { y, row -> row.forEachIndexed { x, c -> matrix[x, y] = c == '1' } }
            return matrix
        }
    }
}
