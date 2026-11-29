package com.fastshare.android.turbo

/**
 * Remembers whether this phone's search for another phone's Wi-Fi Direct group has ever got stuck (see [P2pJoin]). It is a fault of
 * this phone's own Wi-Fi software, so one note covers every phone it joins; a system update forgets it. [read] and [write] keep one
 * string that survives app restarts.
 */
class StuckSearchMemory(
    private val read: () -> String?,
    private val write: (String) -> Unit,
    private val systemBuild: String,
) {
    /** True when this phone should reset before even its first try. */
    fun resetFirst(): Boolean = read() == systemBuild

    fun noteStall() = write(systemBuild)
}

/**
 * How a join to another phone deals with a stuck search: reset before the first try only when [resetFirst], and when nothing has
 * happened after [retryAfterMillis], reset and ask again, calling [onStall]. A join that works takes about a second after asking.
 */
class StuckSearch(
    val resetFirst: Boolean,
    val onStall: () -> Unit,
    val retryAfterMillis: Long = 3_000L,
)
