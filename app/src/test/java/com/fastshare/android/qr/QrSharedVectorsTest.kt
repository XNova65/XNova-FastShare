package com.fastshare.android.qr

import com.fastshare.android.qr.QrTestImages.Scene
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * docs/protocol/qr-test-vectors.txt holds finished symbols for fixed payloads. The PC's C# encoder is tested
 * against the same file, so both makers draw identical codes and the phone's reader reads the PC's codes.
 * Set QR_WRITE_VECTORS=1 to write the file again after a deliberate change.
 */
class QrSharedVectorsTest {
    // Unit tests run in the app module's folder; the docs are one level up.
    private val file = listOf("../docs/protocol", "docs/protocol").map(::File).first { it.isDirectory }
        .resolve("qr-test-vectors.txt")

    @Test
    fun encoderMatchesTheSharedVectors() {
        if (System.getenv("QR_WRITE_VECTORS") == "1") write()
        val vectors = read()
        assertTrue(vectors.size >= 30)
        for (v in vectors) {
            val code = QrEncoder.encode(v.text, v.level)
            assertEquals("${v.text} ${v.level} version", v.version, code.version)
            assertEquals("${v.text} ${v.level} mask", v.mask, code.mask)
            assertEquals("${v.text} ${v.level} modules", v.rows, code.modules.toRows())
        }
    }

    @Test
    fun readerReadsEverySharedVector() {
        for ((i, v) in read().withIndex()) {
            assertEquals(v.text, QrDecoder.decodeModules(BitMatrix.fromRows(v.rows)))
            // Small enough to stay inside the frame at any angle.
            val px = minOf(6.0, 460.0 / 1.42 / (v.rows.size + 8))
            val frame = QrTestImages.frame(BitMatrix.fromRows(v.rows), Scene(modulePx = px, angleDegrees = (i * 37 % 360).toDouble(), noiseSigma = 4.0))
            assertEquals("image of ${v.text} ${v.level}", v.text, QrTestImages.decodeT(frame, 640, 480))
        }
    }

    private class Vector(val text: String, val level: QrLevel, val version: Int, val mask: Int, val rows: List<String>)

    private fun read(): List<Vector> = file.readLines(Charsets.UTF_8)
        .filter { it.isNotBlank() && !it.startsWith("#") }
        .map { line ->
            val parts = line.split('\t')
            Vector(unescape(parts[0]), QrLevel.valueOf(parts[1]), parts[2].toInt(), parts[3].toInt(), parts[4].split('/'))
        }

    private fun write() {
        val payloads = listOf(
            "HELLO WORLD", "01234567", "0", "A", "fastshare", "Grüße, 東京 · ok", "https://example.com/a?b=c&d=e",
            "fastshare://turbo?v=2&mode=recv&ssid=FastShare-7Q2K&psk=4f8b2c1e9d0a7b3c5e6f1a2b&host=192.168.137.1&port=45231" +
                "&sid=0123456789abcdef0123456789abcdef&fp=" + "ab".repeat(32) + "&name=DESKTOP-4KJ2",
            "fastshare://turbo?v=2&mode=send&ssid=wifi-direct&psk=wifi-direct-link&host=192.168.49.1&port=50123" +
                "&sid=fedcba9876543210fedcba9876543210&fp=" + "0f".repeat(32) + "&name=Living%20room%20PC",
            QrTestImages.text(60, 1), QrTestImages.text(150, 2), QrTestImages.text(330, 3),
        )
        val lines = mutableListOf(
            "# FastShare QR test vectors, shared by the Android and Windows tests.",
            "# text (\\t, \\n and \\\\ escaped) TAB level TAB version TAB mask TAB rows of modules (1 = dark) joined by /",
        )
        for (text in payloads) for (level in QrLevel.entries) {
            val code = QrEncoder.encode(text, level)
            lines.add(listOf(escape(text), level.name, code.version, code.mask, code.modules.toRows().joinToString("/")).joinToString("\t"))
        }
        file.writeText(lines.joinToString("\n", postfix = "\n"), Charsets.UTF_8)
    }

    private fun escape(s: String) = s.replace("\\", "\\\\").replace("\t", "\\t").replace("\n", "\\n")

    private fun unescape(s: String): String {
        val out = StringBuilder()
        var i = 0
        while (i < s.length) {
            if (s[i] == '\\' && i + 1 < s.length) {
                out.append(when (s[i + 1]) { 't' -> '\t'; 'n' -> '\n'; else -> s[i + 1] })
                i += 2
            } else {
                out.append(s[i++])
            }
        }
        return out.toString()
    }
}
