package com.fastshare.android.model

import java.util.Locale

/** Files that can run something when opened: the prompt marks them, so nobody installs an app from a stranger by accident. */
object RiskyFiles {
    private val extensions = setOf("apk", "exe", "msi", "bat", "cmd", "ps1", "js", "vbs", "scr", "jar")

    fun isRisky(name: String): Boolean = extension(name) in extensions

    /** "App" for an Android app, "Program" for anything else that runs. */
    fun label(name: String): String = if (extension(name) == "apk") "App" else "Program"

    /** The warning under the tiles, naming the first risky file, or null when there is none. */
    fun note(names: List<String>): String? {
        val first = names.firstOrNull(::isRisky) ?: return null
        return if (extension(first) == "apk") "Includes an app ($first). Only install apps from people you trust."
        else "Includes a program ($first). Only run programs from people you trust."
    }

    // Windows drops trailing dots and spaces when it saves a file, so "setup.exe. " is saved as setup.exe.
    private fun extension(name: String): String =
        name.trimEnd('.', ' ').substringAfterLast('.', "").lowercase(Locale.ROOT)
}
