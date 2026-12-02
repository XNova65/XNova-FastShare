package com.fastshare.android.transfer

/**
 * Which files shared from other apps are being kept readable. Android lets FastShare read such a file only while the screen
 * that received it lives; files waiting to be sent are held longer, until none of them is needed any more.
 */
class SharedGrants<U>(private val groupSize: Int = 100) {
    private val held = LinkedHashSet<U>()

    /** The files not held yet, in groups small enough for one request each. */
    @Synchronized
    fun hold(files: List<U>): List<List<U>> = files.filter(held::add).chunked(groupSize)

    /** True when files were held and none of them is [needed] any more: let them all go. */
    @Synchronized
    fun release(needed: Collection<U>): Boolean {
        if (held.isEmpty() || needed.any { it in held }) return false
        held.clear()
        return true
    }
}
