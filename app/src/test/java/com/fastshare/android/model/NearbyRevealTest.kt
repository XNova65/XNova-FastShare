package com.fastshare.android.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NearbyRevealTest {
    private fun run(steps: List<Pair<Boolean, Boolean>>): List<Boolean> {
        var memory = NearbyReveal.Memory()
        return steps.map { (files, devices) ->
            val (next, reveal) = NearbyReveal.next(memory, files, devices)
            memory = next
            reveal
        }
    }

    @Test
    fun nothingChosenNeverScrolls() {
        assertEquals(listOf(false, false, false), run(listOf(false to false, false to true, false to true)))
    }

    @Test
    fun choosingFilesScrollsOnce() {
        assertEquals(listOf(false, true, false, false), run(listOf(false to true, true to true, true to true, true to true)))
    }

    @Test
    fun devicesAppearingWhileChosenScrollsOnceMore() {
        assertEquals(listOf(true, false, true, false, false), run(listOf(true to false, true to false, true to true, true to true, true to false)))
    }

    @Test
    fun devicesGoingAndComingBackDoNotScrollAgain() {
        assertEquals(listOf(true, false, false), run(listOf(true to true, true to false, true to true)))
    }

    @Test
    fun aNewSelectionScrollsAgain() {
        assertEquals(listOf(true, false, true), run(listOf(true to true, false to true, true to true)))
    }

    @Test
    fun clearingForgetsTheSelection() {
        val (memory, reveal) = NearbyReveal.next(NearbyReveal.Memory(chosen = true, shownDevices = true), filesChosen = false, devicesShown = true)
        assertFalse(reveal)
        assertEquals(NearbyReveal.Memory(), memory)
        assertTrue(NearbyReveal.next(memory, filesChosen = true, devicesShown = false).second)
    }
}
