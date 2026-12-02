package com.fastshare.android.network

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The five ways to answer "who can send to me": only my devices, anyone for 2, 10 or 30 minutes, or anyone until switched off. */
class ReceiveChoiceTest {
    private var clock = 5_000_000L
    private val window = ReceiveWindow { clock }
    private var onlyMyDevices = false
    private val setOnlyMyDevices: (Boolean) -> Unit = { onlyMyDevices = it }

    @Test
    fun Always_turnsOffOnlyMyDevices_andClosesWindow() {
        onlyMyDevices = true
        window.open(10)
        ReceiveChoice.Always.apply(window, setOnlyMyDevices)
        assertFalse(onlyMyDevices)
        assertFalse(window.isOpen)
        assertFalse("anyone is asked about, never turned away", window.refusesStrangers(onlyMyDevices))
    }

    @Test
    fun Minutes_keepOnlyMyDevices_andOpenWindow() {
        listOf(ReceiveChoice.TwoMinutes to 2, ReceiveChoice.TenMinutes to 10, ReceiveChoice.ThirtyMinutes to 30).forEach { (choice, minutes) ->
            onlyMyDevices = false
            window.close()
            choice.apply(window, setOnlyMyDevices)
            assertTrue("$choice keeps only my devices on", onlyMyDevices)
            assertTrue("$choice opens the window", window.isOpen)
            assertEquals(minutes * 60_000L, window.remainingMillis)
            assertFalse(window.refusesStrangers(onlyMyDevices))
            clock += minutes * 60_000L
            assertTrue("$choice closes by itself", window.refusesStrangers(onlyMyDevices))
        }
    }

    @Test
    fun OnlyMyDevices_turnsItOn_andClosesWindow() {
        onlyMyDevices = false
        window.open(30)
        ReceiveChoice.OnlyMyDevices.apply(window, setOnlyMyDevices)
        assertTrue(onlyMyDevices)
        assertFalse(window.isOpen)
        assertTrue(window.refusesStrangers(onlyMyDevices))
    }

    @Test
    fun current_isAlways_whenOnlyMyDevicesOff() {
        assertEquals(ReceiveChoice.Always, ReceiveChoice.current(onlyMyDevices = false, window = window))
        window.open(2)
        assertEquals("an old window does not change that", ReceiveChoice.Always, ReceiveChoice.current(onlyMyDevices = false, window = window))
    }

    @Test
    fun current_followsTheWindow_whenOnlyMyDevicesOn() {
        assertEquals(ReceiveChoice.OnlyMyDevices, ReceiveChoice.current(onlyMyDevices = true, window = window))
        window.open(2); assertEquals(ReceiveChoice.TwoMinutes, ReceiveChoice.current(true, window))
        window.open(10); assertEquals(ReceiveChoice.TenMinutes, ReceiveChoice.current(true, window))
        window.open(30); assertEquals(ReceiveChoice.ThirtyMinutes, ReceiveChoice.current(true, window))
        clock += 31 * 60_000L
        assertEquals("window over", ReceiveChoice.OnlyMyDevices, ReceiveChoice.current(true, window))
    }

    @Test
    fun pickingEachChoiceThenReadingItBack_givesTheSameChoice() {
        ReceiveChoice.values().forEach { choice ->
            choice.apply(window, setOnlyMyDevices)
            assertEquals(choice, ReceiveChoice.current(onlyMyDevices, window))
        }
    }
}
