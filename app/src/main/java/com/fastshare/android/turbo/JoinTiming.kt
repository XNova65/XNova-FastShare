package com.fastshare.android.turbo

/** The waits around joining another phone's Wi-Fi Direct group. */
object JoinTiming {
    /** How much of a wait that ends at [notBeforeMillis] is still to be slept. Both times are on the same clock. */
    fun stillToWait(notBeforeMillis: Long, nowMillis: Long): Long = (notBeforeMillis - nowMillis).coerceAtLeast(0)

    /**
     * After clearing Wi-Fi Direct: when there was a group, waits until two looks in a row find none, then gives Android's
     * service a moment to get back to idle. When there was none ([foundGroup] false) it is already idle: no waiting.
     */
    fun waitAfterClearing(foundGroup: Boolean, inGroup: () -> Boolean, nowMillis: () -> Long, sleep: (Long) -> Unit) {
        if (!foundGroup) return
        val deadline = nowMillis() + 3_000
        var clearLooks = 0
        while (nowMillis() < deadline) {
            clearLooks = if (inGroup()) 0 else clearLooks + 1
            if (clearLooks >= 2) break
            sleep(150)
        }
        sleep(400)
    }
}
