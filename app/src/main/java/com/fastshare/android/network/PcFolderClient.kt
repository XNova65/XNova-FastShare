package com.fastshare.android.network

import com.fastshare.android.protocol.ProtocolFrameCodec
import com.fastshare.android.protocol.ProtocolMessageCodec
import com.fastshare.android.protocol.ProtocolMessages
import com.fastshare.android.protocol.ProtocolMessages.put
import com.fastshare.android.protocol.ProtocolMessages.string
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Socket
import javax.net.ssl.SSLSocket
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** One item in a folder the PC shares with this phone. */
data class PcEntry(val name: String, val isFolder: Boolean, val size: Long, val modifiedSeconds: Long)

data class PcListing(val entries: List<PcEntry>, val truncated: Boolean, val canChange: Boolean = false)

/** The PC accepted a pull and is sending [fileCount] files ([totalBytes] bytes) to this phone. */
data class PullAccepted(val fileCount: Int, val totalBytes: Long)

/**
 * Pull from PC, phone side: browse the folders a paired PC chose to share, and ask it to send a file or folder to this
 * phone. The files then arrive like any other transfer (fast link, resume, verified). Only paired PCs answer.
 */
object PcFolderClient {
    /** What is inside [path] on the PC: "" lists the shared folders, "Documents/Reports" is inside "Documents". */
    fun browse(address: String, port: Int, fingerprint: String, path: String): PcListing {
        val reply = ask(address, port, fingerprint, "browse", path)
        if (reply.string("type") != "browseResult") throw IOException("The PC didn't send a folder listing")
        val entries = reply["entries"]?.jsonArray.orEmpty().mapNotNull { element ->
            val item = element.jsonObject
            val name = (item["name"] as? JsonPrimitive)?.content ?: return@mapNotNull null
            PcEntry(
                name = name,
                isFolder = (item["isFolder"] as? JsonPrimitive)?.content == "true",
                size = (item["size"] as? JsonPrimitive)?.content?.toLongOrNull() ?: 0L,
                modifiedSeconds = (item["modified"] as? JsonPrimitive)?.content?.toLongOrNull() ?: 0L,
            )
        }
        return PcListing(entries, (reply["truncated"] as? JsonPrimitive)?.content == "true", (reply["canChange"] as? JsonPrimitive)?.content == "true")
    }

    /** Asks the PC to send [path] (a file, or a whole folder) to this phone. */
    fun pull(address: String, port: Int, fingerprint: String, path: String): PullAccepted {
        val reply = ask(address, port, fingerprint, "pull", path)
        if (reply.string("type") != "pullResult" || (reply["accepted"] as? JsonPrimitive)?.content != "true") {
            throw IOException("The PC didn't accept that")
        }
        return PullAccepted(
            (reply["fileCount"] as? JsonPrimitive)?.content?.toIntOrNull() ?: 0,
            (reply["totalBytes"] as? JsonPrimitive)?.content?.toLongOrNull() ?: 0L,
        )
    }

    /** A small JPEG preview of a shared file, or null when the PC has none for it (the phone shows its own badge). */
    fun thumbnail(address: String, port: Int, fingerprint: String, path: String, size: Int): ByteArray? {
        val reply = ask(address, port, fingerprint, "thumb", path) { put("size", size) }
        if (reply.string("type") != "thumbResult") throw IOException("The PC didn't send a preview")
        val data = reply["data"] as? JsonPrimitive
        if (data == null || data is JsonNull) return null
        return android.util.Base64.decode(data.content, android.util.Base64.DEFAULT)
    }

    /** The text of a small shared text file. */
    fun readText(address: String, port: Int, fingerprint: String, path: String): String {
        val reply = ask(address, port, fingerprint, "text", path)
        if (reply.string("type") != "textResult") throw IOException("The PC didn't send the text")
        return (reply["text"] as? JsonPrimitive)?.content.orEmpty()
    }

    /**
     * Changes something on the PC: "rename" ([path] becomes [newName]), "delete" (to the PC's Recycle Bin), "mkdir" (a folder
     * called [newName] inside folder [path]) or "writeText" (saves [text] into the file). The PC allows it only in a shared
     * folder where the person turned changes on, and says why when it doesn't.
     */
    fun change(address: String, port: Int, fingerprint: String, action: String, path: String, newName: String? = null, text: String? = null) {
        val reply = ask(address, port, fingerprint, "change", path) {
            put("action", action)
            if (newName != null) put("newName", newName)
            if (text != null) put("text", text)
        }
        if (reply.string("type") != "changeResult") throw IOException("The PC didn't answer")
        if ((reply["ok"] as? JsonPrimitive)?.content != "true") {
            throw IOException((reply["message"] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.content ?: "The PC said no.")
        }
    }

    /** The whole of a shared picture (up to 60 MB), fetched in pieces so it can be edited on the phone. */
    fun readImage(address: String, port: Int, fingerprint: String, path: String): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        var offset = 0L
        while (true) {
            val reply = ask(address, port, fingerprint, "read", path) { put("offset", offset); put("length", 384 * 1024) }
            if (reply.string("type") != "readResult") throw IOException("The PC didn't send the picture")
            val total = (reply["total"] as? JsonPrimitive)?.content?.toLongOrNull() ?: throw IOException("The PC didn't send the picture")
            if (total > 60L * 1024 * 1024) throw IOException("That picture is too big to edit on the phone.")
            val data = android.util.Base64.decode((reply["data"] as? JsonPrimitive)?.content.orEmpty(), android.util.Base64.DEFAULT)
            out.write(data)
            offset += data.size
            if (offset >= total || data.isEmpty()) break
        }
        return out.toByteArray()
    }

    /**
     * Sends an edited picture to folder [folderPath] on the PC in pieces and returns the name it was saved under. With
     * [replacePath] it takes that picture's place and the original goes to the PC's Recycle Bin first.
     */
    fun putImage(address: String, port: Int, fingerprint: String, folderPath: String, name: String, bytes: ByteArray, replacePath: String?): String {
        val id = java.util.UUID.randomUUID().toString().replace("-", "").take(16)
        var offset = 0
        var savedAs = name
        do {
            val end = minOf(offset + 256 * 1024, bytes.size)
            val last = end >= bytes.size
            val piece = android.util.Base64.encodeToString(bytes.copyOfRange(offset, end), android.util.Base64.NO_WRAP)
            val reply = ask(address, port, fingerprint, "put", folderPath) {
                put("name", name); put("uploadId", id); put("offset", offset.toLong()); put("data", piece); put("final", last)
                if (replacePath != null) put("replace", replacePath)
            }
            if (reply.string("type") != "putResult") throw IOException("The PC didn't answer")
            if ((reply["ok"] as? JsonPrimitive)?.content != "true") {
                throw IOException((reply["message"] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.content ?: "The PC said no.")
            }
            if (last) savedAs = (reply["name"] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.content ?: name
            offset = end
        } while (!last)
        return savedAs
    }

    private fun ask(
        address: String, port: Int, fingerprint: String, type: String, path: String,
        extra: kotlinx.serialization.json.JsonObjectBuilder.() -> Unit = {},
    ): JsonObject {
        val plain = Socket()
        plain.connect(InetSocketAddress(address, port), 5_000)
        val socket = TransferTls.configure(
            TransferTls.clientSocketFactory(fingerprint).createSocket(plain, address, port, true),
        ) as SSLSocket
        socket.use {
            socket.soTimeout = 15_000
            socket.startHandshake()
            val request = ProtocolMessages.message(type) { put("path", path); extra() }
            ProtocolFrameCodec.write(socket.outputStream, ProtocolMessageCodec.encode(request.toString()))
            socket.outputStream.flush()
            val reply = ProtocolMessages.parse(ProtocolMessageCodec.decode(ProtocolFrameCodec.read(socket.inputStream)))
            if (reply.string("type") == "error") {
                val code = (reply["code"] as? JsonPrimitive)?.content
                throw IOException(when (code) {
                    "denied" -> "This PC isn't sharing folders with this phone. Pair them first."
                    "notFound" -> "That folder isn't shared on the PC any more."
                    else -> (reply["message"] as? JsonPrimitive)?.content ?: "The PC said no."
                })
            }
            return reply
        }
    }
}
