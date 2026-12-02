package com.fastshare.android.model

/** The headline of a finished transfer, from the receiver's status line ("Received 3 verified file(s) in your FastShare folders"). */
object DoneTitle {
    private val where = listOf(" in your FastShare folders", " in Downloads")

    fun from(message: String): String =
        where.fold(message) { text, suffix -> text.substringBefore(suffix) }
            .replace(" verified", "").replace(" 1 file(s)", " 1 file").replace("file(s)", "files")
}
