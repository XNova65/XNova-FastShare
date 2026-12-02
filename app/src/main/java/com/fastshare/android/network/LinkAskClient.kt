package com.fastshare.android.network

import com.fastshare.android.model.NearbyReceiver
import com.fastshare.android.model.SelectedFile
import com.fastshare.android.protocol.ProtocolFrameCodec
import com.fastshare.android.protocol.ProtocolMessageCodec
import com.fastshare.android.protocol.ProtocolMessages
import com.fastshare.android.protocol.ProtocolMessages.put
import java.net.InetSocketAddress
import java.net.Socket
import javax.net.ssl.SSLSocket
import kotlinx.serialization.json.JsonPrimitive

/** What the other device said when asked, before any direct link, whether it wants these files. */
enum class LinkAnswer {
    /** A person pressed Accept: set up the direct link; these files won't be asked about again. */
    ACCEPTED,
    /** A person said no (or didn't answer in time). Nothing may be sent. */
    DECLINED,
    /** An older FastShare, or it can't set up a link now: offer over Wi-Fi as before, with the usual prompt. */
    UNAVAILABLE;

    companion object {
        fun of(type: String?, answer: String?): LinkAnswer = when {
            type != "linkAnswer" -> UNAVAILABLE
            answer == "accepted" -> ACCEPTED
            answer == "declined" -> DECLINED
            else -> UNAVAILABLE
        }
    }
}

/**
 * For a device that isn't paired: asks over the shared Wi-Fi whether the person there accepts these files, so the fast
 * direct link is only set up after a yes. Waits as long as their prompt stays up.
 */
object LinkAskClient {
    private const val ANSWER_WAIT_MILLIS = 135_000

    fun ask(context: android.content.Context?, receiver: NearbyReceiver, senderName: String, files: List<SelectedFile>, fileIds: List<String>,
            opened: (Socket) -> Unit = {}): LinkAnswer = runCatching {
        val previews = context?.let { OfferPreviewMaker.start(it, files, receiver.certificateFingerprint) }
        val plain = Socket()
        opened(plain)          // so Stop can close it while the other person is still deciding
        plain.connect(InetSocketAddress(receiver.address, receiver.port), 5_000)
        val socket = TransferTls.configure(
            TransferTls.clientSocketFactory(receiver.certificateFingerprint)
                .createSocket(plain, receiver.address, receiver.port, true),
        ) as SSLSocket
        socket.use {
            socket.soTimeout = 15_000
            socket.startHandshake()
            socket.soTimeout = ANSWER_WAIT_MILLIS
            val message = OfferPreviewMaker.withPreviews(previews?.ready().orEmpty()) { pictures ->
                ProtocolMessages.message("linkAsk") {
                    put("sessionId", receiver.sessionId)
                    put("senderName", senderName.take(80))
                    put("files", ProtocolMessages.fileArray(files.mapIndexed { index, file ->
                        ProtocolMessages.message("file") {
                            put("fileId", fileIds[index])
                            put("displayName", file.name)
                            put("mimeType", file.mimeType.ifBlank { "application/octet-stream" })
                            put("sizeBytes", file.size)
                            file.folder?.let { put("folder", it) }
                        }
                    }))
                    // Optional, as in an offer: older devices ignore it.
                    if (pictures.isNotEmpty()) put("previews", com.fastshare.android.protocol.OfferPreviews.write(pictures))
                }
            }
            ProtocolFrameCodec.write(socket.outputStream, ProtocolMessageCodec.encode(message.toString()))
            socket.outputStream.flush()
            val reply = ProtocolMessages.parse(ProtocolMessageCodec.decode(ProtocolFrameCodec.read(socket.inputStream)))
            LinkAnswer.of((reply["type"] as? JsonPrimitive)?.content, (reply["answer"] as? JsonPrimitive)?.content)
        }
    }.getOrElse { error ->
        com.fastshare.android.AppLog.i("Phase: asking first didn't work (${error.javaClass.simpleName}); offering over Wi-Fi")
        LinkAnswer.UNAVAILABLE
    }
}
