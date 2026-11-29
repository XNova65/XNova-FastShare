package com.fastshare.android.network

import com.fastshare.android.protocol.FileChunkCodec
import java.io.Closeable
import java.io.DataInputStream
import java.io.InputStream
import java.io.OutputStream
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

/*
 * One large file over several connections at once. On some phones a single TCP connection leaves much of the Wi-Fi
 * Direct link unused (measured on a Redmi 9 Power: about 20 MB/s alone, 35 MB/s with more connections beside it).
 * The file stays one ordered stream: each connection takes the next chunk when it can send it, and the receiver puts
 * the chunks back in order, so saving, resuming and the whole-file hash work exactly as with one connection.
 */

/** Frames on a data connection: file offset (8 bytes), length (4), bytes. Length 0 ends this file on that connection. */
object StripeCodec {
    private const val HEADER_BYTES = 12

    /** How many data connections a large file is spread over. */
    const val STREAMS = 4

    /** The smallest send (all its files together) worth opening them for. */
    private const val MIN_SEND_BYTES = 64L * 1024 * 1024

    /** The smallest file spread over them once they are open; a smaller one goes on the main connection. */
    private const val MIN_FILE_BYTES = 2L * 1024 * 1024

    /**
     * How many data connections to open, 0 for none: only for a big send, only when the receiver [offered] it, and only
     * on the Wi-Fi Direct link (Android's group-owner subnet), which is where one connection was measured too slow.
     */
    fun connectionsFor(host: String, offered: Int?, restOfSend: Long): Int =
        if (offered == null || offered < 2 || restOfSend < MIN_SEND_BYTES || !host.startsWith("192.168.49.")) 0
        else minOf(offered, STREAMS)

    /** Whether a file goes over the open data connections. A batch of photos is as slow on one connection as a video. */
    fun spreads(restOfFile: Long): Boolean = restOfFile >= MIN_FILE_BYTES

    fun write(output: OutputStream, offset: Long, data: ByteArray, length: Int) {
        require(length in 1..minOf(data.size, FileChunkCodec.MAX_CHUNK_BYTES)) { "Invalid file chunk length" }
        output.write(header(offset, length))
        output.write(data, 0, length)
    }

    fun writeEnd(output: OutputStream) {
        output.write(header(0, 0))
    }

    private fun header(offset: Long, length: Int): ByteArray =
        java.nio.ByteBuffer.allocate(HEADER_BYTES).putLong(offset).putInt(length).array()
}

/**
 * Receiving side: one thread per connection reads chunks, [next] hands them out in file order. Memory is bounded by
 * [spareBuffers], except that the chunk everyone is waiting for is always let in, so a late connection can't deadlock
 * the others.
 */
class StripeReader(
    private val inputs: List<InputStream>,
    private val startOffset: Long,
    length: Long,
    private val spareBuffers: Int = 24,
    private val stallMillis: Long = 120_000,
) : Closeable {
    class Chunk(val data: ByteArray, val count: Int)

    private val endOffset = startOffset + length
    private val lock = ReentrantLock()
    private val changed = lock.newCondition()
    private val ready = HashMap<Long, Chunk>()
    private val spare = ArrayDeque<ByteArray>()
    private var allocated = 0
    private var expected = startOffset
    private var running = inputs.size
    private var broken = false
    private var closed = false
    private var waitedNanos = 0L

    /** How long connections have stood still, all together, because every buffer was waiting to be saved. */
    val waitedMillis: Long get() = lock.withLock { waitedNanos / 1_000_000 }

    fun start() {
        inputs.forEachIndexed { index, input ->
            Thread({ read(DataInputStream(input)) }, "FastShare-Stripe-in-$index").apply { isDaemon = true }.start()
        }
    }

    private fun read(stream: DataInputStream) {
        try {
            while (true) {
                val offset = stream.readLong()
                val count = stream.readInt()
                if (count == 0) return
                require(count in 1..FileChunkCodec.MAX_CHUNK_BYTES && offset >= startOffset && offset <= endOffset - count) {
                    "A chunk does not fit the accepted file"
                }
                val buffer = bufferFor(offset) ?: return
                stream.readFully(buffer, 0, count)
                deliver(offset, Chunk(buffer, count))
            }
        } catch (error: Throwable) {
            lock.withLock { broken = true }
        } finally {
            lock.withLock {
                running--
                changed.signalAll()
            }
        }
    }

    private fun bufferFor(offset: Long): ByteArray? = lock.withLock {
        while (!closed && !broken) {
            spare.removeLastOrNull()?.let { return it }
            if (allocated < spareBuffers) {
                allocated++
                return ByteArray(FileChunkCodec.MAX_CHUNK_BYTES)
            }
            if (offset == expected) return ByteArray(FileChunkCodec.MAX_CHUNK_BYTES)
            val before = System.nanoTime()
            changed.await()
            waitedNanos += System.nanoTime() - before
        }
        null
    }

    private fun deliver(offset: Long, chunk: Chunk) = lock.withLock {
        if (offset < expected || ready.put(offset, chunk) != null) broken = true
        changed.signalAll()
    }

    /**
     * The next chunk of the file, or null when no more will come in order: the whole range is out, every connection
     * ended the file early (a cancel or a hand-off), one of them died, or nothing arrived for too long.
     */
    fun next(): Chunk? = lock.withLock {
        var left = java.util.concurrent.TimeUnit.MILLISECONDS.toNanos(stallMillis)
        while (!closed) {
            val chunk = ready.remove(expected)
            if (chunk != null) {
                expected += chunk.count
                changed.signalAll()
                return chunk
            }
            if (broken || expected == endOffset || running == 0) break
            if (left <= 0) {
                broken = true
                changed.signalAll()
                break
            }
            left = changed.awaitNanos(left)
        }
        null
    }

    fun recycle(chunk: Chunk) = lock.withLock {
        if (spare.size < spareBuffers) spare.addLast(chunk.data)
        changed.signalAll()
    }

    /** True when every connection ended this file properly and nothing is left over, so they can carry the next one. */
    fun finish(timeoutMillis: Long): Boolean = lock.withLock {
        var left = java.util.concurrent.TimeUnit.MILLISECONDS.toNanos(timeoutMillis)
        while (running > 0 && !broken && !closed && left > 0) left = changed.awaitNanos(left)
        running == 0 && !broken && ready.isEmpty()
    }

    /** Releases reading threads waiting for room. One blocked on its socket ends when the socket is closed. */
    override fun close() = lock.withLock {
        closed = true
        ready.clear()
        changed.signalAll()
    }
}

/**
 * Sending side: one thread per connection takes the next chunk from [take] and writes it, so a faster connection
 * simply carries more. A chunk that was taken is always written, so what went out is an unbroken run of the file.
 */
internal class StripeSender(
    private val outputs: List<OutputStream>,
    startOffset: Long,
    private val take: () -> ReadAhead.Chunk?,
    private val recycle: (ReadAhead.Chunk) -> Unit,
    /** A connection failed: drop them all, so no writer stays blocked on one the receiver stopped reading. */
    private val abort: () -> Unit = {},
) {
    private val locks = List(outputs.size) { Any() }
    private val ended = BooleanArray(outputs.size)
    private val takeLock = Any()
    private var nextOffset = startOffset
    @Volatile private var exhausted = false
    @Volatile private var stopping = false
    @Volatile private var failure: Throwable? = null
    private val aborted = AtomicBoolean(false)
    private val sent = AtomicLong()

    val sentBytes: Long get() = sent.get()

    /**
     * Sends until the source is empty or someone stops it, then ends the file on every connection. True when the whole
     * file went out. [tick] runs on the calling thread about ten times a second. Throws if a connection failed.
     */
    fun run(shouldStop: () -> Boolean = { false }, tick: () -> Unit = {}): Boolean {
        val threads = outputs.indices.map { index ->
            Thread({ pump(index, shouldStop) }, "FastShare-Stripe-out-$index").apply { isDaemon = true; start() }
        }
        for (thread in threads) {
            while (thread.isAlive) {
                thread.join(100)
                tick()
            }
        }
        failure?.let { throw it }
        endAll()
        failure?.let { throw it }
        return exhausted
    }

    private fun pump(index: Int, shouldStop: () -> Boolean) {
        try {
            while (!stopping && !shouldStop()) {
                synchronized(locks[index]) {
                    if (ended[index] || stopping) return
                    var offset = 0L
                    val chunk = synchronized(takeLock) {
                        if (exhausted) null else take().also { taken ->
                            if (taken == null) exhausted = true else {
                                offset = nextOffset
                                nextOffset += taken.count
                            }
                        }
                    } ?: return
                    StripeCodec.write(outputs[index], offset, chunk.data, chunk.count)
                    sent.addAndGet(chunk.count.toLong())
                    recycle(chunk)
                }
            }
        } catch (error: Throwable) {
            fail(error)
        }
    }

    /** Stops sending and ends the file on every connection. Safe from another thread (a hand-off does this). */
    fun endAll() {
        stopping = true
        outputs.forEachIndexed { index, output ->
            synchronized(locks[index]) {
                if (!ended[index] && failure == null) {
                    ended[index] = true
                    try {
                        StripeCodec.writeEnd(output)
                        output.flush()
                    } catch (error: Throwable) {
                        fail(error)
                    }
                }
            }
        }
    }

    private fun fail(error: Throwable) {
        if (failure == null) failure = error
        stopping = true
        if (aborted.compareAndSet(false, true)) runCatching { abort() }
    }
}
