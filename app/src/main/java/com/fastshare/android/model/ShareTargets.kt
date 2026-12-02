package com.fastshare.android.model

import com.fastshare.android.network.TrustedDevice
import java.security.MessageDigest

/** Paired devices in Android's share sheet: which ones, in what order, and which one was chosen. Pure, so it is easy to test. */
object ShareTargets {
    /** At most this many devices are offered. */
    const val LIMIT = 4
    private const val ID_LENGTH = 16

    /** What Android and other apps get to see of a device: a short hash, which tells them nothing about it. */
    fun idOf(fingerprint: String): String = MessageDigest.getInstance("SHA-256").digest("FastShare share target $fingerprint".toByteArray())
        .joinToString("") { "%02x".format(it) }.take(ID_LENGTH)

    /** The devices to offer: the one sent to most recently first (History keeps its name), then the newest pairings. */
    fun rank(paired: List<TrustedDevice>, history: List<HistoryEntry>, limit: Int = LIMIT): List<TrustedDevice> {
        fun lastSent(device: TrustedDevice) =
            history.filter { !it.received && it.peer.equals(device.name, ignoreCase = true) }.maxOfOrNull { it.time } ?: 0L
        return paired.map { it to lastSent(it) }
            .sortedWith(compareByDescending<Pair<TrustedDevice, Long>> { it.second }.thenByDescending { it.first.pairedAtMillis })
            .map { it.first }.take(minOf(limit, LIMIT))
    }

    /** The paired device with this [id], or null. The id comes from another app, so anything else matches nothing. */
    fun match(id: String?, paired: List<TrustedDevice>): TrustedDevice? =
        if (id?.length != ID_LENGTH) null else paired.firstOrNull { idOf(it.fingerprint) == id }

    /**
     * Whether files shared while a send runs may go next in it: with no device [chosen], or when it is the only one being
     * sent to (by device id). Files meant for one device never go to another.
     */
    fun joins(chosen: TrustedDevice?, sendingTo: List<String>): Boolean = chosen == null || sendingTo.all { it == chosen.deviceId }

    fun notFound(name: String) = "$name isn't nearby right now. Your files are still chosen."

    fun waitFor(name: String) = "Wait for the current transfer to finish, then share to $name again."
}
