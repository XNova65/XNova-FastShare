package com.fastshare.android.turbo

import com.fastshare.android.model.ReceiverSession
import com.fastshare.android.network.TransferTls
import com.fastshare.android.protocol.ProtocolFrameCodec
import com.fastshare.android.protocol.ProtocolMessageCodec
import com.fastshare.android.protocol.ProtocolMessages
import com.fastshare.android.protocol.ProtocolMessages.put
import com.fastshare.android.protocol.ProtocolMessages.string
import java.io.IOException
import java.net.InetSocketAddress
import javax.net.ssl.SSLSocket

/** Tells the PC (pinned by the QR fingerprint) where this phone's Turbo receiver is listening. */
object TurboRendezvousClient {
    fun announce(connection: TurboConnection, offer: TurboOffer, receiver: ReceiverSession, phoneName: String) {
        val plain = (connection.network?.socketFactory ?: javax.net.SocketFactory.getDefault()).createSocket()
        plain.connect(InetSocketAddress(offer.host, offer.port), 10_000)
        val socket = TransferTls.configure(
            TransferTls.clientSocketFactory(offer.fingerprint).createSocket(plain, offer.host, offer.port, true),
        ) as SSLSocket
        socket.use {
            socket.soTimeout = 15_000
            socket.startHandshake()
            val message = ProtocolMessages.message("turboReceiver") {
                put("sessionId", offer.sessionId)
                put("address", connection.localAddress.hostAddress ?: throw IOException("No Turbo address"))
                put("port", receiver.port)
                put("receiverSessionId", receiver.sessionId)
                put("fingerprint", receiver.certificateFingerprint)
                put("name", phoneName.take(80))
            }
            ProtocolFrameCodec.write(socket.outputStream, ProtocolMessageCodec.encode(message.toString()))
            socket.outputStream.flush()
            val ack = ProtocolMessages.parse(ProtocolMessageCodec.decode(ProtocolFrameCodec.read(socket.inputStream)))
            if (ack.string("type") != "turboAck" || ack.string("sessionId") != offer.sessionId) {
                throw IOException("The PC did not accept this phone")
            }
        }
    }
}
