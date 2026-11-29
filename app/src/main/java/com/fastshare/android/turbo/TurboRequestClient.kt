package com.fastshare.android.turbo

import com.fastshare.android.model.NearbyReceiver
import com.fastshare.android.network.TransferTls
import com.fastshare.android.protocol.ProtocolFrameCodec
import com.fastshare.android.protocol.ProtocolMessageCodec
import com.fastshare.android.protocol.ProtocolMessages
import com.fastshare.android.protocol.ProtocolMessages.put
import com.fastshare.android.protocol.ProtocolMessages.string
import java.net.InetSocketAddress
import java.net.Socket
import javax.net.ssl.SSLSocket

/** Asks a nearby PC for Turbo details over the pinned same-Wi-Fi connection. */
object TurboRequestClient {
    /** Returns the PC's Turbo details, or null if the PC cannot offer a direct link right now. */
    fun request(receiver: NearbyReceiver, p2p: P2pHost? = null, hold: Boolean = false, rawUri: ((String) -> Unit)? = null): TurboOffer? {
        val plain = Socket()
        plain.connect(InetSocketAddress(receiver.address, receiver.port), 5_000)
        val socket = TransferTls.configure(
            TransferTls.clientSocketFactory(receiver.certificateFingerprint)
                .createSocket(plain, receiver.address, receiver.port, true),
        ) as SSLSocket
        socket.use {
            // Starting the PC's hotspot takes a few seconds.
            // Linking over Wi-Fi Direct may wait for the PIN the first time.
            socket.soTimeout = if (p2p != null) 150_000 else 20_000
            socket.startHandshake()
            val message = ProtocolMessages.message("turboRequest") {
                put("sessionId", receiver.sessionId)
                p2p?.name?.let { put("p2pName", it) }
                p2p?.address?.let { put("p2pAddress", it) }
                // Ask the PC to keep the link up across transfers while FastShare is open here.
                if (hold) put("hold", true)
            }
            ProtocolFrameCodec.write(socket.outputStream, ProtocolMessageCodec.encode(message.toString()))
            socket.outputStream.flush()
            val reply = ProtocolMessages.parse(ProtocolMessageCodec.decode(ProtocolFrameCodec.read(socket.inputStream)))
            if (reply.string("type") != "turboOffer") return null
            return reply["uri"]?.let { reply.string("uri").also { uri -> rawUri?.invoke(uri) }.let(TurboOffer::parse) }
        }
    }
}
