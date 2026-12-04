package com.fastshare.android.receive

import android.content.ContentUris
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.util.Size
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap

/** Loads the real pictures behind the previews: photo and video frames, album art, a PDF's first page. */
object Previews {
    private const val EDGE = 480

    fun load(context: Context, uri: Uri, kind: FileKind): ImageBitmap? = loadOrWhy(context, uri, kind).first

    /** The picture, or null and why not (the kind of error only, never a path). */
    fun loadOrWhy(context: Context, uri: Uri, kind: FileKind): Pair<ImageBitmap?, String?> = runCatching {
        val bitmap = when (kind) {
            FileKind.PHOTO, FileKind.VIDEO -> thumbnail(context, uri, kind == FileKind.VIDEO)
            FileKind.MUSIC -> albumArt(context, uri)
            FileKind.PDF -> pdfPage(context, uri)
            else -> null
        }
        bitmap?.asImageBitmap() to (if (bitmap == null) "nothing decoded" else null)
    }.getOrElse { null to (it.javaClass.simpleName) }

    /** The first lines of a text file, for the code preview. */
    fun firstLines(context: Context, uri: Uri, max: Int = 9): List<String> = runCatching {
        context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { reader ->
            generateSequence { reader.readLine() }.take(max).map { it.take(48) }.toList()
        }.orEmpty()
    }.getOrDefault(emptyList())

    /**
     * Decodes whatever part of a photo has arrived so far. JPEG decodes top-down, so the top develops
     * first and the rest stays empty until it comes in, which is the effect itself.
     */
    fun partialPhoto(context: Context, uri: Uri): ImageBitmap? = runCatching {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        if (bounds.outWidth <= 0) return null
        var sample = 1
        while (bounds.outWidth / (sample * 2) >= EDGE) sample *= 2
        context.contentResolver.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample })
        }?.asImageBitmap()
    }.getOrNull()

    /** The power-of-two step that decodes a [width] x [height] picture with its long side still at least [edge]. */
    fun sampleSize(width: Int, height: Int, edge: Int): Int {
        var sample = 1
        while (maxOf(width, height) / (sample * 2) >= edge) sample *= 2
        return sample
    }

    private fun thumbnail(context: Context, uri: Uri, video: Boolean): Bitmap? {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            try { return context.contentResolver.loadThumbnail(uri, Size(EDGE, EDGE), null) }
            catch (error: Exception) { com.fastshare.android.AppLog.w("Preview: the system thumbnail failed (${error.javaClass.simpleName}), decoding the file itself") }
        }
        // The fallback stays small too: a scaled video frame, and a photo decoded at a fraction of its size.
        if (video) return MediaMetadataRetriever().run {
            try {
                setDataSource(context, uri)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) getScaledFrameAtTime(1_000_000, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, EDGE, EDGE)
                else getFrameAtTime(1_000_000)
            } finally { release() }
        }
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        if (bounds.outWidth <= 0) return null
        return context.contentResolver.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sampleSize(bounds.outWidth, bounds.outHeight, EDGE) })
        }
    }

    private fun albumArt(context: Context, uri: Uri): Bitmap? = MediaMetadataRetriever().run {
        try {
            setDataSource(context, uri)
            embeddedPicture?.let { BitmapFactory.decodeByteArray(it, 0, it.size) }
        } finally { release() }
    }

    private fun pdfPage(context: Context, uri: Uri): Bitmap? =
        context.contentResolver.openFileDescriptor(uri, "r")?.use { descriptor ->
            PdfRenderer(descriptor).use { renderer ->
                if (renderer.pageCount == 0) return null
                renderer.openPage(0).use { page ->
                    val scale = EDGE.toFloat() / page.width
                    val bitmap = Bitmap.createBitmap(EDGE, (page.height * scale).toInt().coerceAtLeast(1), Bitmap.Config.ARGB_8888)
                    bitmap.eraseColor(Color.WHITE)
                    page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                    bitmap
                }
            }
        }

    /** Newest first; copies saved in the same second (DATE_ADDED is in seconds) are kept in a fixed order. */
    const val SAVED_ORDER = "${MediaStore.MediaColumns.DATE_ADDED} DESC, ${MediaStore.MediaColumns._ID} DESC"

    /** The DATE_ADDED (seconds) a copy saved by the receive begun at [sessionMillis] has at least, with 2 s to spare. */
    fun addedSince(sessionMillis: Long): Long = sessionMillis / 1000 - 2

    /** Where FastShare saved files with these names, newest first, so several photos can be shown. */
    fun findSaved(context: Context, names: List<String>): Map<String, Uri> =
        findSavedAll(context, names.associateWith { 1 }).mapValues { it.value.first() }

    /**
     * Up to [counts] saved copies of each name, newest first: a name sent twice in one transfer was saved twice
     * (the second as "name (1)"), and each file gets its own copy.
     */
    fun findSavedAll(context: Context, counts: Map<String, Int>, addedSinceSeconds: Long? = null): Map<String, List<Uri>> {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q || counts.isEmpty()) return emptyMap()
        val wanted = counts.keys
        val needed = counts.values.sum()
        val found = LinkedHashMap<String, MutableList<Uri>>()
        var total = 0
        // Photos and videos are saved in Pictures and Movies, everything else in Download.
        val places = listOf(
            MediaStore.Downloads.EXTERNAL_CONTENT_URI to "Download/FastShare%",
            MediaStore.Images.Media.EXTERNAL_CONTENT_URI to "Pictures/FastShare%",
            MediaStore.Video.Media.EXTERNAL_CONTENT_URI to "Movies/FastShare%",
        )
        // A name already taken is saved as "name (1).ext", so match on the name without that.
        val copy = Regex(" \\(\\d+\\)(?=\\.[^.]+$|$)")
        for ((collection, path) in places) {
            if (total >= needed) break
            runCatching {
                context.contentResolver.query(
                    collection,
                    arrayOf(MediaStore.MediaColumns._ID, MediaStore.MediaColumns.DISPLAY_NAME),
                    // With [addedSinceSeconds], only copies saved since then (this receive's own).
                    "${MediaStore.MediaColumns.RELATIVE_PATH} LIKE ?" +
                        (if (addedSinceSeconds != null) " AND ${MediaStore.MediaColumns.DATE_ADDED} >= ?" else ""),
                    listOfNotNull(path, addedSinceSeconds?.toString()).toTypedArray(),
                    SAVED_ORDER,
                )?.use { cursor ->
                    while (cursor.moveToNext() && total < needed) {
                        val name = copy.replace(cursor.getString(1) ?: continue, "")
                        if (name !in wanted) continue
                        val list = found.getOrPut(name) { ArrayList() }
                        if (list.size < counts.getValue(name)) {
                            list += ContentUris.withAppendedId(collection, cursor.getLong(0))
                            total++
                        }
                    }
                }
            }
        }
        return found
    }
}
