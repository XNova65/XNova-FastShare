package com.fastshare.android.tap

/**
 * When "Send to <name>?" (Tap to Share with a phone that isn't paired) closes by itself, counted as Cancel: after
 * [TIMEOUT_MILLIS] without an answer, when the chosen files change or are cleared, when a receive starts, or when an incoming
 * Accept sheet is about to appear. Phones moving apart is not a reason: the question stays until it is answered.
 */
object TapConfirmRule {
    const val TIMEOUT_MILLIS = 60_000L

    /** [openedAt] and [now] come from a monotonic clock; time running backwards closes it rather than keep it forever. */
    fun <T> shouldClose(openedAt: Long, now: Long, filesAtOpen: List<T>, filesNow: List<T>, receiving: Boolean, incomingOffer: Boolean): Boolean =
        now < openedAt || now - openedAt >= TIMEOUT_MILLIS || filesNow != filesAtOpen || receiving || incomingOffer
}
