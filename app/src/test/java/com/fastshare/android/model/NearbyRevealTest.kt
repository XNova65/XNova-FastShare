package com.fastshare.android.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NearbyRevealTest {
    private data class Step(val files: Boolean, val devices: Boolean, val may: Boolean = true)

    private fun run(steps: List<Step>, start: NearbyReveal.Memory = NearbyReveal.Memory()): List<Boolean> {
        var memory = start
        return steps.map { s ->
            val (next, reveal) = NearbyReveal.next(memory, s.files, s.devices, s.may)
            memory = next
            reveal
        }
    }

    @Test
    fun nothingChosenNeverScrolls() {
        assertEquals(listOf(false, false, false), run(listOf(Step(false, false), Step(false, true), Step(false, true))))
    }

    @Test
    fun choosingFilesScrollsOnce() {
        assertEquals(listOf(false, true, false, false), run(listOf(Step(false, true), Step(true, true), Step(true, true), Step(true, true))))
    }

    @Test
    fun devicesAppearingWhileChosenScrollsOnceMore() {
        assertEquals(listOf(true, false, true, false, false),
            run(listOf(Step(true, false), Step(true, false), Step(true, true), Step(true, true), Step(true, false))))
    }

    @Test
    fun devicesGoingAndComingBackDoNotScrollAgain() {
        assertEquals(listOf(true, false, false), run(listOf(Step(true, true), Step(true, false), Step(true, true))))
    }

    @Test
    fun aNewSelectionScrollsAgain() {
        assertEquals(listOf(true, false, true), run(listOf(Step(true, true), Step(false, true), Step(true, true))))
    }

    @Test
    fun clearingForgetsTheSelection() {
        val (memory, reveal) = NearbyReveal.next(NearbyReveal.Memory(chosen = true, shownDevices = true, userScrolled = true), filesChosen = false, devicesShown = true, mayScroll = true)
        assertFalse(reveal)
        assertEquals(NearbyReveal.Memory(), memory)
        assertTrue(NearbyReveal.next(memory, filesChosen = true, devicesShown = false, mayScroll = true).second)
    }

    @Test
    fun busySendOrDoneViewNeverScrollsButRemembersWhatItSaw() {
        // Files chosen and devices seen while sending: nothing now, and nothing later for the same selection.
        assertEquals(listOf(false, false, false), run(listOf(Step(true, true, may = false), Step(true, true, may = false), Step(true, true))))
        // Devices appearing during the send are recorded too.
        assertEquals(listOf(true, false, false), run(listOf(Step(true, false), Step(true, true, may = false), Step(true, true))))
    }

    @Test
    fun aRememberedSelectionAfterLeavingTheTabDoesNotScroll() {
        var memory = NearbyReveal.Memory()
        memory = NearbyReveal.next(memory, filesChosen = true, devicesShown = true, mayScroll = true).first
        // The tab is left and rebuilt (or the screen rotates): the memory comes back from its saved form.
        val restored = NearbyReveal.restore(NearbyReveal.save(memory))
        assertEquals(memory, restored)
        assertFalse(NearbyReveal.next(restored, filesChosen = true, devicesShown = true, mayScroll = true).second)
    }

    @Test
    fun aDragDuringTheSelectionStopsLaterScrolls() {
        var memory = NearbyReveal.next(NearbyReveal.Memory(), filesChosen = true, devicesShown = false, mayScroll = true).first
        memory = NearbyReveal.dragged(memory)
        assertTrue(memory.userScrolled)
        assertFalse(NearbyReveal.next(memory, filesChosen = true, devicesShown = true, mayScroll = true).second)
        assertFalse(NearbyReveal.mayStillScroll(memory))
        // A new selection starts fresh.
        memory = NearbyReveal.next(memory, filesChosen = false, devicesShown = true, mayScroll = true).first
        assertTrue(NearbyReveal.next(memory, filesChosen = true, devicesShown = true, mayScroll = true).second)
    }

    @Test
    fun dragsWithNothingChosenAreNotRemembered() {
        assertEquals(NearbyReveal.Memory(), NearbyReveal.dragged(NearbyReveal.Memory()))
    }

    @Test
    fun theRowAndTheBarRoomFitWhenThereIsSpace() {
        assertEquals(300f, NearbyReveal.revealHeight(row = 250f, room = 50f, viewport = 1000f, keepAbove = 100f), 0f)
    }

    @Test
    fun aRowTooTallForTheScreenKeepsItsTopAndTheHeaderInView() {
        // The asked height ends at the bottom of the screen, so the row's top lands keepAbove below the top.
        assertEquals(500f, NearbyReveal.revealHeight(row = 520f, room = 100f, viewport = 600f, keepAbove = 100f), 0f)
        // Never less than the row's first pixel.
        assertEquals(1f, NearbyReveal.revealHeight(row = 520f, room = 100f, viewport = 50f, keepAbove = 100f), 0f)
    }

    @Test
    fun anUnknownViewportAsksForTheWholeRow() {
        assertEquals(300f, NearbyReveal.revealHeight(row = 250f, room = 50f, viewport = 0f, keepAbove = 100f), 0f)
    }
}
