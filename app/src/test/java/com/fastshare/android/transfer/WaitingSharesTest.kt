package com.fastshare.android.transfer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Files shared to a device while the phone is busy wait in line, each share with its own device. A share leaves the line only
 * when its send ends well or the person removes it; a send that does not get through puts it back.
 */
class WaitingSharesTest {
    private val waiting = WaitingShares<String, String>()

    @Test fun nothingWaitsUntilSomethingIsShared() {
        assertTrue(waiting.all.isEmpty())
        assertTrue(waiting.waiting.isEmpty())
        assertTrue(waiting.files.isEmpty())
        assertNull(waiting.startFirst())
    }

    @Test fun aSecondShareWaitsBehindTheFirstAndNeitherIsLost() {
        val b = waiting.hold(listOf("photo"), "B")
        val c = waiting.hold(listOf("video", "doc"), "C")
        assertEquals(listOf(b, c), waiting.waiting)
        assertEquals(listOf("photo", "video", "doc"), waiting.files)
        assertEquals(WaitingShares.Share(b.id, listOf("photo"), "B"), b)
        assertFalse(b.id == c.id)
    }

    @Test fun theyStartInTheOrderTheyWereSharedOneAtATime() {
        val b = waiting.hold(listOf("photo"), "B")
        val c = waiting.hold(listOf("video"), "C")
        assertEquals(b, waiting.startFirst())
        assertNull("one share is sent at a time", waiting.startFirst())
        waiting.finished(b.id, sent = true)
        assertEquals(c, waiting.startFirst())
    }

    @Test fun aShareBeingSentIsNoLongerListedButKeepsItsFiles() {
        val b = waiting.hold(listOf("photo"), "B")
        waiting.startFirst()
        assertTrue(waiting.waiting.isEmpty())
        assertEquals(listOf(b), waiting.all)
        assertEquals(listOf("photo"), waiting.files)
        assertEquals(b.id, waiting.sending?.id)
    }

    @Test fun itLeavesTheLineOnlyWhenItsSendEndsWell() {
        val b = waiting.hold(listOf("photo"), "B")
        waiting.startFirst()
        waiting.finished(b.id, sent = true)
        assertTrue(waiting.all.isEmpty())
        assertTrue(waiting.files.isEmpty())
        assertNull(waiting.sending)
    }

    @Test fun aSendThatDoesNotGetThroughPutsItBackInItsPlace() {
        val b = waiting.hold(listOf("photo"), "B")
        val c = waiting.hold(listOf("video"), "C")
        waiting.startFirst()
        waiting.finished(b.id, sent = false)
        assertEquals(listOf(b, c), waiting.waiting)
        assertEquals(listOf("photo", "video"), waiting.files)
        assertNull(waiting.sending)
    }

    @Test fun oneShareCanBeSentNowOrRemovedOnItsOwn() {
        val b = waiting.hold(listOf("photo"), "B")
        val c = waiting.hold(listOf("video"), "C")
        assertEquals(c, waiting.start(c.id))
        assertNull("one at a time", waiting.start(b.id))
        waiting.finished(c.id, sent = false)
        assertTrue(waiting.remove(b.id))
        assertFalse(waiting.remove(b.id))
        assertEquals(listOf(c), waiting.waiting)
    }

    @Test fun sharesThatShouldNotGoByThemselvesAreSkipped() {
        val b = waiting.hold(listOf("photo"), "B")
        val c = waiting.hold(listOf("video"), "C")
        assertEquals(c, waiting.startFirst { it.id != b.id })
        waiting.finished(c.id, sent = true)
        assertNull(waiting.startFirst { it.id != b.id })
        assertEquals(listOf(b), waiting.waiting)
    }

    @Test fun aStaleOrUnknownEndChangesNothing() {
        val b = waiting.hold(listOf("photo"), "B")
        waiting.finished(b.id, sent = true)
        waiting.finished(99, sent = true)
        assertEquals(listOf(b), waiting.waiting)
    }

    @Test fun chosenFilesGiveWayOnlyWhenNothingIsChosenOrTheyWereJustDeliveredToEveryDevice() {
        val sent = listOf("a", "b")
        assertTrue(WaitingShares.mayReplaceChosen(emptyList<String>(), null))
        assertTrue(WaitingShares.mayReplaceChosen(sent, WaitingShares.deliveredToAll(sent, endedWell = true, leftOver = emptyList())))
        assertFalse("not delivered", WaitingShares.mayReplaceChosen(sent, WaitingShares.deliveredToAll(sent, endedWell = false, leftOver = emptyList())))
        assertFalse("a device missed some", WaitingShares.mayReplaceChosen(sent, WaitingShares.deliveredToAll(sent, endedWell = true, leftOver = listOf("a"))))
        assertFalse("the same names chosen again are not what was sent", WaitingShares.mayReplaceChosen(listOf("a", "b"), sent))
        assertFalse(WaitingShares.mayReplaceChosen(sent, null))
    }

    @Test fun aShareCountsAsDeliveredWhenNoneOfItsOwnFilesIsLeftOver() {
        assertTrue(WaitingShares.shareDelivered(listOf("photo"), leftOver = emptyList()))
        assertTrue("only files added later are left", WaitingShares.shareDelivered(listOf("photo"), leftOver = listOf("added")))
        assertFalse(WaitingShares.shareDelivered(listOf("photo", "video"), leftOver = listOf("video")))
    }

    @Test fun aShareCanBeGivenCleanedFilesAndKeepsItsPlaceAndDevice() {
        val b = waiting.hold(listOf("photo"), "B")
        val c = waiting.hold(listOf("video"), "C")
        assertTrue(waiting.replace(b.id, listOf("photo copy")))
        assertEquals(listOf(WaitingShares.Share(b.id, listOf("photo copy"), "B"), c), waiting.waiting)
        assertEquals("the copies are what is kept for it", listOf("photo copy", "video"), waiting.files)
    }

    @Test fun theShareBeingSentSeesItsNewFilesAndGoesBackInLineWithThem() {
        val b = waiting.hold(listOf("photo"), "B")
        waiting.startFirst()
        assertTrue(waiting.replace(b.id, listOf("photo copy")))
        assertEquals(listOf("photo copy"), waiting.sending?.files)
        assertNull("still being sent: nothing else starts", waiting.startFirst())
        waiting.finished(b.id, sent = false)
        assertEquals(listOf(WaitingShares.Share(b.id, listOf("photo copy"), "B")), waiting.waiting)
    }

    @Test fun replacingAShareThatIsGoneChangesNothing() {
        val b = waiting.hold(listOf("photo"), "B")
        waiting.startFirst()
        waiting.finished(b.id, sent = true)
        assertFalse(waiting.replace(b.id, listOf("photo copy")))
        assertFalse(waiting.replace(99, emptyList()))
        assertTrue(waiting.all.isEmpty())
    }

    @Test fun everyPhotoLeftOutEmptiesTheShareWhichThenLeavesTheLine() {
        val b = waiting.hold(listOf("photo"), "B")
        waiting.startFirst()
        assertTrue(waiting.replace(b.id, emptyList()))
        waiting.finished(b.id, sent = true)
        assertTrue(waiting.all.isEmpty())
        assertTrue(waiting.files.isEmpty())
    }
}
