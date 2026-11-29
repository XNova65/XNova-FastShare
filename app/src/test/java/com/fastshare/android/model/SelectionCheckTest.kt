package com.fastshare.android.model

import org.junit.Assert.assertEquals
import org.junit.Test

class SelectionCheckTest {
    @Test fun keepsTheFilesThatCanStillBeReadInTheirOrder() {
        val files = listOf("a", "b", "c")
        val (kept, lost) = SelectionCheck.readableOnly(files) { it != "b" }
        assertEquals(listOf("a", "c"), kept)
        assertEquals(1, lost)
    }

    @Test fun aFileThatThrowsWhenOpenedCountsAsLost() {
        val (kept, lost) = SelectionCheck.readableOnly(listOf("a", "b")) { if (it == "a") throw SecurityException("Permission Denial") else true }
        assertEquals(listOf("b"), kept)
        assertEquals(1, lost)
    }

    @Test fun nothingLostChangesNothing() {
        val (kept, lost) = SelectionCheck.readableOnly(listOf("a")) { true }
        assertEquals(listOf("a"), kept)
        assertEquals(0, lost)
    }
}
