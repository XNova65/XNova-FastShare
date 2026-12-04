package com.fastshare.android.network

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.ParcelFileDescriptor
import android.provider.MediaStore
import androidx.annotation.RequiresApi
import com.fastshare.android.model.SaveFolder
import com.fastshare.android.transfer.safeFileName
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.security.MessageDigest

/** Private resumable chunks; received files become public only after length and hash checks. */
class PartialFileStore(context: Context) {
    private val appContext = context.applicationContext
    private val root = File(appContext.filesDir, "fastshare/partials")

    companion object {
        /** The file being written right now, so the receive effect can develop a photo as it arrives. */
        @Volatile var arriving: Uri? = null
        /** Told the name and place of each file the moment it is saved, so the receive effect can show it at once. */
        @Volatile var saved: ((name: String, uri: Uri) -> Unit)? = null
    }

    fun partialFile(sessionId: String, fileId: String): File {
        require(isId(sessionId) && isId(fileId)) { "Invalid transfer ID" }
        return File(File(root, sessionId), "$fileId.part")
    }

    private fun mediaMarker(sessionId: String, fileId: String): File =
        File(partialFile(sessionId, fileId).parentFile, "$fileId.media")

    private fun mediaUri(sessionId: String, fileId: String): Uri? =
        mediaMarker(sessionId, fileId).takeIf(File::isFile)?.readText()?.trim()?.let(Uri::parse)

    fun partialLength(sessionId: String, fileId: String): Long {
        val uri = mediaUri(sessionId, fileId) ?: return partialFile(sessionId, fileId).length()
        return runCatching {
            appContext.contentResolver.openFileDescriptor(uri, "r")?.use { it.statSize } ?: 0L
        }.getOrElse {
            // The pending item was removed outside the app, so the transfer restarts from zero.
            mediaMarker(sessionId, fileId).delete()
            0L
        }
    }

    /**
     * Opens the destination at [offset]. On Android 10+ bytes go straight into a pending media item (Pictures,
     * Movies or Downloads, see [SaveFolder]), which other apps cannot see until [finalize] publishes it,
     * so large files are never copied twice.
     */
    @Synchronized
    fun openAppend(sessionId: String, fileId: String, offset: Long, displayName: String, mimeType: String, folder: String? = null): FileOutputStream {
        require(offset >= 0) { "Invalid resume offset" }
        require(offset <= partialLength(sessionId, fileId)) { "Resume offset exceeds the saved partial file" }
        val file = partialFile(sessionId, fileId)
        file.parentFile?.mkdirs()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val uri = mediaUri(sessionId, fileId) ?: createPendingItem(safeFileName(displayName), mimeType, folder).also {
                mediaMarker(sessionId, fileId).writeText(it.toString())
            }
            arriving = uri
            val descriptor = requireNotNull(appContext.contentResolver.openFileDescriptor(uri, "rw")) {
                "Could not open the received file"
            }
            return ParcelFileDescriptor.AutoCloseOutputStream(descriptor).also { output ->
                output.channel.truncate(offset)
                output.channel.position(offset)
            }
        }
        arriving = Uri.fromFile(file)
        if (offset == 0L) return FileOutputStream(file, false)
        java.io.RandomAccessFile(file, "rw").use { target -> target.setLength(offset) }
        return FileOutputStream(file, true)
    }

    /**
     * For a small file in a batch: write it privately first. Every open of a Downloads item goes through
     * Android's media storage and costs ~50 ms, which for hundreds of small files was most of the time.
     */
    fun openPrivate(sessionId: String, fileId: String): FileOutputStream {
        val file = partialFile(sessionId, fileId)
        file.parentFile?.mkdirs()
        arriving = Uri.fromFile(file)
        return FileOutputStream(file, false)
    }

    /** Publishes a privately received, already verified file into its FastShare folder. Safe to run in parallel. */
    fun publishPrivate(sessionId: String, fileId: String, displayName: String, mimeType: String, folder: String?,
                       size: Long, sha256: String): Uri {
        val source = partialFile(sessionId, fileId)
        val uri = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val item = createPendingItem(safeFileName(displayName), mimeType, folder)
            try {
                requireNotNull(appContext.contentResolver.openOutputStream(item, "w")) { "Could not open the received file" }.use { output ->
                    source.inputStream().use { input -> input.copyTo(output, 256 * 1024) }
                }
                appContext.contentResolver.update(item, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
            } catch (error: Throwable) {
                runCatching { appContext.contentResolver.delete(item, null, null) }
                throw error
            }
            item
        } else {
            publishLegacy(source, safeFileName(displayName), mimeType, folder)
        }
        source.delete()
        markCompleted(sessionId, fileId, size, sha256, uri)
        runCatching { saved?.invoke(displayName, uri) }
        return uri
    }

    /** A running SHA-256 seeded with bytes already saved, so the file is checked as it arrives. */
    fun digestFor(sessionId: String, fileId: String, offset: Long): MessageDigest {
        val digest = MessageDigest.getInstance("SHA-256")
        if (offset == 0L) return digest
        val uri = mediaUri(sessionId, fileId)
        val source = if (uri != null) appContext.contentResolver.openInputStream(uri)
        else partialFile(sessionId, fileId).inputStream()
        requireNotNull(source) { "Could not read the saved partial file" }.use { input ->
            val buffer = ByteArray(1024 * 1024)
            var remaining = offset
            while (remaining > 0) {
                val read = input.read(buffer, 0, minOf(buffer.size.toLong(), remaining).toInt())
                if (read < 0) throw IOException("Saved partial file is shorter than expected")
                digest.update(buffer, 0, read)
                remaining -= read
            }
        }
        return digest
    }

    fun finalize(
        sessionId: String,
        fileId: String,
        expectedLength: Long,
        expectedSha256: String,
        actualSha256: String,
        displayName: String,
        folder: String? = null,
    ): Uri {
        require(expectedLength >= 0) { "Invalid file length" }
        require(expectedSha256.matches(Regex("[0-9a-fA-F]{64}"))) { "Invalid SHA-256 digest" }
        val verified = partialLength(sessionId, fileId) == expectedLength &&
            MessageDigest.isEqual(actualSha256.lowercase().toByteArray(), expectedSha256.lowercase().toByteArray())
        val pending = mediaUri(sessionId, fileId)
        if (!verified) {
            // Never leave bytes that failed verification where a retry could resume from them.
            pending?.let { appContext.contentResolver.delete(it, null, null) }
            mediaMarker(sessionId, fileId).delete()
            partialFile(sessionId, fileId).delete()
            throw IOException("Received file failed length or SHA-256 verification")
        }
        val uri = if (pending != null) {
            appContext.contentResolver.update(pending, ContentValues().apply {
                put(MediaStore.MediaColumns.IS_PENDING, 0)
            }, null, null)
            pending
        } else {
            publishLegacy(partialFile(sessionId, fileId), safeFileName(displayName), null, folder)
        }
        mediaMarker(sessionId, fileId).delete()
        partialFile(sessionId, fileId).delete()
        markCompleted(sessionId, fileId, expectedLength, expectedSha256, uri)
        partialFile(sessionId, fileId).parentFile?.delete()
        runCatching { saved?.invoke(displayName, uri) }
        return uri
    }

    /** A file that arrived whole in this session: its SHA-256 and where it was saved. */
    class CompletedFile(val sha256: String, val uri: Uri)

    private fun donePath(sessionId: String, fileId: String) = File(partialFile(sessionId, fileId).parentFile, "$fileId.done")

    /** Remembers that a file arrived whole, so a retry of the same batch doesn't receive it (and save a copy) again. */
    private fun markCompleted(sessionId: String, fileId: String, size: Long, sha256: String, saved: Uri) {
        runCatching {
            val marker = donePath(sessionId, fileId)
            marker.parentFile?.mkdirs()
            marker.writeText("$size|${sha256.lowercase()}|$saved")
        }
    }

    /**
     * The file's SHA-256 and location if it already arrived whole in this session, else null. Only counts while the saved
     * file is still there with the same size: if it was moved or deleted, it is received again.
     */
    fun completed(sessionId: String, fileId: String, expectedSize: Long): CompletedFile? = runCatching {
        val marker = donePath(sessionId, fileId).takeIf(File::isFile) ?: return null
        val parts = marker.readText().split('|', limit = 3)
        if (parts.size != 3 || parts[0].toLongOrNull() != expectedSize || !parts[1].matches(Regex("[0-9a-f]{64}"))) return null
        val uri = Uri.parse(parts[2])
        val present = if (uri.scheme == "file") File(uri.path.orEmpty()).let { it.isFile && it.length() == expectedSize }
        else appContext.contentResolver.openFileDescriptor(uri, "r")?.use { it.statSize == expectedSize } == true
        if (present) CompletedFile(parts[1], uri) else null
    }.getOrNull()

    /** Forgets that a file arrived (its content changed since, or the person wants it again). */
    fun forgetCompleted(sessionId: String, fileId: String) {
        runCatching { donePath(sessionId, fileId).delete() }
    }

    fun cancelSession(sessionId: String) {
        if (!isId(sessionId)) return
        val directory = File(root, sessionId)
        directory.listFiles { file -> file.name.endsWith(".media") }?.forEach { marker ->
            runCatching { appContext.contentResolver.delete(Uri.parse(marker.readText().trim()), null, null) }
        }
        directory.deleteRecursively()
    }

    @RequiresApi(Build.VERSION_CODES.Q)
    private fun createPendingItem(requestedName: String, mimeType: String, folder: String?): Uri {
        val target = SaveFolder.forFile(requestedName, mimeType, folder)
        val relative = relativePath(target, folder)
        val collection = collectionFor(target)
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, uniqueMediaStoreName(collection, requestedName, relative))
            put(MediaStore.MediaColumns.MIME_TYPE, SaveFolder.mimeFor(requestedName, mimeType, target))
            put(MediaStore.MediaColumns.RELATIVE_PATH, relative)
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        return requireNotNull(appContext.contentResolver.insert(collection, values)) {
            "Could not create the received file"
        }
    }

    @RequiresApi(Build.VERSION_CODES.Q)
    private fun collectionFor(target: SaveFolder.Target): Uri = when (target) {
        SaveFolder.Target.PICTURES -> MediaStore.Images.Media.EXTERNAL_CONTENT_URI
        SaveFolder.Target.MOVIES -> MediaStore.Video.Media.EXTERNAL_CONTENT_URI
        SaveFolder.Target.DOWNLOADS -> MediaStore.Downloads.EXTERNAL_CONTENT_URI
    }

    /** Received folders keep their structure under Download/FastShare; single photos and videos go to Pictures and Movies. */
    private fun relativePath(target: SaveFolder.Target, folder: String?): String =
        target.relativePath + (com.fastshare.android.transfer.safeFolder(folder)?.let { "/$it" } ?: "")

    private fun publishLegacy(source: File, requestedName: String, mimeType: String?, folder: String? = null): Uri {
        val target = SaveFolder.forFile(requestedName, mimeType, folder)
        val publicRoot = when (target) {
            SaveFolder.Target.PICTURES -> Environment.DIRECTORY_PICTURES
            SaveFolder.Target.MOVIES -> Environment.DIRECTORY_MOVIES
            SaveFolder.Target.DOWNLOADS -> Environment.DIRECTORY_DOWNLOADS
        }
        val directory = File(Environment.getExternalStoragePublicDirectory(publicRoot),
            "FastShare" + (com.fastshare.android.transfer.safeFolder(folder)?.let { "/$it" } ?: ""))
        if (!directory.exists() && !directory.mkdirs()) throw IOException("Could not create ${target.relativePath}")
        val file = uniqueFile(directory, requestedName)
        val temporary = File(directory, ".${file.name}.fastshare-part")
        source.inputStream().buffered(1024 * 1024).use { input ->
            FileOutputStream(temporary).buffered(1024 * 1024).use { output -> input.copyTo(output, 1024 * 1024) }
        }
        if (!temporary.renameTo(file)) {
            temporary.delete()
            throw IOException("Could not publish the received file")
        }
        // Before Android 10 nothing shows a new photo or video in the gallery until it is scanned.
        if (target != SaveFolder.Target.DOWNLOADS) {
            runCatching { android.media.MediaScannerConnection.scanFile(appContext, arrayOf(file.path), null, null) }
        }
        return Uri.fromFile(file)
    }

    @RequiresApi(Build.VERSION_CODES.Q)
    private fun uniqueMediaStoreName(collection: Uri, requested: String, relative: String): String {
        val resolver = appContext.contentResolver
        var candidate = requested
        var index = 1
        while (true) {
            val cursor = resolver.query(
                collection,
                arrayOf(MediaStore.MediaColumns._ID),
                "${MediaStore.MediaColumns.DISPLAY_NAME}=? AND ${MediaStore.MediaColumns.RELATIVE_PATH}=?",
                arrayOf(candidate, "$relative/"),
                null,
            )
            val exists = cursor?.use { it.moveToFirst() } == true
            if (!exists) return candidate
            candidate = suffixedName(requested, index++)
        }
    }

    private fun uniqueFile(directory: File, requested: String): File {
        var candidate = File(directory, requested)
        var index = 1
        while (candidate.exists()) candidate = File(directory, suffixedName(requested, index++))
        return candidate
    }

    private fun suffixedName(name: String, index: Int): String {
        val dot = name.lastIndexOf('.')
        val stem = if (dot > 0) name.substring(0, dot) else name
        val ext = if (dot > 0) name.substring(dot) else ""
        return "$stem ($index)$ext"
    }

    private fun isId(value: String): Boolean = value.matches(Regex("[0-9a-fA-F]{32}"))
}
