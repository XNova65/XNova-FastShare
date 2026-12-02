package com.fastshare.android.model

/** The words shown when files were added to a send that is running. */
object AddedFilesCopy {
    fun subtitle(count: Int?): String? = when {
        count == null || count <= 0 -> null
        count == 1 -> "1 just added · it goes next"
        else -> "$count just added · they go next"
    }
}
