package com.fastshare.android.transfer

/**
 * A Google Docs, Sheets or Slides file (a "virtual" document) has no bytes of its own: its app turns it into a real file
 * of one of the types it offers. FastShare asks for an Office file first, so it stays editable on the other side, then a
 * PDF, then whatever real type comes first.
 */
object CloudExport {
    private const val OFFICE = "application/vnd.openxmlformats-officedocument."

    fun pick(offered: List<String>): String? {
        val real = offered.filter { '*' !in it }
        return real.firstOrNull { it.startsWith(OFFICE) }
            ?: real.firstOrNull { it == "application/pdf" }
            ?: real.firstOrNull()
    }

    /** "Talk" exported as pptx is "Talk.pptx"; a name that already ends that way is kept. */
    fun nameFor(name: String, extension: String): String =
        if (name.endsWith(".$extension", ignoreCase = true)) name else "$name.$extension"
}
