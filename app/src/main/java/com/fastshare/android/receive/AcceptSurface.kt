package com.fastshare.android.receive

import com.fastshare.android.model.IncomingOffer
import com.fastshare.android.model.RiskyFiles
import com.fastshare.android.model.Sizes

/**
 * Where "someone wants to send" is asked (Penpot board 30, "Accept over apps · C · drops from the top").
 * Over another app or the home screen the card drops from the top whenever FastShare may draw over apps: some phones
 * (MIUI) never let a notification pop up, so it would only wait unseen in the shade.
 */
enum class AcceptSurface {
    /** Another app is in front: the card drops from the top, and the notification stays as a quiet record. */
    DROP_CARD,
    /** The home screen without permission to draw over apps: the heads-up notification. */
    HOME_EFFECT,
    /** Locked, or no permission to draw over apps: the notification alone. */
    NOTIFICATION_ONLY,
    /** FastShare itself is in front: its own sheet asks. */
    IN_APP_SHEET;

    companion object {
        fun choose(overlayAllowed: Boolean, locked: Boolean, onHome: Boolean, appInFront: Boolean): AcceptSurface = when {
            appInFront -> IN_APP_SHEET
            locked -> NOTIFICATION_ONLY
            !overlayAllowed -> if (onHome) HOME_EFFECT else NOTIFICATION_ONLY
            else -> DROP_CARD
        }

        /** Whole seconds left in the ring, rounded up so "0" only shows once time is really up. */
        fun countdown(remainingMillis: Long): String =
            if (remainingMillis <= 0) "0" else ((remainingMillis + 999) / 1_000).toString()

        /** How much of the ring is still drawn, 1 when the offer arrives and 0 when it times out. */
        fun fractionLeft(remainingMillis: Long, totalMillis: Long): Float =
            if (totalMillis <= 0) 0f else (remainingMillis.toFloat() / totalMillis).coerceIn(0f, 1f)

        /** "wants to share 4 items · 61 MB". */
        fun shareLine(offer: IncomingOffer): String {
            val count = offer.files.size
            return "wants to share $count ${if (count == 1) "item" else "items"} · ${Sizes.format(offer.files.sumOf { it.size })}"
        }

        /** "⚠ Includes an app" or "⚠ Includes a program", only when something in the offer can run. */
        fun riskyBadge(names: List<String>): String? {
            val first = names.firstOrNull(RiskyFiles::isRisky) ?: return null
            return if (RiskyFiles.label(first) == "App") "⚠ Includes an app" else "⚠ Includes a program"
        }

        /** "Block Studio PC · Not paired", only for a device that isn't paired (the same rule as "Decline and block"). */
        fun blockLine(offer: IncomingOffer): String? =
            if (!offer.paired && offer.senderFingerprint != null) "Block ${offer.senderName} · Not paired" else null

        /**
         * Whether the picture shown is a video's frame (so it carries the play badge). [pictured] is the name of the
         * preview the picture was decoded from, kept with it: not simply the first preview, which may not decode.
         */
        fun picturedIsVideo(offer: IncomingOffer, pictured: String): Boolean {
            val file = offer.files.firstOrNull { it.name == pictured } ?: return false
            return FileKind.of(file.name, file.mimeType) == FileKind.VIDEO
        }
    }
}
