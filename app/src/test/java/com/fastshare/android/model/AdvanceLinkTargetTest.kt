package com.fastshare.android.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * The link prepared before anyone taps Send is a link with a PC. Asking a phone for one makes that phone open a Wi-Fi Direct
 * group of its own, and a phone that owns a group cannot join anyone else's: its next send then falls back to the router.
 */
class AdvanceLinkTargetTest {
    private fun device(fingerprint: String, name: String, platform: String? = null) =
        NearbyReceiver("id-$fingerprint", name, "192.168.0.9", 1, "session", fingerprint, platform)

    private val redmi = device("aa", "Redmi 9 Power", platform = "android")
    private val galaxy = device("bb", "SM-M356B")
    private val pc = device("cc", "MS234")
    private val paired = setOf("aa", "bb", "cc")

    @Test
    fun aPairedPhoneIsNeverLinkedInAdvance() {
        assertNull(AdvanceLink.target(listOf(redmi), paired))
        assertNull(AdvanceLink.target(listOf(galaxy), paired))
    }

    @Test
    fun aPhoneAskedForByNameIsRefusedToo() {
        assertNull(AdvanceLink.target(listOf(redmi, pc), paired, wanted = redmi))
    }

    @Test
    fun thePairedPcIsChosenEvenWhenAPhoneIsListedFirst() {
        assertEquals(pc, AdvanceLink.target(listOf(redmi, galaxy, pc), paired))
    }

    @Test
    fun theAskedForPcIsUsed() {
        val other = device("dd", "Office PC")
        assertEquals(other, AdvanceLink.target(listOf(pc), paired + "dd", wanted = other))
    }

    @Test
    fun anUnpairedPcIsNotLinkedInAdvance() {
        assertNull(AdvanceLink.target(listOf(pc), setOf("aa")))
    }
}
