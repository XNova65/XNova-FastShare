package com.fastshare.android.network

import com.fastshare.android.turbo.GroupState
import com.fastshare.android.turbo.LinkWatch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

/** A working direct link must never be closed, and a dead one must never leave a send stuck. */
class LinkSafetyTest {
    private val s = 1_000_000_000L

    // The receiving side: when to close the link it hosts or joined.

    @Test fun androidNotAnsweringIsNotAGoneLink() {
        // Seen on a Redmi: the screen waking kept the main thread busy and the answer missed the 2 s wait.
        val watch = LinkWatch()
        (0..60).forEach { assertNull(watch.closeReason(GroupState.UNKNOWN, connected = true, receiving = true, waitedTooLong = true, nowNanos = it * s)) }
        assertNull(watch.closeReason(GroupState.UNKNOWN, connected = false, receiving = true, waitedTooLong = true, nowNanos = 61 * s))
    }

    @Test fun aLinkStillCarryingAConnectionSurvivesOneBadAnswer() {
        val watch = LinkWatch()
        assertNull(watch.closeReason(GroupState.GONE, connected = true, receiving = true, waitedTooLong = true, nowNanos = 0))
        assertNull(watch.closeReason(GroupState.UP, connected = true, receiving = true, waitedTooLong = true, nowNanos = 1 * s))
        assertNull(watch.closeReason(GroupState.GONE, connected = true, receiving = true, waitedTooLong = true, nowNanos = 100 * s))
    }

    @Test fun aGroupThatStaysGoneIsClosedEvenWithADeadConnectionHangingOn() {
        val watch = LinkWatch()
        assertNull(watch.closeReason(GroupState.GONE, connected = true, receiving = true, waitedTooLong = true, nowNanos = 0))
        assertNull(watch.closeReason(GroupState.GONE, connected = true, receiving = true, waitedTooLong = true, nowNanos = 14 * s))
        assertNotNull(watch.closeReason(GroupState.GONE, connected = true, receiving = true, waitedTooLong = true, nowNanos = 16 * s))
    }

    @Test fun aGoneGroupWithNothingConnectedIsClosedAtOnce() {
        assertNotNull(LinkWatch().closeReason(GroupState.GONE, connected = false, receiving = false, waitedTooLong = false, nowNanos = 0))
    }

    @Test fun aLinkNobodyUsesIsStillClosedAfterTheWait() {
        val watch = LinkWatch()
        assertNull(watch.closeReason(GroupState.UP, connected = false, receiving = false, waitedTooLong = false, nowNanos = 0))
        assertNotNull(watch.closeReason(GroupState.UP, connected = false, receiving = false, waitedTooLong = true, nowNanos = 31 * s))
    }

    @Test fun anOpenConnectionIsNeverCalledUnused() {
        assertNull(LinkWatch().closeReason(GroupState.UP, connected = true, receiving = false, waitedTooLong = true, nowNanos = 99 * s))
    }

    // The sending side: when to give up on connections that stopped taking bytes.

    @Test fun aSendThatKeepsMovingIsLeftAlone() {
        val watch = SendWatch(startNanos = 0)
        (1..300).forEach { assertNull(watch.reasonToAbort(movedBytes = it * 1_000L, cancelled = false, nowNanos = it * s)) }
    }

    @Test fun aSendThatStopsMovingIsGivenUpOn() {
        val watch = SendWatch(startNanos = 0)
        assertNull(watch.reasonToAbort(5_000, false, 1 * s))
        assertNull(watch.reasonToAbort(5_000, false, 40 * s))
        assertNotNull(watch.reasonToAbort(5_000, false, 47 * s))
    }

    @Test fun cancelGetsAMomentToSayGoodbyeAndThenForcesTheMatter() {
        val watch = SendWatch(startNanos = 0)
        assertNull(watch.reasonToAbort(5_000, cancelled = true, nowNanos = 10 * s))
        assertNull(watch.reasonToAbort(5_000, cancelled = true, nowNanos = 11 * s))
        assertNotNull(watch.reasonToAbort(5_000, cancelled = true, nowNanos = 13 * s))
    }

    @Test fun closingTheSocketFreesAWriteStuckOnAPeerThatStoppedReading() {
        ServerSocket(0, 1, InetAddress.getLoopbackAddress()).use { server ->
            Socket(InetAddress.getLoopbackAddress(), server.localPort).use { client ->
                server.accept().use {
                    val ended = CountDownLatch(1)
                    val failure = AtomicReference<Throwable>()
                    Thread {
                        try {
                            val block = ByteArray(1 shl 20)
                            while (true) client.getOutputStream().write(block)
                        } catch (error: Throwable) {
                            failure.set(error)
                        }
                        ended.countDown()
                    }.apply { isDaemon = true }.start()
                    assertEquals("the write should be stuck", false, ended.await(1, TimeUnit.SECONDS))
                    client.close()
                    assertTrue("closing must free it", ended.await(5, TimeUnit.SECONDS))
                    assertTrue(failure.get() is IOException)
                }
            }
        }
    }
}
