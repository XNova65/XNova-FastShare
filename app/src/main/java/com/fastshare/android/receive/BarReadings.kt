package com.fastshare.android.receive

import java.util.Locale

/** What the receive pill reads out, kept apart from drawing so it can be checked. */
internal object BarReadings {
    /**
     * The speed as measured by the receiver, or null when none was: files that arrive in a few
     * milliseconds give no rate, and an average guessed from when the bar appeared reads far too low.
     */
    fun speed(bytesPerSecond: Long): String? =
        if (bytesPerSecond <= 0) null else String.format(Locale.US, "%.1f MB/s", bytesPerSecond / 1e6)

    /**
     * Where the liquid's wave front sits for [level] (0..1). The path runs a little past the bar's end, so
     * when every byte is in, the whole crest (swinging [amplitude] either side, drawn [stroke] wide) is
     * outside and the pill reads full, with no dark gap at its rounded end.
     */
    fun front(level: Float, width: Float, amplitude: Float, stroke: Float): Float =
        level.coerceIn(0f, 1f) * (width + amplitude + stroke)
}
