package com.fastshare.android

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import com.fastshare.android.protocol.OfferPreview
import com.fastshare.android.protocol.OfferPreviews

/**
 * Turns an offer's checked previews into pictures for the prompt. Call off the main thread. The size is read first and
 * anything over 256 x 256 is never decoded; a preview that won't decode is just not shown.
 */
object OfferPictures {
    fun decode(preview: OfferPreview): Bitmap? = runCatching {
        val bytes = preview.jpeg
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth !in 1..OfferPreviews.MAX_SIDE || bounds.outHeight !in 1..OfferPreviews.MAX_SIDE) return null
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
    }.getOrNull()

    /** The first preview that decodes, kept with the name of the file it shows. */
    fun first(previews: List<OfferPreview>): Pair<String, Bitmap>? =
        previews.firstNotNullOfOrNull { preview -> decode(preview)?.let { preview.name to it } }

    /** File name to picture, for the previews that decode. */
    fun decodeAll(previews: List<OfferPreview>): Map<String, Bitmap> =
        previews.mapNotNull { preview -> decode(preview)?.let { preview.name to it } }.toMap()
}
