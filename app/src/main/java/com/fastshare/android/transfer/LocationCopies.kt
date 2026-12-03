package com.fastshare.android.transfer

import android.content.Context
import android.net.Uri
import androidx.exifinterface.media.ExifInterface
import com.fastshare.android.AppLog
import com.fastshare.android.model.PhotoPrivacy
import com.fastshare.android.model.SelectedFile
import java.io.File
import java.io.RandomAccessFile
import java.util.UUID

/**
 * "Remove location from photos": a photo is sent from a private copy with its GPS data taken out. The original is never
 * changed. A copy lives only while its photo is chosen, and every copy left over is deleted when the app starts.
 */
class LocationCopies {
    /** Each copy's address and the chosen file it was made from. */
    private val originals = java.util.concurrent.ConcurrentHashMap<Uri, SelectedFile>()

    /** What cleaning gave: the files to send (copies in place of photos) and how many photos had to be left out. */
    data class Cleaned(val files: List<SelectedFile>, val leftOut: Int)

    /** The chosen file a copy was made from, or the file itself when it isn't a copy. */
    fun original(file: SelectedFile): SelectedFile = originals[file.uri] ?: file

    fun originalUri(uri: Uri): Uri = originals[uri]?.uri ?: uri

    fun isCopy(uri: Uri): Boolean = originals.containsKey(uri)

    /**
     * Swaps each photo in [files] for a copy without its location. Files in a folder, non-photos and photos that had no
     * location go as they are. A photo whose location could not be removed is left out: it is never sent with it.
     */
    fun clean(context: Context, files: List<SelectedFile>): Cleaned {
        var leftOut = 0
        val out = files.mapNotNull { file ->
            if (file.folder != null || isCopy(file.uri) || !PhotoPrivacy.isCleanable(file.name, file.mimeType)) return@mapNotNull file
            val result = runCatching { cleanOne(context, file) }.onFailure { AppLog.w("Couldn't remove location from ${file.name}", it) }.getOrNull()
            if (result == null) leftOut++
            result
        }
        if (leftOut > 0) AppLog.i("Phase: $leftOut photo(s) left out, location could not be removed")
        return Cleaned(out, leftOut)
    }

    /** The originals back in place of their copies (the switch was turned off); the copies are deleted. */
    fun restore(files: List<SelectedFile>): List<SelectedFile> = files.map { file ->
        val original = originals.remove(file.uri) ?: return@map file
        delete(file.uri)
        original
    }

    /** Deletes every copy that is not in [inUse]: once photos are sent, cleared or swapped, their copies go. */
    fun deleteUnused(inUse: Collection<Uri>) {
        val keep = inUse.toSet()
        originals.keys.filter { it !in keep }.forEach { uri ->
            originals.remove(uri)
            delete(uri)
        }
    }

    private fun delete(uri: Uri) {
        val path = uri.path ?: return
        val file = File(path)
        file.delete()
        file.parentFile?.delete()
    }

    private fun cleanOne(context: Context, file: SelectedFile): SelectedFile? {
        // Nothing to remove: the photo goes as it is, with no copy.
        val input = context.contentResolver.openInputStream(file.uri) ?: return null
        val hadLocation = input.use { hasLocation(ExifInterface(it)) }
        if (!hadLocation) return file
        val directory = File(root(context), UUID.randomUUID().toString()).apply { mkdirs() }
        val copy = File(directory, file.name.substringAfterLast('/').ifEmpty { "photo" })
        try {
            requireNotNull(context.contentResolver.openInputStream(file.uri)).use { from ->
                copy.outputStream().use { to -> from.copyTo(to, 1024 * 1024) }
            }
            removeLocation(copy, file)
            // Checked again from the file itself: a copy that still has a location is never sent.
            if (hasLocation(ExifInterface(copy.path))) {
                directory.deleteRecursively()
                return null
            }
        } catch (error: Throwable) {
            directory.deleteRecursively()
            throw error
        }
        val cleaned = file.copy(uri = Uri.fromFile(copy), size = copy.length(), sizeKnown = true)
        originals[cleaned.uri] = file
        return cleaned
    }

    private fun removeLocation(copy: File, file: SelectedFile) {
        val writable = !isHeif(file)
        if (writable) {
            // JPEG and PNG: the GPS entries are taken out and the file is written again.
            val ok = runCatching {
                val exif = ExifInterface(copy.path)
                GPS_TAGS.forEach { exif.setAttribute(it, null) }
                exif.saveAttributes()
            }.onFailure { AppLog.w("Rewriting ${file.name} failed; blanking its GPS data instead", it) }.isSuccess
            if (ok) return
        }
        // HEIC can't be written by ExifInterface: its GPS values are overwritten with zeros in place, so the size stays.
        val exif = ExifInterface(copy.path)
        val ranges = GPS_TAGS.mapNotNull { tag -> runCatching { exif.getAttributeRange(tag) }.getOrNull() }
        RandomAccessFile(copy, "rw").use { raf ->
            ranges.forEach { (offset, length) ->
                if (offset < 0 || length <= 0 || offset + length > raf.length()) return@forEach
                raf.seek(offset)
                raf.write(ByteArray(length.toInt()))
            }
        }
    }

    private fun isHeif(file: SelectedFile): Boolean =
        file.mimeType.lowercase().let { it == "image/heic" || it == "image/heif" } ||
            file.name.substringAfterLast('.', "").lowercase().let { it == "heic" || it == "heif" }

    companion object {
        private const val DIRECTORY = "no-location"

        private fun root(context: Context) = File(context.cacheDir, DIRECTORY)

        /** Copies from an earlier run are no longer chosen: they all go. */
        fun deleteAll(context: Context) {
            runCatching { root(context).deleteRecursively() }
        }

        /** True when the photo says where it was taken: a position that is there and not zero. */
        fun hasLocation(exif: ExifInterface): Boolean {
            if (exif.latLong != null) return true
            return listOf(ExifInterface.TAG_GPS_LATITUDE, ExifInterface.TAG_GPS_LONGITUDE).any { tag ->
                exif.getAttribute(tag)?.split(',')?.any { part -> part.substringBefore('/').trim().toDoubleOrNull()?.let { it != 0.0 } == true } == true
            }
        }

        private val GPS_TAGS = listOf(
            ExifInterface.TAG_GPS_VERSION_ID, ExifInterface.TAG_GPS_LATITUDE_REF, ExifInterface.TAG_GPS_LATITUDE,
            ExifInterface.TAG_GPS_LONGITUDE_REF, ExifInterface.TAG_GPS_LONGITUDE, ExifInterface.TAG_GPS_ALTITUDE_REF,
            ExifInterface.TAG_GPS_ALTITUDE, ExifInterface.TAG_GPS_TIMESTAMP, ExifInterface.TAG_GPS_SATELLITES,
            ExifInterface.TAG_GPS_STATUS, ExifInterface.TAG_GPS_MEASURE_MODE, ExifInterface.TAG_GPS_DOP,
            ExifInterface.TAG_GPS_SPEED_REF, ExifInterface.TAG_GPS_SPEED, ExifInterface.TAG_GPS_TRACK_REF,
            ExifInterface.TAG_GPS_TRACK, ExifInterface.TAG_GPS_IMG_DIRECTION_REF, ExifInterface.TAG_GPS_IMG_DIRECTION,
            ExifInterface.TAG_GPS_MAP_DATUM, ExifInterface.TAG_GPS_DEST_LATITUDE_REF, ExifInterface.TAG_GPS_DEST_LATITUDE,
            ExifInterface.TAG_GPS_DEST_LONGITUDE_REF, ExifInterface.TAG_GPS_DEST_LONGITUDE, ExifInterface.TAG_GPS_DEST_BEARING_REF,
            ExifInterface.TAG_GPS_DEST_BEARING, ExifInterface.TAG_GPS_DEST_DISTANCE_REF, ExifInterface.TAG_GPS_DEST_DISTANCE,
            ExifInterface.TAG_GPS_PROCESSING_METHOD, ExifInterface.TAG_GPS_AREA_INFORMATION, ExifInterface.TAG_GPS_DATESTAMP,
            ExifInterface.TAG_GPS_DIFFERENTIAL, ExifInterface.TAG_GPS_H_POSITIONING_ERROR,
        )
    }
}
