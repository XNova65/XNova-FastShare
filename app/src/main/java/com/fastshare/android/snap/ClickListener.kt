package com.fastshare.android.snap

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.SystemClock
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.max
import kotlin.math.sqrt

/**
 * Listens for the sharp click of a finger snap while the snap screen is open, and only then.
 * Nothing is recorded or kept: each 10 ms of sound is measured and dropped. A snap is a sudden, bright burst
 * that dies away within a few tens of milliseconds; speech, music and hums rise and fall slowly, so they don't count.
 */
class ClickListener(private val sensitivity: SnapSensitivity, private val onClick: (time: Long) -> Unit) {
    private val running = AtomicBoolean(false)
    private var thread: Thread? = null

    /** Peak loudness of the last frame, 0..1, for a level meter. */
    @Volatile var level = 0f
        private set

    @SuppressLint("MissingPermission") // Callers check RECORD_AUDIO first.
    fun start(): Boolean {
        if (!running.compareAndSet(false, true)) return true
        val rate = 16_000
        val frame = rate / 100 // 10 ms
        val min = AudioRecord.getMinBufferSize(rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        val record = runCatching {
            AudioRecord(MediaRecorder.AudioSource.UNPROCESSED.takeIf { android.os.Build.VERSION.SDK_INT >= 24 } ?: MediaRecorder.AudioSource.MIC,
                rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, max(min, frame * 8))
        }.getOrNull()?.takeIf { it.state == AudioRecord.STATE_INITIALIZED }
            ?: runCatching { AudioRecord(MediaRecorder.AudioSource.MIC, rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, max(min, frame * 8)) }
                .getOrNull()?.takeIf { it.state == AudioRecord.STATE_INITIALIZED }
        if (record == null) { running.set(false); return false }
        // How much louder than the room a click must be, and how quiet it must get right after.
        val (rise, floorMin) = when (sensitivity) {
            SnapSensitivity.Low -> 9f to 0.035f
            SnapSensitivity.Medium -> 6f to 0.022f
            SnapSensitivity.High -> 4f to 0.014f
        }
        thread = Thread({
            val buffer = ShortArray(frame)
            var floor = 0.005f
            var previous = 0f
            var candidateAt = -1L
            var candidatePeak = 0f
            var framesSince = 0
            var lastClick = 0L
            record.startRecording()
            try {
                while (running.get()) {
                    val n = record.read(buffer, 0, frame)
                    if (n <= 0) continue
                    val now = SystemClock.uptimeMillis()
                    // Loudness of the sharp part of the sound: sample-to-sample change works as a simple high-pass filter.
                    var sum = 0.0
                    var peak = 0
                    for (i in 1 until n) {
                        val d = buffer[i] - buffer[i - 1]
                        sum += d.toDouble() * d
                        peak = max(peak, kotlin.math.abs(buffer[i].toInt()))
                    }
                    val energy = (sqrt(sum / n) / 32768.0).toFloat()
                    level = peak / 32768f
                    if (candidateAt >= 0) {
                        framesSince++
                        // A snap fades fast: within 50 ms it must have dropped well below its peak.
                        if (energy < candidatePeak * 0.35f) {
                            if (candidateAt - lastClick > 150) { lastClick = candidateAt; onClick(candidateAt) }
                            candidateAt = -1
                        } else if (framesSince >= 5) candidateAt = -1
                    } else if (energy > max(floor * rise, floorMin) && energy > previous * 2.5f) {
                        candidateAt = now - 10
                        candidatePeak = energy
                        framesSince = 0
                    }
                    if (candidateAt < 0) floor = floor * 0.97f + energy * 0.03f
                    previous = energy
                }
            } finally {
                runCatching { record.stop() }
                record.release()
                level = 0f
            }
        }, "snap-mic").apply { isDaemon = true; start() }
        return true
    }

    fun stop() {
        running.set(false)
        thread?.join(500)
        thread = null
    }
}
