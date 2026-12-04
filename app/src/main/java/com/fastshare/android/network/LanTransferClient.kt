package com.fastshare.android.network

import android.content.Context
import com.fastshare.android.model.SelectedFile
import com.fastshare.android.model.TransferProgress
import com.fastshare.android.protocol.FileChunkCodec
import com.fastshare.android.protocol.ProtocolFrameCodec
import com.fastshare.android.protocol.ProtocolMessageCodec
import com.fastshare.android.protocol.ProtocolMessages
import com.fastshare.android.protocol.ProtocolMessages.boolean
import com.fastshare.android.protocol.ProtocolMessages.long
import com.fastshare.android.protocol.ProtocolMessages.objects
import com.fastshare.android.protocol.ProtocolMessages.put
import com.fastshare.android.protocol.ProtocolMessages.string
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import java.io.EOFException
import java.io.IOException
import java.net.Socket
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import javax.net.ssl.SSLSocket

/** How a send ended, so the caller can fall back or retry instead of guessing. */
enum class SendOutcome {
    SENT,
    CANCELLED,
    /** Nothing was accepted yet (couldn't connect, or the receiver said no): safe to try another way. */
    NOT_STARTED,
    /** Failed after files started moving. */
    FAILED,
    /** Handed over to a faster link part-way; the receiver kept what arrived, so it resumes there. */
    MOVED,
}

/** Words a person understands, instead of socket errors. */
fun friendlySendError(error: Throwable, receiverName: String = "the device"): String = when {
    error is java.net.ConnectException || error is java.net.NoRouteToHostException -> "Couldn't reach $receiverName. Check it's nearby with FastShare running."
    error is java.net.SocketTimeoutException -> "$receiverName stopped responding. Try again."
    error is javax.net.ssl.SSLException -> "The secure connection to $receiverName was lost. Try again."
    error is java.net.SocketException || error is EOFException -> "The connection to $receiverName was lost. Try again."
    error.message == "space" -> "$receiverName doesn't have enough free space for these files."
    error.message?.contains("declined", ignoreCase = true) == true -> "$receiverName declined the files."
    error.message?.contains("busy", ignoreCase = true) == true -> "$receiverName is busy with another transfer. Try again shortly."
    else -> error.message?.takeIf { it.isNotBlank() } ?: "The transfer stopped. Try again."
}

interface LanClientCallbacks {
    fun onStatus(message: String)
    fun onProgress(progress: TransferProgress)
    fun confirmPairingCode(code: String): Boolean
    /** Double Snap: this send was started with a double snap, so a receiver with Snap to Catch can catch it. */
    fun sentWithSnap(): Boolean = false
}

/** Streams Android picker URIs to a pinned LAN receiver in bounded file chunks. */
class LanTransferClient(
    context: Context,
    private val callbacks: LanClientCallbacks,
) {
    private val appContext = context.applicationContext
    private val outputLock = Any()
    @Volatile private var activeSocket: SSLSocket? = null
    @Volatile private var activeOutput: java.io.OutputStream? = null
    @Volatile private var activeInput: java.io.InputStream? = null
    @Volatile private var activeSessionId: String? = null
    @Volatile private var bodyActive = false
    /** Extra connections that carry a big file's bytes on the direct link; empty for an ordinary send. */
    private val dataSockets = java.util.concurrent.CopyOnWriteArrayList<SSLSocket>()
    @Volatile private var striping = false
    /** The plain sockets under the encrypted ones. Closing these frees a write stuck on a link that died silently. */
    private val rawSockets = java.util.concurrent.CopyOnWriteArrayList<Socket>()
    /** Changes whenever the current file's body is moving, and how much of that file the receiver already had. */
    @Volatile private var movedBytes = 0L
    @Volatile private var resumedBytes = 0L
    private val cancelled = AtomicBoolean(false)
    private val handedOff = AtomicBoolean(false)

    /**
     * Moves the rest of this transfer to a faster link. Between two chunks it tells the receiver to keep
     * what arrived, then drops the connection; the next send over the new link resumes from there.
     */
    /** Whether a send is under way on this client (so a hand-off has something to move). */
    fun isSending(): Boolean = activeSocket != null

    fun handOff() {
        handedOff.set(true)
        // With several connections the sending thread ends the file on each of them, then says so itself.
        if (striping) return
        val output = activeOutput
        if (bodyActive && output != null) runCatching {
            synchronized(outputLock) {
                FileChunkCodec.writeTerminator(output)
                writeMessage(output, ProtocolMessages.message("handoff") { put("sessionId", activeSessionId.orEmpty()) })
                output.flush()
            }
        }
        runCatching { activeSocket?.close() }
    }

    fun send(
        host: String,
        port: Int,
        sessionId: String,
        expectedFingerprint: String,
        senderName: String,
        files: List<SelectedFile>,
        fileIds: List<String>,
        network: android.net.Network? = null,
        receiverName: String = "the device",
        /** The token of the code this phone scanned off another phone's screen ([com.fastshare.android.turbo.PhoneCode]), if any. */
        codeToken: String? = null,
    ): SendOutcome {
        var started = false
        require(files.isNotEmpty() && files.size <= 10_000) { "Choose between 1 and 10,000 files" }
        require(files.size == fileIds.size && fileIds.all(::isId)) { "Invalid selected file IDs" }
        require(files.all { it.sizeKnown }) { "One or more selected files have an unknown size; select files with a reported size" }
        require(sessionId.matches(Regex("[0-9a-fA-F]{32}"))) { "Invalid receiver session ID" }
        cancelled.set(false)
        handedOff.set(false)
        cancelSent.set(false)
        activeSessionId = sessionId
        callbacks.onStatus("Connecting over Wi-Fi")
        val previews = OfferPreviewMaker.start(appContext, files, expectedFingerprint)

        try {
            val tlsFactory = TransferTls.clientSocketFactory(expectedFingerprint)
            // Turbo gives a network: the direct link is used even though the phone's default network differs.
            val socket = TransferTls.configure(
                tlsFactory.createSocket(openPlain(host, port, network, 10_000), host, port, true))
            activeSocket = socket
            watchForStall()
            // A receiver that vanishes without closing must not leave this send waiting forever.
            socket.keepAlive = true
            socket.soTimeout = 120_000
            socket.startHandshake()
            val output = socket.outputStream
            val input = socket.inputStream
            activeOutput = output
            activeInput = input
            val code = TransferTls.pairingCode(sessionId, expectedFingerprint.replace(":", "").lowercase())
            if (!callbacks.confirmPairingCode(code)) throw InterruptedException("Pairing code was not confirmed")

            writeMessage(output, ProtocolMessages.message("hello") {
                put("protocolVersion", ProtocolMessages.VERSION)
                put("sessionId", sessionId)
                put("senderDeviceId", TransferTls.identity().deviceId)
                put("senderName", senderName.take(80))
                codeToken?.let { put("codeToken", it) }
            })
            val helloAck = readMessage(input)
            require(helloAck.string("type") == "helloAck" &&
                helloAck.long("protocolVersion") == ProtocolMessages.VERSION.toLong() &&
                helloAck.string("sessionId") == sessionId) { "Receiver did not accept this session" }

            val manifest = files.mapIndexed { index, file ->
                ProtocolMessages.message("file") {
                    put("fileId", fileIds[index])
                    put("displayName", file.name)
                    put("mimeType", file.mimeType.ifBlank { "application/octet-stream" })
                    put("sizeBytes", file.size)
                    file.folder?.let { put("folder", it) }
                }
            }
            val snap = callbacks.sentWithSnap()
            writeMessage(output, OfferPreviewMaker.withPreviews(previews.ready()) { pictures ->
                ProtocolMessages.message("offer") {
                    put("sessionId", sessionId)
                    put("files", ProtocolMessages.fileArray(manifest))
                    // Optional; receivers that don't know these ignore them and accept as usual.
                    if (snap) put("snap", true)
                    if (pictures.isNotEmpty()) put("previews", com.fastshare.android.protocol.OfferPreviews.write(pictures))
                }
            })
            // The person on the other device may take a while to answer, so no timeout while waiting for that.
            socket.soTimeout = 0
            val decision = readMessage(input)
            // After this, the receiver may spend time verifying a big file before it acknowledges, so allow minutes.
            socket.soTimeout = 300_000
            require(decision.string("type") == "decision" && decision.string("sessionId") == sessionId) {
                "Invalid receiver decision"
            }
            if (!decision.boolean("accepted")) {
                val reason = (decision["reason"] as? kotlinx.serialization.json.JsonPrimitive)?.content ?: "declined"
                throw IOException(when {
                    reason.contains("busy", true) -> "busy"
                    reason.contains("space", true) -> "space"
                    else -> "declined"
                })
            }
            started = true

            val resume = readMessage(input)
            require(resume.string("type") == "resume" && resume.string("sessionId") == sessionId) {
                "Invalid receiver resume status"
            }
            val offsets = resume.objects("files").associate { offset ->
                offset.string("fileId") to offset.long("offsetBytes")
            }
            require(offsets.size == files.size && offsets.keys == fileIds.toSet()) { "Receiver returned invalid file offsets" }
            val total = files.fold(0L) { sum, file -> Math.addExact(sum, file.size) }
            var completed = offsets.values.sum()

            val offered = (resume["streams"] as? kotlinx.serialization.json.JsonPrimitive)?.content?.toIntOrNull()
            val token = (resume["streamToken"] as? kotlinx.serialization.json.JsonPrimitive)?.content
            val restOfSend = files.indices.sumOf { files[it].size - offsets.getValue(fileIds[it]) }
            val wanted = if (token == null) 0 else StripeCodec.connectionsFor(host, offered, restOfSend)
            val stripes = if (wanted == 0) emptyList()
                else openDataSockets(wanted, token!!, sessionId, tlsFactory, host, port, network)

            files.forEachIndexed { index, file ->
                if (cancelled.get()) throw InterruptedException("Transfer cancelled")
                val fileId = fileIds[index]
                val offset = offsets.getValue(fileId)
                require(offset in 0..file.size) { "Receiver returned an invalid resume offset" }
                val striped = stripes.isNotEmpty() && StripeCodec.spreads(file.size - offset)
                striping = striped
                writeMessage(output, ProtocolMessages.message("fileStart") {
                    put("fileId", fileId)
                    put("offsetBytes", offset)
                    put("lengthBytes", file.size - offset)
                    if (striped) put("streams", stripes.size)
                })
                resumedBytes = offset
                movedBytes = 0
                bodyActive = true
                val digest = MessageDigest.getInstance("SHA-256")
                com.fastshare.android.transfer.SendSource.open(appContext, file).use { source ->
                    requireNotNull(source) { "Could not open ${file.name}" }
                    val buffer = ByteArray(FileChunkCodec.MAX_CHUNK_BYTES)
                    var prefixRemaining = offset
                    while (prefixRemaining > 0) {
                        val count = source.read(buffer, 0, minOf(buffer.size.toLong(), prefixRemaining).toInt())
                        if (count < 0) throw EOFException("Source ended before its resume offset")
                        digest.update(buffer, 0, count)
                        prefixRemaining -= count
                        movedBytes += count
                    }
                    var remaining = file.size - offset
                    var tSend = 0L; val tStart = System.nanoTime()
                    var lastTime = System.nanoTime()
                    val speed = com.fastshare.android.transfer.SpeedWindow(completed, System.nanoTime())
                    // Reading and hashing the next chunks happens on another thread while this one sends the current
                    // one, so the file's read and hash time hides behind the network instead of adding to it.
                    // No more buffers than the file has chunks: a batch of small files would otherwise allocate far more than it sends.
                    val buffers = if (striped) minOf(2L * stripes.size + 2, remaining / FileChunkCodec.MAX_CHUNK_BYTES + 2).toInt() else 4
                    val ahead = ReadAhead(source, remaining, digest, buffers)
                    ahead.start()
                    try {
                        if (striped) {
                            val before = completed
                            val sender = StripeSender(stripes.map { it.outputStream }, offset, ahead::next, ahead::recycle,
                                abort = ::closeDataSockets)
                            val movedBeforeBody = movedBytes
                            val whole = sender.run(shouldStop = { cancelled.get() || handedOff.get() }) {
                                movedBytes = movedBeforeBody + sender.sentBytes
                                val now = System.nanoTime()
                                if (now - lastTime >= 200_000_000L) {
                                    val sentSoFar = before + sender.sentBytes
                                    callbacks.onProgress(TransferProgress(sentSoFar, total,
                                        speed.rate(sentSoFar, now), file.name, receiving = false))
                                    lastTime = now
                                }
                            }
                            completed = before + sender.sentBytes
                            tSend = System.nanoTime() - tStart
                            if (!whole) {
                                if (handedOff.get()) {
                                    writeMessage(output, ProtocolMessages.message("handoff") { put("sessionId", sessionId) })
                                    output.flush()
                                    throw IOException("Moved to a faster link")
                                }
                                sendCancelOnce(output, sessionId)
                                bodyActive = false
                                throw InterruptedException("Transfer cancelled")
                            }
                        } else while (true) {
                            if (cancelled.get()) {
                                FileChunkCodec.writeTerminator(output)
                                sendCancelOnce(output, sessionId)
                                bodyActive = false
                                throw InterruptedException("Transfer cancelled")
                            }
                            val chunk = ahead.next() ?: break
                            val t2 = System.nanoTime()
                            synchronized(outputLock) { FileChunkCodec.write(output, chunk.data, chunk.count) }
                            tSend += System.nanoTime() - t2
                            remaining -= chunk.count
                            completed += chunk.count
                            movedBytes += chunk.count
                            ahead.recycle(chunk)
                            val now = System.nanoTime()
                            if (now - lastTime >= 200_000_000L) {
                                callbacks.onProgress(TransferProgress(completed, total,
                                    speed.rate(completed, now), file.name, receiving = false))
                                lastTime = now
                            }
                        }
                    } finally {
                        ahead.stop()
                    }
                    val tRead = ahead.readNanos
                    val tHash = ahead.hashNanos
                    // A file still being written would otherwise be sent cut short and reported as fully sent.
                    if (source.read() != -1) {
                        throw IOException("${file.name} changed while sending. Send it again when it has finished saving.")
                    }
                    // Each data connection has already ended a striped file; the control connection carried none of it.
                    if (!striped) FileChunkCodec.writeTerminator(output)
                    output.flush()
                    bodyActive = false
                    striping = false
                    com.fastshare.android.AppLog.i("Send timing ${file.name}: total ${(System.nanoTime() - tStart) / 1_000_000} ms, " +
                        "read ${tRead / 1_000_000} ms, network ${tSend / 1_000_000} ms, hash ${tHash / 1_000_000} ms")
                }

                if (cancelled.get()) {
                    // Pressed while the last chunk was going out: the loop above no longer saw it and cancel() left it to the
                    // loop, so say it here, or the receiver would only see the connection drop and keep the partial files.
                    sendCancelOnce(output, sessionId)
                    throw InterruptedException("Transfer cancelled")
                }
                writeMessage(output, ProtocolMessages.message("fileComplete") {
                    put("fileId", fileId)
                    put("sha256", digest.digest().joinToString("") { byte -> "%02x".format(byte) })
                })
                val ack = readMessage(input)
                require(ack.string("type") == "ack" && ack.string("fileId") == fileId &&
                    ack.long("verifiedBytes") == file.size) { "Receiver did not verify ${file.name}" }
                callbacks.onProgress(TransferProgress(completed, total, 0, file.name, receiving = false))
            }
            if (cancelled.get()) throw InterruptedException("Transfer cancelled")
            writeMessage(output, ProtocolMessages.message("complete") {
                put("sessionId", sessionId)
                put("completedFileCount", files.size)
            })
            callbacks.onStatus("Sent ${files.size} verified file(s)")
            return SendOutcome.SENT
        } catch (error: InterruptedException) {
            if (cancelSent.get()) awaitCancelReceipt()
            callbacks.onStatus("Transfer cancelled")
            return SendOutcome.CANCELLED
        } catch (error: Throwable) {
            lastError = error
            if (handedOff.get()) return SendOutcome.MOVED
            if (cancelled.get()) {
                callbacks.onStatus("Transfer cancelled")
                return SendOutcome.CANCELLED
            }
            // Before anything was accepted the caller may still try another route, so it decides what to show.
            if (!started && !declinedOrBusy(error)) return SendOutcome.NOT_STARTED
            callbacks.onStatus("Transfer stopped: ${friendlySendError(error, receiverName)}")
            return SendOutcome.FAILED
        } finally {
            bodyActive = false
            striping = false
            closeDataSockets()
            runCatching { activeSocket?.close() }
            rawSockets.forEach { runCatching { it.close() } }
            rawSockets.clear()
            activeSocket = null
            activeOutput = null
            activeInput = null
            activeSessionId = null
        }
    }

    /**
     * Opens [count] more connections to the same pinned receiver and joins them to this transfer. All or none: the
     * receiver expects exactly the number it is told, so if any fails the file goes over the one connection as before.
     */
    private fun openDataSockets(count: Int, token: String, sessionId: String, tlsFactory: javax.net.ssl.SSLSocketFactory,
                                host: String, port: Int, network: android.net.Network?): List<SSLSocket> = try {
        val started = System.nanoTime()
        val opened = List(count) {
            if (cancelled.get()) throw InterruptedException("Transfer cancelled")
            val data = TransferTls.configure(
                tlsFactory.createSocket(openPlain(host, port, network, 5_000), host, port, true))
            dataSockets.add(data)
            data.keepAlive = true
            data.soTimeout = 10_000
            data.startHandshake()
            writeMessage(data.outputStream, ProtocolMessages.message("dataJoin") {
                put("sessionId", sessionId)
                put("token", token)
            })
            data.outputStream.flush()
            require(readMessage(data.inputStream).string("type") == "dataJoinAck") { "The receiver refused another connection" }
            data
        }
        com.fastshare.android.AppLog.i("Phase: $count data connections open in ${(System.nanoTime() - started) / 1_000_000} ms")
        opened
    } catch (error: InterruptedException) {
        throw error
    } catch (error: Exception) {
        com.fastshare.android.AppLog.w("Sending over one connection; more could not be opened: ${error.message}")
        closeDataSockets()
        emptyList()
    }

    private fun openPlain(host: String, port: Int, network: android.net.Network?, timeoutMillis: Int): Socket {
        val plain = network?.socketFactory?.createSocket() ?: Socket()
        rawSockets.add(plain)
        plain.receiveBufferSize = 4 * 1024 * 1024
        plain.sendBufferSize = 4 * 1024 * 1024
        plain.connect(java.net.InetSocketAddress(host, port), timeoutMillis)
        return plain
    }

    /** Runs beside the send under way and closes its connections if a file stops moving or Cancel can't get through. */
    private fun watchForStall() {
        val mine = activeSocket ?: return
        Thread({
            var watch: SendWatch? = null
            while (activeSocket === mine) {
                if (!bodyActive) watch = null
                else {
                    val now = System.nanoTime()
                    // Both ends first re-read the part already received, so a long resume gets longer.
                    val current = watch
                        ?: SendWatch(now, 45_000_000_000L + resumedBytes / 100 * 1_000L).also { watch = it }
                    val reason = current.reasonToAbort(movedBytes, cancelled.get() || handedOff.get(), now)
                    if (reason != null && activeSocket === mine) {
                        com.fastshare.android.AppLog.w("Closing the send's connections: $reason")
                        rawSockets.forEach { runCatching { it.close() } }
                        break
                    }
                }
                try { Thread.sleep(500) } catch (_: InterruptedException) { break }
            }
        }, "FastShare-SendWatch").apply { isDaemon = true }.start()
    }

    private fun closeDataSockets() {
        dataSockets.forEach { runCatching { it.close() } }
        dataSockets.clear()
    }

    /** The error behind the last failed send, for a message once every route has been tried. */
    @Volatile var lastError: Throwable? = null
        private set

    private fun declinedOrBusy(error: Throwable) = error is IOException &&
        (error.message == "declined" || error.message == "busy" || error.message == "space")

    private val cancelSent = AtomicBoolean(false)

    /**
     * "Cancel" travels behind whatever is still queued for the receiver. Returning now would let the caller drop the
     * direct link with it unsent, and the receiver would sit on "Receiving" for minutes: wait for its answer first.
     */
    private fun awaitCancelReceipt() {
        val socket = activeSocket ?: return
        val input = activeInput ?: return
        runCatching {
            socket.soTimeout = 8_000
            // An acknowledgement of the file before may still be on its way ahead of the answer.
            for (attempt in 1..4) if (readMessage(input).string("type") == "cancelled") break
        }
    }

    /** Tells the receiver this send was cancelled, once, whichever of the places that notice it gets there first. */
    private fun sendCancelOnce(output: java.io.OutputStream, sessionId: String) {
        if (!cancelSent.compareAndSet(false, true)) return
        synchronized(outputLock) {
            writeMessage(output, ProtocolMessages.message("cancel") { put("sessionId", sessionId); put("reason", "user") })
            output.flush()
        }
    }

    fun cancel() {
        cancelled.set(true)
        if (!bodyActive) {
            val output = activeOutput
            val socket = activeSocket
            val sessionId = activeSessionId
            if (output != null) runCatching { sendCancelOnce(output, sessionId.orEmpty()) }
            runCatching { socket?.close() }
        }
    }

    private fun readMessage(input: java.io.InputStream): JsonObject =
        ProtocolMessages.parse(ProtocolMessageCodec.decode(ProtocolFrameCodec.read(input)))

    private fun writeMessage(output: java.io.OutputStream, message: JsonObject) {
        synchronized(outputLock) {
            ProtocolFrameCodec.write(output, ProtocolMessageCodec.encode(message.toString()))
        }
    }

    private fun isId(value: String): Boolean = value.matches(Regex("[0-9a-fA-F]{32}"))
}

/**
 * Reads and hashes a file a few chunks ahead of the socket. The buffers are a small fixed pool, so memory stays
 * bounded however large the file is. The hash is complete once [next] has returned null.
 */
internal class ReadAhead(
    private val source: java.io.InputStream,
    private val length: Long,
    private val digest: java.security.MessageDigest,
    buffers: Int = 4,
) {
    class Chunk(val data: ByteArray, val count: Int)

    private val free = java.util.concurrent.ArrayBlockingQueue<ByteArray>(buffers)
    // One more place than buffers, so the end marker always fits even when the sender has stopped listening.
    private val full = java.util.concurrent.ArrayBlockingQueue<Chunk>(buffers + 1)
    private val end = Chunk(ByteArray(0), -1)
    @Volatile private var failure: Throwable? = null
    @Volatile var readNanos = 0L
        private set
    @Volatile var hashNanos = 0L
        private set

    private val thread = Thread({
        try {
            var left = length
            while (left > 0) {
                val buffer = free.take()
                val t0 = System.nanoTime()
                val count = source.read(buffer, 0, minOf(buffer.size.toLong(), left).toInt())
                if (count < 0) throw java.io.EOFException("The file changed while sending")
                val t1 = System.nanoTime()
                digest.update(buffer, 0, count)
                readNanos += t1 - t0
                hashNanos += System.nanoTime() - t1
                left -= count
                full.put(Chunk(buffer, count))
            }
        } catch (error: InterruptedException) {
            // The sender stopped; nothing more to read.
        } catch (error: Throwable) {
            failure = error
        } finally {
            full.offer(end)
        }
    }, "FastShare-ReadAhead").apply { isDaemon = true }

    init {
        repeat(buffers) { free.add(ByteArray(FileChunkCodec.MAX_CHUNK_BYTES)) }
    }

    fun start() = thread.start()

    /** The next chunk to send, or null once the whole range has been read. Throws what went wrong while reading. */
    fun next(): Chunk? {
        val chunk = full.take()
        if (chunk === end) {
            failure?.let { throw it }
            return null
        }
        return chunk
    }

    fun recycle(chunk: Chunk) {
        free.offer(chunk.data)
    }

    fun stop() {
        thread.interrupt()
        runCatching { thread.join(2_000) }
    }
}
