package com.fastshare.android.protocol

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.fail
import org.junit.Test
import java.lang.reflect.InvocationTargetException
import java.nio.ByteBuffer
import java.nio.ByteOrder

class ProtocolFrameCodecTest {
    @Test
    fun encodesBigEndianLengthAndRoundTripsJsonPayload() {
        val (codecInstance, encode, decode) = loadCodec()
        val payload = "{\"type\":\"hello\",\"protocolVersion\":1}".toByteArray(Charsets.UTF_8)
        val frame = encode.invoke(codecInstance, payload) as ByteArray

        assertEquals(payload.size, ByteBuffer.wrap(frame, 0, 4).order(ByteOrder.BIG_ENDIAN).int)
        assertArrayEquals(payload, frame.copyOfRange(4, frame.size))
        assertArrayEquals(payload, decode.invoke(codecInstance, frame) as ByteArray)
    }

    @Test
    fun rejectsFramesLargerThanOneMiB() {
        val (codecInstance, encode) = loadCodec()
        val payload = ByteArray(1_048_577)
        try {
            encode.invoke(codecInstance, payload)
            fail("Expected an oversized frame to be rejected")
        } catch (error: InvocationTargetException) {
            assertEquals(IllegalArgumentException::class.java, error.cause!!::class.java)
        }
    }

    @Test
    fun rejectsTruncatedFrameBody() {
        val (codecInstance, _, decode) = loadCodec()
        val incomplete = byteArrayOf(0, 0, 0, 2, 0x7B)
        try {
            decode.invoke(codecInstance, incomplete)
            fail("Expected a truncated frame to be rejected")
        } catch (error: InvocationTargetException) {
            assertEquals(IllegalArgumentException::class.java, error.cause!!::class.java)
        }
    }

    @Test
    fun messageCodecPreservesLargeInt64JsonNumbersAndPropertyNames() {
        val type = try {
            Class.forName("com.fastshare.android.protocol.ProtocolMessageCodec")
        } catch (_: ClassNotFoundException) {
            fail("ProtocolMessageCodec must encode and parse protocol JSON")
            throw AssertionError("unreachable")
        }
        val codecInstance = type.getField("INSTANCE").get(null)
        val encode = type.getMethod("encode", String::class.java)
        val decode = type.getMethod("decode", ByteArray::class.java)
        val json = """{"type":"offer","protocolVersion":1,"files":[{"fileId":"f1","displayName":"movie.bin","mimeType":"application/octet-stream","sizeBytes":9007199254740993}]}"""

        val bytes = encode.invoke(codecInstance, json) as ByteArray
        val result = decode.invoke(codecInstance, bytes) as String

        assertEquals(json, result)
    }

    @Test
    fun messageCodecRejectsMalformedAndNonObjectJson() {
        val type = try {
            Class.forName("com.fastshare.android.protocol.ProtocolMessageCodec")
        } catch (_: ClassNotFoundException) {
            fail("ProtocolMessageCodec must validate protocol JSON")
            throw AssertionError("unreachable")
        }
        val codecInstance = type.getField("INSTANCE").get(null)
        val encode = type.getMethod("encode", String::class.java)
        for (invalid in listOf("not-json", "[1,2,3]")) {
            try {
                encode.invoke(codecInstance, invalid)
                fail("Expected invalid protocol JSON to be rejected: $invalid")
            } catch (error: InvocationTargetException) {
                assertEquals(IllegalArgumentException::class.java, error.cause!!::class.java)
            }
        }
    }

    private fun loadCodec(): Triple<Any, java.lang.reflect.Method, java.lang.reflect.Method> {
        val type = try {
            Class.forName("com.fastshare.android.protocol.ProtocolFrameCodec")
        } catch (_: ClassNotFoundException) {
            fail("ProtocolFrameCodec must exist and support bounded JSON frames")
            throw AssertionError("unreachable")
        }
        return Triple(
            type.getField("INSTANCE").get(null),
            type.getMethod("encode", ByteArray::class.java),
            type.getMethod("decode", ByteArray::class.java),
        )
    }
}
