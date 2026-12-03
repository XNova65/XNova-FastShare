package com.fastshare.android.model

import java.util.Locale

/** The line under a finished transfer: its average speed and how long it took, or just "Under 1 s" when too quick to time. */
object DoneSummary {
    const val UNDER_A_SECOND = "Under 1 s"

    /** From this size up a sub-second transfer is timed well enough for its speed to mean something (a fast direct link). */
    const val TIMED_BYTES = 8_000_000L

    data class Parts(val speed: String?, val time: String)

    /**
     * "Average 42.5 MB/s · 3.2 s". Under a second: "Average 64.0 MB/s · Under 1 s" when [bytes] is big enough to time
     * fairly, else only "Under 1 s". A speed that rounds to 0.0 is never shown.
     */
    fun text(megabytesPerSecond: Double, seconds: Double, bytes: Long = 0L): String {
        val speed = String.format(Locale.US, "%.1f", megabytesPerSecond).takeUnless { it == "0.0" }
        if (seconds < 1.0) return if (speed != null && bytes >= TIMED_BYTES) "Average $speed MB/s · $UNDER_A_SECOND" else UNDER_A_SECOND
        val time = String.format(Locale.US, "%.1f s", seconds)
        return if (speed == null) time else "Average $speed MB/s · $time"
    }

    /** Speed and time for the done view's tiles; speed is null when it isn't shown. */
    fun parts(summary: String?): Parts {
        if (summary == null) return Parts(null, UNDER_A_SECOND)
        val pieces = summary.removePrefix("Average ").split(" · ")
        if (pieces.size < 2) return Parts(null, pieces[0])
        val speed = pieces[0].takeUnless { it.startsWith("0.0 ") }
        if (pieces[1] == UNDER_A_SECOND) return Parts(speed, UNDER_A_SECOND)
        val seconds = pieces[1].removeSuffix(" s").toDoubleOrNull()
        // An older summary of a transfer too quick to time ("0.0 MB/s · 0.0 s").
        if (seconds != null && seconds < 1.0) return Parts(null, UNDER_A_SECOND)
        return Parts(speed, pieces[1])
    }
}
