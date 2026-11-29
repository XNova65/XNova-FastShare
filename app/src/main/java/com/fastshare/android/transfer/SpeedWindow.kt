package com.fastshare.android.transfer

/**
 * The speed to show: bytes moved over the last couple of seconds. A shorter look jumps far above the true speed when
 * chunks arrive in clumps, as they do over several connections.
 */
class SpeedWindow(startBytes: Long, startNanos: Long, private val windowNanos: Long = 2_000_000_000L) {
    private class Sample(val bytes: Long, val nanos: Long)

    private val samples = ArrayDeque<Sample>().apply { add(Sample(startBytes, startNanos)) }

    /** Bytes per second, given that [totalBytes] had moved by [nowNanos]. */
    fun rate(totalBytes: Long, nowNanos: Long): Long {
        samples.addLast(Sample(totalBytes, nowNanos))
        // Keep one sample at or before the window's start, so the figure covers the whole window.
        while (samples.size > 2 && samples[1].nanos <= nowNanos - windowNanos) samples.removeFirst()
        val from = samples.first()
        val nanos = nowNanos - from.nanos
        return if (nanos <= 0) 0 else ((totalBytes - from.bytes) * 1e9 / nanos).toLong()
    }
}
