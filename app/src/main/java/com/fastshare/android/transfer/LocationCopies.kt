package com.fastshare.android.transfer

import android.content.Context
import android.net.Uri
import android.os.Build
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
 * Fails closed: a photo whose details can't be read, or that still has a location after cleaning, is left out.
 * Making and deleting copies happens on one thread (the controller's selection worker), so a copy is never deleted
 * before it is in the selection.
 */
class LocationCopies {
    /** Each copy's address and the chosen file it was made from. */
    private val originals = java.util.concurrent.ConcurrentHashMap<Uri, SelectedFile>()
    /** Chosen photos checked and found without a location: they go as they are. */
    private val checked = java.util.Collections.newSetFromMap(java.util.concurrent.ConcurrentHashMap<Uri, Boolean>())

    /** What cleaning gave: the files to send (copies in place of photos) and how many photos had to be left out. */
    data class Cleaned(val files: List<SelectedFile>, val leftOut: Int)

    fun originalUri(uri: Uri): Uri = originals[uri]?.uri ?: uri

    private fun isCopy(uri: Uri): Boolean = originals.containsKey(uri)

    /** True when a photo in [files] has not been cleaned or checked yet (it would go with its location). */
    fun needsCleaning(files: List<SelectedFile>): Boolean = files.any { file ->
        file.folder == null && PhotoPrivacy.isCleanable(file.name, file.mimeType) && !isCopy(file.uri) && file.uri !in checked
    }

    /**
     * Swaps each photo in [files] for a copy without its location. Files in a folder, non-photos and photos that had no
     * location go as they are. A photo whose location could not be removed is left out: it is never sent with it.
     */
    fun clean(context: Context, files: List<SelectedFile>): Cleaned {
        var leftOut = 0
        val out = files.mapNotNull { file ->
            if (file.folder != null || isCopy(file.uri) || file.uri in checked || !PhotoPrivacy.isCleanable(file.name, file.mimeType)) return@mapNotNull file
            val result = runCatching { cleanOne(context, file) }.onFailure { AppLog.w("Couldn't remove location from ${file.name}", it) }.getOrNull()
            if (result == null) leftOut++
            result
        }
        if (leftOut > 0) AppLog.i("Phase: $leftOut photo(s) left out, location could not be removed")
        return Cleaned(out, leftOut)
    }

    /** The originals in place of their copies (the switch was turned off). The copies are deleted later, by [deleteUnused]. */
    fun restore(files: List<SelectedFile>): List<SelectedFile> = files.map { originals[it.uri] ?: it }

    /** Deletes every copy that is not in [inUse]: once photos are sent, cleared or swapped, their copies go. */
    fun deleteUnused(inUse: Collection<Uri>) {
        val keep = inUse.toSet()
        originals.keys.filter { it !in keep }.forEach { uri ->
            originals.remove(uri)
            delete(uri)
        }
        checked.retainAll(keep)
    }

    private fun delete(uri: Uri) {
        val path = uri.path ?: return
        val file = File(path)
        file.delete()
        file.parentFile?.delete()
    }

    /** The photo's EXIF, read from a file descriptor where the provider gives one (needed for HEIC), else from a stream. */
    private fun readExif(context: Context, uri: Uri): ExifInterface {
        runCatching {
            context.contentResolver.openFileDescriptor(uri, "r")?.use { fd -> return ExifInterface(fd.fileDescriptor) }
        }
        return requireNotNull(context.contentResolver.openInputStream(uri)).use { ExifInterface(it) }
    }

    /** Reads only the photo's details (a JPEG's header, a PNG's chunks without the image), not the whole photo. */
    private fun scan(context: Context, uri: Uri): PhotoPrivacy.Scan =
        requireNotNull(context.contentResolver.openInputStream(uri)).use(PhotoPrivacy::scanMetadata)

    private fun cleanOne(context: Context, file: SelectedFile): SelectedFile? {
        if (!PhotoPrivacy.canRead(file.name, file.mimeType, Build.VERSION.SDK_INT)) return null
        val exif = readExif(context, file.uri)
        val bytes = scan(context, file.uri)
        // An EXIF block the phone couldn't read might hold a location: never sent unread.
        if (bytes.exifMarker && !parsed(exif)) return null
        if (!hasLocation(exif) && !bytes.xmpLocation) {
            checked.add(file.uri)
            return file
        }
        val directory = File(root(context), UUID.randomUUID().toString()).apply { mkdirs() }
        val copy = File(directory, file.name.substringAfterLast('/').ifEmpty { "photo" })
        try {
            requireNotNull(context.contentResolver.openInputStream(file.uri)).use { from ->
                copy.outputStream().use { to -> from.copyTo(to, 1024 * 1024) }
            }
            removeLocation(copy, file, dropXmp = bytes.xmpLocation)
            // Checked again from the file itself, all of it: a copy that still has a location is never sent.
            // Dropping XMP also drops Motion Photo and Ultra HDR details, so such a photo arrives as a still image.
            val after = ExifInterface(copy.path)
            val afterBytes = copy.inputStream().use(PhotoPrivacy::scan)
            if (hasLocation(after) || afterBytes.xmpLocation || (afterBytes.exifMarker && !parsed(after))) {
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

    private fun removeLocation(copy: File, file: SelectedFile, dropXmp: Boolean) {
        if (!PhotoPrivacy.blanksInPlace(file.name, file.mimeType)) {
            // JPEG, PNG and WebP: the GPS entries (and XMP holding a location) are taken out and the file is written again.
            val ok = runCatching {
                val exif = ExifInterface(copy.path)
                GPS_TAGS.forEach { exif.setAttribute(it, null) }
                if (dropXmp) exif.setAttribute(ExifInterface.TAG_XMP, null)
                exif.saveAttributes()
            }.onFailure { AppLog.w("Rewriting ${file.name} failed; blanking its GPS data instead", it) }.isSuccess
            if (ok) return
        }
        // HEIC and DNG can't be written by ExifInterface: the GPS values are overwritten with zeros in place, so the size
        // and the file's structure stay. XMP there can't be removed, so such a photo fails the check after and is left out.
        val exif = ExifInterface(copy.path)
        val ranges = GPS_TAGS.mapNotNull { tag -> runCatching { exif.getAttributeRange(tag) }.getOrNull() }
        RandomAccessFile(copy, "rw").use { raf ->
            ranges.forEach { (offset, length) ->
                if (offset < 0 || length <= 0 || length > MAX_GPS_VALUE || offset + length > raf.length()) return@forEach
                raf.seek(offset)
                raf.write(ByteArray(length.toInt()))
            }
        }
    }

    companion object {
        private const val DIRECTORY = "no-location"
        /** No GPS value is anywhere near this big; a bigger range is not trusted to be one. */
        private const val MAX_GPS_VALUE = 4096L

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

        /** Whether ExifInterface understood the EXIF block: a camera photo has at least one of these. */
        private fun parsed(exif: ExifInterface): Boolean = PARSED_HINTS.any { exif.getAttribute(it) != null }

        private val PARSED_HINTS = listOf(
            ExifInterface.TAG_MAKE, ExifInterface.TAG_MODEL, ExifInterface.TAG_DATETIME, ExifInterface.TAG_DATETIME_ORIGINAL,
            ExifInterface.TAG_ORIENTATION, ExifInterface.TAG_EXIF_VERSION, ExifInterface.TAG_SOFTWARE,
            ExifInterface.TAG_X_RESOLUTION, ExifInterface.TAG_GPS_VERSION_ID, ExifInterface.TAG_GPS_LATITUDE,
            ExifInterface.TAG_PIXEL_X_DIMENSION, ExifInterface.TAG_EXPOSURE_TIME, ExifInterface.TAG_Y_RESOLUTION,
            ExifInterface.TAG_RESOLUTION_UNIT, ExifInterface.TAG_COLOR_SPACE, ExifInterface.TAG_IMAGE_DESCRIPTION,
            ExifInterface.TAG_ARTIST, ExifInterface.TAG_COPYRIGHT, ExifInterface.TAG_USER_COMMENT,
        )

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
