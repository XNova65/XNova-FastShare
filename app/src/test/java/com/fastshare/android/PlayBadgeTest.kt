package com.fastshare.android

import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Test

class PlayBadgeTest {
    @Test fun theBadgeKeepsOneProportionOnEveryPicture() {
        assertEquals("too small to carry one", 0.dp, playBadgeSize(38.dp))
        assertEquals(15.2.dp.value, playBadgeSize(40.dp).value, 0.01f)
        assertEquals(21.28.dp.value, playBadgeSize(56.dp).value, 0.01f)
        assertEquals("never bigger than 52 dp", 52.dp, playBadgeSize(220.dp))
    }
}
