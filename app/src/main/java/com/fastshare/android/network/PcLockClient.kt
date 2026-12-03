package com.fastshare.android.network

import com.fastshare.android.protocol.ProtocolFrameCodec
import com.fastshare.android.protocol.ProtocolMessageCodec
import com.fastshare.android.protocol.ProtocolMessages
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketTimeoutException
import javax.net.ssl.SSLSocket
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** How a request to lock a paired PC ended. */
sealed interface PcLockOutcome {
    /** The PC is locked now (or already was). */
    data object Locked : PcLockOutcome

    /** The PC said no; [reason] is its word for why ("notPaired", "off", "tooSoon", "failed"), or null. */
    data class Refused(val reason: String?) : PcLockOutcome

    /** The PC answered, but runs a FastShare that doesn't know this request. */
    data object Unsupported : PcLockOutcome

    /** The PC couldn't be reached. */
    data object Unreachable : PcLockOutcome
}

/**
 * Lock this PC, phone side: asks a paired PC to lock Windows, over the secure link pinned to its key. The PC checks this
 * phone's own certificate, so only a paired phone can, and only while the person lets phones lock it.
 */
object PcLockClient {
    fun request(): JsonObject = ProtocolMessages.message("lockPc")

    /** The PC's answer; null when it closed without one, which is what a PC from before this request does. */
    fun parse(reply: JsonObject?): PcLockOutcome {
        if (reply == null || (reply["type"] as? JsonPrimitive)?.content != "lockPcResult") return PcLockOutcome.Unsupported
        val locked = (reply["locked"] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.content ?: return PcLockOutcome.Unsupported
        if (locked == "true") return PcLockOutcome.Locked
        return PcLockOutcome.Refused((reply["reason"] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.content)
    }

    /** The snackbar for [outcome]: a line, and a second one or null. */
    fun message(outcome: PcLockOutcome, pcName: String): Pair<String, String?> = when (outcome) {
        PcLockOutcome.Locked -> "$pcName is locked" to "Sign in on the PC to use it again."
        PcLockOutcome.Unreachable -> "$pcName isn't on the network right now." to null
        PcLockOutcome.Unsupported -> "Update FastShare on the PC to use this." to null
        is PcLockOutcome.Refused -> when (outcome.reason) {
            "off" -> "$pcName doesn't let phones lock it." to "Turn on \"Let my phones lock this PC\" in FastShare on the PC."
            "tooSoon" -> "$pcName was locked a moment ago." to "Try again in a few seconds."
            "notPaired" -> "$pcName doesn't know this phone any more." to "Pair them again to lock it from here."
            else -> "$pcName couldn't lock." to "Try again."
        }
    }

    /** Asks the PC at [address] to lock. Never throws. Call off the main thread. */
    fun lock(address: String?, port: Int, fingerprint: String): PcLockOutcome {
        if (address == null) return PcLockOutcome.Unreachable
        val plain = Socket()
        val socket = try {
            plain.connect(InetSocketAddress(address, port), 5_000)
            (TransferTls.configure(TransferTls.clientSocketFactory(fingerprint).createSocket(plain, address, port, true)) as SSLSocket).also {
                it.soTimeout = 10_000
                it.startHandshake()
            }
        } catch (error: Exception) {
            runCatching { plain.close() }
            return PcLockOutcome.Unreachable
        }
        socket.use {
            try {
                ProtocolFrameCodec.write(socket.outputStream, ProtocolMessageCodec.encode(request().toString()))
                socket.outputStream.flush()
            } catch (error: IOException) {
                return PcLockOutcome.Unreachable
            }
            val reply = try {
                ProtocolMessages.parse(ProtocolMessageCodec.decode(ProtocolFrameCodec.read(socket.inputStream)))
            } catch (error: SocketTimeoutException) {
                return PcLockOutcome.Unreachable
            } catch (error: java.io.EOFException) {
                // An older PC reads the request as a bad hello and closes the connection without an answer.
                null
            } catch (error: javax.net.ssl.SSLException) {
                // The same close, as some TLS stacks report it.
                null
            } catch (error: IllegalArgumentException) {
                // Not an answer this phone can read: a PC from another time.
                null
            } catch (error: Exception) {
                // A reset or a fault on a PC that knows the request: it didn't lock, and an update wouldn't help.
                return PcLockOutcome.Refused(null)
            }
            return parse(reply)
        }
    }
}
