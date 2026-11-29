package com.fastshare.android.network

import org.junit.Assert.assertEquals
import org.junit.Test

class PairingTest {
    /** The Windows tests check the same values, so both apps always show the same code. */
    @Test
    fun codeAndCommitMatchSharedVector() {
        assertEquals("620593", Pairing.code("a".repeat(64), "b".repeat(64), "c".repeat(64), "d".repeat(64)))
        assertEquals("e6cfb2648e9055596a86a63227f65ac1355c9ab59ff7f6d20989eea76e6c28a0", Pairing.commit("c".repeat(64)))
    }

    /** Matches the Windows test, so both apps derive the same direct-link network and Bluetooth codes. */
    @Test
    fun linkKeysMatchSharedVector() {
        val keys = com.fastshare.android.turbo.LinkKeys
        val secret = keys.secret("a".repeat(64), "b".repeat(64), "c".repeat(64), "d".repeat(64))
        assertEquals("ed3c5143c2248c10de387c6cad2ea18b167839e7a2cd764b138905381a9cdf78", secret)
        assertEquals("DIRECT-1C-FastShare-2E41", keys.ssid(secret))
        assertEquals("65f0b468c895527999bab4b2", keys.passphrase(secret))
        assertEquals("fddc1607bceaf4a3e526015ba43d71ea", keys.sessionId(secret))
        assertEquals("00295f73c5ee0377", keys.token(secret, 1, 5_000_000).joinToString("") { "%02x".format(it) })
    }
}
