package com.fastshare.android.qr

import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.random.Random

/** Builds synthetic camera frames of QR codes for the decoder tests. */
internal object QrTestImages {

    /**
     * Decodes with a 10 s time limit, for tests about what is read rather than how fast: a busy build
     * machine or a cold JIT must not cut a frame short. Speed and time-limit tests call QrDecoder directly.
     */
    fun decodeT(frame: ByteArray, width: Int, height: Int, rowStride: Int = width, scratch: QrScratch = QrScratch()): String? =
        QrDecoder.decode(frame, width, height, rowStride, scratch, timeBudgetNanos = 10_000_000_000L)

    class Scene(
        val modulePx: Double = 4.0,
        val angleDegrees: Double = 0.0,
        /** Moves the far (right) edge's corners in by this share of the code width: a keystone tilt. */
        val keystone: Double = 0.0,
        val centerX: Double = 320.0,
        val centerY: Double = 240.0,
        val width: Int = 640,
        val height: Int = 480,
        val blurSigma: Double = 0.0,
        val noiseSigma: Double = 0.0,
        val glare: Boolean = false,
        val inverted: Boolean = false,
        val mirrored: Boolean = false,
        val seed: Int = 1,
    )

    /** A luminance frame (one byte per pixel, row stride = width) showing [modules] with a 4-module quiet zone. */
    fun frame(modules: BitMatrix, scene: Scene = Scene()): ByteArray {
        val random = Random(scene.seed)
        val quiet = 4
        val span = modules.width + 2 * quiet
        val half = span * scene.modulePx / 2
        // Corners of the code with quiet zone (TL, TR, BL, BR) before rotation, relative to the centre.
        val k = scene.keystone * span * scene.modulePx
        val corners = doubleArrayOf(-half, -half, half, -half + k / 2, -half, half, half, half - k / 2)
        // A keystone also narrows the far side horizontally a bit.
        corners[2] -= k / 3; corners[6] -= k / 3
        val angle = Math.toRadians(scene.angleDegrees)
        val dest = DoubleArray(8)
        for (i in 0 until 4) {
            val x = corners[2 * i]
            val y = corners[2 * i + 1]
            dest[2 * i] = scene.centerX + x * cos(angle) - y * sin(angle)
            dest[2 * i + 1] = scene.centerY + x * sin(angle) + y * cos(angle)
        }
        val source = doubleArrayOf(0.0, 0.0, span.toDouble(), 0.0, 0.0, span.toDouble(), span.toDouble(), span.toDouble())
        val toModules = PerspectiveTransform.fromPoints(dest, source)!!

        val w = scene.width
        val h = scene.height
        val image = DoubleArray(w * h)
        val dark = 35.0
        val light = 215.0
        for (y in 0 until h) for (x in 0 until w) {
            var sum = 0.0
            for (sy in 0..1) for (sx in 0..1) {
                val px = x + 0.25 + sx * 0.5
                val py = y + 0.25 + sy * 0.5
                var u = toModules.mapX(px, py)
                val v = toModules.mapY(px, py)
                if (scene.mirrored) u = span - u
                sum += if (u < 0 || v < 0 || u >= span || v >= span) {
                    // Textured background around the code.
                    120.0 + 40.0 * sin(px / 23.0) * cos(py / 31.0)
                } else {
                    val mx = u.toInt() - quiet
                    val my = v.toInt() - quiet
                    val isDark = mx in 0 until modules.width && my in 0 until modules.width && modules[mx, my]
                    if (isDark) dark else light
                }
            }
            image[y * w + x] = sum / 4
        }
        var pixels = image
        if (scene.inverted) for (i in pixels.indices) pixels[i] = 255 - pixels[i]
        if (scene.blurSigma > 0) pixels = blur(pixels, w, h, scene.blurSigma)
        if (scene.glare) {
            val gx = scene.centerX + half * 0.3
            val gy = scene.centerY - half * 0.2
            val r = half * 0.45
            for (y in 0 until h) for (x in 0 until w) {
                val d2 = (x - gx) * (x - gx) + (y - gy) * (y - gy)
                pixels[y * w + x] += 110 * exp(-d2 / (2 * r * r))
            }
        }
        val out = ByteArray(w * h)
        for (i in out.indices) {
            val noisy = pixels[i] + if (scene.noiseSigma > 0) random.nextGaussian() * scene.noiseSigma else 0.0
            out[i] = noisy.roundToInt().coerceIn(0, 255).toByte()
        }
        return out
    }

    private fun Random.nextGaussian(): Double {
        // Box-Muller.
        val u1 = nextDouble().coerceAtLeast(1e-12)
        val u2 = nextDouble()
        return kotlin.math.sqrt(-2 * kotlin.math.ln(u1)) * cos(2 * Math.PI * u2)
    }

    private fun blur(src: DoubleArray, w: Int, h: Int, sigma: Double): DoubleArray {
        val radius = (sigma * 3).toInt().coerceAtLeast(1)
        val kernel = DoubleArray(2 * radius + 1) { exp(-((it - radius) * (it - radius)) / (2 * sigma * sigma)) }
        val total = kernel.sum()
        for (i in kernel.indices) kernel[i] /= total
        val tmp = DoubleArray(w * h)
        val out = DoubleArray(w * h)
        for (y in 0 until h) for (x in 0 until w) {
            var s = 0.0
            for (k in -radius..radius) s += kernel[k + radius] * src[y * w + (x + k).coerceIn(0, w - 1)]
            tmp[y * w + x] = s
        }
        for (y in 0 until h) for (x in 0 until w) {
            var s = 0.0
            for (k in -radius..radius) s += kernel[k + radius] * tmp[(y + k).coerceIn(0, h - 1) * w + x]
            out[y * w + x] = s
        }
        return out
    }

    /** Flips every module in a square patch covering about [share] of the symbol (away from the finders). */
    fun damagePatch(modules: BitMatrix, share: Double): BitMatrix {
        val out = modules.copy()
        val n = modules.width
        val side = kotlin.math.sqrt(share * n * n).roundToInt()
        val start = (n - side) / 2 + 2
        for (y in start until minOf(n, start + side)) for (x in start until minOf(n, start + side)) out.flip(x, y)
        return out
    }

    /** Flips [count] random data modules. */
    fun flipRandom(modules: BitMatrix, version: Int, count: Int, seed: Int): BitMatrix {
        val out = modules.copy()
        val order = QrSpec.dataOrder(version).toMutableList()
        order.shuffle(java.util.Random(seed.toLong()))
        for (p in order.take(count)) out.flip(p % modules.width, p / modules.width)
        return out
    }

    /** Random printable ASCII text of [length] characters. */
    fun text(length: Int, seed: Int): String {
        val random = Random(seed)
        val chars = "abcdefghijklmnopqrstuvwxyz0123456789-._~:/?#[]@!$&'()*+,;=%"
        return buildString(length) { repeat(length) { append(chars[random.nextInt(chars.length)]) } }
    }

    /** Bytes of byte-mode text that fill [version]-[level] exactly. */
    fun capacity(version: Int, level: QrLevel): Int =
        (QrSpec.blocks(version, level).dataCodewords * 8 - 4 - QrSpec.countBits(QrSpec.MODE_BYTE, version)) / 8
}
