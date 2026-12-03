package com.fastshare.android.transfer

import com.fastshare.android.model.AddedFilesCopy
import com.fastshare.android.transfer.AddedFiles.Next
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Files added to a running send go next, to the same devices, and never change what is already being sent. */
class AddedFilesTest {
    private val added = AddedFiles<String, String> { it.lowercase() }

    @Test
    fun filesAddedWhileSendingAreQueuedAndHandedOverOnceInOrder() {
        added.begin(listOf("a"), listOf("pc"))
        assertTrue(added.add(listOf("c", "b")))
        assertTrue(added.add(listOf("d")))
        assertEquals(3, added.waiting)
        assertEquals(Next.FollowUp(listOf("c", "b", "d"), listOf("pc")), added.finish(listOf("pc"), stopped = false))
        assertEquals(0, added.waiting)
        assertEquals(Next.Ended(emptyList<String>()), added.finish(listOf("pc"), stopped = false))
        assertNull(added.finish(listOf("pc"), stopped = false))
    }

    @Test
    fun aFileAlreadyInTheSendOrTheQueueIsIgnored() {
        added.begin(listOf("a", "b"), listOf("pc"))
        assertTrue(added.add(listOf("A", "c", "C", "c")))
        assertTrue(added.add(listOf("c", "b")))
        assertEquals(1, added.waiting)
        assertEquals(Next.FollowUp(listOf("c"), listOf("pc")), added.finish(listOf("pc"), stopped = false))
    }

    @Test
    fun filesAddedDuringTheFollowUpGoAfterIt() {
        added.begin(listOf("a"), listOf("pc"))
        added.add(listOf("b"))
        added.finish(listOf("pc"), stopped = false)
        added.add(listOf("b", "c"))
        assertEquals(Next.FollowUp(listOf("c"), listOf("pc")), added.finish(listOf("pc"), stopped = false))
    }

    @Test
    fun withNothingRunningItIsANormalSelection() {
        assertNull(added.waiting)
        assertFalse(added.add(listOf("a")))
        added.begin(listOf("a"), listOf("pc"))
        assertEquals(Next.Ended(emptyList<String>()), added.finish(listOf("pc"), stopped = false))
        assertFalse(added.add(listOf("b")))
        assertNull(added.waiting)
    }

    @Test
    fun aFailedSendKeepsEverythingChosenAndSendsNothingByItself() {
        added.begin(listOf("a"), listOf("pc"))
        added.add(listOf("b"))
        assertEquals(Next.Ended(listOf("a", "b")), added.finish(emptyList(), stopped = false))
        assertNull(added.waiting)
    }

    @Test
    fun stopKeepsTheQueueChosen() {
        added.begin(listOf("a"), listOf("pc"))
        added.add(listOf("b"))
        assertEquals(Next.Ended(listOf("a", "b")), added.finish(emptyList(), stopped = true))
        // Stop pressed just as the send ended well: what arrived is done, the rest stays chosen.
        added.begin(listOf("a"), listOf("pc"))
        added.add(listOf("b"))
        assertEquals(Next.Ended(listOf("b")), added.finish(listOf("pc"), stopped = true))
    }

    @Test
    fun aFailedFollowUpKeepsOnlyWhatDidNotArrive() {
        added.begin(listOf("a"), listOf("pc"))
        added.add(listOf("b"))
        added.finish(listOf("pc"), stopped = false)
        added.add(listOf("c"))
        assertEquals(Next.Ended(listOf("b", "c")), added.finish(emptyList(), stopped = false))
    }

    @Test
    fun theFollowUpGoesOnlyToTheDevicesThatAreDone() {
        added.begin(listOf("a"), listOf("pc", "pixel", "dell"))
        added.add(listOf("b"))
        assertEquals(Next.FollowUp(listOf("b"), listOf("pc", "dell")), added.finish(listOf("dell", "pc"), stopped = false))
        // The device that did not finish still needs all of it, so it stays chosen at the end.
        assertEquals(Next.Ended(listOf("a", "b")), added.finish(listOf("pc", "dell"), stopped = false))
    }

    @Test
    fun noDeviceDoneSendsNothingMore() {
        added.begin(listOf("a"), listOf("pc", "pixel"))
        added.add(listOf("b"))
        assertEquals(Next.Ended(listOf("a", "b")), added.finish(emptyList(), stopped = false))
    }

    @Test
    fun aNewSendForgetsTheOneBefore() {
        added.begin(listOf("a"), listOf("pc", "pixel"))
        added.add(listOf("b"))
        added.finish(listOf("pc"), stopped = false)
        added.begin(listOf("z"), listOf("pc"))
        assertEquals(0, added.waiting)
        assertEquals(Next.Ended(emptyList<String>()), added.finish(listOf("pc"), stopped = false))
    }

    @Test
    fun filesLeftOutAreCounted() {
        assertNull(AddedFilesCopy.leftOut(0))
        assertEquals("1 added file could not be read and was left out", AddedFilesCopy.leftOut(1))
        assertEquals("2 added files could not be read and were left out", AddedFilesCopy.leftOut(2))
    }

    @Test
    fun theSubtitleSaysHowManyGoNext() {
        assertNull(AddedFilesCopy.subtitle(null))
        assertNull(AddedFilesCopy.subtitle(0))
        assertEquals("1 just added · it goes next", AddedFilesCopy.subtitle(1))
        assertEquals("2 just added · they go next", AddedFilesCopy.subtitle(2))
    }

    @Test
    fun filesMeantForAnotherDeviceDoNotJoinAndTheDecisionSeesTheRunningDevices() {
        assertEquals(AddedFiles.Join.NoSend, added.addIf(listOf("x")) { true })
        added.begin(listOf("a"), listOf("pc"))
        var seen: List<String>? = null
        assertEquals(AddedFiles.Join.Refused, added.addIf(listOf("b")) { seen = it; false })
        assertEquals(listOf("pc"), seen)
        assertEquals(0, added.waiting)
        assertEquals(AddedFiles.Join.Joined, added.addIf(listOf("c")) { true })
        assertEquals(1, added.waiting)
    }

    @Test
    fun whatAFollowUpReallySentIsWhatStaysChosenWhenItFails() {
        added.begin(listOf("a"), listOf("pc"))
        added.add(listOf("photo", "doc"))
        assertEquals(Next.FollowUp(listOf("photo", "doc"), listOf("pc")), added.finish(listOf("pc"), stopped = false))
        added.replaceRunning(listOf("photo copy", "doc"))
        assertEquals(Next.Ended(listOf("photo copy", "doc")), added.finish(emptyList(), stopped = false))
    }

    @Test
    fun replacingWithNoSendRunningChangesNothing() {
        added.replaceRunning(listOf("x"))
        assertNull(added.finish(listOf("pc"), stopped = false))
    }
}
