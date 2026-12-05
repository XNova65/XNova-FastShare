package com.fastshare.android.receive

import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.core.spring
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.roundToInt

class DropArrivalTest {
    @Test
    fun snapsOnlyAWindowThatIsUpAndNotYetInPlace() {
        // The M35 case: the window stayed at -height (532 px) under a status bar card place of 129.
        assertTrue(DropArrival.shouldSnap(attached = true, windowY = -532, top = 129))
        // Still on its way, a pixel short.
        assertTrue(DropArrival.shouldSnap(attached = true, windowY = 128, top = 129))
        // Already there: nothing to do.
        assertFalse(DropArrival.shouldSnap(attached = true, windowY = 129, top = 129))
        // Closed (answered, timed out or swiped away) before the check: never brought back.
        assertFalse(DropArrival.shouldSnap(attached = false, windowY = -532, top = 129))
    }

    @Test
    fun theCheckComesWellAfterAHealthySlideAndSoonAfterItShouldHaveLanded() {
        assertEquals(600L, DropArrival.GRACE_MS)
        // Counted from the slide starting (the M35 case: placed at -height, then no frames).
        assertEquals(DropArrival.SLIDE_MS + DropArrival.GRACE_MS, DropArrival.AFTER_SLIDE_STARTS_MS)
        assertTrue("in place within a second and a half of the slide starting", DropArrival.AFTER_SLIDE_STARTS_MS <= 1_500)
        // Counted from the window being shown, if the slide never starts: room for a slow first frame first.
        assertEquals(DropArrival.FIRST_FRAME_MS + DropArrival.AFTER_SLIDE_STARTS_MS, DropArrival.AFTER_SHOWN_MS)
        assertTrue(DropArrival.AFTER_SHOWN_MS <= 3_000)
    }

    /** Where the slide puts the window [ms] after it starts, rounded as the window is (whole pixels). */
    private fun slideAt(ms: Long, from: Float, to: Float): Int {
        val spec = spring<Float>(dampingRatio = DropArrival.DAMPING, stiffness = DropArrival.STIFFNESS)
            .vectorize(Float.VectorConverter)
        val start = AnimationVector1D(from)
        val end = AnimationVector1D(to)
        return spec.getValueFromNanos(ms * 1_000_000, start, end, AnimationVector1D(0f)).value.roundToInt()
    }

    @Test
    fun aHealthySlideHasLandedLongBeforeTheCheck() {
        // Cards from 300 to 1000 px tall, on screens whose place under the status bar is 100 to 200 px down. The slide
        // starts once the first frame is measured; give that up to 200 ms of the budget.
        for (height in listOf(300, 532, 1000)) for (top in listOf(100, 129, 200)) {
            val landed = slideAt(DropArrival.SLIDE_MS - 200, from = -height.toFloat(), to = top.toFloat())
            assertEquals("a $height px card to $top", top, landed)
        }
    }

    @Test
    fun theSpringStillLooksTheSame() {
        // The look the cards were designed with: a little bounce, not a stiff stop. The check must not have changed it.
        assertEquals(0.72f, DropArrival.DAMPING)
        assertEquals(420f, DropArrival.STIFFNESS)
        assertTrue(DropArrival.DAMPING < Spring.DampingRatioNoBouncy)
        // It overshoots its place on the way in (by a few px from 532 px up), and is back within one pixel by 600 ms.
        val path = (0..600L step 8).map { slideAt(it, -532f, 129f) }
        assertTrue("it overshoots", path.max() > 129)
        assertTrue("it settles", abs(slideAt(600, -532f, 129f) - 129) <= 1)
    }
}
