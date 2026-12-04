package com.fastshare.android.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LocationSettingTest {
    @Test fun offUntilTurnedOn() {
        assertFalse(LocationSetting.load(emptyMap<String, Any>()))
        assertTrue(LocationSetting.load(mapOf("sendLocation" to true)))
        assertFalse(LocationSetting.load(mapOf("sendLocation" to false)))
        assertFalse("something odd saved", LocationSetting.load(mapOf("sendLocation" to "yes")))
    }

    @Test fun theOldPhotoSwitchIsDroppedNotCarriedOver() {
        // The old switch covered photos only: "off" there (location sent) never turns on sending location with videos.
        val old = mapOf("removeLocation" to false)
        assertFalse(LocationSetting.load(old))
        assertEquals(listOf("removeLocation"), LocationSetting.staleKeys(old))
        assertEquals(emptyList<String>(), LocationSetting.staleKeys(mapOf("sendLocation" to true)))
    }

    @Test fun eachFileIsOpenedTheWayTheSwitchSaysAtThatMoment() {
        val gate = LocationSetting::howToOpen
        assertEquals("a video chosen without location", LocationSetting.Open.WithoutLocation, gate(true, false, false))
        assertEquals("even if the switch was turned on since", LocationSetting.Open.WithoutLocation, gate(true, true, false))
        assertEquals("switched off during the send", LocationSetting.Open.CleanNow, gate(false, false, true))
        assertEquals("already cleaned or checked", LocationSetting.Open.AsItIs, gate(false, false, false))
        assertEquals("switched on", LocationSetting.Open.WithLocation, gate(false, true, true))
        assertEquals(LocationSetting.Open.WithLocation, gate(false, true, false))
    }

    @Test fun theOnTextSaysWhenLocationCantBeIncluded() {
        // WebM and MKV videos are not cleaned, so the Off text names only what is.
        val off = "Off: location is removed from photos and from MP4 and MOV videos before sending"
        assertEquals(off, LocationSetting.subtitle(on = false, allowed = false))
        assertEquals(off, LocationSetting.subtitle(on = false, allowed = true))
        assertEquals("On: photos and videos go with where they were taken", LocationSetting.subtitle(on = true, allowed = true))
        assertEquals("On: location can't be included until you allow it", LocationSetting.subtitle(on = true, allowed = false))
    }

    @Test fun aWayToSettingsWhenLocationIsntAllowed() {
        // After "Don't ask again" the app can't ask any more: the only way left is the app's settings.
        assertTrue(LocationSetting.showSettingsLink(on = true, allowed = false))
        assertFalse(LocationSetting.showSettingsLink(on = true, allowed = true))
        assertFalse(LocationSetting.showSettingsLink(on = false, allowed = false))
    }
}
