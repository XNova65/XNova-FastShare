package com.fastshare.android.protocol

import kotlinx.serialization.SerializationException
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.jsonObject
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.EOFException
import java.io.InputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Framing shared with the Windows companion. File bytes are streamed outside these frames. */
object ProtocolFrameCodec {
    const val MAX_FRAME_BYTES = 1_048_576
    private const val HEADER_BYTES = Int.SIZE_BYTES

    fun encode(payload: ByteArray): ByteArray {
        require(payload.size in 1..MAX_FRAME_BYTES) { "Invalid control frame length" }
        return ByteBuffer.allocate(HEADER_BYTES + payload.size)
            .order(ByteOrder.BIG_ENDIAN)
            .putInt(payload.size)
            .put(payload)
            .array()
    }

    fun decode(frame: ByteArray): ByteArray {
        require(frame.size >= HEADER_BYTES) { "Truncated control frame header" }
        val length = ByteBuffer.wrap(frame, 0, HEADER_BYTES)
            .order(ByteOrder.BIG_ENDIAN)
            .int
        require(length in 1..MAX_FRAME_BYTES) { "Invalid control frame length" }
        require(frame.size.toLong() == HEADER_BYTES.toLong() + length.toLong()) {
            "Control frame length mismatch"
        }
        return frame.copyOfRange(HEADER_BYTES, frame.size)
    }

    fun write(output: OutputStream, payload: ByteArray) {
        require(payload.size in 1..MAX_FRAME_BYTES) { "Invalid control frame length" }
        DataOutputStream(output).apply {
            writeInt(payload.size)
            write(payload)
            flush()
        }
    }

    fun read(input: InputStream): ByteArray {
        val stream = DataInputStream(input)
        val length = try {
            stream.readInt()
        } catch (error: EOFException) {
            throw EOFException("Peer closed before a control frame")
        }
        require(length in 1..MAX_FRAME_BYTES) { "Invalid control frame length" }
        return ByteArray(length).also(stream::readFully)
    }
}

/** Compact UTF-8 JSON payload codec with object-only validation. */
object ProtocolMessageCodec {
    private val json = Json {
        ignoreUnknownKeys = false
        isLenient = false
        explicitNulls = false
    }

    fun encode(message: String): ByteArray {
        val normalized = parseObject(message)
        val bytes = json.encodeToString<JsonElement>(normalized).toByteArray(Charsets.UTF_8)
        require(bytes.size in 1..ProtocolFrameCodec.MAX_FRAME_BYTES) {
            "Protocol JSON exceeds the maximum frame size"
        }
        return bytes
    }

    fun decode(payload: ByteArray): String {
        require(payload.size in 1..ProtocolFrameCodec.MAX_FRAME_BYTES) {
            "Invalid protocol JSON size"
        }
        return json.encodeToString<JsonElement>(parseObject(payload.toString(Charsets.UTF_8)))
    }

    private fun parseObject(value: String): JsonObject = try {
        json.parseToJsonElement(value).jsonObject
    } catch (error: SerializationException) {
        throw IllegalArgumentException("Invalid protocol JSON object", error)
    } catch (error: IllegalStateException) {
        throw IllegalArgumentException("Protocol message must be a JSON object", error)
    }
}
