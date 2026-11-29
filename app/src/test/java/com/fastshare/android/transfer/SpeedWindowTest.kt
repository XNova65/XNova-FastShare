package com.fastshare.android.transfer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The speed on screen must be what the file is really doing, not the size of the last burst. */
class SpeedWindowTest {
    private val ms = 1_000_000L
    private val mb = 1_000_000L

    @Test fun burstsDoNotShowAsASpeedTheLinkNeverHad() {
        // 40 MB/s in truth, but chunks come out in clumps: 16 MB in one 200 ms step, then three steps of nothing.
        val speed = SpeedWindow(startBytes = 0, startNanos = 0)
        var total = 0L
        val shown = (1..50).map { step ->
            if (step % 2 == 0) total += 16 * mb
            speed.rate(total, step * 200 * ms)
        }
        val settled = shown.drop(15)
        assertTrue("shown ${settled.map { it / mb }}", settled.all { it in 32 * mb..48 * mb })
    }

    @Test fun theFirstReadingUsesWhatIsKnownSoFar() {
        val speed = SpeedWindow(startBytes = 500 * mb, startNanos = 1_000 * ms)
        assertEquals(30 * mb, speed.rate(506 * mb, 1_200 * ms))
    }

    @Test fun aStallBringsTheSpeedDownToZero() {
        val speed = SpeedWindow(startBytes = 0, startNanos = 0)
        (1..10).forEach { speed.rate(it * 8 * mb, it * 200 * ms) }
        var shown = -1L
        (11..30).forEach { shown = speed.rate(80 * mb, it * 200 * ms) }
        assertEquals(0L, shown)
    }

    @Test fun noTimePassedIsNotADivisionByZero() {
        assertEquals(0L, SpeedWindow(startBytes = 0, startNanos = 5).rate(10, 5))
    }
}
