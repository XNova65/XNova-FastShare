package com.fastshare.android.model

import com.fastshare.android.network.TrustedDevice
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/** Paired devices in Android's share sheet: which ones, in what order, and which one was chosen. Pure, so it is easy to test. */
object ShareTargets {
    /** At most this many devices are offered. */
    const val LIMIT = 4
    private const val ID_LENGTH = 16

    /**
     * What Android and other apps get to see of a device: a short hash, which tells them nothing about it. Devices announce
     * their fingerprint on the network, so it is mixed with this phone's own [key]: no other app can work an id out.
     */
    fun idOf(key: ByteArray, fingerprint: String): String = Mac.getInstance("HmacSHA256").apply { init(SecretKeySpec(key, "HmacSHA256")) }
        .doFinal(fingerprint.toByteArray()).joinToString("") { "%02x".format(it) }.take(ID_LENGTH)

    /** The devices to offer: the one sent to most recently first (History keeps its name), then the newest pairings. */
    fun rank(paired: List<TrustedDevice>, history: List<HistoryEntry>, limit: Int = LIMIT): List<TrustedDevice> {
        fun lastSent(device: TrustedDevice) =
            history.filter { !it.received && it.peer.equals(device.name, ignoreCase = true) }.maxOfOrNull { it.time } ?: 0L
        return paired.map { it to lastSent(it) }
            .sortedWith(compareByDescending<Pair<TrustedDevice, Long>> { it.second }.thenByDescending { it.first.pairedAtMillis })
            .map { it.first }.take(minOf(limit, LIMIT))
    }

    /** The paired device with this [id], or null. The id comes from another app, so anything else matches nothing. */
    fun match(key: ByteArray, id: String?, paired: List<TrustedDevice>): TrustedDevice? =
        if (id?.length != ID_LENGTH) null else paired.firstOrNull { idOf(key, it.fingerprint) == id }

    /**
     * Whether files shared while a send runs may go next in it: with no device [chosen], or when that device is the only one
     * being sent to. Both are certificate fingerprints (null when not known): the id a device announces proves nothing.
     * Files meant for one device never go to another.
     */
    fun joins(chosen: String?, sendingTo: List<String?>): Boolean = chosen == null || sendingTo.all { it != null && it == chosen }

    fun waitingFor(names: List<String>): String =
        names.singleOrNull()?.let { "Waiting for the send to $it to finish" } ?: "Waiting for the current send to finish"

    /**
     * A share is acted on once: not again when the screen is rebuilt (turning the phone, dark mode) or reopened from
     * Recents, when Android hands the same share over again.
     */
    fun isNewShare(restored: Boolean, fromRecents: Boolean, handled: Boolean): Boolean = !restored && !fromRecents && !handled

    fun notFound(name: String) = "$name isn't nearby right now. Your files are still chosen."

    fun waitingLine(count: Int, name: String): String = "Waiting: ${if (count == 1) "1 file" else "$count files"} for $name"

    /** What is kept of the waiting shares in case FastShare is ended: each device's name and how many files, nothing else. */
    fun unsentNote(shares: List<Pair<String, Int>>): String = kotlinx.serialization.json.buildJsonArray {
        shares.forEach { (name, count) ->
            add(kotlinx.serialization.json.buildJsonObject {
                put("name", kotlinx.serialization.json.JsonPrimitive(name))
                put("count", kotlinx.serialization.json.JsonPrimitive(count))
            })
        }
    }.toString()

    /** What to say about the shares in a [note] left from before FastShare was ended; null when there is nothing to say. */
    fun unsentMessage(note: String?): String? = runCatching {
        kotlinx.serialization.json.Json.parseToJsonElement(note ?: return null).jsonArray.map { item ->
            val name = item.jsonObject.getValue("name").jsonPrimitive.content
            val count = item.jsonObject.getValue("count").jsonPrimitive.int
            if (count == 1) "1 file for $name wasn't sent. Share it again." else "$count files for $name weren't sent. Share them again."
        }.joinToString("\n").ifEmpty { null }
    }.getOrNull()

    fun stillWaiting(name: String) = "$name isn't nearby right now. Your files are waiting for it."

    fun notSentYet(name: String) = "Not sent to $name. Your files are still chosen."
}
