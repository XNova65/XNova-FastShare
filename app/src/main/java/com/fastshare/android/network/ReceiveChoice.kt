package com.fastshare.android.network

/**
 * The five answers to "who can send to me without being paired": nobody (only my devices), anyone for 2, 10 or 30 minutes, or anyone
 * until the person switches it off. The person still decides about every file in each case.
 *
 * "Only my devices" is the persisted setting; the timed door only matters while it is on. So the timed choices turn it on and open the
 * door, while [Always] turns it off (strangers are then asked about, never turned away) and closes the door.
 */
enum class ReceiveChoice(val minutes: Int?) {
    OnlyMyDevices(null),
    TwoMinutes(2),
    TenMinutes(10),
    ThirtyMinutes(30),
    Always(null);

    /** Makes this the choice: [setOnlyMyDevices] stores the setting, [window] is opened or closed to match. */
    fun apply(window: ReceiveWindow, setOnlyMyDevices: (Boolean) -> Unit) {
        setOnlyMyDevices(this != Always)
        if (minutes != null) window.open(minutes) else window.close()
    }

    companion object {
        /** The choice in force right now. */
        fun current(onlyMyDevices: Boolean, window: ReceiveWindow): ReceiveChoice = when {
            !onlyMyDevices -> Always
            !window.isOpen -> OnlyMyDevices
            else -> entries.firstOrNull { it.minutes == window.openedMinutes } ?: OnlyMyDevices
        }
    }
}
