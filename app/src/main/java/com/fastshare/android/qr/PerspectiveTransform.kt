package com.fastshare.android.qr

import kotlin.math.abs

/**
 * A plane-to-plane projective mapping (homography): x = (a u + b v + c) / (g u + h v + 1), y likewise
 * with d, e, f. Built from four point pairs by solving the eight linear equations they give.
 */
internal class PerspectiveTransform private constructor(private val h: DoubleArray) {

    fun mapX(u: Double, v: Double): Double = (h[0] * u + h[1] * v + h[2]) / (h[6] * u + h[7] * v + 1.0)

    fun mapY(u: Double, v: Double): Double = (h[3] * u + h[4] * v + h[5]) / (h[6] * u + h[7] * v + 1.0)

    companion object {
        /**
         * Least-squares fit of the mapping to four or more point pairs (same layout as [fromPoints]),
         * minimising the linearised error of each equation. Null when the points are degenerate.
         */
        fun fit(source: DoubleArray, destination: DoubleArray): PerspectiveTransform? {
            require(source.size == destination.size && source.size >= 8 && source.size % 2 == 0)
            val normal = Array(8) { DoubleArray(9) }
            val row = DoubleArray(9)
            for (i in 0 until source.size / 2) {
                val u = source[2 * i]
                val v = source[2 * i + 1]
                val x = destination[2 * i]
                val y = destination[2 * i + 1]
                for (axis in 0..1) {
                    row.fill(0.0)
                    val target = if (axis == 0) x else y
                    val base = axis * 3
                    row[base] = u; row[base + 1] = v; row[base + 2] = 1.0
                    row[6] = -u * target; row[7] = -v * target; row[8] = target
                    for (r in 0 until 8) for (c in 0 until 9) normal[r][c] += row[r] * row[c]
                }
            }
            return solve(normal)
        }

        private fun solve(a: Array<DoubleArray>): PerspectiveTransform? {
            for (col in 0 until 8) {
                var pivot = col
                for (row in col + 1 until 8) if (abs(a[row][col]) > abs(a[pivot][col])) pivot = row
                if (abs(a[pivot][col]) < 1e-12) return null
                val swap = a[col]; a[col] = a[pivot]; a[pivot] = swap
                for (row in 0 until 8) {
                    if (row == col) continue
                    val factor = a[row][col] / a[col][col]
                    if (factor == 0.0) continue
                    for (k in col until 9) a[row][k] -= factor * a[col][k]
                }
            }
            return PerspectiveTransform(DoubleArray(8) { a[it][8] / a[it][it] })
        }

        /**
         * The mapping that sends each source point (u, v) to its destination (x, y).
         * Both arrays hold four points as u0, v0, u1, v1, ... Null when the points are degenerate.
         */
        fun fromPoints(source: DoubleArray, destination: DoubleArray): PerspectiveTransform? {
            require(source.size == 8 && destination.size == 8)
            // Augmented 8x9 system, one row per coordinate of each pair.
            val a = Array(8) { DoubleArray(9) }
            for (i in 0 until 4) {
                val u = source[2 * i]
                val v = source[2 * i + 1]
                val x = destination[2 * i]
                val y = destination[2 * i + 1]
                a[2 * i].let { r -> r[0] = u; r[1] = v; r[2] = 1.0; r[6] = -u * x; r[7] = -v * x; r[8] = x }
                a[2 * i + 1].let { r -> r[3] = u; r[4] = v; r[5] = 1.0; r[6] = -u * y; r[7] = -v * y; r[8] = y }
            }
            // Gaussian elimination with partial pivoting.
            return solve(a)
        }
    }
}
