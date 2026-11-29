package com.fastshare.android.snap

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** How readily a snap is accepted: Low wants a clear, close snap; High also takes softer or quicker ones. */
enum class SnapSensitivity { Low, Medium, High }

/** Double Snap's settings. Everything that turns the feature on is OFF by default. */
data class SnapPrefs(
    val enabled: Boolean = false,
    val snapToSend: Boolean = false,
    val snapToCatch: Boolean = false,
    /** After the double snap, confirm it's the owner with the phone's own lock (fingerprint, face or PIN). */
    val ownerCheck: Boolean = false,
    val sensitivity: SnapSensitivity = SnapSensitivity.Medium,
    val sounds: Boolean = true,
    val visuals: Boolean = true,
) {
    val sendOn get() = enabled && snapToSend
    val catchOn get() = enabled && snapToCatch
}

object SnapSettings {
    private const val FILE = "double_snap"
    private val _prefs = MutableStateFlow(SnapPrefs())
    val prefs: StateFlow<SnapPrefs> = _prefs.asStateFlow()
    @Volatile private var loaded = false

    fun load(context: Context): SnapPrefs {
        if (loaded) return _prefs.value
        val p = context.getSharedPreferences(FILE, Context.MODE_PRIVATE)
        _prefs.value = SnapPrefs(
            enabled = p.getBoolean("enabled", false),
            snapToSend = p.getBoolean("send", false),
            snapToCatch = p.getBoolean("catch", false),
            ownerCheck = p.getBoolean("owner", false),
            sensitivity = runCatching { SnapSensitivity.valueOf(p.getString("sensitivity", null) ?: "Medium") }.getOrDefault(SnapSensitivity.Medium),
            sounds = p.getBoolean("sounds", true),
            visuals = p.getBoolean("visuals", true),
        )
        loaded = true
        return _prefs.value
    }

    fun update(context: Context, change: (SnapPrefs) -> SnapPrefs) {
        load(context)
        val next = change(_prefs.value)
        _prefs.value = next
        context.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit()
            .putBoolean("enabled", next.enabled).putBoolean("send", next.snapToSend).putBoolean("catch", next.snapToCatch)
            .putBoolean("owner", next.ownerCheck).putString("sensitivity", next.sensitivity.name)
            .putBoolean("sounds", next.sounds).putBoolean("visuals", next.visuals).apply()
    }
}
