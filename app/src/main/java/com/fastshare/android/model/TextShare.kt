package com.fastshare.android.model

import android.content.Context
import java.io.File
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Text and links travel as small files named "FastShare text ....txt", so every device that can receive a file can
 * receive text too. The receiving phone copies such a file's text to the clipboard. Same rules as the PC app.
 */
object TextShare {
    const val PREFIX = "FastShare text "
    /** Longer text stays an ordinary file: it is not something to paste. */
    const val MAX_BYTES = 64 * 1024

    fun isTextName(name: String): Boolean = name.startsWith(PREFIX) && name.endsWith(".txt", ignoreCase = true)

    fun isTextFile(name: String, sizeBytes: Long): Boolean = isTextName(name) && sizeBytes in 1..MAX_BYTES

    /** Strict UTF-8: a file that only has the right name but holds binary data is not text. Null if it isn't text. */
    fun decode(bytes: ByteArray): String? {
        if (bytes.isEmpty() || bytes.size > MAX_BYTES) return null
        return runCatching {
            Charsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(bytes)).toString().trimStart('﻿')
        }.getOrNull()
    }

    /** Writes [text] to a new shared-text file in this app's cache and returns it, or null if it can't be sent as text. */
    fun createFile(context: Context, text: String): File? {
        if (text.isBlank()) return null
        val bytes = text.toByteArray(Charsets.UTF_8)
        if (bytes.size > MAX_BYTES) return null
        val directory = File(context.cacheDir, "text").apply { mkdirs() }
        val stamp = SimpleDateFormat("yyyy-MM-dd HH-mm-ss", Locale.US).format(Date())
        return File(directory, "$PREFIX$stamp.txt").also { it.writeBytes(bytes) }
    }
}
