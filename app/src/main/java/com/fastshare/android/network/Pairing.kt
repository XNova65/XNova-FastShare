package com.fastshare.android.network

import com.fastshare.android.model.NearbyReceiver
import com.fastshare.android.protocol.ProtocolFrameCodec
import com.fastshare.android.protocol.ProtocolMessageCodec
import com.fastshare.android.protocol.ProtocolMessages
import com.fastshare.android.protocol.ProtocolMessages.boolean
import com.fastshare.android.protocol.ProtocolMessages.put
import com.fastshare.android.protocol.ProtocolMessages.string
import java.io.InputStream
import java.io.IOException
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.security.MessageDigest
import java.security.SecureRandom
import javax.net.ssl.SSLSocket
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * Pairs two devices with a code the user compares on both screens. The device that starts commits
 * to its random value before seeing the other's, so someone in the middle can't search for two
 * connections that happen to show the same code. Both must confirm, or neither saves anything.
 * The Windows app uses the same steps and values.
 */
object Pairing {
    data class Request(val peerName: String, val code: String, val peerFingerprint: String)

    private const val LIMIT_MILLIS = 130_000

    fun newNonce(): String = ByteArray(32).also(SecureRandom()::nextBytes).joinToString("") { "%02x".format(it) }

    fun commit(nonce: String): String = TransferTls.sha256("fastshare-commit-v1|$nonce".toByteArray(Charsets.UTF_8))

    fun code(initiatorFingerprint: String, responderFingerprint: String, initiatorNonce: String, responderNonce: String): String {
        val digest = MessageDigest.getInstance("SHA-256")
            .digest("fastshare-pair-v1|$initiatorFingerprint|$responderFingerprint|$initiatorNonce|$responderNonce".toByteArray(Charsets.UTF_8))
        val value = ((digest[0].toLong() and 0xff) shl 24) or ((digest[1].toLong() and 0xff) shl 16) or
            ((digest[2].toLong() and 0xff) shl 8) or (digest[3].toLong() and 0xff)
        return (value % 1_000_000L).toString().padStart(6, '0')
    }

    fun initiate(receiver: NearbyReceiver, trust: TrustedDeviceStore, name: String, confirm: (Request) -> Boolean): Boolean =
        connect(receiver.address, receiver.port, receiver.certificateFingerprint, LIMIT_MILLIS).use { socket ->
            val input = socket.inputStream
            val output = socket.outputStream
            val nonce = newNonce()
            write(output, ProtocolMessages.message("pairCommit") {
                put("commit", commit(nonce))
                put("name", name.take(80))
            })
            val reply = read(input)
            val theirNonce = reply.string("nonce")
            if (reply.string("type") != "pairNonce" || !isNonce(theirNonce)) throw IOException("That device did not accept pairing")
            write(output, ProtocolMessages.message("pairReveal") { put("nonce", nonce) })
            val peerName = cleanName(reply["name"]?.jsonPrimitive?.contentOrNull, receiver.displayName)
            val code = code(TransferTls.identity().fingerprint, receiver.certificateFingerprint, nonce, theirNonce)
            if (!exchangeDecision(input, output, confirm(Request(peerName, code, receiver.certificateFingerprint)))) return false
            trust.add(receiver.certificateFingerprint, peerName, receiver.address, receiver.port,
                com.fastshare.android.turbo.LinkKeys.secret(TransferTls.identity().fingerprint, receiver.certificateFingerprint, nonce, theirNonce))
            true
        }

    internal fun respond(input: InputStream, output: OutputStream, commitMessage: JsonObject, peerFingerprint: String,
                         peerAddress: String?, trust: TrustedDeviceStore, name: String, confirm: (Request) -> Boolean): Boolean {
        val nonce = newNonce()
        write(output, ProtocolMessages.message("pairNonce") {
            put("nonce", nonce)
            put("name", name.take(80))
        })
        val reveal = read(input)
        val theirNonce = reveal.string("nonce")
        if (reveal.string("type") != "pairReveal" || !isNonce(theirNonce) ||
            !MessageDigest.isEqual(commit(theirNonce).toByteArray(), commitMessage.string("commit").toByteArray())) {
            throw IOException("Pairing check failed")
        }
        val peerName = cleanName(commitMessage["name"]?.jsonPrimitive?.contentOrNull, "Device")
        val code = code(peerFingerprint, TransferTls.identity().fingerprint, theirNonce, nonce)
        if (!exchangeDecision(input, output, confirm(Request(peerName, code, peerFingerprint)))) return false
        trust.add(peerFingerprint, peerName, peerAddress, LanTransferServer.PORT,
            com.fastshare.android.turbo.LinkKeys.secret(peerFingerprint, TransferTls.identity().fingerprint, theirNonce, nonce))
        return true
    }

    /** Forgets the device here, and asks it to forget this phone too. Returns false if it couldn't be reached now. */
    fun unpair(device: TrustedDevice, trust: TrustedDeviceStore): Boolean {
        trust.remove(device.fingerprint)
        return tellUnpaired(device.address ?: return false, device.port, device.fingerprint)
    }

    /** Delivers an unpair the device missed earlier because it was out of reach. */
    fun tellUnpaired(address: String, port: Int, fingerprint: String): Boolean = runCatching {
        connect(address, port, fingerprint, 6_000).use { socket ->
            write(socket.outputStream, ProtocolMessages.message("unpair"))
            read(socket.inputStream)
        }
    }.isSuccess

    private fun connect(address: String, port: Int, fingerprint: String, timeoutMillis: Int): SSLSocket {
        val plain = Socket()
        plain.connect(InetSocketAddress(address, port), 8_000)
        val socket = TransferTls.configure(TransferTls.clientSocketFactory(fingerprint).createSocket(plain, address, port, true))
        socket.soTimeout = timeoutMillis
        socket.startHandshake()
        return socket
    }

    private fun exchangeDecision(input: InputStream, output: OutputStream, accepted: Boolean): Boolean {
        write(output, ProtocolMessages.message("pairConfirm") { put("accepted", accepted) })
        if (!accepted) return false
        // A side that declines sends its "no" and hangs up at once; our own "yes" landing after that can reset the
        // connection before the "no" is read. Either way the other side didn't confirm, so nothing is saved.
        val other = try { read(input) } catch (_: java.io.IOException) { return false }
        return other.string("type") == "pairConfirm" && other.boolean("accepted")
    }

    private fun isNonce(value: String) = value.length == 64 && value.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }

    private fun cleanName(value: String?, fallback: String): String =
        value.orEmpty().filterNot(Char::isISOControl).take(80).trim().ifBlank { fallback }

    private fun read(input: InputStream) = ProtocolMessages.parse(ProtocolMessageCodec.decode(ProtocolFrameCodec.read(input)))

    private fun write(output: OutputStream, message: JsonObject) {
        ProtocolFrameCodec.write(output, ProtocolMessageCodec.encode(message.toString()))
        output.flush()
    }
}
