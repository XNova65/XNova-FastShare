package com.fastshare.android.network

/**
 * "Receive from anyone for a while". With "Only my devices" on, strangers are turned away; this is a door the person opens on purpose
 * for 2, 10 or 30 minutes, and that closes by itself. While it is open anyone nearby may send, but the person still decides about every
 * file (the accept prompt and its limits are unchanged). With "Only my devices" off nothing changes: strangers are already asked about.
 */
class ReceiveWindow(private val now: () -> Long = System::currentTimeMillis) {
    @Volatile
    var openUntil: Long = 0L
        private set

    val isOpen: Boolean get() = openUntil > now()

    val remainingMillis: Long get() = (openUntil - now()).coerceAtLeast(0L)

    /** The minutes it was last opened for, so the picker can show which choice is running; 0 after it is closed. */
    @Volatile
    var openedMinutes: Int = 0
        private set

    /** Opens it for [minutes]; only 2, 10 and 30 are offered, anything else becomes 10. Opening again restarts the countdown. */
    fun open(minutes: Int) {
        val allowed = if (minutes in OFFERED_MINUTES) minutes else DEFAULT_MINUTES
        openedMinutes = allowed
        openUntil = now() + allowed * 60_000L
    }

    fun close() {
        openUntil = 0L
        openedMinutes = 0
    }

    /** True when a sender that is not paired should be turned away. */
    fun refusesStrangers(onlyMyDevices: Boolean): Boolean = onlyMyDevices && !isOpen

    companion object {
        val OFFERED_MINUTES = listOf(2, 10, 30)
        const val DEFAULT_MINUTES = 10
    }
}
