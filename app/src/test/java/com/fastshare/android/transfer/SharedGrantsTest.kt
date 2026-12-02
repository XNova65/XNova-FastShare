package com.fastshare.android.transfer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Files shared in from another app stay readable until they are sent, and not longer. */
class SharedGrantsTest {
    @Test
    fun eachFileIsHeldOnceInSmallGroups() {
        val grants = SharedGrants<String>(groupSize = 2)
        assertEquals(listOf(listOf("a", "b"), listOf("c")), grants.hold(listOf("a", "b", "c", "a")))
        assertEquals(listOf(listOf("d")), grants.hold(listOf("b", "d")))
        assertEquals(emptyList<List<String>>(), grants.hold(listOf("a")))
    }

    @Test
    fun theyAreLetGoOnlyWhenNoneIsNeededAnyMore() {
        val grants = SharedGrants<String>()
        grants.hold(listOf("a", "b"))
        // Stopped or failed: one of them is still chosen, to try again.
        assertFalse(grants.release(listOf("x", "b")))
        assertTrue(grants.release(listOf("x")))
        assertFalse(grants.release(emptyList()))
        assertEquals(listOf(listOf("a")), grants.hold(listOf("a")))
    }
}
