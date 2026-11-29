package com.fastshare.android.model

/**
 * Which device the link prepared before anyone taps Send should be made with: only ever a PC. Asked for a link, a phone opens a
 * Wi-Fi Direct group of its own, and while it owns one it cannot join another phone's group, so its next send goes over the router.
 */
object AdvanceLink {
    /** [wanted] when it was asked for, else the first paired PC nearby. Null when there is none to link with. */
    fun target(nearby: List<NearbyReceiver>, pairedFingerprints: Set<String>, wanted: NearbyReceiver? = null): NearbyReceiver? =
        if (wanted != null) wanted.takeUnless { it.isPhone }
        else nearby.firstOrNull { !it.isPhone && it.certificateFingerprint in pairedFingerprints }
}
