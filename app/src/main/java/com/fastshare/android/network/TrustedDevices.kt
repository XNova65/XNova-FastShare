package com.fastshare.android.network

import android.content.Context
import java.io.File
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long

data class TrustedDevice(
    val fingerprint: String,
    val name: String,
    val pairedAtMillis: Long,
    val address: String? = null,
    val port: Int = LanTransferServer.PORT,
    /** Agreed while pairing; lets the two devices find each other over Bluetooth with no shared Wi-Fi. */
    val linkSecret: String? = null,
    /** What the device said it is when it was last seen ("android" for phones), so it keeps its phone icon while offline. */
    val platform: String? = null,
) {
    val deviceId: String get() = fingerprint.take(32)

    /** Just the name: a data class's default text lists every field, including the link secret and the address. */
    override fun toString(): String = name
}

/**
 * The devices the user paired. Files from these arrive without a prompt. Kept out of backups,
 * because the matching key in Android Keystore can't be restored on another phone.
 */
class TrustedDeviceStore private constructor(private val file: File?) {
    companion object {
        @Volatile private var shared: TrustedDeviceStore? = null

        fun get(context: Context): TrustedDeviceStore = shared ?: synchronized(this) {
            shared ?: TrustedDeviceStore(File(context.applicationContext.noBackupFilesDir, "trusted-devices.json")).also { shared = it }
        }

        /** Keeps nothing on disk. */
        fun inMemory() = TrustedDeviceStore(null)
    }

    private val devices = linkedMapOf<String, TrustedDevice>()
    @Volatile var onChanged: (() -> Unit)? = null

    // Crash-safe file: written to a side copy and swapped in only when complete, with a backup kept.
    private val atomic = file?.let { android.util.AtomicFile(it) }

    init {
        load()
    }

    private fun load() {
        val source = atomic ?: return
        val target = file ?: return
        if (!target.exists() && !File(target.path + ".bak").exists()) return
        val text = runCatching { String(source.readFully(), Charsets.UTF_8) }.getOrElse {
            com.fastshare.android.AppLog.e("Could not open paired devices", it)
            return
        }
        val entries = runCatching { Json.parseToJsonElement(text).jsonArray }.getOrElse {
            // Keep the damaged file for diagnosis instead of saving an empty list over it.
            com.fastshare.android.AppLog.e("Paired devices file is damaged; keeping a copy", it)
            runCatching { target.copyTo(File(target.parentFile, "trusted-devices.damaged-${System.currentTimeMillis()}.json")) }
            return
        }
        // Each device is read on its own, so one bad entry never loses the others.
        entries.forEach { element ->
            runCatching {
                val item = element.jsonObject
                val fingerprint = item.getValue("fingerprint").jsonPrimitive.content
                if (isFingerprint(fingerprint)) devices[fingerprint] = TrustedDevice(
                    fingerprint,
                    item.getValue("name").jsonPrimitive.content,
                    item["pairedAt"]?.jsonPrimitive?.long ?: 0L,
                    item["address"]?.jsonPrimitive?.content?.takeIf { it.isNotBlank() },
                    item["port"]?.jsonPrimitive?.int ?: LanTransferServer.PORT,
                    item["linkSecret"]?.jsonPrimitive?.content?.takeIf { it.length == 64 },
                    item["platform"]?.jsonPrimitive?.content?.takeIf { it.isNotBlank() && it.length <= 16 },
                )
            }.onFailure { com.fastshare.android.AppLog.w("Skipped a damaged paired-device entry", it) }
        }
        com.fastshare.android.AppLog.i("Loaded ${devices.size} paired device(s)")
    }

    val all: List<TrustedDevice> @Synchronized get() = devices.values.sortedBy { it.name.lowercase() }

    @Synchronized fun isTrusted(fingerprint: String?): Boolean = fingerprint != null && devices.containsKey(fingerprint)

    @Synchronized fun get(fingerprint: String?): TrustedDevice? = fingerprint?.let(devices::get)

    fun add(fingerprint: String, name: String, address: String?, port: Int, linkSecret: String? = null) {
        require(isFingerprint(fingerprint)) { "Invalid device fingerprint" }
        change { devices[fingerprint] = TrustedDevice(fingerprint, name, System.currentTimeMillis(), address, port, linkSecret) }
    }

    fun remove(fingerprint: String): Boolean {
        // Recorded with where it came from, so a pairing that disappears can always be traced.
        com.fastshare.android.AppLog.w("Removing paired device ${get(fingerprint)?.name}", Throwable("removed here"))
        var removed = false
        change { removed = devices.remove(fingerprint) != null }
        return removed
    }

    /** Remembers whether a paired device is a phone, learned from what it announces on the network. */
    fun updatePlatform(fingerprint: String, platform: String) {
        val clean = platform.take(16)
        synchronized(this) {
            val device = devices[fingerprint] ?: return
            if (device.platform == clean) return
        }
        change { devices[fingerprint]?.let { devices[fingerprint] = it.copy(platform = clean) } }
    }

    /** Keeps a paired device's saved name current when the person renames it on that device. */
    fun rename(fingerprint: String, name: String) {
        synchronized(this) {
            val device = devices[fingerprint] ?: return
            if (device.name == name) return
        }
        change { devices[fingerprint]?.let { devices[fingerprint] = it.copy(name = name) } }
    }

    /** Remembers where a paired device was last seen, so it can be reached while it sleeps. */
    fun updateAddress(fingerprint: String, address: String, port: Int) {
        synchronized(this) {
            val device = devices[fingerprint] ?: return
            if (device.address == address && device.port == port) return
        }
        change { devices[fingerprint]?.let { devices[fingerprint] = it.copy(address = address, port = port) } }
    }

    private fun change(block: () -> Unit) {
        synchronized(this) {
            block()
            atomic?.let { writer ->
                val json = buildJsonArray {
                    devices.values.forEach { device ->
                        add(buildJsonObject {
                            put("fingerprint", JsonPrimitive(device.fingerprint))
                            put("name", JsonPrimitive(device.name))
                            put("pairedAt", JsonPrimitive(device.pairedAtMillis))
                            put("address", JsonPrimitive(device.address.orEmpty()))
                            put("port", JsonPrimitive(device.port))
                            device.linkSecret?.let { put("linkSecret", JsonPrimitive(it)) }
                            device.platform?.let { put("platform", JsonPrimitive(it)) }
                        })
                    }
                }
                val stream = runCatching { writer.startWrite() }.getOrElse {
                    com.fastshare.android.AppLog.e("Couldn't save paired devices", it)
                    null
                }
                if (stream != null) {
                    try {
                        stream.write(json.toString().toByteArray(Charsets.UTF_8))
                        writer.finishWrite(stream)
                    } catch (error: Throwable) {
                        writer.failWrite(stream)
                        com.fastshare.android.AppLog.e("Couldn't save paired devices", error)
                    }
                }
            }
        }
        onChanged?.invoke()
    }

    private fun isFingerprint(value: String) = value.length == 64 && value.all { it in '0'..'9' || it in 'a'..'f' }
}

data class BlockedDevice(val fingerprint: String, val name: String, val blockedAtMillis: Long) {
    override fun toString(): String = name
}

/**
 * Devices the person chose "Decline and block" for. Keyed by certificate, which (unlike a name) a sender can't fake. Their
 * offers are refused without a prompt. Paired devices are never in here: they are removed from My devices first.
 */
class BlockList private constructor(private val file: File?) {
    companion object {
        @Volatile private var shared: BlockList? = null

        fun get(context: Context): BlockList = shared ?: synchronized(this) {
            shared ?: BlockList(File(context.applicationContext.noBackupFilesDir, "blocked-devices.json")).also { shared = it }
        }

        /** Keeps nothing on disk. */
        fun inMemory() = BlockList(null)

        private fun isFingerprint(value: String?) = value != null && value.length == 64 && value.all { it in '0'..'9' || it in 'a'..'f' }
    }

    private val entries = linkedMapOf<String, BlockedDevice>()
    private val atomic = file?.let { android.util.AtomicFile(it) }
    private val _devices = kotlinx.coroutines.flow.MutableStateFlow<List<BlockedDevice>>(emptyList())
    /** For Settings → Blocked devices, newest last. */
    val devices: kotlinx.coroutines.flow.StateFlow<List<BlockedDevice>> = _devices

    init {
        load()
        _devices.value = entries.values.toList()
    }

    private fun load() {
        val source = atomic ?: return
        if (file?.exists() != true && file?.let { File(it.path + ".bak").exists() } != true) return
        val list = runCatching { Json.parseToJsonElement(String(source.readFully(), Charsets.UTF_8)).jsonArray }.getOrElse {
            com.fastshare.android.AppLog.e("Blocked devices file is damaged", it)
            return
        }
        list.forEach { element ->
            runCatching {
                val item = element.jsonObject
                val fingerprint = item.getValue("fingerprint").jsonPrimitive.content
                if (isFingerprint(fingerprint)) entries[fingerprint] = BlockedDevice(fingerprint,
                    item["name"]?.jsonPrimitive?.content.orEmpty().take(80).ifBlank { "A device" },
                    item["blockedAt"]?.jsonPrimitive?.long ?: 0L)
            }
        }
    }

    @Synchronized fun isBlocked(fingerprint: String?): Boolean = fingerprint != null && entries.containsKey(fingerprint)

    fun block(fingerprint: String, name: String) {
        if (!isFingerprint(fingerprint)) return
        change { entries[fingerprint] = BlockedDevice(fingerprint, name.take(80).ifBlank { "A device" }, System.currentTimeMillis()) }
    }

    fun unblock(fingerprint: String) = change { entries.remove(fingerprint) }

    private fun change(block: () -> Unit) {
        synchronized(this) {
            block()
            _devices.value = entries.values.toList()
            val writer = atomic ?: return
            val json = buildJsonArray {
                entries.values.forEach { device ->
                    add(buildJsonObject {
                        put("fingerprint", JsonPrimitive(device.fingerprint))
                        put("name", JsonPrimitive(device.name))
                        put("blockedAt", JsonPrimitive(device.blockedAtMillis))
                    })
                }
            }
            val stream = runCatching { writer.startWrite() }.getOrElse {
                com.fastshare.android.AppLog.e("Couldn't save blocked devices", it)
                return
            }
            try {
                stream.write(json.toString().toByteArray(Charsets.UTF_8))
                writer.finishWrite(stream)
            } catch (error: Throwable) {
                writer.failWrite(stream)
                com.fastshare.android.AppLog.e("Couldn't save blocked devices", error)
            }
        }
    }
}
