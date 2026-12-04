package com.fastshare.android.tap

import com.fastshare.android.groupBytes

/** The words on "Send to <name>?" and on the hold panel above it (Penpot 27 · Tap to Share), kept pure so they are easy to test. */
object TapConfirmText {
    const val QUIET = "Nothing is sent until you tap Send"
    const val HOLD_STEADY = "Hold steady…"
    const val PHONES_TOUCHED = "Phones touched"

    fun title(name: String): String = "Send to $name?"

    /** "Not paired · 2 photos · 6.1 MB": photos or videos when they are all one kind, files otherwise. */
    fun subtitle(mimeTypes: List<String>, totalBytes: Long): String {
        val n = mimeTypes.size
        val kind = when {
            n > 0 && mimeTypes.all { it.startsWith("image/") } -> "photo"
            n > 0 && mimeTypes.all { it.startsWith("video/") } -> "video"
            else -> "file"
        }
        return "Not paired · $n ${if (n == 1) kind else kind + "s"} · ${groupBytes(totalBytes)}"
    }

    /**
     * The hold panel's title and second line: "Hold steady…" while the other phone is read, then its name over "Phones touched"
     * while [askingName] is asked about; null when there is no panel. While [questionHidden] (an incoming Accept sheet is up)
     * the phone isn't named, since no question is showing.
     */
    fun holdPanel(holding: Boolean, askingName: String?, questionHidden: Boolean = false): Pair<String, String?>? = when {
        askingName != null && !questionHidden -> askingName to PHONES_TOUCHED
        holding -> HOLD_STEADY to null
        else -> null
    }
}
