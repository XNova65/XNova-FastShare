package com.fastshare.android.model

/**
 * Chosen files can stop being readable while they sit selected: the app that shared one (a file manager, say) took
 * its permission back. Such a file would only fail in the middle of a send, so it is dropped before that.
 */
object SelectionCheck {
    /** The files that can still be read, in order, and how many could not. */
    fun <T> readableOnly(files: List<T>, canRead: (T) -> Boolean): Pair<List<T>, Int> {
        val kept = files.filter { runCatching { canRead(it) }.getOrDefault(false) }
        return kept to files.size - kept.size
    }
}
