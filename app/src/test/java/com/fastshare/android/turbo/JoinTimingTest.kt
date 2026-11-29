package com.fastshare.android.turbo

import org.junit.Assert.assertEquals
import org.junit.Test

/** The new group gets a moment before it is joined; time already spent getting ready counts toward that moment. */
class JoinTimingTest {
    @Test fun onlyWhatIsLeftOfTheWaitIsStillSlept() {
        assertEquals(400L, JoinTiming.stillToWait(notBeforeMillis = 11_000, nowMillis = 10_600))
    }

    @Test fun gettingReadyForLongerThanTheWaitLeavesNothingToSleep() {
        assertEquals(0L, JoinTiming.stillToWait(notBeforeMillis = 11_000, nowMillis = 12_400))
    }

    @Test fun noEarliestTimeMeansNoWaiting() {
        assertEquals(0L, JoinTiming.stillToWait(notBeforeMillis = 0, nowMillis = 500))
    }

    /** A clock that only moves when someone sleeps, and a group that disappears after a number of looks. */
    private class FakePhone(var looksUntilGone: Int) {
        var now = 0L
        var looks = 0
        val sleeps = ArrayList<Long>()
        fun inGroup(): Boolean { looks++; return looks <= looksUntilGone }
        fun sleep(millis: Long) { sleeps.add(millis); now += millis }
    }

    @Test fun whenThereWasNothingToClearNothingIsWaitedFor() {
        val phone = FakePhone(looksUntilGone = 0)
        JoinTiming.waitAfterClearing(foundGroup = false, phone::inGroup, { phone.now }, phone::sleep)
        assertEquals(0, phone.looks)
        assertEquals(emptyList<Long>(), phone.sleeps)
    }

    @Test fun aClearedGroupMustBeGoneTwiceAndThenGetsAMomentToSettle() {
        val phone = FakePhone(looksUntilGone = 3)
        JoinTiming.waitAfterClearing(foundGroup = true, phone::inGroup, { phone.now }, phone::sleep)
        assertEquals(5, phone.looks)                      // three that still saw it, then two clean ones
        assertEquals(400L, phone.sleeps.last())
    }

    @Test fun aGroupThatWillNotGoIsNotWaitedForForever() {
        val phone = FakePhone(looksUntilGone = 10_000)
        JoinTiming.waitAfterClearing(foundGroup = true, phone::inGroup, { phone.now }, phone::sleep)
        assertEquals(3_000L + 400L, phone.now)
    }
}
