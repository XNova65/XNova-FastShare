package com.fastshare.android.receive

import com.fastshare.android.model.Sizes

/**
 * What shows once files have arrived (Penpot board 32, "Received card · A · opens by itself, no permission").
 * Over another app the received card drops from the top after the liquid bar's own done state; everywhere else
 * it is as before. Needs no Usage access: without it the phone is never taken to be on the home screen.
 */
enum class ReceivedSurface {
    /** Another app is in front: the bar shows it is done, then steps aside for the received card. */
    DROP_CARD,
    /** The switch "Show a card when files arrive" is off: the liquid bar's done state alone, as before. */
    BAR_ONLY,
    /** The home screen (known only with Usage access): today's full effect. */
    HOME_EFFECT,
    /** Locked, or no permission to draw over apps: the notification alone. */
    NOTIFICATION_ONLY,
    /** FastShare itself is in front: its own done view. */
    IN_APP;

    companion object {
        /** How long the liquid bar shows its own done state before it steps aside for the card. */
        const val BAR_DONE_BEFORE_CARD_MS = 1_800L

        /** What Share hands on: every saved file in the order they arrived, or at least the first one saved. */
        fun <T> shareUris(names: List<String>, found: Map<String, T>, firstSaved: T?): List<T> =
            names.mapNotNull { found[it] }.ifEmpty { listOfNotNull(firstSaved) }

        fun choose(cardOn: Boolean, overlayAllowed: Boolean, locked: Boolean, onHome: Boolean, appInFront: Boolean): ReceivedSurface = when {
            appInFront -> IN_APP
            locked -> NOTIFICATION_ONLY
            onHome -> HOME_EFFECT
            !overlayAllowed -> NOTIFICATION_ONLY
            !cardOn -> BAR_ONLY
            else -> DROP_CARD
        }

        /** "Received IMG_0412.jpg" or "Received 4 files". */
        fun title(names: List<String>): String =
            if (names.size == 1) "Received ${names[0]}" else "Received ${names.size} files"

        /** "From Studio PC · 61.0 MB". */
        fun fromLine(sender: String, totalBytes: Long): String = "From $sender · ${Sizes.format(totalBytes)}"

        /** "Checked · saved to Gallery" or "Checked · saved to Downloads". */
        fun savedLine(toGallery: Boolean): String = "Checked · saved to ${if (toGallery) "Gallery" else "Downloads"}"

        /** One file opens straight away; several open FastShare's received view. */
        fun opensInApp(count: Int): Boolean = count > 1

        // The narrowest type that covers every file: "image/jpeg", "image/*" or any type at all.
        fun shareType(mimes: List<String>): String {
            if (mimes.isEmpty() || mimes.any { '/' !in it }) return "*/*"
            if (mimes.distinct().size == 1) return mimes[0]
            val top = mimes.map { it.substringBefore('/') }.distinct()
            return if (top.size == 1) "${top[0]}/*" else "*/*"
        }
    }
}
