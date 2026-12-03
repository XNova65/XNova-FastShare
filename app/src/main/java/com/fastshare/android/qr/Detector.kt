package com.fastshare.android.qr

import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.roundToInt

/**
 * Finds a QR code in a thresholded image and reads it.
 *
 * 1. Finder patterns: every row is cut into runs of like pixels; five runs in the proportion 1:1:3:1:1
 *    are checked again vertically and diagonally through their centre (any line through the centre of
 *    the nested squares keeps that proportion, whatever the rotation). Both ink colours are tried,
 *    so light-on-dark codes are found too.
 * 2. Three finders of one colour that form a near right angle are put in order: the corner one is
 *    top-left, and the turn from top-right to bottom-left must go the reading way round (a mirror image
 *    turns the other way and is read as a transposed grid, which fails its checks).
 * 3. The module size along each side gives the grid size; for version 2 and up the bottom-right
 *    alignment pattern is searched near where it should be, giving a fourth point for the perspective.
 * 4. Each module is sampled at five points (majority vote) and the grid is decoded.
 */
internal class Detector(private val image: BitMatrix, private val deadline: Long = Long.MAX_VALUE) {
    private val width = image.width
    private val height = image.height

    private class Finder(var x: Double, var y: Double, var moduleSize: Double, var count: Int, val ink: Boolean)

    private val finders = ArrayList<Finder>()
    private var modulesLeft = MODULE_BUDGET

    /** Out of time or out of module reads for this frame: stop searching. */
    private fun spent(size: Int = QrSpec.size(1)): Boolean = modulesLeft < size * size || System.nanoTime() > deadline

    fun detectAndDecode(): String? {
        if (spent()) return null
        findFinders()
        for (ink in booleanArrayOf(true, false)) {
            val candidates = finders.filter { it.ink == ink }.sortedByDescending { it.count }.take(MAX_CANDIDATES)
            if (candidates.size < 3) continue
            for (triple in rankTriples(candidates).take(MAX_TRIPLES)) {
                if (spent()) return null
                decodeTriple(triple[0], triple[1], triple[2], ink)?.let { return it }
            }
        }
        return null
    }

    private fun isInk(x: Int, y: Int, ink: Boolean): Boolean =
        x in 0 until width && y in 0 until height && image[x, y] == ink

    // ---- Finder search ----

    private fun findFinders() {
        val runs = IntArray(width + 1)
        for (y in 0 until height) {
            if (y % 32 == 0 && System.nanoTime() > deadline) return
            var count = 0
            var length = 1
            for (x in 1 until width) {
                if (image[x, y] == image[x - 1, y]) {
                    length++
                } else {
                    runs[count++] = length
                    length = 1
                }
            }
            runs[count++] = length
            var start = 0
            val first = image[0, y]
            for (i in 0..count - 5) {
                val ink = if (i % 2 == 0) first else !first
                if (finderRatio(runs[i], runs[i + 1], runs[i + 2], runs[i + 3], runs[i + 4])) {
                    val centerStart = start + runs[i] + runs[i + 1]
                    val total = runs[i] + runs[i + 1] + runs[i + 2] + runs[i + 3] + runs[i + 4]
                    consider(centerStart + runs[i + 2] / 2.0, y + 0.5, total, ink)
                }
                start += runs[i]
            }
        }
    }

    private fun consider(rowX: Double, rowY: Double, rowTotal: Int, ink: Boolean) {
        for (f in finders) {
            if (f.ink == ink && abs(f.x - rowX) < f.moduleSize * 1.5 && abs(f.y - rowY) < f.moduleSize * 1.5) {
                f.count++
                return
            }
        }
        val limit = rowTotal * 2
        val vertical = verifyAcross(rowX, rowY, 0, 1, ink, limit) ?: return
        if (vertical.total < rowTotal * 0.5 || vertical.total > rowTotal * 2.0) return
        val y = rowY + vertical.offset
        val horizontal = verifyAcross(rowX, y, 1, 0, ink, limit) ?: return
        val x = rowX + horizontal.offset
        verifyAcross(x, y, 1, 1, ink, limit) ?: return
        verifyAcross(x, y, 1, -1, ink, limit) ?: return
        val moduleSize = (horizontal.total + vertical.total) / 14.0
        for (f in finders) {
            if (f.ink == ink && abs(f.x - x) < f.moduleSize * 2.5 && abs(f.y - y) < f.moduleSize * 2.5 &&
                moduleSize < f.moduleSize * 2 && moduleSize > f.moduleSize / 2
            ) {
                val n = f.count.toDouble()
                f.x = (f.x * n + x) / (n + 1)
                f.y = (f.y * n + y) / (n + 1)
                f.moduleSize = (f.moduleSize * n + moduleSize) / (n + 1)
                f.count++
                return
            }
        }
        if (finders.size < MAX_FINDERS) finders.add(Finder(x, y, moduleSize, 1, ink))
    }

    private class Cross(val offset: Double, val total: Int)

    /**
     * Walks both ways from (x, y) along (dx, dy) through the centre block, the gap and the outer ring.
     * Returns where the centre block's middle is (as a step offset) and the pattern's length in steps.
     */
    private fun verifyAcross(x: Double, y: Double, dx: Int, dy: Int, ink: Boolean, limit: Int): Cross? {
        val cx = floor(x).toInt()
        val cy = floor(y).toInt()
        if (!isInk(cx, cy, ink)) return null
        val forward = walk(cx, cy, dx, dy, ink, limit) ?: return null
        val backward = walk(cx - dx, cy - dy, -dx, -dy, ink, limit) ?: return null
        val center = forward[0] + backward[0]
        if (!finderRatio(backward[2], backward[1], center, forward[1], forward[2])) return null
        val total = backward[2] + backward[1] + center + forward[1] + forward[2]
        // The centre block spans [start - backward, start + forward) along the walk; offset of its middle from x or y.
        val offsetInPixel = if (dx != 0) x - cx else y - cy
        return Cross((forward[0] - backward[0]) / 2.0 - offsetInPixel, total)
    }

    /** Lengths of: the ink run from the start (may be 0), the gap after it, and the next ink run. */
    private fun walk(sx: Int, sy: Int, dx: Int, dy: Int, ink: Boolean, limit: Int): IntArray? {
        val out = IntArray(3)
        var x = sx
        var y = sy
        for (part in 0..2) {
            val wanted = part != 1
            while (out[part] <= limit && isInk(x, y, ink) == wanted && x in 0 until width && y in 0 until height) {
                out[part]++
                x += dx
                y += dy
            }
            if (part > 0 && out[part] == 0) return null
            if (out[part] > limit) return null
        }
        return out
    }

    private fun finderRatio(a: Int, b: Int, c: Int, d: Int, e: Int): Boolean {
        val total = a + b + c + d + e
        if (total < 7) return false
        val unit = total / 7.0
        val tolerance = unit * 0.75
        return abs(a - unit) < tolerance && abs(b - unit) < tolerance && abs(c - 3 * unit) < tolerance * 2 &&
            abs(d - unit) < tolerance && abs(e - unit) < tolerance
    }

    // ---- Choosing three finders ----

    private fun rankTriples(candidates: List<Finder>): List<Array<Finder>> {
        val scored = ArrayList<Pair<Double, Array<Finder>>>()
        for (i in candidates.indices) for (j in i + 1 until candidates.size) for (k in j + 1 until candidates.size) {
            val a = candidates[i]
            val b = candidates[j]
            val c = candidates[k]
            val maxSize = maxOf(a.moduleSize, b.moduleSize, c.moduleSize)
            val minSize = minOf(a.moduleSize, b.moduleSize, c.moduleSize)
            if (maxSize > minSize * 1.8) continue
            val ab = dist(a, b)
            val bc = dist(b, c)
            val ac = dist(a, c)
            // The corner finder is opposite the longest side.
            val (corner, p, q) = when {
                bc >= ab && bc >= ac -> Triple(a, b, c)
                ac >= ab && ac >= bc -> Triple(b, a, c)
                else -> Triple(c, a, b)
            }
            val legP = dist(corner, p)
            val legQ = dist(corner, q)
            val module = (a.moduleSize + b.moduleSize + c.moduleSize) / 3
            if (minOf(legP, legQ) < module * 9 || maxOf(legP, legQ) > module * 200) continue
            val cos = ((p.x - corner.x) * (q.x - corner.x) + (p.y - corner.y) * (q.y - corner.y)) / (legP * legQ)
            if (abs(cos) > 0.5) continue
            val balance = minOf(legP, legQ) / maxOf(legP, legQ)
            if (balance < 0.5) continue
            val score = abs(cos) + (1 - balance) + (maxSize / minSize - 1)
            scored.add(score to arrayOf(corner, p, q))
        }
        return scored.sortedBy { it.first }.map { it.second }
    }

    private fun dist(a: Finder, b: Finder) = hypot(a.x - b.x, a.y - b.y)

    // ---- Reading ----

    private fun decodeTriple(corner: Finder, p: Finder, q: Finder, ink: Boolean): String? {
        // In image coordinates (y down) the reading turn from top-right to bottom-left is clockwise.
        val turn = (p.x - corner.x) * (q.y - corner.y) - (p.y - corner.y) * (q.x - corner.x)
        val (topRight, bottomLeft) = if (turn > 0) p to q else q to p
        val topLeft = corner

        val moduleAcross = sideModuleSize(topLeft, topRight, ink)
        val moduleDown = sideModuleSize(topLeft, bottomLeft, ink)
        val raw = (dist(topLeft, topRight) / moduleAcross + dist(topLeft, bottomLeft) / moduleDown) / 2 + 7
        val sizes = ArrayList<Int>()
        val nearest = (((raw - 1) / 4).roundToInt() * 4 + 1)
        for (size in listOf(nearest, if (raw > nearest) nearest + 4 else nearest - 4, nearest - 4, nearest + 4)) {
            if (QrSpec.versionForSize(size) > 0 && size !in sizes) sizes.add(size)
        }
        val moduleSize = (moduleAcross + moduleDown) / 2
        var i = 0
        while (i < sizes.size && i < 6) {
            val size = sizes[i++]
            if (spent(size)) return null
            val result = readAt(topLeft, topRight, bottomLeft, size, moduleSize, ink)
            if (result.text != null) return result.text
            val stated = result.statedVersion
            if (stated > 0 && QrSpec.size(stated) !in sizes) sizes.add(i, QrSpec.size(stated))
        }
        return null
    }

    private class Attempt(val text: String?, val statedVersion: Int)

    private fun readAt(tl: Finder, tr: Finder, bl: Finder, size: Int, moduleSize: Double, ink: Boolean): Attempt {
        if (spent(size)) return Attempt(null, -1)
        val far = size - 3.5
        val source = doubleArrayOf(3.5, 3.5, far, 3.5, 3.5, far, far, far)
        val corners = doubleArrayOf(tl.x, tl.y, tr.x, tr.y, bl.x, bl.y, tr.x + bl.x - tl.x, tr.y + bl.y - tl.y)
        val affine = PerspectiveTransform.fromPoints(source, corners) ?: return Attempt(null, -1)
        val transforms = ArrayList<PerspectiveTransform>(2)
        if (QrSpec.versionForSize(size) >= 2) {
            val at = size - 6.5
            for ((ax, ay) in findAlignments(affine.mapX(at, at), affine.mapY(at, at), moduleSize, ink)) {
                val withAlignment = doubleArrayOf(3.5, 3.5, far, 3.5, 3.5, far, at, at)
                val points = doubleArrayOf(tl.x, tl.y, tr.x, tr.y, bl.x, bl.y, ax, ay)
                PerspectiveTransform.fromPoints(withAlignment, points)?.let(transforms::add)
            }
        }
        transforms.add(affine)
        // Best fit first: how well each mapping shows the fixed patterns a real code has.
        val scored = transforms.map { it to patternFit(it, size, ink) }.sortedByDescending { it.second }.toMutableList()
        // Strong perspective: find every alignment pattern where the best mapping puts it and fit again to all of them.
        if (QrSpec.versionForSize(size) >= 2) {
            var best = scored.first()
            repeat(2) {
                if (System.nanoTime() > deadline) return@repeat
                val refined = refine(best.first, tl, tr, bl, size, moduleSize, ink) ?: return@repeat
                val fit = patternFit(refined, size, ink)
                if (fit > best.second) {
                    best = refined to fit
                    scored.add(0, best)
                }
            }
        }
        var stated = -1
        for ((transform, fit) in scored.take(GRIDS_PER_SIZE)) {
            val grid = sample(transform, size, ink) ?: return Attempt(null, stated)
            if (size >= QrSpec.size(7)) {
                val version = QrDecoder.readVersion(grid)
                if (version > 0 && QrSpec.size(version) != size) {
                    stated = version
                    continue
                }
            }
            QrDecoder.decodeModules(grid)?.let { return Attempt(it, -1) }
        }
        // Version 1 has no alignment pattern to pin the fourth corner: try it
        // a little off the parallelogram's, nearest first, and let the error correction say which is right.
        if (transforms.size == 1 && size <= JITTER_MAX_SIZE) {
            val bx = affine.mapX(far, far)
            val by = affine.mapY(far, far)
            val ux = affine.mapX(far + 1, far) - bx
            val uy = affine.mapY(far + 1, far) - by
            val vx = affine.mapX(far, far + 1) - bx
            val vy = affine.mapY(far, far + 1) - by
            for ((du, dv) in JITTER) {
                if (System.nanoTime() > deadline) break
                val moved = doubleArrayOf(tl.x, tl.y, tr.x, tr.y, bl.x, bl.y, bx + du * ux + dv * vx, by + du * uy + dv * vy)
                val transform = PerspectiveTransform.fromPoints(source, moved) ?: continue
                val grid = sample(transform, size, ink) ?: break
                QrDecoder.decodeModules(grid)?.let { return Attempt(it, -1) }
            }
        }
        return Attempt(null, stated)
    }

    /**
     * Module size along the line between two finder centres: from each centre, the distance to the
     * finder's outer edge along that line is 3.5 modules.
     */
    private fun sideModuleSize(a: Finder, b: Finder, ink: Boolean): Double {
        val fallback = (a.moduleSize + b.moduleSize) / 2
        val ea = edgeDistance(a, b, ink)
        val eb = edgeDistance(b, a, ink)
        if (ea.isNaN() || eb.isNaN()) return fallback
        val size = (ea + eb) / 7
        return if (size > fallback * 0.5 && size < fallback * 1.6) size else fallback
    }

    private fun edgeDistance(from: Finder, toward: Finder, ink: Boolean): Double {
        val length = dist(from, toward)
        val ux = (toward.x - from.x) / length
        val uy = (toward.y - from.y) / length
        val limit = from.moduleSize * 6
        var t = 0.0
        var expectInk = true
        var changes = 0
        while (t < limit) {
            val here = isInk(floor(from.x + ux * t).toInt(), floor(from.y + uy * t).toInt(), ink)
            if (here != expectInk) {
                changes++
                if (changes == 3) return t
                expectInk = !expectInk
            }
            t += 0.5
        }
        return Double.NaN
    }

    /** Alignment pattern centres near (px, py), nearest first (at most three). */
    private fun findAlignments(
        px: Double, py: Double, moduleSize: Double, ink: Boolean, radiusModules: Double = 7.0,
    ): List<Pair<Double, Double>> {
        val radius = (moduleSize * radiusModules).roundToInt().coerceAtLeast(4).coerceAtMost(maxOf(width, height) / 6)
        val x0 = maxOf(0, px.roundToInt() - radius)
        val x1 = minOf(width - 1, px.roundToInt() + radius)
        val y0 = maxOf(0, py.roundToInt() - radius)
        val y1 = minOf(height - 1, py.roundToInt() + radius)
        if (x1 - x0 < 5 || y1 - y0 < 5) return emptyList()
        val runs = IntArray(x1 - x0 + 2)
        val found = ArrayList<DoubleArray>() // x, y, hits
        val low = moduleSize * 0.4
        val high = moduleSize * 2.0
        for (y in y0..y1) {
            var count = 0
            var length = 1
            for (x in x0 + 1..x1) {
                if (image[x, y] == image[x - 1, y]) length++ else {
                    runs[count++] = length
                    length = 1
                }
            }
            runs[count++] = length
            val first = image[x0, y]
            var start = x0
            for (i in 0..count - 5) {
                val runInk = if (i % 2 == 0) first else !first
                if (runInk == ink) {
                    val gapA = runs[i + 1]
                    val center = runs[i + 2]
                    val gapB = runs[i + 3]
                    if (gapA.toDouble() in low..high && center.toDouble() in low..high && gapB.toDouble() in low..high &&
                        maxOf(gapA, center, gapB) <= minOf(gapA, center, gapB) * 2.5 + 1
                    ) {
                        val cx = start + runs[i] + gapA + center / 2.0
                        val vertical = alignmentCross(cx, y + 0.5, 0, 1, ink, low, high)
                        if (vertical != null) {
                            val cy = y + 0.5 + vertical
                            val horizontal = alignmentCross(cx, cy, 1, 0, ink, low, high)
                            if (horizontal != null) {
                                val fx = cx + horizontal
                                val same = found.firstOrNull { abs(it[0] - fx) < moduleSize && abs(it[1] - cy) < moduleSize }
                                if (same != null) {
                                    same[0] = (same[0] * same[2] + fx) / (same[2] + 1)
                                    same[1] = (same[1] * same[2] + cy) / (same[2] + 1)
                                    same[2]++
                                } else if (found.size < 32) {
                                    found.add(doubleArrayOf(fx, cy, 1.0))
                                }
                            }
                        }
                    }
                }
                start += runs[i]
            }
        }
        return found.sortedBy { hypot(it[0] - px, it[1] - py) }.take(MAX_ALIGNMENT_TRIES).map { it[0] to it[1] }
    }

    /**
     * Checks the centre dot and the light gap around it both ways, with the dark ring beyond
     * (the ring may run into dark data modules, so only its start is checked). Returns the dot's centre offset.
     */
    private fun alignmentCross(x: Double, y: Double, dx: Int, dy: Int, ink: Boolean, low: Double, high: Double): Double? {
        val sx = floor(x).toInt()
        val sy = floor(y).toInt()
        if (!isInk(sx, sy, ink)) return null
        val limit = high.toInt() + 1
        var forwardDot = 0
        while (forwardDot <= limit && isInk(sx + dx * forwardDot, sy + dy * forwardDot, ink)) forwardDot++
        var backwardDot = 0
        while (backwardDot <= limit && isInk(sx - dx * (backwardDot + 1), sy - dy * (backwardDot + 1), ink)) backwardDot++
        val dot = forwardDot + backwardDot
        if (dot < low || dot > high) return null
        for (direction in intArrayOf(1, -1)) {
            var at = if (direction == 1) forwardDot else -(backwardDot + 1)
            var gap = 0
            while (gap <= limit && inside(sx + dx * at, sy + dy * at) && !isInk(sx + dx * at, sy + dy * at, ink)) {
                gap++
                at += direction
            }
            if (gap < low * 0.75 || gap > high || !isInk(sx + dx * at, sy + dy * at, ink)) return null
        }
        val offsetInPixel = if (dx != 0) x - sx else y - sy
        return (forwardDot - backwardDot) / 2.0 - offsetInPixel
    }

    private fun inside(x: Int, y: Int) = x in 0 until width && y in 0 until height

    private fun refine(
        transform: PerspectiveTransform, tl: Finder, tr: Finder, bl: Finder, size: Int, moduleSize: Double, ink: Boolean,
    ): PerspectiveTransform? {
        val far = size - 3.5
        val source = arrayListOf(3.5, 3.5, far, 3.5, 3.5, far)
        val destination = arrayListOf(tl.x, tl.y, tr.x, tr.y, bl.x, bl.y)
        val centers = QrSpec.alignmentCenters(QrSpec.versionForSize(size))
        for (cy in centers) for (cx in centers) {
            if (!QrSpec.hasAlignmentAt(centers, cx, cy)) continue
            val u = cx + 0.5
            val v = cy + 0.5
            val px = transform.mapX(u, v)
            val py = transform.mapY(u, v)
            // A skewed wrong mapping can claim huge modules; the search stays near the finders' own module size.
            val local = hypot(transform.mapX(u + 1, v) - px, transform.mapY(u + 1, v) - py).coerceAtMost(moduleSize * 2)
            val found = findAlignments(px, py, local, ink, radiusModules = 2.5).firstOrNull() ?: continue
            source.add(u); source.add(v)
            destination.add(found.first); destination.add(found.second)
        }
        if (source.size < 8) return null
        return PerspectiveTransform.fit(source.toDoubleArray(), destination.toDoubleArray())
    }

    /** Count of timing and alignment modules that the mapping finds where the standard places them. */
    private fun patternFit(transform: PerspectiveTransform, size: Int, ink: Boolean): Int {
        var fit = 0
        for (i in 8 until size - 8) {
            if (module(transform, i, 6, ink) == (i % 2 == 0)) fit++
            if (module(transform, 6, i, ink) == (i % 2 == 0)) fit++
        }
        val version = QrSpec.versionForSize(size)
        if (version >= 2) {
            val centers = QrSpec.alignmentCenters(version)
            for (cy in centers) for (cx in centers) {
                if (!QrSpec.hasAlignmentAt(centers, cx, cy)) continue
                for (dy in -2..2) for (dx in -2..2) {
                    if (module(transform, cx + dx, cy + dy, ink) == (maxOf(abs(dx), abs(dy)) != 1)) fit++
                }
            }
        }
        return fit
    }

    /** Whether module (mx, my) is ink: majority of five points around its centre. */
    private fun module(transform: PerspectiveTransform, mx: Int, my: Int, ink: Boolean): Boolean {
        var votes = 0
        for (k in 0 until 5) {
            val u = mx + 0.5 + SAMPLE_DU[k]
            val v = my + 0.5 + SAMPLE_DV[k]
            if (isInk(floor(transform.mapX(u, v)).toInt(), floor(transform.mapY(u, v)).toInt(), ink)) votes++
        }
        return votes >= 3
    }

    /** Reads the whole grid through [transform]; null once the frame's sampling budget is spent. */
    private fun sample(transform: PerspectiveTransform, size: Int, ink: Boolean): BitMatrix? {
        if (modulesLeft < size * size) return null
        modulesLeft -= size * size
        val grid = BitMatrix(size)
        for (my in 0 until size) for (mx in 0 until size) if (module(transform, mx, my, ink)) grid[mx, my] = true
        return grid
    }

    private companion object {
        const val MAX_FINDERS = 64
        const val MAX_ALIGNMENT_TRIES = 8
        const val GRIDS_PER_SIZE = 3
        /** Modules read per frame at most: keeps a hopeless frame from costing much more than a good one. */
        const val MODULE_BUDGET = 150_000
        const val JITTER_MAX_SIZE = 21

        /** Offsets in modules within 2 of the origin, in steps of half a module, nearest first (origin left out). */
        val JITTER: List<Pair<Double, Double>> = (-4..4).flatMap { a -> (-4..4).map { b -> a * 0.5 to b * 0.5 } }
            .filter { it.first != 0.0 || it.second != 0.0 }
            .sortedBy { it.first * it.first + it.second * it.second }
        const val MAX_CANDIDATES = 10
        const val MAX_TRIPLES = 8
        val SAMPLE_DU = doubleArrayOf(0.0, -0.22, 0.22, 0.0, 0.0)
        val SAMPLE_DV = doubleArrayOf(0.0, 0.0, 0.0, -0.22, 0.22)
    }
}
