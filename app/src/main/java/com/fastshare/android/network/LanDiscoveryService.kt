package com.fastshare.android.network

import com.fastshare.android.model.NearbyReceiver
import com.fastshare.android.model.ReceiverSession
import com.fastshare.android.protocol.ProtocolMessageCodec
import com.fastshare.android.protocol.ProtocolMessages
import com.fastshare.android.protocol.ProtocolMessages.long
import com.fastshare.android.protocol.ProtocolMessages.put
import com.fastshare.android.protocol.ProtocolMessages.string
import kotlinx.serialization.json.JsonObject
import java.io.Closeable
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.SocketException
import java.util.concurrent.Semaphore
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Finds nearby devices with almost no background traffic. Each device announces itself rarely and
 * answers at once when another asks. Waiting threads sleep with the phone, so they never wake it.
 * Beacons carry no secret: every connection still checks the device's certificate.
 */
class LanDiscoveryService {
    companion object {
        const val PORT = 39_772
        /** Called with a device's certificate fingerprint when it says goodbye (its app quit). */
        @Volatile var onGoodbye: ((String) -> Unit)? = null
        /** This phone's profile photo tag for the beacon, or null when it has no photo. */
        @Volatile var localAvatarTag: (() -> String?)? = null
    }

    /** Announces this device. [intervalMillis] can change at any time; shorter is faster to find, longer saves power. */
    class Presence internal constructor(private val session: ReceiverSession, initialInterval: Long, onPeer: (NearbyReceiver) -> Unit) : Closeable {
        private val running = AtomicBoolean(true)
        private val wake = Semaphore(0)
        @Volatile private var lastAnswer = 0L
        @Volatile var intervalMillis: Long = initialInterval
            set(value) {
                val sooner = value < field
                field = value
                if (sooner) announceNow()
            }

        private val beacon = Thread({
            runCatching {
                DatagramSocket().use { socket ->
                    socket.broadcast = true
                    val payload = ProtocolMessageCodec.encode(ProtocolMessages.message("advertise") {
                        put("protocolVersion", ProtocolMessages.VERSION)
                        put("deviceId", session.deviceId)
                        put("displayName", session.displayName)
                        put("address", session.address)
                        put("sessionId", session.sessionId)
                        put("port", session.port)
                        put("certificateFingerprint", session.certificateFingerprint)
                        put("platform", "android")
                        localAvatarTag?.invoke()?.let { put("avatar", it) }
                    }.toString())
                    while (running.get()) {
                        broadcastAddresses().ifEmpty { listOf(InetAddress.getByName("255.255.255.255")) }.forEach { address ->
                            runCatching { socket.send(DatagramPacket(payload, payload.size, address, PORT)) }
                        }
                        try { wake.tryAcquire(intervalMillis, TimeUnit.MILLISECONDS); wake.drainPermits() } catch (_: InterruptedException) { break }
                    }
                }
            }
        }, "FastShare-Beacon").apply { isDaemon = true }

        private val socket: DatagramSocket? = runCatching { sharedSocket(0) }.getOrNull()

        private val listener = Thread({
            val buffer = ByteArray(8 * 1024)
            val own = session.deviceId
            while (running.get()) {
                val receiver = socket ?: break
                try {
                    val packet = DatagramPacket(buffer, buffer.size)
                    receiver.receive(packet)
                    val message = decode(packet) ?: continue
                    when (message.string("type")) {
                        // At most one answer a second, however many queries arrive.
                        "query" -> if (System.currentTimeMillis() - lastAnswer >= 1_000) {
                            lastAnswer = System.currentTimeMillis()
                            announceNow()
                        }
                        "advertise" -> parse(message, packet.address)?.takeIf { it.deviceId != own }?.let(onPeer)
                        "goodbye" -> goodbyeOf(message)?.let { LanDiscoveryService.onGoodbye?.invoke(it) }
                    }
                } catch (_: SocketException) {
                    break
                } catch (_: Exception) {
                    continue
                }
            }
        }, "FastShare-Presence").apply { isDaemon = true }

        init {
            beacon.start()
            listener.start()
        }

        fun announceNow() = wake.release()

        override fun close() {
            running.set(false)
            beacon.interrupt()
            socket?.close()
        }
    }

    fun presence(session: ReceiverSession, intervalMillis: Long, onPeer: (NearbyReceiver) -> Unit): Presence =
        Presence(session, intervalMillis, onPeer)

    /** Asks every device on the network to announce itself now. */
    fun sendQuery() {
        runCatching {
            DatagramSocket().use { socket ->
                socket.broadcast = true
                val payload = ProtocolMessageCodec.encode(ProtocolMessages.message("query") { put("protocolVersion", ProtocolMessages.VERSION) }.toString())
                broadcastAddresses().ifEmpty { listOf(InetAddress.getByName("255.255.255.255")) }.forEach { address ->
                    runCatching { socket.send(DatagramPacket(payload, payload.size, address, PORT)) }
                }
            }
        }
    }

    /** [port] is only changed by tests, so they don't collide with a FastShare already running on this computer. */
    fun discover(localDeviceId: String, durationMillis: Long = 8_000, port: Int = PORT, onPeer: ((NearbyReceiver) -> Unit)? = null): List<NearbyReceiver> {
        val found = linkedMapOf<String, NearbyReceiver>()
        val endAt = System.currentTimeMillis() + durationMillis
        sharedSocket(300, port).use { socket ->
            if (port == PORT) sendQuery()
            val buffer = ByteArray(8 * 1024)
            while (System.currentTimeMillis() < endAt) {
                try {
                    val packet = DatagramPacket(buffer, buffer.size)
                    socket.receive(packet)
                    val message = decode(packet) ?: continue
                    if (message.string("type") == "goodbye") { goodbyeOf(message)?.let { onGoodbye?.invoke(it) }; continue }
                    val peer = parse(message, packet.address) ?: continue
                    if (peer.deviceId == localDeviceId) continue
                    if (found.put(peer.deviceId, peer) == null) onPeer?.invoke(peer)
                } catch (_: java.net.SocketTimeoutException) {
                    continue
                } catch (_: SocketException) {
                    break
                }
            }
        }
        return found.values.sortedBy { it.displayName.lowercase() }
    }
}

private fun sharedSocket(timeoutMillis: Int, port: Int = LanDiscoveryService.PORT): DatagramSocket = DatagramSocket(null).apply {
    reuseAddress = true
    bind(InetSocketAddress(port))
    soTimeout = timeoutMillis
}

private fun decode(packet: DatagramPacket): JsonObject? = runCatching {
    ProtocolMessages.parse(ProtocolMessageCodec.decode(packet.data.copyOfRange(packet.offset, packet.offset + packet.length)))
}.getOrNull()

/** The fingerprint of a device announcing it is leaving, if the message is a valid goodbye. */
private fun goodbyeOf(message: JsonObject): String? = runCatching {
    message.string("certificateFingerprint").lowercase().takeIf { it.matches(Regex("[0-9a-f]{64}")) }
}.getOrNull()

private fun parse(message: JsonObject, source: InetAddress): NearbyReceiver? = runCatching {
    if (message.string("type") != "advertise" || message.long("protocolVersion") != ProtocolMessages.VERSION.toLong()) return null
    val id = message.string("deviceId")
    val name = message.string("displayName").take(80).ifBlank { "Windows PC" }
    val sessionId = message.string("sessionId")
    val fingerprint = message.string("certificateFingerprint")
    val address = runCatching { InetAddress.getByName(message.string("address")) }.getOrNull() ?: source
    val port = message.long("port")
    if (!id.matches(Regex("[0-9a-fA-F]{32}")) || !sessionId.matches(Regex("[0-9a-fA-F]{32}")) ||
        !fingerprint.matches(Regex("[0-9a-fA-F]{64}")) || port !in 1L..65_535L || address !is Inet4Address ||
        address.isLoopbackAddress || address.hostAddress.orEmpty().startsWith("169.254.")) return null
    val platform = runCatching { message.string("platform") }.getOrNull()?.take(16)
    val avatar = runCatching { message.string("avatar") }.getOrNull()?.lowercase()?.takeIf { it.matches(Regex("[0-9a-f]{12}")) }
    NearbyReceiver(id.lowercase(), name, address.hostAddress ?: return null, port.toInt(), sessionId.lowercase(), fingerprint.lowercase(), platform, avatar)
}.getOrNull()

private fun broadcastAddresses(): List<InetAddress> = runCatching {
    NetworkInterface.getNetworkInterfaces().toList()
        .filter { it.isUp && !it.isLoopback }
        .flatMap { network -> network.interfaceAddresses.mapNotNull { it.broadcast }.filterIsInstance<Inet4Address>() }
        .distinct()
}.getOrDefault(emptyList())
