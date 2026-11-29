package com.fastshare.android

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import java.io.File

/** The picture behind the glass, chosen in Settings. Kept as a private copy so it survives the original being deleted. */
object Wallpaper {
    private val _version = MutableStateFlow(0)
    /** Changes whenever the wallpaper is set or cleared, so the screen reloads it. */
    val version: StateFlow<Int> = _version

    private fun file(context: Context) = File(context.filesDir, "wallpaper.jpg")

    fun isSet(context: Context) = file(context).isFile

    /** Copies [uri] in, scaled to screen size. False if it isn't a picture FastShare can read. */
    suspend fun set(context: Context, uri: Uri): Boolean = withContext(Dispatchers.IO) {
        val target = file(context)
        val temporary = File(target.parentFile, "wallpaper.tmp")
        try {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return@withContext false
            var sample = 1
            while (bounds.outHeight / (sample * 2) >= 1600 || bounds.outWidth / (sample * 2) >= 1600) sample *= 2
            val decoded = context.contentResolver.openInputStream(uri)?.use {
                BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample })
            } ?: return@withContext false
            val upright = rotatedUpright(context, uri, decoded)
            // JPEG has no transparency: put the picture on a dark base so a see-through PNG doesn't turn black by accident.
            val flat = Bitmap.createBitmap(upright.width, upright.height, Bitmap.Config.ARGB_8888).also { out ->
                android.graphics.Canvas(out).apply {
                    drawColor(0xFF101018.toInt())
                    drawBitmap(upright, 0f, 0f, null)
                }
            }
            temporary.outputStream().use { flat.compress(Bitmap.CompressFormat.JPEG, 90, it) }
            if (upright !== decoded) decoded.recycle()
            upright.recycle()
            flat.recycle()
            if (!temporary.renameTo(target)) {
                target.delete()
                if (!temporary.renameTo(target)) return@withContext false
            }
            _version.value++
            true
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (error: Throwable) {
            false
        } finally {
            if (temporary.exists()) temporary.delete()
        }
    }

    /** Camera photos store their turn in EXIF instead of in the pixels. */
    private fun rotatedUpright(context: Context, uri: Uri, bitmap: Bitmap): Bitmap {
        val orientation = runCatching {
            context.contentResolver.openInputStream(uri)?.use {
                android.media.ExifInterface(it).getAttributeInt(
                    android.media.ExifInterface.TAG_ORIENTATION, android.media.ExifInterface.ORIENTATION_NORMAL)
            }
        }.getOrNull() ?: android.media.ExifInterface.ORIENTATION_NORMAL
        val matrix = android.graphics.Matrix()
        when (orientation) {
            android.media.ExifInterface.ORIENTATION_ROTATE_90 -> matrix.postRotate(90f)
            android.media.ExifInterface.ORIENTATION_ROTATE_180 -> matrix.postRotate(180f)
            android.media.ExifInterface.ORIENTATION_ROTATE_270 -> matrix.postRotate(270f)
            android.media.ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.postScale(-1f, 1f)
            android.media.ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.postScale(1f, -1f)
            else -> return bitmap
        }
        return runCatching { Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true) }.getOrDefault(bitmap)
    }

    fun clear(context: Context) {
        file(context).delete()
        _version.value++
    }

    /** The chosen picture, or null for FastShare's own dusk scene. */
    fun load(context: Context): Bitmap? = file(context).takeIf { it.isFile }?.let { runCatching { BitmapFactory.decodeFile(it.path) }.getOrNull() }
}
