package com.fastshare.android.network

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class TrustedDeviceTextTest {
    @Test
    fun itsTextIsJustTheNameNeverTheLinkSecret() {
        // Logs and screen readers turn a paired device into text; that must never include its link secret or address.
        val device = TrustedDevice("a".repeat(64), "MS234", 0L, "192.168.0.100", 39771, "336b4767366b08987d8b1c236d39c0d5")
        assertEquals("MS234", device.toString())
        assertFalse("$device".contains("336b4767"))
    }
}
