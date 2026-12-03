package com.fastshare.android.qr

/**
 * Arithmetic in the finite field GF(2^8) used by QR codes: elements are bytes, addition is XOR,
 * multiplication is modulo the field polynomial x^8 + x^4 + x^3 + x^2 + 1 (0x11D), and 2 generates
 * every non-zero element.
 */
internal object Gf256 {
    private const val FIELD_POLY = 0x11D
    private val expTable = IntArray(512)
    private val logTable = IntArray(256)

    init {
        var value = 1
        for (power in 0 until 255) {
            expTable[power] = value
            logTable[value] = power
            value = value shl 1
            if (value and 0x100 != 0) value = value xor FIELD_POLY
        }
        // A doubled table lets mul() add two logs without reducing modulo 255.
        for (power in 255 until 512) expTable[power] = expTable[power - 255]
    }

    /** 2 raised to [power]; any integer power, negative ones included. */
    fun exp(power: Int): Int = expTable[Math.floorMod(power, 255)]

    fun log(value: Int): Int {
        require(value in 1..255) { "log of $value" }
        return logTable[value]
    }

    fun mul(a: Int, b: Int): Int = if (a == 0 || b == 0) 0 else expTable[logTable[a] + logTable[b]]

    fun div(a: Int, b: Int): Int {
        require(b != 0) { "division by zero" }
        return if (a == 0) 0 else expTable[logTable[a] - logTable[b] + 255]
    }

    fun inv(a: Int): Int {
        require(a != 0) { "zero has no inverse" }
        return expTable[255 - logTable[a]]
    }
}
