package com.fastshare.android

import android.Manifest
import android.annotation.SuppressLint
import android.os.Build

/** What FastShare asks for when it first opens, by Android version. */
object StartupPermissions {
    @SuppressLint("InlinedApi")
    fun forSdk(sdk: Int): List<String> = buildList {
        if (sdk >= Build.VERSION_CODES.TIRAMISU) {
            add(Manifest.permission.NEARBY_WIFI_DEVICES)
            add(Manifest.permission.POST_NOTIFICATIONS)
        }
        if (sdk >= Build.VERSION_CODES.S) {
            add(Manifest.permission.BLUETOOTH_SCAN)
            add(Manifest.permission.BLUETOOTH_ADVERTISE)
        }
        // Up to Android 12, Wi-Fi Direct (the fast direct link) needs location; Android 13+ uses Nearby devices instead.
        // Approximate and precise must be asked for together: from Android 12, asking for precise alone can be ignored.
        if (sdk < Build.VERSION_CODES.TIRAMISU) {
            add(Manifest.permission.ACCESS_FINE_LOCATION)
            add(Manifest.permission.ACCESS_COARSE_LOCATION)
        }
    }
}
