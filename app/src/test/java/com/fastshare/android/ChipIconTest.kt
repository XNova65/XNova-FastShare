package com.fastshare.android

import androidx.compose.ui.graphics.Color
import com.fastshare.android.network.ReceiveChoice
import org.junit.Assert.assertEquals
import org.junit.Test

class ChipIconTest {
    @Test
    fun anOpenWindowShowsTheStopwatchWhateverTheChoice() {
        for (choice in ReceiveChoice.values()) assertEquals(ChipIcon.Timer, chipIconFor(windowOpen = true, choice = choice))
    }

    @Test
    fun alwaysOpenShowsTheWaves() {
        assertEquals(ChipIcon.Anyone, chipIconFor(windowOpen = false, choice = ReceiveChoice.Always))
    }

    @Test
    fun everythingElseShowsTheLock() {
        assertEquals(ChipIcon.MyDevices, chipIconFor(windowOpen = false, choice = ReceiveChoice.OnlyMyDevices))
        assertEquals(ChipIcon.MyDevices, chipIconFor(windowOpen = false, choice = ReceiveChoice.TenMinutes))
    }

    @Test
    fun whiteIconsAreSoftenedAndAmberStaysSolid() {
        assertEquals(Color.White.copy(alpha = 0.9f), chipGlyphColor(Color.White))
        assertEquals(ChipAmber, chipGlyphColor(ChipAmber))
        assertEquals(Color(0xFFF5A524), ChipAmber)
    }
}
