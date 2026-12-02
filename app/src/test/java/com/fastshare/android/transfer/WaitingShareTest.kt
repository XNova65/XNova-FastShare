package com.fastshare.android.transfer

import com.fastshare.android.transfer.WaitingShare.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Files shared to one device while a send to another runs wait for that send, then go to their own device by themselves. */
class WaitingShareTest {
    private val waiting = WaitingShare<String, String>()

    @Test fun nothingWaitsUntilSomethingIsShared() {
        assertTrue(waiting.files.isEmpty())
        assertNull(waiting.take(endedWell = true))
    }

    @Test fun afterASendThatEndedWellTheyGoToTheirOwnDevice() {
        waiting.hold(listOf("photo"), "B")
        assertEquals(listOf("photo"), waiting.files)
        assertEquals(After.Send(listOf("photo"), "B"), waiting.take(endedWell = true))
    }

    @Test fun afterAStopOrAFailureTheyOnlyStayChosen() {
        waiting.hold(listOf("photo"), "B")
        assertEquals(After.KeepChosen(listOf("photo"), "B"), waiting.take(endedWell = false))
    }

    @Test fun theyAreHandedOverOnce() {
        waiting.hold(listOf("photo"), "B")
        waiting.take(endedWell = true)
        assertNull(waiting.take(endedWell = true))
        assertTrue(waiting.files.isEmpty())
    }

    @Test fun theNewestShareIsTheOneThatWaits() {
        waiting.hold(listOf("photo"), "B")
        waiting.hold(listOf("video"), "C")
        assertEquals(After.Send(listOf("video"), "C"), waiting.take(endedWell = true))
        assertFalse(waiting.files.isNotEmpty())
    }
}
