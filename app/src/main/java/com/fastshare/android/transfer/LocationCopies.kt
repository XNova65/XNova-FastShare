package com.fastshare.android.transfer

import android.content.Context
import android.net.Uri
import android.os.Build
import androidx.exifinterface.media.ExifInterface
import com.fastshare.android.AppLog
import com.fastshare.android.model.JpegCut
import com.fastshare.android.model.JpegInfo
import com.fastshare.android.model.PhotoPrivacy
import com.fastshare.android.model.SelectedFile
import com.fastshare.android.model.VideoLocation
import java.io.File
import java.io.RandomAccessFile
import java.util.UUID

/**
 * "Send location with photos and videos" off (the default): a photo or video is sent from a private copy with its
 * location taken out. The original is never changed. A copy lives only while its photo is chosen, and every copy left over is deleted when the app starts.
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
    data class Cleaned(val files: List<SelectedFile>, val leftOut: Int, val leftOutVideos: Int = 0) {
        val leftOutPhotos: Int get() = leftOut - leftOutVideos
    }

    fun originalUri(uri: Uri): Uri = originals[uri]?.uri ?: uri

    /** Set when a photo was left out because the phone's storage was full, not because of what is in it. */
    @Volatile private var noSpace = false

    /** Whether the last photos left out were for lack of space; asking clears it. */
    fun takeNoSpace(): Boolean = noSpace.also { noSpace = false }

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
        var leftOutVideos = 0
        val out = files.mapNotNull { file ->
            if (file.folder != null || isCopy(file.uri) || file.uri in checked || !PhotoPrivacy.isCleanable(file.name, file.mimeType)) return@mapNotNull file
            val result = runCatching { cleanOne(context, file) }.onFailure {
                AppLog.w("Couldn't remove location from ${file.name}", it)
                if (isNoSpace(it)) noSpace = true
            }.getOrNull()
            if (result == null) {
                leftOut++
                if (VideoLocation.isVideo(file.name, file.mimeType)) leftOutVideos++
            }
            result
        }
        if (leftOut > 0) AppLog.i("Phase: $leftOut photo(s) left out ($leftOutVideos video(s)), location could not be removed")
        return Cleaned(out, leftOut, leftOutVideos)
    }

    /** The originals in place of their copies ("Send location with photos and videos" was turned on). The copies are deleted later, by [deleteUnused]. */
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
        if (NoLocationVideos.isOurs(uri)) {
            NoLocationVideos.remove(uri)
            return
        }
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

    /** A photo's bytes read at given places through one open file (a few small seeks, not the whole photo). */
    private class ChannelPhoto(private val channel: java.nio.channels.FileChannel, private val open: (Long) -> java.io.InputStream?) : JpegInfo.Photo {
        override val size: Long = channel.size()
        override fun readAt(position: Long, count: Int): ByteArray? {
            if (position < 0 || count < 0 || position + count > size) return null
            val buffer = java.nio.ByteBuffer.allocate(count)
            var at = position
            while (buffer.hasRemaining()) {
                val n = channel.read(buffer, at)
                if (n < 0) return null
                at += n
            }
            return buffer.array()
        }
        override fun openAt(position: Long): java.io.InputStream? = open(position)
    }

    /** Runs [block] with random access to the photo, or with null when the provider can't give it (then it is cut). */
    private fun <T> withPhoto(context: Context, uri: Uri, block: (JpegInfo.Photo?) -> T): T {
        val fd = runCatching { context.contentResolver.openFileDescriptor(uri, "r") }.getOrNull() ?: return block(null)
        return fd.use {
            java.io.FileInputStream(it.fileDescriptor).channel.use { channel ->
                block(ChannelPhoto(channel) { position -> context.contentResolver.openInputStream(uri)?.also { s -> skipFully(s, position) } })
            }
        }
    }

    private fun withFile(file: File, block: (JpegInfo.Photo) -> Boolean): Boolean =
        RandomAccessFile(file, "r").use { raf -> block(ChannelPhoto(raf.channel) { position -> file.inputStream().also { skipFully(it, position) } }) }

    private fun skipFully(input: java.io.InputStream, count: Long) {
        var left = count
        while (left > 0) {
            val skipped = input.skip(left)
            if (skipped > 0) { left -= skipped; continue }
            if (input.read() < 0) throw java.io.EOFException()
            left--
        }
    }

    /**
     * A video: never copied. Its boxes outside the media are read once, in order, from the original (the same way it is
     * opened when sent), blanked and checked; it is then chosen as a [NoLocationVideos] address that sends the original
     * with those changes laid over it. Every video goes that way, with a location or not, so a video in which a location
     * was found can never go as the original. One that can't be read, or still looks located, is left out.
     */
    private fun cleanVideo(context: Context, file: SelectedFile): SelectedFile? {
        val prepared = prepareVideo(context, file) ?: return null
        val uri = NoLocationVideos.add(context, file, prepared)
        originals[uri] = file
        return file.copy(uri = uri, size = prepared.size, sizeKnown = true)
    }

    /** Reads and checks a video's details from the original, as it will be opened when sent; null if it can't go. */
    private fun prepareVideo(context: Context, file: SelectedFile): VideoLocation.Prepared? {
        val size = if (file.sizeKnown) file.size else measuredSize(context, file.uri) ?: return null
        val opened = ArrayList<java.io.InputStream>()
        val result = try {
            VideoLocation.prepare({
                val input = requireNotNull(context.contentResolver.openInputStream(file.uri)) { "Couldn't open ${file.name}" }
                opened.add(input)
                VideoLocation.StreamSource(input, size)
            })
        } finally {
            opened.forEach { runCatching { it.close() } }
        }
        return when (result) {
            is VideoLocation.Refused -> {
                AppLog.i("Phase: video left out, location could not be removed (${result.reason})")
                null
            }
            is VideoLocation.Prepared -> {
                AppLog.i("Phase: video ready to send without location (location found: ${result.hadLocation}, ${result.regions.size} checked parts)")
                if (result.blankedSamples) AppLog.i("Phase: video sent with unknown metadata blanked")
                result
            }
        }
    }

    /**
     * For a send already under way when "Send location with photos and videos" was turned off: [file] still is the
     * original. Its size was already announced, so it is cleaned here at the same size or not sent at all (an error stops
     * the send). A video goes through the patched stream; a photo gets its GPS values zeroed in a private copy, which must
     * then pass the strict check.
     */
    fun openCleanedNow(context: Context, file: SelectedFile): java.io.InputStream {
        val refused = java.io.IOException("Couldn't remove location from ${file.name}, so it wasn't sent")
        if (VideoLocation.isVideo(file.name, file.mimeType)) {
            // Opened straight away and never chosen, so nothing is registered that would be left behind.
            val prepared = runCatching { prepareVideo(context, file) }.getOrNull() ?: throw refused
            if (prepared.size != file.size) throw refused
            val original = context.contentResolver.openInputStream(file.uri) ?: throw refused
            return VideoLocation.PatchedStream(original, prepared)
        }
        if (!PhotoPrivacy.canRead(file.name, file.mimeType, Build.VERSION.SDK_INT)) throw refused
        val directory = File(root(context), UUID.randomUUID().toString()).apply { mkdirs() }
        val copy = File(directory, file.name.substringAfterLast('/').ifEmpty { "photo" })
        try {
            requireNotNull(context.contentResolver.openInputStream(file.uri)).use { from -> copy.outputStream().use { from.copyTo(it, 1024 * 1024) } }
            if (copy.length() != file.size) throw refused
            blankGps(copy)
            val after = ExifInterface(copy.path)
            val a = copy.inputStream().use(PhotoPrivacy::scanMetadata)
            val clean = !a.malformed && !a.exifGps && !a.xmpLocation && !a.video && a.secondaryImages.isEmpty() && !a.mpfBroken &&
                !(a.exifMarker && !parsed(after)) && !hasLocation(after) && copy.length() == file.size
            if (!clean) throw refused
            return object : java.io.FileInputStream(copy) {
                override fun close() {
                    super.close()
                    directory.deleteRecursively()
                }
            }
        } catch (error: Throwable) {
            directory.deleteRecursively()
            throw if (error is java.io.IOException) error else refused
        }
    }

    private fun cleanOne(context: Context, file: SelectedFile): SelectedFile? {
        if (VideoLocation.isVideo(file.name, file.mimeType)) return cleanVideo(context, file)
        if (!PhotoPrivacy.canRead(file.name, file.mimeType, Build.VERSION.SDK_INT)) return null
        val exif = readExif(context, file.uri)
        val bytes = scan(context, file.uri)
        // A header that couldn't be walked, or an EXIF block the phone couldn't read, might hide a location: never sent.
        if (bytes.malformed) return null
        if (bytes.exifMarker && !parsed(exif)) return null
        // A video inside a HEIC, WebP or PNG can't be taken out: left out.
        if (!bytes.jpeg && bytes.video) return null
        val mainLocation = hasLocation(exif) || bytes.xmpLocation || bytes.exifGps
        // A JPEG is cut to its main image only when something else in it (a video, another image with a location, an
        // unknown trailer) or its own location calls for it. A plain or Ultra HDR photo without location goes as it is.
        val cut = bytes.jpeg && withPhoto(context, file.uri) { photo -> photo == null || JpegInfo.needsCut(bytes, mainLocation, photo) }
        if (!mainLocation && !cut) {
            checked.add(file.uri)
            return file
        }
        val directory = File(root(context), UUID.randomUUID().toString()).apply { mkdirs() }
        val copy = File(directory, file.name.substringAfterLast('/').ifEmpty { "photo" })
        try {
            val copied = requireNotNull(context.contentResolver.openInputStream(file.uri)).use { from ->
                copy.outputStream().use { to ->
                    if (bytes.jpeg) JpegCut.cut(from, to) != null else { from.copyTo(to, 1024 * 1024); true }
                }
            }
            if (!copied) {
                directory.deleteRecursively()
                return null
            }
            // The cut has already left out a JPEG's XMP; other kinds lose their XMP only when it holds a location.
            removeLocation(copy, file, dropXmp = !bytes.jpeg && bytes.xmpLocation)
            // Checked again from the copy itself: a copy that still has a location, a video or other parts is never sent.
            // Cutting a JPEG also drops its Motion Photo video and Ultra HDR gain map, so it arrives as a plain still.
            val after = ExifInterface(copy.path)
            val clean = if (bytes.jpeg) {
                val a = copy.inputStream().use(PhotoPrivacy::scanMetadata)
                !a.malformed && !a.exifGps && !a.xmpLocation && !a.video && a.secondaryImages.isEmpty() && !a.mpfBroken &&
                    !(a.exifMarker && !parsed(after)) && withFile(copy) { JpegInfo.trailer(it) == JpegInfo.Trailer.None }
            } else {
                val a = copy.inputStream().use(PhotoPrivacy::scan)
                !a.xmpLocation && !a.video && !(a.exifMarker && !parsed(after))
            }
            if (!clean || hasLocation(after)) {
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
        blankGps(copy)
    }

    /** Overwrites the GPS values of [copy] with zeros where they are: the size and the file's structure stay. */
    private fun blankGps(copy: File) {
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

        /** A failure that came from the storage being full (ENOSPC), anywhere in its causes. */
        fun isNoSpace(error: Throwable): Boolean = generateSequence(error) { it.cause }.any { cause ->
            (cause is android.system.ErrnoException && cause.errno == android.system.OsConstants.ENOSPC) ||
                cause.message?.contains("No space left", ignoreCase = true) == true || cause.message?.contains("ENOSPC") == true
        }

        /** Copies from an earlier run are no longer chosen: they all go. */
        fun deleteAll(context: Context) {
            NoLocationVideos.clear()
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
