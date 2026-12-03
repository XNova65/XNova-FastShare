package com.fastshare.android.tap

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** "Send to <name>?" goes away by itself (as Cancel) once it no longer fits what is on screen. */
class TapConfirmRuleTest {
    private val opened = 1_000_000L
    private val files = listOf("a.jpg", "b.pdf")

    private fun closes(now: Long = opened, current: List<String> = files, receiving: Boolean = false, incoming: Boolean = false) =
        TapConfirmRule.shouldClose(opened, now, files, current, receiving, incoming)

    @Test
    fun itStaysWhileNothingChanges() {
        assertFalse(closes())
        assertFalse(closes(now = opened + TapConfirmRule.TIMEOUT_MILLIS - 1))
    }

    @Test
    fun itClosesAfterAMinuteWithoutAnAnswer() {
        assertTrue(closes(now = opened + TapConfirmRule.TIMEOUT_MILLIS))
    }

    @Test
    fun itClosesWhenTheChosenFilesChangeOrAreCleared() {
        assertTrue(closes(current = listOf("a.jpg")))
        assertTrue(closes(current = files + "c.mp4"))
        assertTrue(closes(current = emptyList()))
    }

    @Test
    fun itClosesWhenAReceiveStartsOrAnAcceptSheetIsComing() {
        assertTrue(closes(receiving = true))
        assertTrue(closes(incoming = true))
    }

    @Test
    fun aClockThatWentBackDoesNotKeepItForever() {
        assertTrue(closes(now = opened - 1))
    }
}
