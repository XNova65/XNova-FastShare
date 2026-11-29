package com.fastshare.android.protocol

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.fail
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.lang.reflect.InvocationTargetException
import java.nio.ByteBuffer
import java.nio.ByteOrder

class FileChunkCodecTest {
    @Test
    fun writesOnlyUsedBufferBytesAndReadsIntoReusableBuffer() {
        val codec = codec()
        val reusableBuffer = byteArrayOf(1, 2, 3, 99, 99)
        val output = ByteArrayOutputStream()
        codec.first.getMethod("write", java.io.OutputStream::class.java, ByteArray::class.java, Int::class.javaPrimitiveType)
            .invoke(codec.second, output, reusableBuffer, 3)
        val encoded = output.toByteArray()
        val destination = ByteArray(5)
        val read = codec.first.getMethod("readInto", java.io.InputStream::class.java, ByteArray::class.java)
            .invoke(codec.second, ByteArrayInputStream(encoded), destination) as Int

        assertEquals(3, read)
        assertEquals(3, ByteBuffer.wrap(encoded, 0, 4).order(ByteOrder.BIG_ENDIAN).int)
        assertArrayEquals(byteArrayOf(1, 2, 3), destination.copyOfRange(0, read))
    }

    @Test
    fun writesBigEndianBoundedChunkAndReadsTerminator() {
        val codec = codec()
        val payload = byteArrayOf(1, 2, 3, 4)
        val encoded = codec.first.getMethod("encode", ByteArray::class.java).invoke(codec.second, payload) as ByteArray

        assertEquals(payload.size, ByteBuffer.wrap(encoded, 0, 4).order(ByteOrder.BIG_ENDIAN).int)
        assertArrayEquals(payload, encoded.copyOfRange(4, encoded.size))
        assertArrayEquals(payload, codec.first.getMethod("read", java.io.InputStream::class.java)
            .invoke(codec.second, ByteArrayInputStream(encoded)) as ByteArray)
        assertArrayEquals(byteArrayOf(), codec.first.getMethod("read", java.io.InputStream::class.java)
            .invoke(codec.second, ByteArrayInputStream(byteArrayOf(0, 0, 0, 0))) as ByteArray)
    }

    @Test
    fun rejectsChunksOverOneMib() {
        val codec = codec()
        try {
            codec.first.getMethod("encode", ByteArray::class.java).invoke(codec.second, ByteArray(1_048_577))
            fail("Expected an oversized file chunk to be rejected")
        } catch (error: InvocationTargetException) {
            assertEquals(IllegalArgumentException::class.java, error.cause!!::class.java)
        }
    }

    private fun codec(): Pair<Class<*>, Any> {
        val type = try {
            Class.forName("com.fastshare.android.protocol.FileChunkCodec")
        } catch (_: ClassNotFoundException) {
            fail("FileChunkCodec must frame file data and cancellation")
            throw AssertionError("unreachable")
        }
        return type to type.getField("INSTANCE").get(null)
    }
}
