package com.fastshare.android.network

/** What the Quick Settings tile shows and what a tap on it does. Pure, so it is easy to test. */
object ReceiveTile {
    /** Whether anyone nearby may send, so the tile is lit. */
    fun isOpen(current: ReceiveChoice): Boolean = current != ReceiveChoice.OnlyMyDevices

    /** A tap opens with the last open choice, or goes back to only my devices. */
    fun afterTap(current: ReceiveChoice, lastOpen: ReceiveChoice): ReceiveChoice =
        if (isOpen(current)) ReceiveChoice.OnlyMyDevices else lastOpen

    /** The open choice used last, from its [saved] name; 10 minutes when there is none. */
    fun lastOpen(saved: String?): ReceiveChoice =
        ReceiveChoice.entries.firstOrNull { it.name == saved && isOpen(it) } ?: ReceiveChoice.TenMinutes

    fun subtitle(current: ReceiveChoice, timeLeft: String): String = when (current) {
        ReceiveChoice.OnlyMyDevices -> "Only my devices"
        ReceiveChoice.Always -> "Anyone · always"
        else -> "Anyone · $timeLeft left"
    }
}
