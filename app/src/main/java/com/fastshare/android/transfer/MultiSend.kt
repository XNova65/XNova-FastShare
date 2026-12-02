package com.fastshare.android.transfer

import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicBoolean

/** How a send to one of several devices ended. */
sealed interface DeviceResult {
    data object Done : DeviceResult
    data class Failed(val reason: String) : DeviceResult
    data object Stopped : DeviceResult
}

/** Where a send to one of several devices is right now. */
sealed interface DeviceProgress {
    data object Queued : DeviceProgress
    data class Sending(val fraction: Float) : DeviceProgress
    data class Finished(val result: DeviceResult) : DeviceProgress
}

/**
 * Sends the same files to several devices: up to [maxParallel] at a time, the rest wait their turn.
 * Each device has its own progress and result, one device failing never stops the others, and [stop] ends them all.
 * The send itself is passed in, so this only decides what runs when.
 */
class MultiSend<T>(private val maxParallel: Int = 3) {
    /** What a single device's send sees: where to report progress, and how Stop reaches it. */
    interface Job {
        val stopped: Boolean
        fun report(fraction: Float)
        /** Runs [action] when Stop is pressed, or at once if it already was (a connection opened just after Stop still closes). */
        fun onStop(action: () -> Unit)
    }

    private val stopFlag = AtomicBoolean(false)
    private val stopHooks = ConcurrentHashMap.newKeySet<() -> Unit>()

    val stopped: Boolean get() = stopFlag.get()

    /** Stops every send in progress; devices still waiting are not started. */
    fun stop() {
        if (!stopFlag.compareAndSet(false, true)) return
        stopHooks.toList().forEach { runCatching(it) }
    }

    /**
     * Sends to every target and returns once all have finished, with one result per target. [send] returns normally
     * when that device has everything and throws when it didn't finish. [onChange] can be called from several threads.
     */
    fun run(targets: List<T>, onChange: (T, DeviceProgress) -> Unit, send: (T, Job) -> Unit): Map<T, DeviceResult> {
        val unique = targets.distinct()
        val results = ConcurrentHashMap<T, DeviceResult>()
        val queue = ConcurrentLinkedQueue(unique)
        unique.forEach { onChange(it, DeviceProgress.Queued) }
        val workers = (1..maxParallel.coerceAtLeast(1).coerceAtMost(unique.size)).map { index ->
            Thread({
                while (true) {
                    val target = queue.poll() ?: break
                    val result = if (stopFlag.get()) DeviceResult.Stopped else sendOne(target, onChange, send)
                    results[target] = result
                    onChange(target, DeviceProgress.Finished(result))
                }
            }, "FastShare-MultiSend-$index").apply { start() }
        }
        workers.forEach { it.join() }
        return unique.associateWith { results.getValue(it) }
    }

    private fun sendOne(target: T, onChange: (T, DeviceProgress) -> Unit, send: (T, Job) -> Unit): DeviceResult {
        val hooks = mutableListOf<() -> Unit>()
        val job = object : Job {
            override val stopped: Boolean get() = stopFlag.get()
            override fun report(fraction: Float) = onChange(target, DeviceProgress.Sending(fraction.coerceIn(0f, 1f)))
            override fun onStop(action: () -> Unit) {
                synchronized(hooks) { hooks += action }
                stopHooks += action
                // Stop was pressed between the check above and now: it would never have reached this hook.
                if (stopFlag.get()) runCatching(action)
            }
        }
        onChange(target, DeviceProgress.Sending(0f))
        return try {
            send(target, job)
            if (stopFlag.get()) DeviceResult.Stopped else DeviceResult.Done
        } catch (error: Throwable) {
            if (stopFlag.get()) DeviceResult.Stopped
            else DeviceResult.Failed(error.message?.takeIf { it.isNotBlank() } ?: "Didn't finish")
        } finally {
            synchronized(hooks) { hooks.forEach { stopHooks -= it } }
        }
    }
}
