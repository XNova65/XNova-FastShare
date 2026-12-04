package com.fastshare.android.receive

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The re-review's small follow-ups (N2 to N6). */
class PixelAssembleFollowUpTest {
    /* N2: a tap once the files are saved but before the grid shows */

    @Test
    fun aTapWhileBuildingTurnsItOffForTheReceive() =
        assertEquals(PixelAssemble.Tap.OFF_FOR_RECEIVE, PixelAssemble.tap(assembling = true, done = false))

    @Test
    fun aTapAfterDoneButBeforeTheGridLeavesTheBarWithItsUsual6s() =
        assertEquals(PixelAssemble.Tap.BAR_DONE, PixelAssemble.tap(assembling = true, done = true))

    @Test
    fun aTapOnTodaysStageIsAsBefore() =
        assertEquals(PixelAssemble.Tap.AS_TODAY, PixelAssemble.tap(assembling = false, done = true))

    /* N3: only this receive's saved copies, in a fixed order */

    @Test
    fun savedCopiesAreLookedForFromTwoSecondsBeforeTheReceiveBegan() =
        assertEquals(1_700_000_000L - 2, Previews.addedSince(1_700_000_000_500L))

    @Test
    fun copiesSavedInTheSameSecondKeepAFixedOrder() =
        assertEquals("date_added DESC, _id DESC", Previews.SAVED_ORDER)

    /* N4: a picture not found yet is looked for again at most every 2 s */

    @Test
    fun theSavedFilesAreNotRescannedMoreThanEvery2s() {
        assertTrue(PixelAssemble.mayLookAgain(lastMillis = 0L, nowMillis = 10_000L))
        assertFalse(PixelAssemble.mayLookAgain(lastMillis = 10_000L, nowMillis = 11_500L))
        assertTrue(PixelAssemble.mayLookAgain(lastMillis = 10_000L, nowMillis = 12_000L))
    }

    /* N5: Usage access taken away during a receive */

    @Test
    fun losingUsageAccessCountsAsLeavingHome() =
        assertTrue(HomeDetector.leftHome(emptyList(), "com.launcher", hasAccess = false))

    @Test
    fun withAccessNothingNewIsStillHome() =
        assertFalse(HomeDetector.leftHome(emptyList(), "com.launcher", hasAccess = true))

    /* N6: pictures that arrive too late */

    @Test
    fun aPictureForThisReceiveIsKept() =
        assertTrue(PixelAssemble.keepLoaded(stateSession = 5, loadSession = 5, visible = true, assembling = true))

    @Test
    fun aPictureArrivingAfterATapAwayIsDropped() =
        assertFalse(PixelAssemble.keepLoaded(stateSession = 5, loadSession = 5, visible = true, assembling = false))

    @Test
    fun aPictureArrivingAfterDismissIsDropped() =
        assertFalse(PixelAssemble.keepLoaded(stateSession = 5, loadSession = 5, visible = false, assembling = true))

    @Test
    fun aPictureFromAnEarlierReceiveIsDropped() =
        assertFalse(PixelAssemble.keepLoaded(stateSession = 6, loadSession = 5, visible = true, assembling = true))
}
