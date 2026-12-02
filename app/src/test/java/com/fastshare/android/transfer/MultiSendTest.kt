package com.fastshare.android.transfer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/** Sending to several devices at once: each device goes its own way, and Stop ends them all. */
class MultiSendTest {
    private fun runInBackground(block: () -> Unit): Thread = Thread(block).also { it.start() }

    @Test
    fun everyDeviceGetsItsOwnResult() {
        val results = MultiSend<String>().run(listOf("a", "b", "c"), onChange = { _, _ -> }) { _, _ -> }
        assertEquals(mapOf("a" to DeviceResult.Done, "b" to DeviceResult.Done, "c" to DeviceResult.Done), results)
    }

    @Test
    fun oneDeviceFailingNeverStopsTheOthers() {
        val results = MultiSend<String>().run(listOf("a", "b", "c", "d"), onChange = { _, _ -> }) { target, _ ->
            if (target == "b") throw java.io.IOException("b went away")
        }
        assertEquals(DeviceResult.Failed("b went away"), results["b"])
        assertEquals(DeviceResult.Done, results["a"])
        assertEquals(DeviceResult.Done, results["c"])
        assertEquals(DeviceResult.Done, results["d"])
    }

    @Test
    fun noMoreThanThreeSendAtOnceAndTheRestWait() {
        val running = AtomicInteger()
        val peak = AtomicInteger()
        val threeIn = CountDownLatch(3)
        val release = CountDownLatch(1)
        val started = ConcurrentHashMap.newKeySet<String>()
        var results: Map<String, DeviceResult>? = null
        val worker = runInBackground {
            results = MultiSend<String>().run(listOf("a", "b", "c", "d", "e"), onChange = { _, _ -> }) { target, _ ->
                started += target
                peak.accumulateAndGet(running.incrementAndGet(), ::maxOf)
                threeIn.countDown()
                release.await(5, TimeUnit.SECONDS)
                running.decrementAndGet()
            }
        }
        assertTrue(threeIn.await(5, TimeUnit.SECONDS))
        Thread.sleep(100) // a fourth send would have started by now if the limit didn't hold
        assertEquals(3, started.size)
        release.countDown()
        worker.join(5_000)
        assertEquals(3, peak.get())
        assertEquals(5, results!!.values.count { it == DeviceResult.Done })
    }

    @Test
    fun stopEndsTheRunningSendsAndTheQueuedOnesNeverStart() {
        val multi = MultiSend<String>()
        val threeIn = CountDownLatch(3)
        val started = ConcurrentHashMap.newKeySet<String>()
        var results: Map<String, DeviceResult>? = null
        val worker = runInBackground {
            results = multi.run(listOf("a", "b", "c", "d", "e"), onChange = { _, _ -> }) { target, job ->
                started += target
                val cancelled = CountDownLatch(1)
                job.onStop { cancelled.countDown() }
                threeIn.countDown()
                // Like a real send: Stop closes its connection and it ends with an error.
                if (cancelled.await(5, TimeUnit.SECONDS)) throw java.io.IOException("socket closed")
            }
        }
        assertTrue(threeIn.await(5, TimeUnit.SECONDS))
        multi.stop()
        worker.join(5_000)
        assertEquals(3, started.size)
        assertEquals(5, results!!.size)
        assertTrue(results!!.values.all { it == DeviceResult.Stopped })
    }

    @Test
    fun aSendThatFinishesAfterStopCountsAsStopped() {
        val multi = MultiSend<String>()
        val inside = CountDownLatch(1)
        val stopped = CountDownLatch(1)
        var results: Map<String, DeviceResult>? = null
        val worker = runInBackground {
            results = multi.run(listOf("a"), onChange = { _, _ -> }) { _, _ ->
                inside.countDown()
                stopped.await(5, TimeUnit.SECONDS)
            }
        }
        assertTrue(inside.await(5, TimeUnit.SECONDS))
        multi.stop()
        stopped.countDown()
        worker.join(5_000)
        assertEquals(DeviceResult.Stopped, results!!["a"])
    }

    @Test
    fun aStopHookAddedAfterStopRunsAtOnce() {
        val multi = MultiSend<String>()
        val inside = CountDownLatch(1)
        val stopped = CountDownLatch(1)
        val hookRan = CountDownLatch(1)
        val worker = runInBackground {
            multi.run(listOf("a"), onChange = { _, _ -> }) { _, job ->
                inside.countDown()
                stopped.await(5, TimeUnit.SECONDS)
                job.onStop { hookRan.countDown() }
            }
        }
        assertTrue(inside.await(5, TimeUnit.SECONDS))
        multi.stop()
        stopped.countDown()
        assertTrue("the connection opened just after Stop must still be closed", hookRan.await(5, TimeUnit.SECONDS))
        worker.join(5_000)
    }

    @Test
    fun eachDeviceReportsItsOwnProgress() {
        val seen = ConcurrentHashMap<String, MutableList<DeviceProgress>>()
        MultiSend<String>().run(listOf("a", "b"), onChange = { target, progress ->
            seen.getOrPut(target) { java.util.Collections.synchronizedList(mutableListOf()) } += progress
        }) { target, job ->
            job.report(if (target == "a") 0.25f else 0.75f)
            if (target == "b") throw IllegalStateException("nope")
        }
        assertEquals(listOf(DeviceProgress.Sending(0f), DeviceProgress.Sending(0.25f), DeviceProgress.Finished(DeviceResult.Done)), seen["a"]!!.drop(1))
        assertEquals(listOf(DeviceProgress.Sending(0f), DeviceProgress.Sending(0.75f), DeviceProgress.Finished(DeviceResult.Failed("nope"))), seen["b"]!!.drop(1))
        assertEquals(DeviceProgress.Queued, seen["a"]!!.first())
    }

    @Test
    fun aFailureWithNoMessageStillSaysSomething() {
        val results = MultiSend<String>().run(listOf("a"), onChange = { _, _ -> }) { _, _ -> throw java.io.IOException() }
        assertEquals(DeviceResult.Failed("Didn't finish"), results["a"])
    }
}
