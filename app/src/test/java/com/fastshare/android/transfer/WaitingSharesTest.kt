package com.fastshare.android.transfer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Files shared to a device while the phone is busy wait in line, each share with its own device, until sent or removed. */
class WaitingSharesTest {
    private val waiting = WaitingShares<String, String>()

    @Test fun nothingWaitsUntilSomethingIsShared() {
        assertTrue(waiting.all.isEmpty())
        assertTrue(waiting.files.isEmpty())
        assertNull(waiting.takeFirst())
    }

    @Test fun aSecondShareWaitsBehindTheFirstAndNeitherIsLost() {
        val b = waiting.hold(listOf("photo"), "B")
        val c = waiting.hold(listOf("video", "doc"), "C")
        assertEquals(listOf(b, c), waiting.all)
        assertEquals(listOf("photo", "video", "doc"), waiting.files)
        assertEquals(WaitingShares.Share(b.id, listOf("photo"), "B"), b)
        assertFalse(b.id == c.id)
    }

    @Test fun theyGoInTheOrderTheyWereShared() {
        val b = waiting.hold(listOf("photo"), "B")
        val c = waiting.hold(listOf("video"), "C")
        assertEquals(b, waiting.takeFirst())
        assertEquals(c, waiting.takeFirst())
        assertNull(waiting.takeFirst())
    }

    @Test fun oneShareCanBeSentNowOrRemovedOnItsOwn() {
        val b = waiting.hold(listOf("photo"), "B")
        val c = waiting.hold(listOf("video"), "C")
        assertEquals(c, waiting.take(c.id))
        assertNull("handed over once", waiting.take(c.id))
        assertTrue(waiting.remove(b.id))
        assertFalse(waiting.remove(b.id))
        assertTrue(waiting.all.isEmpty())
    }

    @Test fun sharesThatShouldNotGoByThemselvesAreSkipped() {
        val b = waiting.hold(listOf("photo"), "B")
        val c = waiting.hold(listOf("video"), "C")
        assertEquals(c, waiting.takeFirst { it.id != b.id })
        assertNull(waiting.takeFirst { it.id != b.id })
        assertEquals(listOf(b), waiting.all)
    }
}
