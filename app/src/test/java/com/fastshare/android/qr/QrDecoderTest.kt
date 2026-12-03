package com.fastshare.android.qr

import com.fastshare.android.qr.QrTestImages.Scene
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class QrDecoderTest {

    private fun code(version: Int, level: QrLevel, seed: Int = version * 10 + level.ordinal): Pair<String, QrCode> {
        val text = QrTestImages.text(QrTestImages.capacity(version, level), seed)
        val code = QrEncoder.encode(text, level)
        assertEquals(version, code.version)
        return text to code
    }

    private fun read(code: QrCode, scene: Scene): String? =
        QrDecoder.decode(QrTestImages.frame(code.modules, scene), scene.width, scene.height)

    @Test
    fun gridRoundTripsForEveryVersionAndLevelUpTo10() {
        for (version in 1..10) for (level in QrLevel.entries) {
            val (text, code) = code(version, level)
            assertEquals("$version-$level", text, QrDecoder.decodeModules(code.modules))
        }
    }

    @Test
    fun readsNumericAlphanumericAndUtf8() {
        for (text in listOf("01234567", "HELLO WORLD", "FASTSHARE 2026: $%*+-./", "Grüße, 東京 · ok", "")) {
            for (level in QrLevel.entries) {
                assertEquals(text, QrDecoder.decodeModules(QrEncoder.encode(text, level).modules))
            }
        }
    }

    @Test
    fun imageRoundTripsForEveryVersionAndLevelUpTo10() {
        for (version in 1..10) for (level in QrLevel.entries) {
            val (text, code) = code(version, level)
            assertEquals("$version-$level", text, read(code, Scene(modulePx = 4.0)))
        }
    }

    @Test
    fun readsLargerVersionsWithTurboSizedPayloads() {
        // The PC's Turbo link is about 240-330 bytes: versions 11-14 at level M.
        for (length in listOf(240, 280, 330)) {
            val text = QrTestImages.text(length, length)
            val code = QrEncoder.encode(text, QrLevel.M)
            val px = 400.0 / (code.size + 8)
            assertEquals("$length bytes, version ${code.version}", text, read(code, Scene(modulePx = px, angleDegrees = 5.0, noiseSigma = 6.0)))
        }
    }

    @Test
    fun readsTheRealTurboLinkInHardConditions() {
        // The codes the PC actually draws: a full Turbo link at level M (version 11 and up).
        val text = "fastshare://turbo?v=2&mode=recv&ssid=FastShare-7Q2K&psk=4f8b2c1e9d0a7b3c5e6f1a2b&host=192.168.137.1" +
            "&port=45231&sid=0123456789abcdef0123456789abcdef&fp=" + "ab".repeat(32) + "&name=DESKTOP-4KJ2"
        val code = QrEncoder.encode(text, QrLevel.M)
        assertTrue("version ${code.version}", code.version >= 11)
        for (px in listOf(2.5, 3.0, 4.0, 5.0)) {
            val scene = Scene(modulePx = px, angleDegrees = 7.0, keystone = 0.1, blurSigma = 0.8, noiseSigma = 6.0)
            assertEquals("$px px", text, read(code, scene))
        }
        assertEquals("steep tilt", text, read(code, Scene(modulePx = 4.0, angleDegrees = 7.0, keystone = 0.15, blurSigma = 0.8, noiseSigma = 6.0)))
    }

    @Test
    fun readsAtAnyRotation() {
        val (text, code) = code(4, QrLevel.M)
        for (angle in listOf(0.0, 90.0, 180.0, 270.0, 7.0, -7.0, 33.0, 45.0, 135.0, 200.0)) {
            assertEquals("angle $angle", text, read(code, Scene(modulePx = 4.0, angleDegrees = angle)))
        }
    }

    @Test
    fun readsPerspectiveSkew() {
        for (version in listOf(2, 5, 9)) {
            val (text, code) = code(version, QrLevel.M)
            for (keystone in listOf(0.1, 0.2)) {
                for (angle in listOf(0.0, 25.0)) {
                    val px = 360.0 / (code.size + 8)
                    assertEquals("v$version keystone $keystone angle $angle", text,
                        read(code, Scene(modulePx = px, keystone = keystone, angleDegrees = angle)))
                }
            }
        }
    }

    @Test
    fun readsBlurredCodes() {
        val (text, code) = code(5, QrLevel.M)
        for (sigma in listOf(0.8, 1.2, 1.6)) {
            assertEquals("sigma $sigma", text, read(code, Scene(modulePx = 5.0, blurSigma = sigma, angleDegrees = 7.0)))
        }
    }

    @Test
    fun readsThroughGlare() {
        val (text, code) = code(5, QrLevel.Q)
        assertEquals(text, read(code, Scene(modulePx = 5.0, glare = true, noiseSigma = 5.0)))
    }

    @Test
    fun readsWithDamagedPatches() {
        // A smudge or reflection covering 10-20% of the symbol, read at level H (about 30% of codewords recoverable).
        for (share in listOf(0.10, 0.15, 0.20)) {
            val (text, code) = code(6, QrLevel.H)
            val damaged = QrTestImages.damagePatch(code.modules, share)
            assertEquals("patch $share grid", text, QrDecoder.decodeModules(damaged))
            assertEquals("patch $share image", text, QrDecoder.decode(
                QrTestImages.frame(damaged, Scene(modulePx = 5.0)), 640, 480))
        }
    }

    @Test
    fun readsWithScatteredFlippedModules() {
        // Flips spread at random hit almost one codeword each, so they are kept within what the level can fix:
        // level H corrects about 30% of codewords; 3% of modules land in about 20% of codewords.
        val (text, code) = code(6, QrLevel.H)
        val flips = QrSpec.dataOrder(6).size * 3 / 100
        for (seed in 1..5) {
            val damaged = QrTestImages.flipRandom(code.modules, 6, flips, seed)
            assertEquals("seed $seed", text, QrDecoder.decodeModules(damaged))
            assertEquals("seed $seed image", text, QrDecoder.decode(QrTestImages.frame(damaged, Scene(modulePx = 4.0)), 640, 480))
        }
    }

    @Test
    fun refusesDamageBeyondTheLimit() {
        val (_, code) = code(3, QrLevel.L)
        val damaged = QrTestImages.damagePatch(code.modules, 0.4)
        assertNull(QrDecoder.decodeModules(damaged))
    }

    @Test
    fun readsInvertedCodes() {
        val (text, code) = code(3, QrLevel.M)
        assertEquals(text, read(code, Scene(modulePx = 5.0, inverted = true)))
        assertEquals(text, read(code, Scene(modulePx = 5.0, inverted = true, angleDegrees = 120.0, noiseSigma = 6.0)))
    }

    @Test
    fun readsFrom2To8PixelsPerModule() {
        val (text, code) = code(2, QrLevel.M)
        for (px in listOf(2.0, 2.5, 3.0, 4.0, 5.0, 6.0, 7.0, 8.0)) {
            assertEquals("$px px", text, read(code, Scene(modulePx = px)))
        }
        val (text7, code7) = code(7, QrLevel.M)
        for (px in listOf(2.0, 3.0, 5.0)) assertEquals("v7 $px px", text7, read(code7, Scene(modulePx = px)))
    }

    @Test
    fun readsANoisyFrame() {
        val (text, code) = code(6, QrLevel.M)
        assertEquals(text, read(code, Scene(modulePx = 4.0, noiseSigma = 14.0, angleDegrees = 7.0, centerX = 250.0, centerY = 260.0)))
    }

    @Test
    fun refusesMirrorImages() {
        for (version in listOf(1, 4, 8)) {
            val (_, code) = code(version, QrLevel.M)
            assertNull("v$version", read(code, Scene(modulePx = 4.0, mirrored = true)))
            assertNull("v$version rotated", read(code, Scene(modulePx = 4.0, mirrored = true, angleDegrees = 90.0)))
        }
    }

    @Test
    fun findsNothingInAnEmptyFrame() {
        val noise = ByteArray(640 * 480).also { kotlin.random.Random(5).nextBytes(it) }
        assertNull(QrDecoder.decode(noise, 640, 480))
        assertNull(QrDecoder.decode(ByteArray(640 * 480) { 120 }, 640, 480))
    }

    @Test
    fun honoursTheRowStride() {
        val (text, code) = code(3, QrLevel.M)
        val frame = QrTestImages.frame(code.modules, Scene(modulePx = 4.0))
        val stride = 704
        val padded = ByteArray(stride * 480)
        for (y in 0 until 480) System.arraycopy(frame, y * 640, padded, y * stride, 640)
        assertEquals(text, QrDecoder.decode(padded, 640, 480, stride))
    }

    @Test
    fun decodesA640x480FrameWithinBudget() {
        // Typical Turbo link (version 12-M) in a noisy, slightly rotated frame, and a frame with no code at all.
        val text = QrTestImages.text(260, 3)
        val code = QrEncoder.encode(text, QrLevel.M)
        val withCode = QrTestImages.frame(code.modules, Scene(modulePx = 5.0, angleDegrees = 7.0, noiseSigma = 8.0))
        val empty = QrTestImages.frame(BitMatrix(21), Scene(modulePx = 0.01, noiseSigma = 8.0))
        repeat(30) {
            QrDecoder.decode(withCode, 640, 480)
            QrDecoder.decode(empty, 640, 480)
        }
        for ((name, frame) in listOf("code" to withCode, "empty" to empty)) {
            val times = LongArray(25) {
                val start = System.nanoTime()
                val result = QrDecoder.decode(frame, 640, 480)
                if (name == "code") assertEquals(text, result)
                System.nanoTime() - start
            }
            times.sort()
            val medianMs = times[times.size / 2] / 1_000_000.0
            println("QR decode 640x480 ($name): median $medianMs ms")
            // 60 ms is the phone budget; a PC JVM is several times faster, so a third of it is asked here.
            assertTrue("$name took $medianMs ms", medianMs < 20.0)
        }
    }
}
