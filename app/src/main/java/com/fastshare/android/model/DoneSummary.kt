package com.fastshare.android.model

import java.util.Locale

/** The line under a finished transfer: its average speed and how long it took, or just "Under 1 s" when too quick to time. */
object DoneSummary {
    const val UNDER_A_SECOND = "Under 1 s"

    data class Parts(val speed: String?, val time: String)

    /** "Average 42.5 MB/s · 3.2 s"; under a second there's no fair speed to show, so only "Under 1 s". */
    fun text(megabytesPerSecond: Double, seconds: Double): String {
        if (seconds < 1.0) return UNDER_A_SECOND
        val time = String.format(Locale.US, "%.1f s", seconds)
        val speed = String.format(Locale.US, "%.1f", megabytesPerSecond)
        return if (speed == "0.0") time else "Average $speed MB/s · $time"
    }

    /** Speed and time for the done view's tiles; speed is null when it isn't shown. */
    fun parts(summary: String?): Parts {
        if (summary == null) return Parts(null, UNDER_A_SECOND)
        val pieces = summary.removePrefix("Average ").split(" · ")
        if (pieces.size < 2) return Parts(null, pieces[0])
        val seconds = pieces[1].removeSuffix(" s").toDoubleOrNull()
        if (seconds != null && seconds < 1.0) return Parts(null, UNDER_A_SECOND)
        return Parts(pieces[0].takeUnless { it.startsWith("0.0 ") }, pieces[1])
    }
}
