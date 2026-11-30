package com.fastshare.android.model

import org.junit.Assert.assertEquals
import org.junit.Test

class SizesTest {
    @Test
    fun usesTheSameMegabyteAsTheSpeed() {
        // 1,048,576,000 bytes: Windows calls it "1000 MB", but at 79 MB/s it takes 13.3 s, so it is 1.05 GB here.
        assertEquals("1.05 GB", Sizes.format(1_048_576_000))
        assertEquals("125.8 MB", Sizes.format(120L * 1024 * 1024))
        assertEquals("999 B", Sizes.format(999))
        assertEquals("1.5 KB", Sizes.format(1_500))
        assertEquals("12.3 GB", Sizes.format(12_300_000_000))
    }

    @Test
    fun averageIsSizeOverTime() {
        // A fresh 1.05 GB transfer that took 13.3 s: anyone can check 1048.6 MB / 13.3 s = 78.8 MB/s.
        assertEquals(78.8, Sizes.averageMegabytesPerSecond(totalBytes = 1_048_576_000, movedBytes = 1_040_000_000, seconds = 13.3), 0.05)
    }

    @Test
    fun aResumedTransferCountsOnlyWhatMoved() {
        // Half was already there: only the half that moved counts, or the speed would look twice as fast.
        assertEquals(39.4, Sizes.averageMegabytesPerSecond(totalBytes = 1_048_576_000, movedBytes = 524_288_000, seconds = 13.3), 0.05)
    }
}
