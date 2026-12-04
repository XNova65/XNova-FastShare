package com.fastshare.android.transfer

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import com.fastshare.android.AppLog
import com.fastshare.android.model.ReadFrom
import com.fastshare.android.model.SelectedFile
import com.fastshare.android.model.VideoLocation
import java.io.FileNotFoundException
import java.io.InputStream
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * Chosen videos as they are sent with "Send location with photos and videos" off: no copy is made. Each stands for its
 * original, read again at send time through [VideoLocation.PatchedStream], with its location blanked and its details
 * checked to be the same as when it was chosen. Lives only while the app runs, like the photo copies.
 */
object NoLocationVideos {
    private const val SUFFIX = ReadFrom.NO_LOCATION_SUFFIX

    class Entry(val original: Uri, val name: String, val mime: String, val prepared: VideoLocation.Prepared)

    private val entries = ConcurrentHashMap<String, Entry>()

    /** Registers [file] as checked into [prepared], and gives the address it is sent from. */
    fun add(context: Context, file: SelectedFile, prepared: VideoLocation.Prepared): Uri {
        val id = UUID.randomUUID().toString()
        entries[id] = Entry(file.uri, file.name, file.mimeType, prepared)
        return Uri.Builder().scheme("content").authority(context.packageName + SUFFIX).appendPath(id)
            .appendPath(file.name.substringAfterLast('/').ifEmpty { "video" }).build()
    }

    fun isOurs(uri: Uri): Boolean = ReadFrom.isWithoutLocation(uri.toString())

    fun entry(uri: Uri): Entry? = ReadFrom.idOf(uri.toString())?.let(entries::get)

    fun remove(uri: Uri) {
        uri.pathSegments.firstOrNull()?.let(entries::remove)
    }

    fun clear() = entries.clear()

    /**
     * Where to draw a preview from: the original (the picture stays on this phone, so its location doesn't matter), or
     * [uri] itself if it isn't ours. Never the version without location: that is a one-way pipe a thumbnail reader
     * can't seek in, so it gets no picture.
     */
    fun previewUri(uri: Uri): Uri {
        val address = uri.toString()
        val preview = ReadFrom.preview(address) { id -> entries[id]?.original?.toString() }
        return if (preview == address) uri else Uri.parse(preview)
    }

    /** The video as it is sent. The original is opened exactly as it was when it was checked. */
    fun open(context: Context, uri: Uri): InputStream {
        val entry = entry(uri) ?: throw FileNotFoundException("This video is no longer chosen")
        val original = context.contentResolver.openInputStream(entry.original) ?: throw FileNotFoundException("Couldn't open ${entry.name}")
        return VideoLocation.PatchedStream(original, entry.prepared)
    }
}

/**
 * Lets anything in the app that opens a chosen video by its address get the version without location (the send paths
 * call [NoLocationVideos.open] directly, without a pipe). Not exported.
 */
class NoLocationProvider : ContentProvider() {
    override fun onCreate(): Boolean = true

    override fun query(uri: Uri, projection: Array<out String>?, selection: String?, selectionArgs: Array<out String>?, sortOrder: String?): Cursor? {
        val entry = NoLocationVideos.entry(uri) ?: return null
        val columns = projection ?: arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE)
        return MatrixCursor(columns, 1).apply {
            addRow(columns.map { column ->
                when (column) {
                    OpenableColumns.DISPLAY_NAME -> entry.name
                    OpenableColumns.SIZE -> entry.prepared.size
                    else -> null
                }
            })
        }
    }

    override fun getType(uri: Uri): String? = NoLocationVideos.entry(uri)?.mime

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        if (mode != "r") throw FileNotFoundException("Read only")
        val context = requireNotNull(context)
        val source = NoLocationVideos.open(context, uri)
        val (read, write) = ParcelFileDescriptor.createReliablePipe()
        Thread({
            try {
                // Closed by hand: a failure must reach the reader as an error, never as a clean (short) end.
                source.use { input -> input.copyTo(java.io.FileOutputStream(write.fileDescriptor), 256 * 1024) }
                write.close()
            } catch (error: Exception) {
                if (ReadFrom.readerLeftEarly(error)) {
                    // The reader had what it needed (a player or thumbnail maker that read the start) and closed its end.
                    runCatching { write.close() }
                } else {
                    AppLog.w("A video without location couldn't be read", error)
                    runCatching { write.closeWithError(error.message ?: "The video couldn't be read") }
                }
            }
        }, "no-location-video").start()
        return read
    }

    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = 0
}
