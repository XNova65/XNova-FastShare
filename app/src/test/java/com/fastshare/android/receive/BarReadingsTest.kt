package com.fastshare.android.receive

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BarReadingsTest {
    @Test
    fun aMeasuredSpeedIsShownInMegabytesPerSecond() {
        assertEquals("48.3 MB/s", BarReadings.speed(48_300_000))
    }

    @Test
    fun noSpeedIsShownWhenItWasNeverMeasured() {
        // Photos that arrived in 18 ms: no rate was ever measured, so no made-up "0.1 MB/s".
        assertNull(BarReadings.speed(0))
        assertNull(BarReadings.speed(-1))
    }

    @Test
    fun aFullBarPushesTheWavesCrestPastTheRightEnd() {
        val width = 1000f; val amp = 11f; val stroke = 4f
        val front = BarReadings.front(1f, width, amp, stroke)
        // The crest swings amp either side of the front and is drawn stroke wide: none of it may be inside.
        assertTrue(front - amp - stroke / 2 >= width)
    }

    @Test
    fun aPartFilledBarStillFollowsTheBytes() {
        val front = BarReadings.front(0.5f, 1000f, 11f, 4f)
        assertTrue(front in 490f..520f)
        assertEquals(0f, BarReadings.front(0f, 1000f, 11f, 4f), 0.001f)
    }
}
