package com.fastshare.android.network

import com.fastshare.android.protocol.ProtocolFrameCodec
import com.fastshare.android.protocol.ProtocolMessageCodec
import com.fastshare.android.protocol.ProtocolMessages
import com.fastshare.android.protocol.ProtocolMessages.put
import com.fastshare.android.protocol.ProtocolMessages.string
import java.net.InetSocketAddress
import java.net.Socket
import javax.net.ssl.SSLSocket
import kotlinx.serialization.json.JsonPrimitive

/** Asks a paired device for the photo it shows in its circle. Unpaired devices answer "no". */
object AvatarClient {
    class Photo(val tag: String, val bytes: ByteArray)

    /**
     * The name a paired device calls itself now, asked over the secure link pinned to its key (another device cannot answer
     * for it). Null if it doesn't say.
     */
    fun fetchName(address: String, port: Int, fingerprint: String): String? {
        val plain = Socket()
        plain.connect(InetSocketAddress(address, port), 5_000)
        val socket = TransferTls.configure(
            TransferTls.clientSocketFactory(fingerprint).createSocket(plain, address, port, true),
        ) as SSLSocket
        socket.use {
            socket.soTimeout = 10_000
            socket.startHandshake()
            val request = ProtocolMessages.message("avatarRequest") { put("sessionId", "0".repeat(32)) }
            ProtocolFrameCodec.write(socket.outputStream, ProtocolMessageCodec.encode(request.toString()))
            socket.outputStream.flush()
            val reply = ProtocolMessages.parse(ProtocolMessageCodec.decode(ProtocolFrameCodec.read(socket.inputStream)))
            return cleanName((reply["name"] as? JsonPrimitive)?.content)
        }
    }

    /** A name that is safe to show: no control characters, trimmed, not absurdly long. Null if nothing is left. */
    fun cleanName(name: String?): String? {
        val cleaned = name?.filter { !it.isISOControl() }?.trim()?.take(60)?.trim().orEmpty()
        return cleaned.ifEmpty { null }
    }

    /** The device's photo, or null if it has none or doesn't share it with this phone. */
    fun fetch(address: String, port: Int, fingerprint: String): Photo? {
        val plain = Socket()
        plain.connect(InetSocketAddress(address, port), 5_000)
        val socket = TransferTls.configure(
            TransferTls.clientSocketFactory(fingerprint).createSocket(plain, address, port, true),
        ) as SSLSocket
        socket.use {
            socket.soTimeout = 10_000
            socket.startHandshake()
            val request = ProtocolMessages.message("avatarRequest") { put("sessionId", "0".repeat(32)) }
            ProtocolFrameCodec.write(socket.outputStream, ProtocolMessageCodec.encode(request.toString()))
            socket.outputStream.flush()
            val reply = ProtocolMessages.parse(ProtocolMessageCodec.decode(ProtocolFrameCodec.read(socket.inputStream)))
            if (reply.string("type") != "avatarResponse") return null
            val tag = (reply["tag"] as? JsonPrimitive)?.content?.takeIf { it.matches(Regex("[0-9a-f]{12}")) } ?: return null
            val data = (reply["data"] as? JsonPrimitive)?.content ?: return null
            val bytes = runCatching { java.util.Base64.getDecoder().decode(data) }.getOrNull() ?: return null
            return Photo(tag, bytes)
        }
    }
}
