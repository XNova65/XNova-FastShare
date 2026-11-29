package com.fastshare.android.network

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.io.PipedInputStream
import java.io.PipedOutputStream
import java.security.MessageDigest
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/** One file sent over several connections must come out the other end as the same bytes in the same order. */
class StripingTest {
    private val source = ByteArray(200 * 1024) { (it * 31 + it / 977).toByte() }

    /** Hands out at most [step] bytes per read, so a small file still becomes many chunks. */
    private fun inSteps(bytes: ByteArray, step: Int = 1024): InputStream = object : FilterInputStream(ByteArrayInputStream(bytes)) {
        override fun read(b: ByteArray, off: Int, len: Int) = super.read(b, off, minOf(len, step))
    }

    private fun frames(vararg offsets: Int, size: Int = 1024, end: Boolean = true): ByteArray {
        val out = ByteArrayOutputStream()
        offsets.forEach { StripeCodec.write(out, it.toLong(), source.copyOfRange(it, it + size), size) }
        if (end) StripeCodec.writeEnd(out)
        return out.toByteArray()
    }

    /** A small, socket-like pipe: writes block while it is full. (Java's own pipe fails once the writing thread ends.) */
    private class SmallPipe {
        private val queue = java.util.concurrent.ArrayBlockingQueue<ByteArray>(16)
        val output = object : OutputStream() {
            override fun write(b: Int) = queue.put(byteArrayOf(b.toByte()))
            override fun write(b: ByteArray, off: Int, len: Int) = queue.put(b.copyOfRange(off, off + len))
        }
        val input = object : InputStream() {
            private var current = ByteArray(0)
            private var used = 0
            override fun read(): Int {
                val one = ByteArray(1)
                read(one, 0, 1)
                return one[0].toInt() and 0xff
            }
            override fun read(b: ByteArray, off: Int, len: Int): Int {
                if (used == current.size) { current = queue.take(); used = 0 }
                val count = minOf(len, current.size - used)
                current.copyInto(b, off, used, used + count)
                used += count
                return count
            }
        }
    }

    private fun drain(reader: StripeReader): ByteArray {
        val result = ByteArrayOutputStream()
        while (true) {
            val chunk = reader.next() ?: break
            result.write(chunk.data, 0, chunk.count)
            reader.recycle(chunk)
        }
        return result.toByteArray()
    }

    /** Fails the test instead of hanging the build when something deadlocks. */
    private fun <T> within(seconds: Long, work: () -> T): T {
        val executor = java.util.concurrent.Executors.newSingleThreadExecutor { Thread(it).apply { isDaemon = true } }
        try {
            return executor.submit(java.util.concurrent.Callable { work() }).get(seconds, TimeUnit.SECONDS)
        } finally {
            executor.shutdownNow()
        }
    }

    @Test fun onlyABigSendOnTheDirectLinkToAReceiverThatOffersItOpensExtraConnections() {
        val big = 200L * 1024 * 1024
        assertEquals(4, StripeCodec.connectionsFor("192.168.49.1", offered = 4, restOfSend = big))
        assertEquals(4, StripeCodec.connectionsFor("192.168.49.137", offered = 16, restOfSend = big))
        assertEquals(0, StripeCodec.connectionsFor("192.168.0.101", offered = 4, restOfSend = big))   // shared Wi-Fi
        assertEquals(0, StripeCodec.connectionsFor("192.168.49.1", offered = null, restOfSend = big)) // older app or PC
        assertEquals(0, StripeCodec.connectionsFor("192.168.49.1", offered = 1, restOfSend = big))
        assertEquals(0, StripeCodec.connectionsFor("192.168.49.1", offered = 4, restOfSend = 10L * 1024 * 1024))
    }

    @Test fun onceOpenTheyCarryEveryFileWorthSplittingNotOnlyHugeOnes() {
        // 20 photos of 5 MB went one connection each, at the Redmi's single-connection speed (13-15 MB/s).
        assertTrue(StripeCodec.spreads(restOfFile = 5L * 1024 * 1024))
        assertTrue(StripeCodec.spreads(restOfFile = 2L * 1024 * 1024))
        assertFalse(StripeCodec.spreads(restOfFile = 2L * 1024 * 1024 - 1))   // not worth four end markers
        assertFalse(StripeCodec.spreads(restOfFile = 0))                        // already on the receiver
    }

    @Test fun bytesComeOutInFileOrderWhicheverConnectionCarriedThem() = within(10) {
        val inputs = listOf(frames(0, 3072), frames(2048), frames(1024)).map { ByteArrayInputStream(it) }
        StripeReader(inputs, startOffset = 0, length = 4096).use { reader ->
            reader.start()
            assertArrayEquals(source.copyOfRange(0, 4096), drain(reader))
            assertTrue(reader.finish(2_000))
        }
    }

    @Test fun aResumedFileStartsAtItsResumeOffset() = within(10) {
        val inputs = listOf(frames(10240, 12288), frames(11264)).map { ByteArrayInputStream(it) }
        StripeReader(inputs, startOffset = 10240, length = 3072).use { reader ->
            reader.start()
            assertArrayEquals(source.copyOfRange(10240, 13312), drain(reader))
        }
    }

    @Test fun theNextChunkIsNeverKeptWaitingForABuffer() = within(10) {
        // Three connections are far ahead and have used every spare buffer before the first chunk shows up.
        val first = PipedOutputStream()
        val late = PipedInputStream(first, 64 * 1024)
        val ahead = (1..3).map { lane ->
            ByteArrayInputStream(frames(*IntArray(20) { (1 + it * 3 + (lane - 1)) * 1024 }))
        }
        StripeReader(listOf<InputStream>(late) + ahead, startOffset = 0, length = 61L * 1024, spareBuffers = 2).use { reader ->
            reader.start()
            Thread {
                Thread.sleep(300)
                first.write(frames(0)); first.close()
            }.start()
            assertArrayEquals(source.copyOfRange(0, 61 * 1024), drain(reader))
            assertTrue(reader.finish(2_000))
        }
    }

    @Test fun timeSpentWaitingForRoomIsCounted() = within(10) {
        // A receiver that saves slowly holds the connections back; this is how that shows up.
        val inputs = listOf<InputStream>(ByteArrayInputStream(frames(*IntArray(12) { it * 1024 })))
        StripeReader(inputs, startOffset = 0, length = 12L * 1024, spareBuffers = 2).use { reader ->
            reader.start()
            Thread.sleep(300)
            assertEquals(12 * 1024, drain(reader).size)
            assertTrue("waited ${reader.waitedMillis} ms", reader.waitedMillis >= 200)
        }
    }

    @Test fun oneSlowConnectionStillGivesTheWholeFileAndTheRightHash() = within(30) {
        val pipes = (0 until 4).map { SmallPipe().let { it.output to it.input } }
        val carried = IntArray(4)
        val outputs: List<OutputStream> = pipes.mapIndexed { index, (out, _) ->
            object : OutputStream() {
                override fun write(b: Int) = out.write(b)
                override fun write(b: ByteArray, off: Int, len: Int) {
                    if (len > 100) { carried[index]++; if (index == 0) Thread.sleep(25) }
                    out.write(b, off, len)
                }
                override fun flush() = out.flush()
            }
        }
        val digest = MessageDigest.getInstance("SHA-256")
        val readAhead = ReadAhead(inSteps(source), source.size.toLong(), digest, buffers = 10)
        readAhead.start()
        val sender = StripeSender(outputs, startOffset = 0, take = readAhead::next, recycle = readAhead::recycle)
        var sentAll = false
        val sending = Thread { sentAll = sender.run() }.apply { start() }
        StripeReader(pipes.map { it.second }, startOffset = 0, length = source.size.toLong(), spareBuffers = 3).use { reader ->
            reader.start()
            val got = drain(reader)
            assertArrayEquals(source, got)
            assertTrue(reader.finish(5_000))
        }
        sending.join(5_000)
        assertTrue(sentAll)
        assertEquals(source.size.toLong(), sender.sentBytes)
        assertArrayEquals(MessageDigest.getInstance("SHA-256").digest(source), digest.digest())
        // The slow one must carry less than the others, not an equal quarter that sets the pace.
        assertTrue("slow connection carried ${carried[0]} of ${carried.sum()}", carried[0] < carried.sum() / 4)
    }

    @Test fun stoppingFromAnotherThreadLeavesAnUnbrokenStartOfTheFile() = within(20) {
        val outputs = (0 until 4).map { ByteArrayOutputStream() }
        val taken = AtomicInteger()
        val reachedMiddle = CountDownLatch(1)
        val stopped = CountDownLatch(1)
        val readAhead = ReadAhead(inSteps(source), source.size.toLong(), MessageDigest.getInstance("SHA-256"), buffers = 10)
        readAhead.start()
        val sender = StripeSender(outputs, startOffset = 0, take = {
            if (taken.incrementAndGet() == 40) { reachedMiddle.countDown(); stopped.await(200, TimeUnit.MILLISECONDS) }
            readAhead.next()
        }, recycle = readAhead::recycle)
        var sentAll = true
        val sending = Thread { sentAll = sender.run() }.apply { start() }
        assertTrue(reachedMiddle.await(5, TimeUnit.SECONDS))
        sender.endAll()          // what a hand-off does, from the controlling thread
        stopped.countDown()
        sending.join(5_000)
        readAhead.stop()
        assertFalse(sentAll)
        StripeReader(outputs.map { ByteArrayInputStream(it.toByteArray()) }, 0, source.size.toLong()).use { reader ->
            reader.start()
            val got = drain(reader)
            assertTrue(got.size in 1 until source.size)
            assertEquals(sender.sentBytes, got.size.toLong())
            assertArrayEquals(source.copyOfRange(0, got.size), got)
            assertTrue("every connection ended properly", reader.finish(2_000))
        }
    }

    @Test fun aConnectionThatDiesStopsTheReceiverInsteadOfHangingIt() = within(10) {
        val dies = object : InputStream() {
            override fun read(): Int = throw IOException("connection lost")
        }
        val inputs = listOf(dies, ByteArrayInputStream(frames(*IntArray(30) { (it + 1) * 1024 })))
        StripeReader(inputs, startOffset = 0, length = 31L * 1024, spareBuffers = 2).use { reader ->
            reader.start()
            assertEquals(0, drain(reader).size)
            assertFalse(reader.finish(2_000))
        }
    }

    @Test fun aChunkThatNeverComesIsGivenUpOn() = within(10) {
        val silent = PipedInputStream(PipedOutputStream())
        val inputs = listOf<InputStream>(silent, ByteArrayInputStream(frames(1024, 2048, 3072, 4096)))
        StripeReader(inputs, startOffset = 0, length = 5120, spareBuffers = 1, stallMillis = 500).use { reader ->
            reader.start()
            assertEquals(0, drain(reader).size)
        }
    }

    @Test fun chunksOutsideTheAcceptedFileAreRefused() = within(10) {
        val tooFar = ByteArrayOutputStream().also { StripeCodec.write(it, 4096, ByteArray(1024), 1024) }.toByteArray()
        val huge = ByteArrayOutputStream().also { DataOutputStream(it).apply { writeLong(0); writeInt(64 * 1024 * 1024) } }.toByteArray()
        for (bad in listOf(tooFar, huge)) {
            StripeReader(listOf(ByteArrayInputStream(bad)), startOffset = 0, length = 4096).use { reader ->
                reader.start()
                assertEquals(0, drain(reader).size)
                assertFalse(reader.finish(2_000))
            }
        }
    }

    @Test fun aFailedWriteIsReportedAndTheOtherConnectionsAreDropped() = within(10) {
        val broken = object : OutputStream() {
            override fun write(b: Int) = throw IOException("gone")
        }
        val dropped = AtomicBoolean(false)
        val readAhead = ReadAhead(inSteps(source), source.size.toLong(), MessageDigest.getInstance("SHA-256"), buffers = 6)
        readAhead.start()
        val sender = StripeSender(listOf(broken, ByteArrayOutputStream()), 0, readAhead::next, readAhead::recycle,
            abort = { dropped.set(true) })
        val failure = runCatching { sender.run() }.exceptionOrNull()
        readAhead.stop()
        assertTrue("expected the write error, got $failure", failure is IOException)
        assertTrue(dropped.get())
    }
}
