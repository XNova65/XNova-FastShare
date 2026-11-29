package com.fastshare.android

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Android 12 and newer: an app that asks for precise location must ask for approximate location in the same request, or the
 * request can be ignored. Without it a phone on Android 12 cannot use Wi-Fi Direct at all.
 */
class StartupPermissionsTest {
    private val fine = "android.permission.ACCESS_FINE_LOCATION"
    private val coarse = "android.permission.ACCESS_COARSE_LOCATION"

    @Test
    fun upToAndroid12BothLocationPermissionsAreAskedTogether() {
        (26..32).forEach { sdk ->
            val asked = StartupPermissions.forSdk(sdk)
            assertTrue("API $sdk must ask for precise location", fine in asked)
            assertTrue("API $sdk must ask for approximate location with it", coarse in asked)
        }
    }

    @Test
    fun android13AndNewerUsesNearbyDevicesAndAsksNoLocation() {
        listOf(33, 34, 35, 36, 37).forEach { sdk ->
            val asked = StartupPermissions.forSdk(sdk)
            assertFalse(fine in asked)
            assertFalse(coarse in asked)
            assertTrue("android.permission.NEARBY_WIFI_DEVICES" in asked)
        }
    }

    @Test
    fun bluetoothPermissionsStartAtAndroid12() {
        assertFalse("android.permission.BLUETOOTH_SCAN" in StartupPermissions.forSdk(30))
        assertTrue("android.permission.BLUETOOTH_SCAN" in StartupPermissions.forSdk(31))
        assertTrue("android.permission.BLUETOOTH_ADVERTISE" in StartupPermissions.forSdk(31))
        assertEquals(StartupPermissions.forSdk(33).size, StartupPermissions.forSdk(33).distinct().size)
    }

    @Test
    fun theManifestDeclaresApproximateLocationForTheSameVersionsAsPrecise() {
        val manifest = listOf(File("src/main/AndroidManifest.xml"), File("app/src/main/AndroidManifest.xml")).first { it.exists() }.readText()
        val declaration = Regex("""<uses-permission\s+android:name="$coarse"\s+android:maxSdkVersion="32"\s*/>""")
        assertTrue("AndroidManifest.xml must declare ACCESS_COARSE_LOCATION up to API 32", declaration.containsMatchIn(manifest))
    }
}
