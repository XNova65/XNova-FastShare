package com.fastshare.android.network

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ReceiveTileTest {
    private val open = ReceiveChoice.entries - ReceiveChoice.OnlyMyDevices

    @Test fun aTapWhileClosedOpensWithTheLastOpenChoice() {
        open.forEach { assertEquals(it, ReceiveTile.afterTap(ReceiveChoice.OnlyMyDevices, lastOpen = it)) }
    }

    @Test fun aTapWhileOpenGoesBackToOnlyMyDevicesWhateverTheLastChoice() {
        open.forEach { current ->
            open.forEach { assertEquals(ReceiveChoice.OnlyMyDevices, ReceiveTile.afterTap(current, lastOpen = it)) }
        }
    }

    @Test fun theFirstTimeItOpensForTenMinutes() {
        assertEquals(ReceiveChoice.TenMinutes, ReceiveTile.lastOpen(null))
    }

    @Test fun everyOpenChoiceIsRememberedByItsName() {
        open.forEach { assertEquals(it, ReceiveTile.lastOpen(it.name)) }
    }

    @Test fun aSavedChoiceThatIsNotAnOpenOneCountsAsTheFirstTime() {
        listOf("OnlyMyDevices", "", "Sometimes").forEach { assertEquals(ReceiveChoice.TenMinutes, ReceiveTile.lastOpen(it)) }
    }

    @Test fun itIsLitOnlyWhileOpen() {
        assertFalse(ReceiveTile.isOpen(ReceiveChoice.OnlyMyDevices))
        open.forEach { assertTrue(it.name, ReceiveTile.isOpen(it)) }
    }

    @Test fun theSubtitleSaysWhoMaySend() {
        assertEquals("Only my devices", ReceiveTile.subtitle(ReceiveChoice.OnlyMyDevices, "0:00"))
        assertEquals("Anyone · always", ReceiveTile.subtitle(ReceiveChoice.Always, "0:00"))
        listOf(ReceiveChoice.TwoMinutes, ReceiveChoice.TenMinutes, ReceiveChoice.ThirtyMinutes).forEach {
            assertEquals("Anyone · 9:42 left", ReceiveTile.subtitle(it, "9:42"))
        }
    }
}
