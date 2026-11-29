package com.fastshare.android.snap

import com.fastshare.android.snap.DoubleSnapDetector.Event
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DoubleSnapDetectorTest {
    private fun detector() = DoubleSnapDetector(DoubleSnapDetector.Tuning.forSensitivity(SnapSensitivity.Medium))

    /** A snap as the sensors see it: the hand pinches (thumb on middle finger), then the click is heard as it springs apart. */
    private fun DoubleSnapDetector.snap(at: Long): Event? {
        onHand(at - 200, visible = true, pinchDistance = 0.2f) // pinched
        onHand(at - 30, visible = true, pinchDistance = 0.9f)  // released
        return onClick(at)
    }

    @Test fun twoSnapsInTimeAreADoubleSnap() {
        val d = detector()
        assertEquals(Event.FirstSnap, d.snap(1_000))
        assertEquals(Event.DoubleSnap, d.snap(1_500))
    }

    @Test fun aSingleSnapIsNotADoubleSnap() {
        val d = detector()
        assertEquals(Event.FirstSnap, d.snap(1_000))
        assertNull(d.tick(1_500))
        assertEquals(Event.OnlyOneSnap, d.tick(1_900))
    }

    @Test fun snapsTooFarApartStartOver() {
        val d = detector()
        assertEquals(Event.FirstSnap, d.snap(1_000))
        assertEquals(Event.FirstSnap, d.snap(2_200)) // a new first snap, not a double
    }

    @Test fun aClickWithNoHandInViewIsNotASnap() {
        val d = detector()
        assertEquals(Event.NotASnap(DoubleSnapDetector.Reason.NoHand), d.onClick(1_000))
    }

    @Test fun clappingOrWavingWithoutTheSnapPoseIsNotASnap() {
        val d = detector()
        d.onHand(900, visible = true, pinchDistance = 1.1f) // open hand, never pinched
        assertEquals(Event.NotASnap(DoubleSnapDetector.Reason.NoSnapPose), d.onClick(1_000))
    }

    @Test fun holdingTheSnapPoseSilentlyDoesNothing() {
        val d = detector()
        for (t in 0L..3_000L step 33) d.onHand(t, visible = true, pinchDistance = 0.2f)
        assertNull(d.tick(3_000)) // no click heard, so nothing happened
    }

    @Test fun oneSnapsEchoIsNotASecondSnap() {
        val d = detector()
        assertEquals(Event.FirstSnap, d.snap(1_000))
        assertNull(d.onClick(1_060)) // 60 ms later: the same snap's echo
        assertEquals(Event.OnlyOneSnap, d.tick(1_900))
    }

    @Test fun theSecondSnapNeedsItsOwnPinch() {
        val d = detector()
        assertEquals(Event.FirstSnap, d.snap(1_000))
        d.onHand(1_300, visible = true, pinchDistance = 1.0f) // hand open, no new pinch
        assertEquals(Event.DoubleSnap, d.snap(1_500).also { }) // with a fresh pinch it counts
    }

    @Test fun nothingCountsDuringTheCooldown() {
        val d = detector()
        d.snap(1_000); d.snap(1_400)
        assertNull(d.snap(1_900))
        assertNull(d.snap(2_300))
        assertEquals(Event.FirstSnap, d.snap(3_200))
    }

    @Test fun lowSensitivityWantsQuickerSnapsThanHigh() {
        val low = DoubleSnapDetector(DoubleSnapDetector.Tuning.forSensitivity(SnapSensitivity.Low))
        val high = DoubleSnapDetector(DoubleSnapDetector.Tuning.forSensitivity(SnapSensitivity.High))
        low.snap(1_000); high.snap(1_000)
        assertEquals(Event.FirstSnap, low.snap(1_900))   // 900 ms is too slow for Low
        assertEquals(Event.DoubleSnap, high.snap(1_900)) // but fine for High
        assertTrue(low.pinchRatio < high.pinchRatio)
    }
}
