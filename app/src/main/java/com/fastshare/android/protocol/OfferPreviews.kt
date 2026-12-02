package com.fastshare.android.protocol

import java.util.Base64
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject

/** A small JPEG of one offered photo or video, sent with the offer so the person sees what it is before Accept. */
class OfferPreview(val name: String, val jpeg: ByteArray)

/**
 * The optional "previews" field of an offer (and of a link ask): `[{"name": <offered file name>, "jpeg": <base64>}]`.
 * Older devices ignore the field, and an offer without it is fine. A preview is only a hint: anything odd about one
 * drops that preview and never fails the offer.
 */
object OfferPreviews {
    const val MAX_COUNT = 3
    const val MAX_BYTES = 48 * 1024
    const val MAX_SIDE = 256
    private const val MAX_BASE64_CHARS = (MAX_BYTES + 2) / 3 * 4

    fun write(previews: List<OfferPreview>): JsonArray = buildJsonArray {
        previews.forEach { preview ->
            add(buildJsonObject {
                put("name", JsonPrimitive(preview.name))
                put("jpeg", JsonPrimitive(Base64.getEncoder().encodeToString(preview.jpeg)))
            })
        }
    }

    /** The raw (name, base64) pairs. Missing, null, or anything that isn't a list reads as none. */
    fun read(message: JsonObject): List<Pair<String?, String?>> {
        val list = message["previews"] as? JsonArray ?: return emptyList()
        return list.take(MAX_COUNT).mapNotNull { item ->
            val entry = item as? JsonObject ?: return@mapNotNull null
            val name = (entry["name"] as? JsonPrimitive)?.takeIf { it.isString }?.content
            val jpeg = (entry["jpeg"] as? JsonPrimitive)?.takeIf { it.isString }?.content
            name to jpeg
        }
    }

    /**
     * Keeps the previews that are safe to show: only the first three are looked at, and each must be base64 of a JPEG
     * of at most 48 KB and 256 x 256 pixels, for a file that is in the offer. Pure: decoding happens later, with bounds.
     */
    fun accept(entries: List<Pair<String?, String?>>, offeredNames: Collection<String>): List<OfferPreview> {
        val names = offeredNames.toHashSet()
        val seen = HashSet<String>()
        return entries.take(MAX_COUNT).mapNotNull { (name, text) ->
            if (name == null || text == null || name !in names || text.length > MAX_BASE64_CHARS) return@mapNotNull null
            val bytes = runCatching { Base64.getDecoder().decode(text) }.getOrNull() ?: return@mapNotNull null
            if (bytes.size !in 4..MAX_BYTES || !startsLikeJpeg(bytes)) return@mapNotNull null
            val (width, height) = jpegSize(bytes) ?: return@mapNotNull null
            if (width !in 1..MAX_SIDE || height !in 1..MAX_SIDE || !seen.add(name)) return@mapNotNull null
            OfferPreview(name, bytes)
        }
    }

    private fun startsLikeJpeg(bytes: ByteArray) =
        bytes[0] == 0xFF.toByte() && bytes[1] == 0xD8.toByte() && bytes[2] == 0xFF.toByte()

    /** Width and height from the JPEG's frame header, or null if there is none before the picture data. */
    fun jpegSize(bytes: ByteArray): Pair<Int, Int>? {
        fun at(index: Int) = bytes[index].toInt() and 0xFF
        var i = 2
        while (i + 3 < bytes.size) {
            if (at(i) != 0xFF) return null
            var marker = at(i + 1)
            while (marker == 0xFF && i + 2 < bytes.size) { i++; marker = at(i + 1) }   // fill bytes
            i += 2
            if (marker == 0x01 || marker in 0xD0..0xD7) continue                     // markers with no length
            if (marker == 0xD9 || marker == 0xDA || i + 1 >= bytes.size) return null  // picture data before any size
            val length = (at(i) shl 8) or at(i + 1)
            if (length < 2) return null
            val frame = marker in 0xC0..0xCF && marker != 0xC4 && marker != 0xC8 && marker != 0xCC
            if (frame) {
                if (i + 6 >= bytes.size) return null
                val height = (at(i + 3) shl 8) or at(i + 4)
                val width = (at(i + 5) shl 8) or at(i + 6)
                return width to height
            }
            i += length
        }
        return null
    }
}
