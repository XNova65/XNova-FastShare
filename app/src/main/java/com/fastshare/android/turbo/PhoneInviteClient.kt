package com.fastshare.android.turbo

import com.fastshare.android.model.NearbyReceiver
import com.fastshare.android.network.PhoneInviteReady
import com.fastshare.android.network.TransferTls
import com.fastshare.android.protocol.ProtocolFrameCodec
import com.fastshare.android.protocol.ProtocolMessageCodec
import com.fastshare.android.protocol.ProtocolMessages
import com.fastshare.android.protocol.ProtocolMessages.put
import com.fastshare.android.protocol.ProtocolMessages.string
import java.net.InetSocketAddress
import java.net.Socket
import javax.net.ssl.SSLSocket

/**
 * Phone to phone, for a sending phone that can't join the other phone's direct link: it hosts the link itself and
 * asks the other phone (over the pinned same-Wi-Fi connection) to join it.
 */
object PhoneInviteClient {
    /** Returns where the other phone listens on the link once it has joined, or null if it declined or couldn't. */
    fun invite(receiver: NearbyReceiver, link: PhoneLinkHost, waitMillis: Int = 10_000): PhoneInviteReady? {
        val plain = Socket()
        plain.connect(InetSocketAddress(receiver.address, receiver.port), 5_000)
        val socket = TransferTls.configure(
            TransferTls.clientSocketFactory(receiver.certificateFingerprint)
                .createSocket(plain, receiver.address, receiver.port, true),
        ) as SSLSocket
        socket.use {
            socket.soTimeout = waitMillis
            socket.startHandshake()
            val message = ProtocolMessages.message("phoneInvite") {
                put("sessionId", receiver.sessionId)
                put("ssid", link.ssid)
                put("psk", link.passphrase)
                put("freq", link.frequency)
            }
            ProtocolFrameCodec.write(socket.outputStream, ProtocolMessageCodec.encode(message.toString()))
            socket.outputStream.flush()
            val reply = ProtocolMessages.parse(ProtocolMessageCodec.decode(ProtocolFrameCodec.read(socket.inputStream)))
            if (reply.string("type") != "phoneInviteReady") return null
            val address = reply.string("address")
            val port = (reply["port"] as? kotlinx.serialization.json.JsonPrimitive)?.content?.toIntOrNull() ?: return null
            if (port !in 1..65_535 || !address.matches(Regex("""^\d{1,3}(\.\d{1,3}){3}$"""))) return null
            return PhoneInviteReady(address, port, reply.string("receiverSessionId"), reply.string("fingerprint"))
        }
    }
}
