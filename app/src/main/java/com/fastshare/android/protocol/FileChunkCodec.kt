package com.fastshare.android.protocol

import java.io.DataInputStream
import java.io.EOFException
import java.io.InputStream
import java.io.OutputStream

/** Bounded file chunks with a zero-length terminator for explicit cancellation. */
object FileChunkCodec {
    const val MAX_CHUNK_BYTES = 1024 * 1024

    fun encode(chunk: ByteArray): ByteArray {
        require(chunk.size in 1..MAX_CHUNK_BYTES) { "Invalid file chunk length" }
        return java.nio.ByteBuffer.allocate(Int.SIZE_BYTES + chunk.size)
            .putInt(chunk.size)
            .put(chunk)
            .array()
    }

    fun write(output: OutputStream, chunk: ByteArray) {
        write(output, chunk, chunk.size)
    }

    fun write(output: OutputStream, chunk: ByteArray, length: Int) {
        require(length in 1..minOf(chunk.size, MAX_CHUNK_BYTES)) { "Invalid file chunk length" }
        val header = byteArrayOf((length ushr 24).toByte(), (length ushr 16).toByte(),
            (length ushr 8).toByte(), length.toByte())
        output.write(header)
        output.write(chunk, 0, length)
    }

    fun writeTerminator(output: OutputStream) {
        output.write(byteArrayOf(0, 0, 0, 0))
    }

    fun read(input: InputStream): ByteArray {
        val buffer = ByteArray(MAX_CHUNK_BYTES)
        val length = readInto(input, buffer)
        return buffer.copyOf(length)
    }

    fun readInto(input: InputStream, destination: ByteArray): Int {
        val stream = input as? DataInputStream ?: DataInputStream(input)
        val length = try {
            stream.readInt()
        } catch (error: EOFException) {
            throw EOFException("Peer closed during a file chunk")
        }
        if (length == 0) return 0
        require(length in 1..MAX_CHUNK_BYTES && length <= destination.size) { "Invalid file chunk length" }
        stream.readFully(destination, 0, length)
        return length
    }
}
