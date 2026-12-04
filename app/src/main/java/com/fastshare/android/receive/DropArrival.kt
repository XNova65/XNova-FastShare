package com.fastshare.android.receive

/**
 * When a drop card (Accept or Received) that slides in from the top must be at its place, whatever happened to the
 * frames that slide it. The slide is a spring driven by Compose's frame clock; the safety check runs off the main
 * thread's message queue instead, so it still fires when those frames stop.
 */
internal object DropArrival {
    /**
     * The spring the cards slide in with ([DAMPING], [STIFFNESS]) is within half a pixel of its place well inside
     * this from when it starts, even from 1000 px away.
     */
    const val SLIDE_MS = 800L

    /** How long past that the card may still be on its way before it is put in place. */
    const val GRACE_MS = 600L

    /** From the window's first frame to the slide starting (composing and measuring the card); slow on a cold start. */
    const val FIRST_FRAME_MS = 1_500L

    /** The safety check, counted from when the slide starts. */
    const val AFTER_SLIDE_STARTS_MS = SLIDE_MS + GRACE_MS

    /** The safety check, counted from the window being shown, in case the slide never even starts. */
    const val AFTER_SHOWN_MS = FIRST_FRAME_MS + SLIDE_MS + GRACE_MS

    /** The damping and stiffness of the slide in, shared by both cards so the check above stays true for them. */
    const val DAMPING = 0.72f
    const val STIFFNESS = 420f

    /** Whether the safety check should put the window at [top]: it is still up and not there. */
    fun shouldSnap(attached: Boolean, windowY: Int, top: Int): Boolean = attached && windowY != top
}
