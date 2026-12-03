package com.fastshare.android.qr

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class QrEncoderTest {

    @Test
    fun formatInformationMatchesTheTutorialExample() {
        // Level L, mask 4 -> 110011000101111.
        assertEquals(0b110011000101111, QrSpec.formatBits(QrLevel.L, 4))
        // All 32 format words are distinct and at least 7 bits apart from each other.
        val all = QrLevel.entries.flatMap { level -> (0..7).map { QrSpec.formatBits(level, it) } }
        for (i in all.indices) for (j in i + 1 until all.size) {
            assertTrue(Integer.bitCount(all[i] xor all[j]) >= 7)
        }
    }

    @Test
    fun versionInformationMatchesTheTutorialExample() {
        assertEquals(0b000111110010010100, QrSpec.versionBits(7))
    }

    @Test
    fun remainderBitsFollowTheStandard() {
        val expected = mapOf(1 to 0, 2 to 7, 6 to 7, 7 to 0, 13 to 0, 14 to 3, 20 to 3, 21 to 4, 27 to 4, 28 to 3, 34 to 3, 35 to 0, 40 to 0)
        for ((version, bits) in expected) assertEquals("version $version", bits, QrSpec.remainderBits(version))
    }

    @Test
    fun helloWorldDataCodewordsMatchTheTutorial() {
        assertArrayEquals(
            intArrayOf(32, 91, 11, 120, 209, 114, 220, 77, 67, 64, 236, 17, 236, 17, 236, 17),
            QrEncoder.dataCodewords("HELLO WORLD", 1, QrLevel.M),
        )
        assertArrayEquals(
            intArrayOf(32, 91, 11, 120, 209, 114, 220, 77, 67, 64, 236, 17, 236),
            QrEncoder.dataCodewords("HELLO WORLD", 1, QrLevel.Q),
        )
    }

    @Test
    fun blocksAreInterleavedLikeTheTutorials5QExample() {
        val data = intArrayOf(
            67, 85, 70, 134, 87, 38, 85, 194, 119, 50, 6, 18, 6, 103, 38,
            246, 246, 66, 7, 118, 134, 242, 7, 38, 86, 22, 198, 199, 146, 6,
            182, 230, 247, 119, 50, 7, 118, 134, 87, 38, 82, 6, 134, 151, 50, 7,
            70, 247, 118, 86, 194, 6, 151, 50, 224, 236, 17, 236, 17, 236, 17, 236,
        )
        val expected = intArrayOf(
            67, 246, 182, 70, 85, 246, 230, 247, 70, 66, 247, 118, 134, 7, 119, 86, 87, 118, 50, 194, 38, 134, 7, 6,
            85, 242, 118, 151, 194, 7, 134, 50, 119, 38, 87, 224, 50, 86, 38, 236, 6, 22, 82, 17, 18, 198, 6, 236,
            6, 199, 134, 17, 103, 146, 151, 236, 38, 6, 50, 17, 7, 236,
            213, 87, 148, 140, 199, 204, 116, 100, 11, 96, 177, 250, 45, 60, 212, 247, 115, 202, 76, 108, 247, 182,
            133, 131, 241, 124, 75, 37, 223, 157, 242, 104, 229, 200, 238, 253, 248, 134, 76, 113, 154, 27, 195, 111,
            117, 129, 230, 235, 154, 209, 189, 197, 111, 17, 10, 83, 86, 163, 108, 6, 161, 163, 240, 205, 111, 120,
            192, 89, 39, 133, 141, 74,
        )
        assertArrayEquals(expected, QrEncoder.finalMessage(data, 5, QrLevel.Q))
    }

    @Test
    fun helloWorld1QMatchesTheTutorialsFinishedCode() {
        // The finished 1-Q "HELLO WORLD" symbol from the tutorial (mask 6), module by module.
        val expected = listOf(
            "111111100001001111111",
            "100000101100101000001",
            "101110100101101011101",
            "101110101111101011101",
            "101110101101001011101",
            "100000100100101000001",
            "111111101010101111111",
            "000000001101100000000",
            "010111101100111011010",
            "101111010000111101110",
            "001010110001001100000",
            "101101000101100011000",
            "110111111110111011111",
            "000000001000100101000",
            "111111100110011001111",
            "100000101010010010111",
            "101110101101001000111",
            "101110101011100010100",
            "101110100100001000011",
            "100000101110011100110",
            "111111100101000000010",
        )
        val code = QrEncoder.encode("HELLO WORLD", QrLevel.Q, mask = 6)
        assertEquals(1, code.version)
        assertEquals(expected, code.modules.toRows())
    }

    @Test
    fun maskChoiceHasTheLowestPenalty() {
        for (text in listOf("HELLO WORLD", "fastshare://turbo?v=2", "01234567")) {
            val chosen = QrEncoder.encode(text, QrLevel.M)
            for (mask in 0..7) {
                val other = QrEncoder.encode(text, QrLevel.M, mask = mask)
                assertTrue("$text mask $mask", QrEncoder.penalty(chosen.modules) <= QrEncoder.penalty(other.modules))
            }
        }
    }

    @Test
    fun picksTheSmallestVersionThatFits() {
        // Byte mode, level M: version 9 holds 180 bytes, version 10 (16-bit count) holds 213.
        assertEquals(9, QrEncoder.encode("a".repeat(180), QrLevel.M).version)
        assertEquals(10, QrEncoder.encode("a".repeat(181), QrLevel.M).version)
        assertEquals(10, QrEncoder.encode("a".repeat(213), QrLevel.M).version)
        assertEquals(11, QrEncoder.encode("a".repeat(214), QrLevel.M).version)
        assertEquals(1, QrEncoder.encode("01234567", QrLevel.H).version)
        assertEquals(40, QrEncoder.encode("a".repeat(2331), QrLevel.M).version)
    }

    @Test(expected = IllegalArgumentException::class)
    fun refusesTextThatDoesNotFit() {
        QrEncoder.encode("a".repeat(100), QrLevel.H, maxVersion = 3)
    }

    @Test
    fun functionPatternsAreInPlace() {
        val code = QrEncoder.encode("a".repeat(150), QrLevel.L)
        val m = code.modules
        val n = m.width
        assertEquals(QrSpec.size(code.version), n)
        // Finder corners and centres, timing, dark module.
        for ((cx, cy) in listOf(3 to 3, n - 4 to 3, 3 to n - 4)) {
            assertTrue(m[cx, cy])
            assertTrue(m[cx - 3, cy - 3])
            assertTrue(!m[cx - 2, cy - 2])
        }
        for (i in 8 until n - 8) {
            assertEquals(i % 2 == 0, m[i, 6])
            assertEquals(i % 2 == 0, m[6, i])
        }
        assertTrue(m[8, n - 8])
        // Version information blocks of version 7 and up.
        if (code.version >= 7) {
            val bits = QrSpec.versionBits(code.version)
            for (bit in 0 until 18) {
                val (x1, y1) = QrSpec.versionPositionBottomLeft(bit, n)
                val (x2, y2) = QrSpec.versionPositionTopRight(bit, n)
                assertEquals((bits shr bit) and 1 == 1, m[x1, y1])
                assertEquals((bits shr bit) and 1 == 1, m[x2, y2])
            }
        }
    }
}
