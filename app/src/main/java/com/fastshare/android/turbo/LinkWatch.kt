package com.fastshare.android.turbo

/** What Android said about a Wi-Fi Direct group. [UNKNOWN]: it didn't answer in time, which says nothing about the group. */
enum class GroupState { UP, GONE, UNKNOWN }

/** Decides when a phone should close the direct link it hosts or joined to receive files. */
class LinkWatch(private val goneLimitNanos: Long = 15_000_000_000L) {
    private var goneSince: Long? = null

    /**
     * Why the link should close now, or null to keep it. An open connection is the best proof a link works, so one
     * "gone" answer never cuts it; only a group that stays gone does. No answer at all never counts: a waking, rotating
     * screen delayed Android's answer long enough to cut a good transfer in half.
     */
    fun closeReason(group: GroupState, connected: Boolean, receiving: Boolean, waitedTooLong: Boolean, nowNanos: Long): String? {
        when (group) {
            GroupState.UP -> goneSince = null
            GroupState.GONE -> if (goneSince == null) goneSince = nowNanos
            GroupState.UNKNOWN -> Unit
        }
        val since = goneSince
        if (group == GroupState.GONE && since != null && (!connected || nowNanos - since >= goneLimitNanos)) {
            return "the Wi-Fi Direct group is gone"
        }
        return if (!receiving && waitedTooLong && !connected) "nothing is arriving" else null
    }
}
