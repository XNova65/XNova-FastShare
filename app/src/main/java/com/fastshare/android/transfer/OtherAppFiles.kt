package com.fastshare.android.transfer

import android.content.ContentProviderClient
import android.content.ContentResolver
import android.content.Context
import android.content.res.AssetFileDescriptor
import android.database.Cursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.os.RemoteException
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.io.InputStream

/**
 * Reads files that belong to other apps (Jio Cloud, Google Drive, Google Photos, a file manager) without tying FastShare's
 * life to theirs.
 *
 * Android's usual way (ContentResolver.openInputStream, query...) keeps a "stable" link to the app that holds the file for
 * as long as the stream or cursor is open, and when that app stops, Android stops every app linked that way too. Seen on a
 * Galaxy M35: "Killing com.fastshare.android: depends on provider jio.cloud.drive/... in dying", so choosing files from
 * Jio Cloud closed FastShare and lost the selection. Here every read goes through an unstable client that is let go as
 * soon as the stream, descriptor or cursor is handed back: if the other app stops, FastShare gets an [AppStopped] error.
 *
 * Files from a cloud ([isOnThisPhone] false) are downloaded into FastShare's own storage first ([download]), like Quick
 * Share does with Drive and Photos, so a send never depends on the cloud app staying up.
 */
object OtherAppFiles {
    /** The app holding a file stopped while FastShare was reading it. [app] is its name, as the phone shows it. */
    class AppStopped(val app: String, cause: Throwable?) : IOException("$app stopped while FastShare was reading a file", cause)

    /** The phone's own storage: files, photos and downloads on the phone itself. Anything else may be in a cloud. */
    private val onThisPhone = setOf(
        "media",
        "com.android.externalstorage.documents",
        "com.android.providers.media.documents",
        "com.android.providers.downloads.documents",
        "downloads",
    )

    /** Whether [uri] is a file on this phone (a path, the phone's storage or FastShare's own), not one an app may fetch from a cloud. */
    fun isOnThisPhone(context: Context, uri: Uri): Boolean {
        if (uri.scheme != ContentResolver.SCHEME_CONTENT) return true
        val authority = uri.authority ?: return true
        return authority in onThisPhone || authority.startsWith(context.packageName)
    }

    /** The name of the app that holds [uri], such as "JioAICloud", or "The app that has this file". */
    fun appName(context: Context, uri: Uri): String = runCatching {
        val pm = context.packageManager
        val provider = pm.resolveContentProvider(uri.authority ?: return@runCatching null, 0) ?: return@runCatching null
        provider.applicationInfo.loadLabel(pm).toString().ifBlank { null }
    }.getOrNull() ?: "The app that has this file"

    /** Like ContentResolver.openInputStream. */
    fun openInput(context: Context, uri: Uri): InputStream? {
        if (uri.scheme != ContentResolver.SCHEME_CONTENT) return context.contentResolver.openInputStream(uri)
        return openAsset(context, uri)?.createInputStream()
    }

    /** Like ContentResolver.openFileDescriptor(uri, "r"): only a whole file, never part of one. */
    fun openFile(context: Context, uri: Uri): ParcelFileDescriptor? {
        if (uri.scheme != ContentResolver.SCHEME_CONTENT) return context.contentResolver.openFileDescriptor(uri, "r")
        val asset = openAsset(context, uri) ?: return null
        if (asset.declaredLength < 0) return asset.parcelFileDescriptor
        runCatching { asset.close() }
        throw FileNotFoundException("Not a whole file")
    }

    /** Like ContentResolver.query with no selection or order. */
    fun query(context: Context, uri: Uri, projection: Array<String>?): Cursor? {
        if (uri.scheme != ContentResolver.SCHEME_CONTENT) return context.contentResolver.query(uri, projection, null, null, null)
        return withApp(context, uri) { it.query(uri, projection, null, null, null) }
    }

    /** Like ContentResolver.getType. */
    fun type(context: Context, uri: Uri): String? {
        if (uri.scheme != ContentResolver.SCHEME_CONTENT) return context.contentResolver.getType(uri)
        return runCatching { withApp(context, uri) { it.getType(uri) } }.getOrNull()
    }

    private fun openAsset(context: Context, uri: Uri): AssetFileDescriptor? =
        // "r" is what ContentResolver.openAssetFileDescriptor asks for, as a file of any type.
        withApp(context, uri) { it.openTypedAssetFileDescriptor(uri, "*/*", null) }

    private inline fun <T> withApp(context: Context, uri: Uri, read: (ContentProviderClient) -> T): T {
        val client = context.contentResolver.acquireUnstableContentProviderClient(uri)
            ?: throw FileNotFoundException("No app has this file any more")
        try {
            return read(client)
        } catch (stopped: RemoteException) {
            // DeadObjectException included: the app stopped. ContentResolver would retry with a stable link; never here.
            throw AppStopped(appName(context, uri), stopped)
        } finally {
            client.close()
        }
    }

    /** A new place for a downloaded copy of a file named [name]: its own folder, so names never clash. */
    fun downloadFile(context: Context, name: String): File =
        File(File(downloadsDir(context), java.util.UUID.randomUUID().toString()), name)

    private fun downloadsDir(context: Context) = File(context.cacheDir, "cloud")

    /** Deletes the downloaded copies none of [inUse] points at (sent and cleared, removed, or replaced). */
    fun deleteUnusedDownloads(context: Context, inUse: Collection<Uri>) {
        val kept = inUse.mapNotNullTo(HashSet()) { uri -> uri.takeIf { it.scheme == "file" }?.path?.let { File(it).parentFile?.absolutePath } }
        downloadsDir(context).listFiles()?.forEach { folder -> if (folder.absolutePath !in kept) folder.deleteRecursively() }
    }

    /**
     * Copies [uri] into [into] (a new file), reporting the bytes copied so far to [progress] about every 256 KB. The copy is
     * deleted if anything goes wrong. Throws [AppStopped] when the app holding the file stops, IOException otherwise.
     * [expected] is the size the app gave, or null: a copy that ends short of it (the app stopped and its pipe just
     * closed) is an error, never a smaller file sent as if whole.
     */
    fun download(context: Context, uri: Uri, into: File, expected: Long? = null, progress: (Long) -> Unit = {}): Long {
        into.parentFile?.mkdirs()
        try {
            val input = openInput(context, uri) ?: throw FileNotFoundException("Couldn't open the file")
            var copied = 0L
            input.use { from ->
                into.outputStream().use { to ->
                    val buffer = ByteArray(256 * 1024)
                    while (true) {
                        val read = try {
                            from.read(buffer)
                        } catch (broken: IOException) {
                            // A pipe from an app that stopped breaks here: said as that app stopping.
                            throw AppStopped(appName(context, uri), broken)
                        }
                        if (read < 0) break
                        to.write(buffer, 0, read)
                        copied += read
                        progress(copied)
                    }
                }
            }
            if (expected != null && copied < expected) throw AppStopped(appName(context, uri), null)
            return copied
        } catch (error: Throwable) {
            into.delete()
            throw error
        }
    }
}
