package com.fastshare.android.receive

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ReceivedSurfaceTest {
    private fun choose(card: Boolean = true, overlay: Boolean = true, locked: Boolean = false, home: Boolean = false, front: Boolean = false) =
        ReceivedSurface.choose(cardOn = card, overlayAllowed = overlay, locked = locked, onHome = home, appInFront = front)

    /** Every combination, worked out by hand from the rules. */
    @Test
    fun eachCombinationPicksTheRightSurface() {
        for (card in listOf(false, true)) for (overlay in listOf(false, true)) for (locked in listOf(false, true))
            for (home in listOf(false, true)) for (front in listOf(false, true)) {
                val expected = when {
                    front -> ReceivedSurface.IN_APP
                    locked -> ReceivedSurface.NOTIFICATION_ONLY
                    home -> ReceivedSurface.HOME_EFFECT
                    !overlay -> ReceivedSurface.NOTIFICATION_ONLY
                    !card -> ReceivedSurface.BAR_ONLY
                    else -> ReceivedSurface.DROP_CARD
                }
                assertEquals("card=$card overlay=$overlay locked=$locked home=$home front=$front",
                    expected, choose(card, overlay, locked, home, front))
            }
    }

    @Test
    fun overAnotherAppWithTheSwitchOnTheCardDrops() = assertEquals(ReceivedSurface.DROP_CARD, choose())

    @Test
    fun noUsageAccessMeansNeverOnHomeSoTheCardStillDrops() = assertEquals(ReceivedSurface.DROP_CARD, choose(home = false))

    @Test
    fun onTheHomeScreenTheFullEffectStays() = assertEquals(ReceivedSurface.HOME_EFFECT, choose(home = true))

    @Test
    fun fastShareInFrontKeepsItsOwnDoneView() = assertEquals(ReceivedSurface.IN_APP, choose(front = true))

    @Test
    fun lockedOrNoOverlayIsTheNotificationOnly() {
        assertEquals(ReceivedSurface.NOTIFICATION_ONLY, choose(locked = true))
        assertEquals(ReceivedSurface.NOTIFICATION_ONLY, choose(overlay = false))
    }

    @Test
    fun switchOffKeepsTodaysBarOnly() = assertEquals(ReceivedSurface.BAR_ONLY, choose(card = false))

    @Test
    fun titleNamesOneFileOrCountsSeveral() {
        assertEquals("Received IMG_0412.jpg", ReceivedSurface.title(listOf("IMG_0412.jpg")))
        assertEquals("Received 4 files", ReceivedSurface.title(listOf("a.jpg", "b.jpg", "c.pdf", "d.zip")))
        assertEquals("Received 0 files", ReceivedSurface.title(emptyList()))
    }

    @Test
    fun fromLineNamesTheDeviceAndSize() {
        assertEquals("From Studio PC · 61.0 MB", ReceivedSurface.fromLine("Studio PC", 61_000_000))
        assertEquals("From Pixel · 999 B", ReceivedSurface.fromLine("Pixel", 999))
    }

    @Test
    fun savedLineSaysWhere() {
        assertEquals("Checked · saved to Gallery", ReceivedSurface.savedLine(toGallery = true))
        assertEquals("Checked · saved to Downloads", ReceivedSurface.savedLine(toGallery = false))
    }

    @Test
    fun oneFileOpensDirectlySeveralOpenFastShare() {
        assertFalse(ReceivedSurface.opensInApp(1))
        assertTrue(ReceivedSurface.opensInApp(3))
    }

    @Test
    fun shareUrisFollowTheFileOrderAndFallBackToTheFirstSaved() {
        val found = mapOf("b.jpg" to "uri-b", "a.jpg" to "uri-a")
        assertEquals(listOf("uri-a", "uri-b"), ReceivedSurface.shareUris(listOf("a.jpg", "b.jpg", "c.pdf"), found, "first"))
        assertEquals(listOf("first"), ReceivedSurface.shareUris(listOf("a.jpg"), emptyMap<String, String>(), "first"))
        assertEquals(emptyList<String>(), ReceivedSurface.shareUris(listOf("a.jpg"), emptyMap<String, String>(), null))
    }

    @Test
    fun theBarShowsItIsDoneForAMomentBeforeTheCard() =
        assertTrue(ReceivedSurface.BAR_DONE_BEFORE_CARD_MS in 1_000L..6_000L)

    @Test
    fun shareTypeIsTheNarrowestCommonOne() {
        assertEquals("image/jpeg", ReceivedSurface.shareType(listOf("image/jpeg", "image/jpeg")))
        assertEquals("image/*", ReceivedSurface.shareType(listOf("image/jpeg", "image/png")))
        assertEquals("*/*", ReceivedSurface.shareType(listOf("image/jpeg", "video/mp4")))
        assertEquals("*/*", ReceivedSurface.shareType(listOf("", "image/png")))
        assertEquals("*/*", ReceivedSurface.shareType(emptyList()))
    }
}
