package com.fastshare.android.network

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** "Receive from anyone for a while": a door the person opens on purpose, that closes by itself. Only matters while "Only my devices" is on. */
class ReceiveWindowTest {
    private var clock = 5_000_000L
    private val window = ReceiveWindow { clock }

    @Test
    fun itIsClosedUntilThePersonOpensIt() {
        assertFalse(window.isOpen)
        assertEquals(0L, window.remainingMillis)
    }

    @Test
    fun itClosesByItselfExactlyWhenTheTimeIsUp() {
        window.open(10)
        assertTrue(window.isOpen)
        clock += 10 * 60_000L - 1
        assertTrue("one millisecond before the end", window.isOpen)
        clock += 1
        assertFalse("the end", window.isOpen)
        assertEquals(0L, window.remainingMillis)
    }

    @Test
    fun theCountdownIsReadableForTheScreen() {
        window.open(2)
        clock += 30_000
        assertEquals(90_000L, window.remainingMillis)
        assertEquals(clock + 90_000L, window.openUntil)
    }

    @Test
    fun closeNowEndsItAtOnce() {
        window.open(30)
        window.close()
        assertFalse(window.isOpen)
        assertEquals(0L, window.openUntil)
    }

    @Test
    fun onlyTwoTenOrThirtyMinutesAreOffered() {
        window.open(7)
        assertEquals("anything else becomes the 10 minute default", 10 * 60_000L, window.remainingMillis)
        window.open(2); assertEquals(2 * 60_000L, window.remainingMillis)
        window.open(30); assertEquals(30 * 60_000L, window.remainingMillis)
    }

    @Test
    fun openingAgainStartsTheCountdownOver() {
        window.open(2)
        clock += 100_000
        window.open(2)
        assertEquals(2 * 60_000L, window.remainingMillis)
    }

    @Test
    fun strangersAreRefusedOnlyWhenOnlyMyDevicesIsOnAndTheWindowIsShut() {
        assertFalse("setting off: nothing changes, strangers are asked about", window.refusesStrangers(onlyMyDevices = false))
        assertTrue("setting on, window shut", window.refusesStrangers(onlyMyDevices = true))
        window.open(10)
        assertFalse("setting on, window open", window.refusesStrangers(onlyMyDevices = true))
        assertFalse("setting off, window open", window.refusesStrangers(onlyMyDevices = false))
        clock += 11 * 60_000L
        assertTrue("window over: shut again", window.refusesStrangers(onlyMyDevices = true))
    }
}
