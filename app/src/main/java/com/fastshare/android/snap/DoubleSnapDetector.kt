package com.fastshare.android.snap

/**
 * Decides when two real finger snaps happened, from two independent signals:
 *  - the microphone hears a click (a snap's sharp, short sound), and
 *  - the camera sees a hand that was just in the snap pose (thumb pressed to the middle finger).
 * A click counts as a snap only when a hand is in view and made the snap pinch moments before.
 * So waving, clapping, talking, a single snap, or holding the pose silently never trigger it.
 *
 * Pure logic with explicit times (milliseconds on one clock), so it is unit-tested without a camera or microphone.
 */
class DoubleSnapDetector(private val tuning: Tuning = Tuning.forSensitivity(SnapSensitivity.Medium)) {

    data class Tuning(
        /** Longest gap between the two snaps. */
        val window: Long,
        /** Shorter gaps are one snap's echo, not a second snap. */
        val minGap: Long = 120,
        /** How long before a click the snap pinch may have been seen (the fingers have already sprung apart). */
        val pinchLookback: Long = 900,
        /**
         * How recently the hand must have been seen. Generous on purpose: at the instant of a snap the hand moves so
         * fast that it blurs and the tracker briefly loses it, exactly when the click is heard.
         */
        val handLookback: Long = 900,
        /** Pause after a double snap before another can count. */
        val cooldown: Long = 1_500,
        /** Thumb-to-middle-finger distance, relative to hand size, that counts as the snap pinch. */
        val pinchRatio: Float,
    ) {
        companion object {
            fun forSensitivity(s: SnapSensitivity) = when (s) {
                SnapSensitivity.Low -> Tuning(window = 650, pinchRatio = 0.28f)
                SnapSensitivity.Medium -> Tuning(window = 800, pinchRatio = 0.36f)
                SnapSensitivity.High -> Tuning(window = 1_000, pinchRatio = 0.45f, pinchLookback = 1_200, handLookback = 1_200)
            }
        }
    }

    sealed interface Event {
        data object FirstSnap : Event
        data object DoubleSnap : Event
        /** A click that wasn't a snap (no hand, or no snap pose just before it). */
        data class NotASnap(val reason: Reason) : Event
        /** One snap, and the second never came in time. */
        data object OnlyOneSnap : Event
    }

    enum class Reason { NoHand, NoSnapPose }

    private var lastHandAt = Long.MIN_VALUE / 2
    private var lastPinchAt = Long.MIN_VALUE / 2
    private var firstSnapAt: Long? = null
    private var quietUntil = Long.MIN_VALUE / 2

    val pinchRatio get() = tuning.pinchRatio

    /** A camera frame: whether a hand is visible and, if so, its thumb-to-middle-finger distance over hand size. */
    fun onHand(time: Long, visible: Boolean, pinchDistance: Float?) {
        if (!visible) return
        lastHandAt = time
        if (pinchDistance != null && pinchDistance < tuning.pinchRatio) lastPinchAt = time
    }

    /** The microphone heard a click at [time]. Returns what it meant, or null if it's ignored (an echo, or right after a double snap). */
    fun onClick(time: Long): Event? {
        if (time < quietUntil) return null
        firstSnapAt?.let { if (time - it in 0 until tuning.minGap) return null }
        if (time - lastHandAt > tuning.handLookback) return Event.NotASnap(Reason.NoHand)
        if (time - lastPinchAt > tuning.pinchLookback) return Event.NotASnap(Reason.NoSnapPose)
        val first = firstSnapAt
        if (first == null || time - first > tuning.window) {
            firstSnapAt = time
            return Event.FirstSnap
        }
        firstSnapAt = null
        quietUntil = time + tuning.cooldown
        // Each snap needs its own pinch: the second must not reuse the first one's.
        lastPinchAt = Long.MIN_VALUE / 2
        return Event.DoubleSnap
    }

    /** Call regularly: reports a lone first snap once its window has passed. */
    fun tick(time: Long): Event? {
        val first = firstSnapAt ?: return null
        if (time - first <= tuning.window) return null
        firstSnapAt = null
        return Event.OnlyOneSnap
    }

    fun reset() {
        firstSnapAt = null
        lastHandAt = Long.MIN_VALUE / 2
        lastPinchAt = Long.MIN_VALUE / 2
    }
}
