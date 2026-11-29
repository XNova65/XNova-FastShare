package com.fastshare.android.transfer

import android.content.ContentResolver
import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import com.fastshare.android.model.SelectedFile
import com.fastshare.android.model.TransferProgress
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.max

private const val PORT = 39_771
private const val MAGIC = "FASTSHARE/1"
private const val BUFFER_SIZE = 256 * 1024

interface TransferCallbacks {
    fun onProgress(progress: TransferProgress)
    fun onFinished(message: String)
    fun onError(message: String)
}

data class IncomingFile(
    val name: String,
    val size: Long,
    val mimeType: String,
)

class TransferClient(
    private val context: Context,
    private val callbacks: TransferCallbacks,
) {
    fun send(host: String, files: List<SelectedFile>) {
        Thread {
            runCatching {
                Socket(host, PORT).use { socket ->
                    socket.tcpNoDelay = true
                    socket.sendBufferSize = 4 * 1024 * 1024
                    socket.receiveBufferSize = 4 * 1024 * 1024
                    DataOutputStream(BufferedOutputStream(socket.getOutputStream(), BUFFER_SIZE)).use { out ->
                        sendFiles(out, files)
                    }
                }
            }.onSuccess {
                callbacks.onFinished("Sent ${files.size} file(s)")
            }.onFailure { error ->
                callbacks.onError(error.message ?: "The connection closed while sending")
            }
        }.start()
    }

    private fun sendFiles(out: DataOutputStream, files: List<SelectedFile>) {
        val total = files.sumOf { it.size.coerceAtLeast(0) }
        var completed = 0L
        out.writeUTF(MAGIC)
        out.writeInt(files.size)
        files.forEach { file ->
            out.writeUTF(safeFileName(file.name))
            out.writeLong(file.size)
            out.writeUTF(file.mimeType.ifBlank { "application/octet-stream" })
        }
        out.flush()

        files.forEach { file ->
            out.writeUTF(safeFileName(file.name))
            out.writeLong(file.size)
            context.contentResolver.openInputStream(file.uri).use { input ->
                requireNotNull(input) { "Could not open ${file.name}" }
                val buffer = ByteArray(BUFFER_SIZE)
                var remaining = file.size
                var lastUpdate = System.nanoTime()
                var lastBytes = completed
                while (remaining > 0) {
                    val read = input.read(buffer, 0, minOf(buffer.size, remaining.toInt()))
                    if (read < 0) throw IOException("Source changed while reading ${file.name}")
                    out.write(buffer, 0, read)
                    remaining -= read
                    completed += read
                    val now = System.nanoTime()
                    if (now - lastUpdate >= 150_000_000L || remaining == 0L) {
                        val elapsed = max(1L, (now - lastUpdate) / 1_000_000L)
                        val speed = ((completed - lastBytes) * 1_000L / elapsed)
                        callbacks.onProgress(
                            TransferProgress(completed, total, speed, file.name, receiving = false),
                        )
                        lastUpdate = now
                        lastBytes = completed
                    }
                }
            }
            out.flush()
        }
    }
}

class TransferServer(
    private val context: Context,
    private val callbacks: TransferCallbacks,
) {
    private val executor: ExecutorService = Executors.newSingleThreadExecutor()
    private val running = AtomicBoolean(false)
    @Volatile private var serverSocket: ServerSocket? = null

    fun start() {
        if (!running.compareAndSet(false, true)) return
        executor.execute {
            runCatching {
                ServerSocket(PORT).also { serverSocket = it }.use { server ->
                    callbacks.onFinished("Receiver ready on port $PORT")
                    server.accept().use { socket ->
                        socket.tcpNoDelay = true
                        socket.sendBufferSize = 4 * 1024 * 1024
                        socket.receiveBufferSize = 4 * 1024 * 1024
                        receive(socket)
                    }
                }
            }.onFailure { error ->
                if (error !is IOException || serverSocket != null) {
                    callbacks.onError(error.message ?: "Receiver stopped")
                }
            }.also {
                serverSocket = null
                running.set(false)
            }
        }
    }

    fun stop() {
        runCatching { serverSocket?.close() }
        serverSocket = null
    }

    fun close() {
        stop()
        executor.shutdownNow()
    }

    private fun receive(socket: Socket) {
        DataInputStream(BufferedInputStream(socket.getInputStream(), BUFFER_SIZE)).use { input ->
            require(input.readUTF() == MAGIC) { "Unknown FastShare protocol" }
            val count = input.readInt()
            require(count in 1..10_000) { "Invalid file count" }
            val manifest = buildList(count) {
                repeat(count) {
                    add(
                        IncomingFile(
                            name = safeFileName(input.readUTF()),
                            size = input.readLong().also { require(it >= 0) },
                            mimeType = input.readUTF(),
                        ),
                    )
                }
            }
            val total = manifest.sumOf { it.size }
            var completed = 0L
            manifest.forEach { entry ->
                val streamName = safeFileName(input.readUTF())
                val streamSize = input.readLong()
                require(streamName == entry.name && streamSize == entry.size) {
                    "File manifest mismatch"
                }
                val target = Destination(context, entry)
                try {
                    target.open().use { output ->
                        val buffer = ByteArray(BUFFER_SIZE)
                        var remaining = entry.size
                        var lastUpdate = System.nanoTime()
                        var lastBytes = completed
                        while (remaining > 0) {
                            val read = input.read(buffer, 0, minOf(buffer.size, remaining.toInt()))
                            if (read < 0) throw IOException("Sender disconnected")
                            output.write(buffer, 0, read)
                            remaining -= read
                            completed += read
                            val now = System.nanoTime()
                            if (now - lastUpdate >= 150_000_000L || remaining == 0L) {
                                val elapsed = max(1L, (now - lastUpdate) / 1_000_000L)
                                val speed = ((completed - lastBytes) * 1_000L / elapsed)
                                callbacks.onProgress(
                                    TransferProgress(completed, total, speed, entry.name, receiving = true),
                                )
                                lastUpdate = now
                                lastBytes = completed
                            }
                        }
                    }
                    target.commit()
                } catch (error: Throwable) {
                    target.delete()
                    throw error
                }
            }
        }
        callbacks.onFinished("Received files in Downloads/FastShare")
    }
}

private class Destination(
    private val context: Context,
    private val file: IncomingFile,
) {
    private val resolver: ContentResolver = context.contentResolver
    private var mediaUri: Uri? = null
    private var legacyFile: File? = null

    fun open(): OutputStream {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, file.name)
                put(MediaStore.Downloads.MIME_TYPE, file.mimeType)
                put(MediaStore.Downloads.RELATIVE_PATH, "${Environment.DIRECTORY_DOWNLOADS}/FastShare")
                put(MediaStore.Downloads.IS_PENDING, 1)
            }
            val uri = requireNotNull(
                resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values),
            ) { "Could not create destination file" }
            mediaUri = uri
            requireNotNull(resolver.openOutputStream(uri, "w"))
        } else {
            val directory = File(
                Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
                "FastShare",
            ).apply { mkdirs() }
            val file = uniqueFile(directory, this@Destination.file.name)
            legacyFile = file
            FileOutputStream(file)
        }
    }

    fun commit() {
        mediaUri?.let { uri ->
            resolver.update(uri, ContentValues().apply {
                put(MediaStore.Downloads.IS_PENDING, 0)
            }, null, null)
        }
    }

    fun delete() {
        mediaUri?.let { resolver.delete(it, null, null) }
        legacyFile?.delete()
    }
}

fun selectedFile(context: Context, uri: Uri): SelectedFile {
    // Android may know nothing about the item (a plain file path): start from the path itself.
    val local = uri.takeIf { it.scheme == "file" }?.path?.let { java.io.File(it) }
    var name = uri.lastPathSegment?.substringAfterLast('/')?.takeIf { it.contains('.') } ?: "shared-file"
    var size = local?.takeIf { it.isFile }?.length() ?: 0L
    var sizeKnown = local?.isFile == true
    var mime = context.contentResolver.getType(uri)
        ?: android.webkit.MimeTypeMap.getSingleton().getMimeTypeFromExtension(name.substringAfterLast('.', "").lowercase())
        ?: "application/octet-stream"
    val projection = arrayOf(
        MediaStore.MediaColumns.DISPLAY_NAME,
        MediaStore.MediaColumns.SIZE,
        MediaStore.MediaColumns.MIME_TYPE,
    )
    context.contentResolver.query(uri, projection, null, null, null)?.use { cursor: Cursor ->
        if (cursor.moveToFirst()) {
            cursor.getColumnIndex(MediaStore.MediaColumns.DISPLAY_NAME).takeIf { it >= 0 }
                ?.let { name = cursor.getString(it) ?: name }
            cursor.getColumnIndex(MediaStore.MediaColumns.SIZE).takeIf { it >= 0 }
                ?.let { index ->
                    if (!cursor.isNull(index)) {
                        size = cursor.getLong(index).coerceAtLeast(0)
                        sizeKnown = true
                    }
                }
            cursor.getColumnIndex(MediaStore.MediaColumns.MIME_TYPE).takeIf { it >= 0 }
                ?.let { mime = cursor.getString(it) ?: mime }
        }
    }
    return SelectedFile(uri, safeFileName(name), size, mime, sizeKnown)
}

/** Safe nested folder names from a sender, such as "Holiday/2024", or null for none. */
fun safeFolder(folder: String?): String? {
    if (folder.isNullOrBlank()) return null
    return folder.replace('\\', '/').split('/')
        .map(String::trim)
        .filter { it.isNotEmpty() && it != "." && it != ".." }
        .take(16)
        .map(::safeFileName)
        // Cleaning used to turn "..." into "..", so dot-only parts are also rejected after cleaning.
        .filter { part -> part.any { it != '.' } }
        .joinToString("/")
        .ifBlank { null }
}

/** Reads a file's size directly when its app did not report one. */
fun measuredSize(context: Context, uri: Uri): Long? = runCatching {
    context.contentResolver.openFileDescriptor(uri, "r")?.use { it.statSize.takeIf { size -> size >= 0 } }
}.getOrNull()

/** Right-to-left and other direction controls redraw a name ("invoice" + U+202E + "fdp.exe" reads "invoiceexe.pdf"). Shown as "_". */
private val directionControls = Regex("[\\u202A-\\u202E\\u2066-\\u2069\\u200E\\u200F\\u061C]")

/** Characters with no width can hide where an extension starts. Removed. The zero-width joiner stays: emoji and some scripts need it. */
private val invisibleCharacters = Regex("[\\u200B\\u2060\\uFEFF\\u00AD\\u180E]")

/** Half of an emoji or other pair, on its own, cannot be written or shown. A complete pair is one code point and is not matched. */
private val loneSurrogate = Regex("[\\uD800-\\uDFFF]")

fun safeFileName(name: String): String {
    val cleaned = name
        .replace(Regex("[\\u0000-\\u001F\\\\/:*?\"<>|]"), "_")
        .replace(invisibleCharacters, "")
        .replace(directionControls, "_")
        .replace(loneSurrogate, "_")
        .trim()
        .trimStart('.')
    return cleaned.ifBlank { "shared-file" }.take(240)
}

private fun uniqueFile(directory: File, requested: String): File {
    val base = safeFileName(requested)
    var candidate = File(directory, base)
    var index = 1
    while (candidate.exists()) {
        val dot = base.lastIndexOf('.')
        val stem = if (dot > 0) base.substring(0, dot) else base
        val extension = if (dot > 0) base.substring(dot) else ""
        candidate = File(directory, "$stem ($index)$extension")
        index++
    }
    return candidate
}
