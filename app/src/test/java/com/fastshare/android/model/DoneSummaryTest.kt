package com.fastshare.android.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DoneSummaryTest {
    @Test
    fun aTimedTransferShowsItsAverageAndTime() {
        assertEquals("Average 42.5 MB/s · 3.2 s", DoneSummary.text(42.5, 3.2))
    }

    @Test
    fun aTransferUnderASecondHidesTheSpeed() {
        assertEquals("Under 1 s", DoneSummary.text(0.0, 0.0))
        assertEquals("Under 1 s", DoneSummary.text(12.0, 0.4))
        assertEquals("Under 1 s", DoneSummary.text(80.0, 0.99))
    }

    @Test
    fun aSpeedThatRoundsToNothingIsHidden() {
        assertEquals("1.5 s", DoneSummary.text(0.01, 1.5))
    }

    @Test
    fun theDoneViewSplitsTheSummaryIntoSpeedAndTime() {
        assertEquals(DoneSummary.Parts("42.5 MB/s", "3.2 s"), DoneSummary.parts("Average 42.5 MB/s · 3.2 s"))
        assertEquals(DoneSummary.Parts(null, "Under 1 s"), DoneSummary.parts("Under 1 s"))
        assertEquals(DoneSummary.Parts(null, "1.5 s"), DoneSummary.parts("1.5 s"))
        assertEquals(DoneSummary.Parts(null, "Under 1 s"), DoneSummary.parts(null))
    }

    @Test
    fun anOlderSummaryOfNothingIsReadAsUnderASecond() {
        val parts = DoneSummary.parts("Average 0.0 MB/s · 0.0 s")
        assertNull(parts.speed)
        assertEquals("Under 1 s", parts.time)
    }
}
