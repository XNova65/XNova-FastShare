package com.fastshare.android

import com.fastshare.android.model.IncomingOffer
import java.util.Locale

/**
 * The words on the "someone wants to send" pop-up (Penpot: "File type icons", board 29). The title is short so the
 * collapsed pop-up shows it whole; the line under it says what and how big.
 */
object IncomingPrompt {
    /** True when the title says "Folder from …": the pop-up's icon uses the same answer, so the two always agree. */
    fun isFolder(offer: IncomingOffer): Boolean = oneFolder(offer) != null

    private fun oneFolder(offer: IncomingOffer): String? =
        offer.files.map { it.folder?.substringBefore('/') }.distinct().singleOrNull()

    /** "File from MS234", "3 files from Office PC", "Folder from M35". */
    fun title(offer: IncomingOffer): String = when {
        oneFolder(offer) != null -> "Folder from ${offer.senderName}"
        offer.files.size == 1 -> "File from ${offer.senderName}"
        else -> "${offer.files.size} files from ${offer.senderName}"
    }

    /** "SENETRY V10.1 (1).zip · 120 MB", "a.pdf and 2 more · 2.0 GB", "Trip · 2 files · 4 KB". */
    fun line(offer: IncomingOffer): String {
        val total = size(offer.files.sumOf { it.size })
        val folder = oneFolder(offer)
        return when {
            folder != null -> "$folder · ${offer.files.size} ${if (offer.files.size == 1) "file" else "files"} · $total"
            offer.files.size == 1 -> "${offer.files.first().name} · $total"
            else -> "${offer.files.first().name} and ${offer.files.size - 1} more · $total"
        }
    }

    fun size(bytes: Long): String = com.fastshare.android.model.Sizes.format(bytes)

    /** Under "MS234 stopped waiting", once an offer expired with no answer. */
    const val STOPPED_LINE = "Ask them to send again."

    fun stoppedTitle(sender: String): String = "${sender.ifBlank { "The sender" }} stopped waiting"

    /** Said when Accept or Decline is tapped on an offer that has already expired, rather than nothing at all. */
    fun stoppedMessage(sender: String): String = "${stoppedTitle(sender)}. $STOPPED_LINE"


    /** What a locked phone shows of a request: no sender name. */
    const val PUBLIC_REQUEST = "A send request"

    /** What a locked phone shows of a request that expired: no sender name. */
    const val PUBLIC_EXPIRED = "A send request expired"
}
