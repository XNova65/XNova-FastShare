package com.fastshare.android.model

import com.fastshare.android.transfer.DeviceProgress
import com.fastshare.android.transfer.DeviceResult

/** Sending to several devices at once: what each device is at, by device id, and how much each one gets. */
data class MultiSendState(
    val deviceIds: List<String>,
    val progress: Map<String, DeviceProgress> = emptyMap(),
    val eachBytes: Long = 0,
    val running: Boolean = true,
    /** How many devices the files now moving go to: fewer than all when added files only go to those that are done. */
    val sendingTo: Int = deviceIds.size,
) {
    fun of(deviceId: String): DeviceProgress = progress[deviceId] ?: DeviceProgress.Queued
}

/** The words shown while sending to several devices at once. */
object MultiSendCopy {
    fun title(devices: List<DeviceProgress>): String {
        val results = devices.map { (it as? DeviceProgress.Finished)?.result }
        if (results.any { it == null }) return "Sending to ${devices.size} devices"
        val done = results.count { it == DeviceResult.Done }
        return when {
            done == devices.size -> "Sent to $done devices"
            done > 0 -> "Sent to $done of ${devices.size} devices"
            results.any { it == DeviceResult.Stopped } -> "Stopped"
            else -> "Didn't send"
        }
    }

    fun subtitle(count: Int, eachBytes: Long): String =
        if (count == 1) "To 1 device · ${Sizes.format(eachBytes)}"
        else (if (count == 2) "Both at the same time" else "At the same time") + " · ${Sizes.format(eachBytes)} each"

    fun deviceLabel(progress: DeviceProgress): String = when (progress) {
        DeviceProgress.Queued -> "Waiting"
        is DeviceProgress.Sending -> "${(progress.fraction * 100).toInt()}%"
        is DeviceProgress.Finished -> when (progress.result) {
            DeviceResult.Done -> "Done ✓"
            is DeviceResult.Failed -> "Didn't finish"
            DeviceResult.Stopped -> "Stopped"
        }
    }

    /** How full the device's green ring is. */
    fun ring(progress: DeviceProgress): Float = when (progress) {
        DeviceProgress.Queued -> 0f
        is DeviceProgress.Sending -> progress.fraction
        is DeviceProgress.Finished -> if (progress.result == DeviceResult.Done) 1f else 0f
    }
}
