package com.fastshare.android

import android.content.Context
import android.util.Log
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * A small rolling log on the phone (about 1 MB), so problems can be traced after they happen.
 * It records events and errors only: never file contents, codes or keys.
 */
object AppLog {
    private const val TAG = "FastShare"
    private const val LIMIT = 512 * 1024L
    @Volatile private var file: File? = null
    private val stamp = SimpleDateFormat("MM-dd HH:mm:ss.SSS", Locale.US)

    fun init(context: Context) {
        if (file == null) file = File(context.applicationContext.filesDir, "log.txt")
    }

    /** Routine detail for logcat only; not kept in the file. */
    fun d(message: String) { Log.d(TAG, message) }
    fun i(message: String) = write("I", message, null)
    fun w(message: String, error: Throwable? = null) = write("W", message, error)
    fun e(message: String, error: Throwable? = null) = write("E", message, error)

    @Synchronized
    private fun write(level: String, message: String, error: Throwable?) {
        when (level) {
            "E" -> Log.e(TAG, message, error)
            "W" -> Log.w(TAG, message, error)
            else -> Log.i(TAG, message)
        }
        val target = file ?: return
        runCatching {
            if (target.length() > LIMIT) {
                // Keep one older file, so the log never grows past about 1 MB.
                val old = File(target.parentFile, "log.1.txt")
                old.delete()
                target.renameTo(old)
            }
            val line = buildString {
                append(stamp.format(Date())).append(' ').append(level).append(' ').append(message)
                if (error != null) append(" | ").append(error.javaClass.simpleName).append(": ").append(error.message)
                append('\n')
            }
            target.appendText(line)
        }
    }
}
