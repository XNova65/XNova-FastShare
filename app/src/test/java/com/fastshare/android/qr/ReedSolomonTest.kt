package com.fastshare.android.qr

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class ReedSolomonTest {

    @Test
    fun fieldTablesFollowTheQrPolynomial() {
        // 2^8 = 256 reduced by 0x11D gives 29; 2^255 wraps back to 1.
        assertEquals(1, Gf256.exp(0))
        assertEquals(2, Gf256.exp(1))
        assertEquals(29, Gf256.exp(8))
        assertEquals(1, Gf256.exp(255))
        assertEquals(8, Gf256.log(29))
        for (a in 1..255) {
            assertEquals(1, Gf256.mul(a, Gf256.inv(a)))
            assertEquals(a, Gf256.div(Gf256.mul(a, 77), 77))
        }
        assertEquals(0, Gf256.mul(0, 200))
    }

    @Test
    fun errorCorrectionWordsMatchTheTutorialsHelloWorld1M() {
        val data = intArrayOf(32, 91, 11, 120, 209, 114, 220, 77, 67, 64, 236, 17, 236, 17, 236, 17)
        val ec = ReedSolomon.encode(data, 10)
        assertArrayEquals(intArrayOf(196, 35, 39, 119, 235, 215, 231, 226, 93, 23), ec)
    }

    @Test
    fun errorCorrectionWordsMatchTheTutorials5QBlocks() {
        val block1 = intArrayOf(67, 85, 70, 134, 87, 38, 85, 194, 119, 50, 6, 18, 6, 103, 38)
        assertArrayEquals(
            intArrayOf(213, 199, 11, 45, 115, 247, 241, 223, 229, 248, 154, 117, 154, 111, 86, 161, 111, 39),
            ReedSolomon.encode(block1, 18),
        )
        val block3 = intArrayOf(182, 230, 247, 119, 50, 7, 118, 134, 87, 38, 82, 6, 134, 151, 50, 7)
        assertArrayEquals(
            intArrayOf(148, 116, 177, 212, 76, 133, 75, 242, 238, 76, 195, 230, 189, 10, 108, 240, 192, 141),
            ReedSolomon.encode(block3, 18),
        )
    }

    @Test
    fun cleanCodewordPassesUntouched() {
        val word = codeword(Random(1), 20, 10)
        val copy = word.copyOf()
        assertTrue(ReedSolomon.correct(word, 10))
        assertArrayEquals(copy, word)
    }

    @Test
    fun correctsUpToHalfTheErrorWords() {
        val random = Random(7)
        for (ecLen in intArrayOf(7, 10, 16, 22, 30)) {
            repeat(60) {
                val original = codeword(random, random.nextInt(1, 60), ecLen)
                val damaged = original.copyOf()
                val errors = random.nextInt(0, ecLen / 2 + 1)
                damage(random, damaged, errors)
                assertTrue("ec=$ecLen errors=$errors", ReedSolomon.correct(damaged, ecLen))
                assertArrayEquals(original, damaged)
            }
        }
    }

    @Test
    fun refusesWhenThereAreTooManyErrors() {
        val random = Random(11)
        var refused = 0
        val trials = 300
        repeat(trials) {
            val ecLen = 16
            val original = codeword(random, 30, ecLen)
            val damaged = original.copyOf()
            damage(random, damaged, ecLen / 2 + 1 + random.nextInt(0, 6))
            val before = damaged.copyOf()
            if (!ReedSolomon.correct(damaged, ecLen)) {
                refused++
                assertArrayEquals("a refused word is left as it was", before, damaged)
            } else {
                // A miscorrection can only land on another valid codeword, never on the original.
                assertFalse(original.contentEquals(damaged))
            }
        }
        assertTrue("refused $refused of $trials", refused >= trials * 98 / 100)
    }

    @Test
    fun fixedOverLimitCasesAreRefused() {
        for (seed in 100..120) {
            val random = Random(seed)
            val word = codeword(random, 16, 10)
            damage(random, word, 6)
            assertFalse("seed $seed", ReedSolomon.correct(word, 10))
        }
    }

    private fun codeword(random: Random, dataLen: Int, ecLen: Int): IntArray {
        val data = IntArray(dataLen) { random.nextInt(256) }
        return data + ReedSolomon.encode(data, ecLen)
    }

    private fun damage(random: Random, word: IntArray, errors: Int) {
        val positions = word.indices.shuffled(random).take(errors)
        for (p in positions) word[p] = word[p] xor random.nextInt(1, 256)
    }
}
