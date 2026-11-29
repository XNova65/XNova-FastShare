package com.fastshare.android

import android.content.Context
import android.os.Build
import android.provider.Settings

/**
 * The name people know this phone by: the one set in Settings > About phone (for example "Galaxy M35 5G"),
 * not the model code ("SM-M356B"). Shown here and to other devices.
 */
object DeviceName {
    @Volatile private var cached: String? = null

    private const val PREFS = "device-profile"

    /** The name the person chose in FastShare, or null to use the phone's own name. */
    fun custom(context: Context): String? =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("name", null)?.takeIf { it.isNotBlank() }

    /** Sets (or, when blank, clears) the name other devices see for this phone. */
    fun setCustom(context: Context, name: String?) {
        val clean = name?.filterNot(Char::isISOControl)?.trim()?.take(40)?.takeIf { it.isNotEmpty() }
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().apply {
            if (clean == null) remove("name") else putString("name", clean)
        }.apply()
        init(context)
    }

    /** The phone's own name, ignoring any name chosen in FastShare (for the "Use phone's name" hint). */
    fun systemName(context: Context): String {
        val resolver = context.applicationContext.contentResolver
        return listOf(
            runCatching { Settings.Global.getString(resolver, Settings.Global.DEVICE_NAME) }.getOrNull(),
            runCatching { Settings.Secure.getString(resolver, "bluetooth_name") }.getOrNull(),
        ).firstOrNull { !it.isNullOrBlank() }?.trim()?.take(80) ?: Build.MODEL?.take(80)?.ifBlank { null } ?: "Android"
    }

    fun init(context: Context) {
        custom(context)?.let { cached = it; return }
        val resolver = context.applicationContext.contentResolver
        val chosen = listOf(
            runCatching { Settings.Global.getString(resolver, Settings.Global.DEVICE_NAME) }.getOrNull(),
            runCatching { Settings.Secure.getString(resolver, "bluetooth_name") }.getOrNull(),
        ).firstOrNull { !it.isNullOrBlank() }
        cached = chosen?.trim()?.take(80)
    }

    val value: String get() = cached ?: Build.MODEL?.take(80)?.ifBlank { null } ?: "Android"
}
