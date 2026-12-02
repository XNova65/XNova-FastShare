package com.fastshare.android

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import com.fastshare.android.receive.Previews

/** Opens a sent or received file in the app the phone uses for that kind of file. */
object FileOpen {
    /**
     * [uri] is the file's own address when known (a file you sent). Without it, a received file is looked up
     * by name in Pictures, Movies or Download/FastShare. Says so, instead of doing nothing, when the file is gone or no app opens it.
     */
    fun open(context: Context, name: String, mime: String, uri: Uri?) {
        val app = context.applicationContext
        Thread({
            val target = uri?.takeIf { readable(app, it) } ?: Previews.findSaved(app, listOf(name))[name]
            val type = target?.let { runCatching { app.contentResolver.getType(it) }.getOrNull() }
                ?: mime.takeIf { it.isNotBlank() && it != "application/octet-stream" } ?: "*/*"
            Handler(Looper.getMainLooper()).post {
                if (target == null) {
                    Toast.makeText(app, "Couldn't find $name. It may have been moved or deleted.", Toast.LENGTH_SHORT).show()
                    return@post
                }
                val view = Intent(Intent.ACTION_VIEW).setDataAndType(target, type)
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
                try {
                    context.startActivity(view)
                } catch (_: ActivityNotFoundException) {
                    Toast.makeText(app, "No app on this phone opens ${name.substringAfterLast('.', "this kind of")} files.", Toast.LENGTH_SHORT).show()
                } catch (_: SecurityException) {
                    Toast.makeText(app, "Couldn't open $name.", Toast.LENGTH_SHORT).show()
                }
            }
        }, "open-file").start()
    }

    /** Shows the FastShare downloads (for a whole folder, which has no single file to open). */
    fun showDownloads(context: Context) {
        runCatching { context.startActivity(Intent(android.app.DownloadManager.ACTION_VIEW_DOWNLOADS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
    }

    private fun readable(context: Context, uri: Uri) =
        runCatching { context.contentResolver.openAssetFileDescriptor(uri, "r")?.use { true } ?: false }.getOrDefault(false)
}
