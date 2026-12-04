package com.fastshare.android.network

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.util.Size
import com.fastshare.android.model.SelectedFile
import com.fastshare.android.protocol.OfferPreview
import com.fastshare.android.protocol.OfferPreviews
import com.fastshare.android.protocol.ProtocolFrameCodec
import com.fastshare.android.receive.FileKind
import java.io.ByteArrayOutputStream
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.TimeUnit
import kotlinx.serialization.json.JsonObject

/**
 * Makes the small pictures that go with an offer to a device that isn't paired, so the person there sees what they are
 * accepting. Up to three photos or videos, at most 256 pixels and 48 KB each. Made on a background thread while the
 * connection is set up; sending never waits more than a moment for them, and any that aren't ready are left out.
 */
object OfferPreviewMaker {
    private const val WAIT_MILLIS = 300L
    private val worker = Executors.newSingleThreadExecutor { Thread(it, "Offer previews").apply { isDaemon = true } }

    class Pending internal constructor(internal val done: CopyOnWriteArrayList<OfferPreview>, internal val job: Future<*>?) {
        /** The previews made so far, waiting at most a moment for the rest. */
        fun ready(): List<OfferPreview> {
            runCatching { job?.get(WAIT_MILLIS, TimeUnit.MILLISECONDS) }
            return done.toList()
        }
    }

    private val none = Pending(CopyOnWriteArrayList(), null)
    // The ask and the send that follows it offer the same files: the second reuses the first's work.
    @Volatile private var last: Pair<List<Uri>, Pending>? = null

    fun start(context: Context, files: List<SelectedFile>, receiverFingerprint: String): Pending {
        // A paired device accepts without a prompt, so it is never sent pictures it won't show.
        val fingerprint = receiverFingerprint.replace(":", "").lowercase()
        if (TrustedDeviceStore.get(context).isTrusted(fingerprint)) return none
        val chosen = files.filter { FileKind.of(it.name, it.mimeType).let { kind -> kind == FileKind.PHOTO || kind == FileKind.VIDEO } }
            .take(OfferPreviews.MAX_COUNT)
        if (chosen.isEmpty()) return none
        val key = chosen.map { it.uri }
        last?.let { (uris, pending) -> if (uris == key) return pending }
        val app = context.applicationContext
        val done = CopyOnWriteArrayList<OfferPreview>()
        val job = runCatching {
            worker.submit(Runnable {
                chosen.forEach { file ->
                    runCatching { make(app, file) }.getOrNull()?.let { done.add(OfferPreview(file.name, it)) }
                }
            })
        }.getOrNull()
        return Pending(done, job).also { last = key to it }
    }

    /** The message with the previews, or without them if they would make it too big to send. */
    fun withPreviews(previews: List<OfferPreview>, build: (List<OfferPreview>) -> JsonObject): JsonObject {
        if (previews.isEmpty()) return build(emptyList())
        val message = build(previews)
        return if (message.toString().toByteArray(Charsets.UTF_8).size <= ProtocolFrameCodec.MAX_FRAME_BYTES) message
        else build(emptyList())
    }

    private fun make(context: Context, file: SelectedFile): ByteArray? {
        val video = FileKind.of(file.name, file.mimeType) == FileKind.VIDEO
        val picture = picture(context, file.uri, video) ?: return null
        val side = OfferPreviews.MAX_SIDE
        val scale = minOf(1f, side.toFloat() / maxOf(picture.width, picture.height))
        val small = if (scale < 1f) Bitmap.createScaledBitmap(picture,
            (picture.width * scale).toInt().coerceIn(1, side), (picture.height * scale).toInt().coerceIn(1, side), true) else picture
        try {
            for (quality in intArrayOf(70, 55, 40)) {
                val out = ByteArrayOutputStream()
                if (!small.compress(Bitmap.CompressFormat.JPEG, quality, out)) return null
                if (out.size() <= OfferPreviews.MAX_BYTES) return out.toByteArray()
            }
            return null
        } finally {
            if (small !== picture) small.recycle()
            picture.recycle()
        }
    }

    private fun picture(context: Context, chosen: Uri, video: Boolean): Bitmap? {
        val uri = com.fastshare.android.transfer.NoLocationVideos.previewUri(chosen)
        val side = OfferPreviews.MAX_SIDE
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            runCatching { return context.contentResolver.loadThumbnail(uri, Size(side, side), null) }
        }
        if (video) return MediaMetadataRetriever().run {
            try { setDataSource(context, uri); getFrameAtTime(1_000_000) } finally { release() }
        }
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sample = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= side) sample *= 2
        return context.contentResolver.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample })
        }
    }
}
