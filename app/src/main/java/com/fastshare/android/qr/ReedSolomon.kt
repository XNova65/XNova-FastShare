package com.fastshare.android.qr

/**
 * Reed-Solomon coding over GF(256) as QR codes use it: the generator polynomial has the roots
 * 2^0, 2^1, ... 2^(ecLen-1), and a codeword is the data followed by its error correction words,
 * first word = highest power of x.
 *
 * Decoding follows the textbook route: syndromes, Berlekamp-Massey for the error locator,
 * a root search over every position, then Forney's formula for the error values.
 */
internal object ReedSolomon {
    private val generators = HashMap<Int, IntArray>()

    /** Generator polynomial of degree [ecLen], highest power first (leading 1 included). */
    fun generator(ecLen: Int): IntArray = synchronized(generators) {
        generators.getOrPut(ecLen) {
            var poly = intArrayOf(1)
            for (i in 0 until ecLen) {
                // Multiply by (x - 2^i); minus is plus in this field.
                val next = IntArray(poly.size + 1)
                val root = Gf256.exp(i)
                for (j in poly.indices) {
                    next[j] = next[j] xor poly[j]
                    next[j + 1] = next[j + 1] xor Gf256.mul(poly[j], root)
                }
                poly = next
            }
            poly
        }
    }

    /** The [ecLen] error correction words for [data] (each 0..255). */
    fun encode(data: IntArray, ecLen: Int): IntArray {
        val gen = generator(ecLen)
        // Remainder of data(x) * x^ecLen divided by gen(x), by long division.
        val rest = IntArray(ecLen)
        for (word in data) {
            val factor = word xor rest[0]
            System.arraycopy(rest, 1, rest, 0, ecLen - 1)
            rest[ecLen - 1] = 0
            if (factor != 0) {
                for (i in 0 until ecLen) rest[i] = rest[i] xor Gf256.mul(gen[i + 1], factor)
            }
        }
        return rest
    }

    /**
     * Corrects [codeword] (data then [ecLen] error correction words) in place.
     * Returns false, leaving the array as it was, when the errors are more than the code can fix.
     */
    fun correct(codeword: IntArray, ecLen: Int, maxErrors: Int = ecLen / 2): Boolean {
        val n = codeword.size
        val syndromes = syndromes(codeword, ecLen)
        if (syndromes.all { it == 0 }) return true

        val locator = berlekampMassey(syndromes)
        val errorCount = locator.size - 1
        if (errorCount == 0 || errorCount * 2 > ecLen || errorCount > maxErrors) return false

        // Positions whose inverse locator value is a root of the locator polynomial.
        val powers = IntArray(errorCount)
        var found = 0
        for (power in 0 until n) {
            if (evaluateLowFirst(locator, Gf256.exp(-power)) == 0) {
                if (found == errorCount) return false
                powers[found++] = power
            }
        }
        if (found != errorCount) return false

        // Error evaluator: S(x) * locator(x) mod x^ecLen, lowest power first.
        val evaluator = IntArray(ecLen)
        for (i in 0 until ecLen) {
            var sum = 0
            for (j in 0..minOf(i, errorCount)) sum = sum xor Gf256.mul(locator[j], syndromes[i - j])
            evaluator[i] = sum
        }
        // Formal derivative of the locator: only odd powers survive in characteristic 2.
        val derivative = IntArray(maxOf(1, errorCount))
        for (i in 1..errorCount) if (i % 2 == 1) derivative[i - 1] = locator[i]

        val fixed = codeword.copyOf()
        for (k in 0 until errorCount) {
            val x = Gf256.exp(powers[k])
            val xInverse = Gf256.inv(x)
            val denominator = evaluateLowFirst(derivative, xInverse)
            if (denominator == 0) return false
            val magnitude = Gf256.mul(x, Gf256.div(evaluateLowFirst(evaluator, xInverse), denominator))
            val index = n - 1 - powers[k]
            fixed[index] = fixed[index] xor magnitude
        }
        if (syndromes(fixed, ecLen).any { it != 0 }) return false
        System.arraycopy(fixed, 0, codeword, 0, n)
        return true
    }

    private fun syndromes(codeword: IntArray, ecLen: Int): IntArray = IntArray(ecLen) { j ->
        val point = Gf256.exp(j)
        var sum = 0
        for (word in codeword) sum = Gf256.mul(sum, point) xor word
        sum
    }

    /** Shortest linear feedback register that produces the syndromes; result lowest power first. */
    private fun berlekampMassey(syndromes: IntArray): IntArray {
        var current = IntArray(syndromes.size + 1).also { it[0] = 1 }
        var previous = current.copyOf()
        var length = 0
        var shift = 1
        var previousDiscrepancy = 1
        for (step in syndromes.indices) {
            var discrepancy = syndromes[step]
            for (i in 1..length) discrepancy = discrepancy xor Gf256.mul(current[i], syndromes[step - i])
            if (discrepancy == 0) {
                shift++
                continue
            }
            val scale = Gf256.div(discrepancy, previousDiscrepancy)
            val updated = current.copyOf()
            for (i in 0 until previous.size - shift) {
                updated[i + shift] = updated[i + shift] xor Gf256.mul(scale, previous[i])
            }
            if (2 * length <= step) {
                previous = current
                length = step + 1 - length
                previousDiscrepancy = discrepancy
                shift = 1
            } else {
                shift++
            }
            current = updated
        }
        return current.copyOf(length + 1)
    }

    private fun evaluateLowFirst(poly: IntArray, x: Int): Int {
        var sum = 0
        for (i in poly.indices.reversed()) sum = Gf256.mul(sum, x) xor poly[i]
        return sum
    }
}
