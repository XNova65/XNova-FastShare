package com.fastshare.android

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext

/**
 * Previews of the PC's shared files, kept in memory so scrolling back is instant. At most three are fetched at once (each is
 * its own secure connection), and a file the PC has no preview for is remembered so it isn't asked again.
 */
object PcThumbnails {
    private val cache = object : LruCache<String, Bitmap>(32 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap) = value.byteCount
    }
    private val noPreview = java.util.Collections.synchronizedSet(HashSet<String>())
    private val gate = Semaphore(3)

    fun cached(key: String): Bitmap? = cache.get(key)

    /**
     * The preview for [key], fetched with [fetch] if needed. [fetch] returns the JPEG bytes, null when the PC has no preview,
     * and throws when the PC can't be reached (that is not remembered, so it is tried again later).
     */
    suspend fun load(key: String, fetch: () -> ByteArray?): Bitmap? {
        cache.get(key)?.let { return it }
        if (key in noPreview) return null
        return gate.withPermit {
            cache.get(key)?.let { return@withPermit it }
            val bytes = withContext(Dispatchers.IO) { runCatching(fetch) }.getOrElse { return@withPermit null }
            val bitmap = bytes?.let { withContext(Dispatchers.Default) { BitmapFactory.decodeByteArray(it, 0, it.size) } }
            if (bitmap == null) noPreview.add(key) else cache.put(key, bitmap)
            bitmap
        }
    }

    /** Kinds of file the PC can usually make a real picture of. */
    fun mayHavePreview(name: String): Boolean = name.substringAfterLast('.', "").lowercase() in setOf(
        "jpg", "jpeg", "png", "webp", "gif", "bmp", "heic", "tif", "tiff", "mp4", "mkv", "mov", "avi", "webm", "pdf",
    )

    fun isText(name: String): Boolean = name.substringAfterLast('.', "").lowercase() in setOf(
        "txt", "md", "log", "csv", "json", "xml", "yml", "yaml", "ini", "cfg", "conf", "html", "css", "js", "ts", "kt", "cs",
        "py", "java", "sh", "bat", "ps1", "sql", "toml", "srt",
    )
}
