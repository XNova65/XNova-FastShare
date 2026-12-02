package com.fastshare.android

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Rect
import androidx.core.content.ContextCompat
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.drawable.IconCompat
import com.fastshare.android.model.HistoryEntry
import com.fastshare.android.model.ShareTargets
import com.fastshare.android.network.TrustedDevice

/** The paired devices as Android's share sheet shows them: one shortcut each, with the device's photo or its plain icon. */
object ShareShortcuts {
    /** The same as in res/xml/shortcuts.xml, which tells Android what can be shared to them. */
    private const val CATEGORY = "com.fastshare.android.category.PAIRED_DEVICE"
    private const val ICON_DP = 108
    /** The part of an icon Android always shows; the rest may be cut off by the launcher's shape. */
    private const val ICON_VISIBLE_DP = 72

    /** Everything that decides what is shown, so nothing is published again until one of these changes. */
    data class Shown(val devices: List<Device>, val pairedIds: Set<String>) {
        data class Device(val id: String, val fingerprint: String, val name: String, val phone: Boolean, val photoTag: String?)
    }

    /** This phone's own random key behind the ids. */
    @Synchronized
    fun key(context: Context): ByteArray {
        val prefs = context.getSharedPreferences("share-targets", Context.MODE_PRIVATE)
        val saved = prefs.getString("key", null)
            ?: ByteArray(32).also(java.security.SecureRandom()::nextBytes).joinToString("") { "%02x".format(it) }
                .also { prefs.edit().putString("key", it).apply() }
        return saved.toByteArray()
    }

    fun shown(context: Context, paired: List<TrustedDevice>, history: List<HistoryEntry>): Shown = Shown(
        ShareTargets.rank(paired, history, ShortcutManagerCompat.getMaxShortcutCountPerActivity(context)).map {
            Shown.Device(ShareTargets.idOf(key(context), it.fingerprint), it.fingerprint, it.name, it.platform == "android", DeviceProfile.peerTag(context, it.fingerprint))
        },
        paired.mapTo(HashSet()) { ShareTargets.idOf(key(context), it.fingerprint) },
    )

    /** False when Android put it off. */
    fun publish(context: Context, shown: Shown): Boolean =
        runCatching {
            // A device that was removed goes first and for good, also from what Android remembers of the share sheet.
            val gone = ShortcutManagerCompat.getShortcuts(context, ShortcutManagerCompat.FLAG_MATCH_DYNAMIC or ShortcutManagerCompat.FLAG_MATCH_CACHED)
                .map { it.id }.filter { it !in shown.pairedIds }
            if (gone.isNotEmpty()) {
                ShortcutManagerCompat.removeDynamicShortcuts(context, gone)
                ShortcutManagerCompat.removeLongLivedShortcuts(context, gone)
            }
            ShortcutManagerCompat.setDynamicShortcuts(context, shown.devices.mapIndexed { rank, device ->
                ShortcutInfoCompat.Builder(context, device.id)
                    .setShortLabel(device.name.ifBlank { "Paired device" })
                    .setIcon(IconCompat.createWithAdaptiveBitmap(icon(context, device)))
                    .setCategories(setOf(CATEGORY))
                    .setLongLived(true)
                    .setRank(rank)
                    // Opened from the launcher it just opens FastShare.
                    .setIntent(Intent(context, MainActivity::class.java).setAction(Intent.ACTION_MAIN))
                    .build()
            }).also { if (!it) AppLog.w("Android put off updating the devices in the share sheet") }
        }.onFailure { AppLog.w("Couldn't update the devices in the share sheet", it) }.getOrDefault(true)

    private fun icon(context: Context, device: Shown.Device): Bitmap {
        val density = context.resources.displayMetrics.density
        val size = (ICON_DP * density).toInt()
        val edge = ((ICON_DP - ICON_VISIBLE_DP) / 2 * density).toInt()
        val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val photo = DeviceProfile.peerBitmap(context, device.fingerprint)
        if (photo != null) {
            canvas.drawColor(0xFF1A1626.toInt())
            canvas.drawBitmap(photo, null, Rect(edge, edge, size - edge, size - edge), android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG))
        } else {
            canvas.drawColor(0xFF7C5CFF.toInt())
            val inset = size / 3
            ContextCompat.getDrawable(context, if (device.phone) R.drawable.ic_share_phone else R.drawable.ic_share_laptop)?.run {
                setBounds(inset, inset, size - inset, size - inset)
                draw(canvas)
            }
        }
        return bitmap
    }
}
