package com.fastshare.android.model

/** "Send location with photos and videos": how it is saved, shown, and applied when a file is opened to be sent. */
object LocationSetting {
    const val KEY = "sendLocation"
    /** The earlier "Remove location from photos" switch (photos only, opposite meaning): removed, never carried over. */
    private const val OLD_KEY = "removeLocation"

    /** The saved value; off unless it was turned on. */
    fun load(saved: Map<String, *>): Boolean = saved[KEY] as? Boolean ?: false

    /** Saved keys that mean nothing any more. */
    fun staleKeys(saved: Map<String, *>): List<String> = listOf(OLD_KEY).filter { it in saved }

    fun subtitle(on: Boolean, allowed: Boolean): String = when {
        // Only what is cleaned is named: WebM and MKV videos go as they are.
        !on -> "Off: location is removed from photos and from MP4 and MOV videos before sending"
        allowed -> "On: photos and videos go with where they were taken"
        else -> "On: location can't be included until you allow it"
    }

    /**
     * Whether to offer the app's settings under the switch. Once "Don't ask again" was picked the app can't ask any more,
     * and it can't tell that apart from never having asked, so the way to settings shows whenever it isn't allowed.
     */
    fun showSettingsLink(on: Boolean, allowed: Boolean): Boolean = on && !allowed

    enum class Open { WithoutLocation, CleanNow, WithLocation, AsItIs }

    /**
     * How a file is opened to be sent, decided at that moment. [chosenWithoutLocation]: a video chosen as its version
     * without location (it stays so). [sendLocation]: the switch now. [stillOriginal]: a photo or video that still has
     * not been cleaned or checked (the switch was off when the send began only if this is false).
     */
    fun howToOpen(chosenWithoutLocation: Boolean, sendLocation: Boolean, stillOriginal: Boolean): Open = when {
        chosenWithoutLocation -> Open.WithoutLocation
        sendLocation -> Open.WithLocation
        stillOriginal -> Open.CleanNow
        else -> Open.AsItIs
    }
}
