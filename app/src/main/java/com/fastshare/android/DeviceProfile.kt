package com.fastshare.android

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Rect
import android.net.Uri
import java.io.File
import java.security.MessageDigest
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * The photo shown in this phone's circle on other devices, and the photos of paired devices shown in theirs.
 * A photo is small (a 192 px square), and only paired devices ever receive it: strangers on the same Wi-Fi see the
 * plain device icon, like AirDrop shows contact photos only to contacts.
 */
object DeviceProfile {
    private const val SIZE = 192
    /** The most a received photo may weigh or measure: a paired device is trusted, not trusted without limits. */
    const val MAX_BYTES = 96 * 1024
    private const val MAX_SIDE = 512

    private val _version = MutableStateFlow(0)
    /** Changes whenever any photo changes, so screens showing one redraw. */
    val version: StateFlow<Int> = _version

    private fun ownFile(context: Context) = File(context.applicationContext.filesDir, "profile.jpg")
    private fun peerDirectory(context: Context) = File(context.applicationContext.filesDir, "peer-avatars").apply { mkdirs() }
    private fun isFingerprint(value: String) = value.matches(Regex("[0-9a-f]{64}"))

    private fun tagOf(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }.take(12)

    // ---- This phone's own photo

    /** Whether everyone nearby may see this phone's photo (true), or only paired devices (false, the default). */
    fun isPublic(context: Context): Boolean =
        context.applicationContext.getSharedPreferences("device-profile", Context.MODE_PRIVATE).getBoolean("photoPublic", false)

    fun setPublic(context: Context, public: Boolean) {
        context.applicationContext.getSharedPreferences("device-profile", Context.MODE_PRIVATE).edit().putBoolean("photoPublic", public).apply()
    }

    fun hasOwn(context: Context) = ownFile(context).isFile

    /** A short tag of the photo (it changes when the photo does), or null when there is none. */
    fun ownTag(context: Context): String? = ownFile(context).takeIf(File::isFile)?.let { runCatching { tagOf(it.readBytes()) }.getOrNull() }

    fun ownBytes(context: Context): ByteArray? = ownFile(context).takeIf(File::isFile)?.let { runCatching { it.readBytes() }.getOrNull() }

    fun ownBitmap(context: Context): Bitmap? = ownBytes(context)?.let { BitmapFactory.decodeByteArray(it, 0, it.size) }

    /** Makes [uri]'s picture this phone's photo: cropped to a square from the middle and shrunk. False if it can't be read. */
    fun setOwn(context: Context, uri: Uri): Boolean = runCatching {
        val resolver = context.contentResolver
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return false
        var sample = 1
        while (minOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= SIZE) sample *= 2
        val source = resolver.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample })
        } ?: return false
        val side = minOf(source.width, source.height)
        val square = Bitmap.createBitmap(SIZE, SIZE, Bitmap.Config.ARGB_8888)
        Canvas(square).apply {
            drawColor(0xFF1A1626.toInt())
            drawBitmap(source, Rect((source.width - side) / 2, (source.height - side) / 2, (source.width + side) / 2, (source.height + side) / 2),
                Rect(0, 0, SIZE, SIZE), null)
        }
        val temporary = File(ownFile(context).parentFile, "profile.tmp")
        temporary.outputStream().use { square.compress(Bitmap.CompressFormat.JPEG, 85, it) }
        source.recycle(); square.recycle()
        if (!temporary.renameTo(ownFile(context))) { ownFile(context).delete(); if (!temporary.renameTo(ownFile(context))) return false }
        _version.value++
        true
    }.getOrDefault(false)

    /** Keeps an already-cropped square as this phone's photo (what the circle editor produces). */
    fun setOwnBitmap(context: Context, square: Bitmap): Boolean = runCatching {
        val scaled = if (square.width == SIZE && square.height == SIZE) square else Bitmap.createScaledBitmap(square, SIZE, SIZE, true)
        val temporary = File(ownFile(context).parentFile, "profile.tmp")
        temporary.outputStream().use { scaled.compress(Bitmap.CompressFormat.JPEG, 85, it) }
        if (!temporary.renameTo(ownFile(context))) { ownFile(context).delete(); if (!temporary.renameTo(ownFile(context))) return false }
        _version.value++
        true
    }.getOrDefault(false)

    fun clearOwn(context: Context) {
        ownFile(context).delete()
        _version.value++
    }

    // ---- Photos of paired devices

    fun peerBitmap(context: Context, fingerprint: String): Bitmap? {
        if (!isFingerprint(fingerprint)) return null
        val file = File(peerDirectory(context), "$fingerprint.jpg")
        return file.takeIf(File::isFile)?.let { runCatching { BitmapFactory.decodeFile(it.path) }.getOrNull() }
    }

    fun peerTag(context: Context, fingerprint: String): String? {
        if (!isFingerprint(fingerprint)) return null
        return File(peerDirectory(context), "$fingerprint.tag").takeIf(File::isFile)?.let { runCatching { it.readText().trim() }.getOrNull() }
    }

    /** Whether [bytes] is a reasonable photo: a real image, not huge in size or dimensions. */
    fun isAcceptable(bytes: ByteArray): Boolean {
        if (bytes.isEmpty() || bytes.size > MAX_BYTES) return false
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        return bounds.outWidth in 1..MAX_SIDE && bounds.outHeight in 1..MAX_SIDE
    }

    /** Keeps a paired device's photo. Returns false (keeping nothing) if it isn't an acceptable image. */
    fun savePeer(context: Context, fingerprint: String, tag: String, bytes: ByteArray): Boolean {
        if (!isFingerprint(fingerprint) || !isAcceptable(bytes)) return false
        return runCatching {
            File(peerDirectory(context), "$fingerprint.jpg").writeBytes(bytes)
            File(peerDirectory(context), "$fingerprint.tag").writeText(tag)
            prunePeers(context)
            _version.value++
            true
        }.getOrDefault(false)
    }

    /** Photos of devices that shared theirs publicly could pile up, so only the most recent ones are kept. */
    private fun prunePeers(context: Context, keep: Int = 60) {
        val photos = peerDirectory(context).listFiles { file -> file.extension == "jpg" }?.sortedByDescending { it.lastModified() } ?: return
        photos.drop(keep).forEach { photo ->
            photo.delete()
            File(photo.parentFile, photo.nameWithoutExtension + ".tag").delete()
        }
    }

    fun forgetPeer(context: Context, fingerprint: String) {
        if (!isFingerprint(fingerprint)) return
        File(peerDirectory(context), "$fingerprint.jpg").delete()
        File(peerDirectory(context), "$fingerprint.tag").delete()
        _version.value++
    }
}
