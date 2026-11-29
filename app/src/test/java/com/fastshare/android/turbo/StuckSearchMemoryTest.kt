package com.fastshare.android.turbo

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Resetting Wi-Fi Direct before a join costs about a second. Only a phone whose join search has really got stuck should pay it
 * up front; everyone else joins straight away and resets only if the search stalls.
 */
class StuckSearchMemoryTest {
    private var saved: String? = null
    private var system = "build-1"
    private fun memory() = StuckSearchMemory(read = { saved }, write = { saved = it }, systemBuild = system)

    @Test
    fun aPhoneThatNeverStalledDoesNotResetUpFront() {
        assertFalse(memory().resetFirst())
    }

    @Test
    fun afterAStallThisPhoneResetsUpFrontEvenAfterTheAppRestarts() {
        memory().noteStall()
        assertTrue(memory().resetFirst())
    }

    @Test
    fun aSystemUpdateForgetsTheStallBecauseTheNewSoftwareMayHaveFixedIt() {
        memory().noteStall()
        system = "build-2"
        assertFalse(memory().resetFirst())
    }
}
