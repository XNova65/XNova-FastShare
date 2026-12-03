package com.fastshare.android.qr

import com.fastshare.android.qr.QrTestImages.Scene
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

/** Many random scenes at once: versions 1-14, any angle, tilt, noise, blur, glare, inverted. */
class QrDecoderSweepTest {
    @Test
    fun readsMostRandomScenesAndNeverMisreads() {
        val random = Random(42)
        var read = 0
        val trials = 300
        val failures = StringBuilder()
        repeat(trials) {
            val version = random.nextInt(1, 15)
            val level = QrLevel.entries[random.nextInt(4)]
            val text = QrTestImages.text(QrTestImages.capacity(version, level), it)
            val code = QrEncoder.encode(text, level)
            // Largest module size at which the code still fits the frame at any angle.
            val maxPx = 460.0 / 1.42 / (code.size + 8)
            val px = random.nextDouble(minOf(2.5, maxPx - 0.1), minOf(8.0, maxPx))
            val scene = Scene(
                modulePx = px, angleDegrees = random.nextDouble(0.0, 360.0), keystone = random.nextDouble(0.0, 0.2),
                noiseSigma = random.nextDouble(0.0, 10.0),
                blurSigma = if (random.nextBoolean()) random.nextDouble(0.3, 1.0) else 0.0,
                inverted = random.nextInt(5) == 0, glare = random.nextInt(5) == 0, seed = it,
            )
            val result = QrTestImages.decodeT(QrTestImages.frame(code.modules, scene), 640, 480)
            if (result == text) {
                read++
            } else {
                assertTrue("misread v$version-$level", result == null)
                failures.append("v$version-$level px=%.1f angle=%.0f tilt=%.2f\n".format(px, scene.angleDegrees, scene.keystone))
            }
        }
        println("QR sweep: read $read of $trials\n$failures")
        // The misses are steep tilts (15-20%) with modules of 3-4 px; a real scan gets a new frame 30 times a second.
        assertTrue("read $read of $trials", read >= trials * 90 / 100)
    }
}
