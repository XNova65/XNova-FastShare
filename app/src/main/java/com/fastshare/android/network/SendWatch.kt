package com.fastshare.android.network

/**
 * A write to a link that died without a word can block for many minutes, and nothing the sending thread checks, Cancel
 * included, gets a turn. This decides when to close the sockets from outside, which frees it.
 */
internal class SendWatch(
    startNanos: Long,
    private val stallNanos: Long = 45_000_000_000L,
    private val cancelGraceNanos: Long = 2_000_000_000L,
) {
    private var moved = -1L
    private var movedAt = startNanos
    private var cancelledAt: Long? = null

    /** Why to close the connections now, or null. [movedBytes] only has to change when something is moving. */
    fun reasonToAbort(movedBytes: Long, cancelled: Boolean, nowNanos: Long): String? {
        if (movedBytes != moved) {
            moved = movedBytes
            movedAt = nowNanos
        }
        if (cancelled) {
            val since = cancelledAt ?: nowNanos.also { cancelledAt = it }
            if (nowNanos - since >= cancelGraceNanos) return "cancel could not get through"
        }
        return if (nowNanos - movedAt >= stallNanos) "nothing has moved for too long" else null
    }
}
