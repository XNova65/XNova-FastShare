package com.fastshare.android.receive

import com.fastshare.android.model.IncomingOffer
import com.fastshare.android.model.OfferedFile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AcceptSurfaceTest {
    private fun file(name: String, size: Long) = OfferedFile(name, name, size)

    /** Every combination, worked out by hand from the rules. */
    @Test
    fun eachCombinationPicksTheRightSurface() {
        for (overlay in listOf(false, true)) for (locked in listOf(false, true)) for (home in listOf(false, true)) for (front in listOf(false, true)) {
            val expected = when {
                front -> AcceptSurface.IN_APP_SHEET
                locked -> AcceptSurface.NOTIFICATION_ONLY
                !overlay -> if (home) AcceptSurface.HOME_EFFECT else AcceptSurface.NOTIFICATION_ONLY
                else -> AcceptSurface.DROP_CARD
            }
            assertEquals("overlay=$overlay locked=$locked home=$home front=$front",
                expected, AcceptSurface.choose(overlayAllowed = overlay, locked = locked, onHome = home, appInFront = front))
        }
    }

    @Test
    fun anotherAppInFrontWithOverlayAllowedGetsTheDropCard() {
        assertEquals(AcceptSurface.DROP_CARD, AcceptSurface.choose(overlayAllowed = true, locked = false, onHome = false, appInFront = false))
    }

    @Test
    fun aLockedPhoneOnlyGetsTheNotification() {
        assertEquals(AcceptSurface.NOTIFICATION_ONLY, AcceptSurface.choose(overlayAllowed = true, locked = true, onHome = false, appInFront = false))
    }

    @Test
    fun withoutOverlayPermissionOnlyTheNotification() {
        assertEquals(AcceptSurface.NOTIFICATION_ONLY, AcceptSurface.choose(overlayAllowed = false, locked = false, onHome = false, appInFront = false))
    }

    @Test
    fun theHomeScreenGetsTheDropCardWhenFastShareMayDrawOverApps() {
        // MIUI blocks heads-up notifications by default: on a Redmi the request went only into the shade, unseen.
        assertEquals(AcceptSurface.DROP_CARD, AcceptSurface.choose(overlayAllowed = true, locked = false, onHome = true, appInFront = false))
    }

    @Test
    fun theHomeScreenWithoutOverlayPermissionKeepsTheHeadsUpNotification() {
        assertEquals(AcceptSurface.HOME_EFFECT, AcceptSurface.choose(overlayAllowed = false, locked = false, onHome = true, appInFront = false))
    }

    @Test
    fun fastShareInFrontUsesItsOwnSheet() {
        assertEquals(AcceptSurface.IN_APP_SHEET, AcceptSurface.choose(overlayAllowed = true, locked = false, onHome = false, appInFront = true))
    }

    @Test
    fun countdownShowsWholeSecondsRoundedUp() {
        assertEquals("120", AcceptSurface.countdown(120_000))
        assertEquals("60", AcceptSurface.countdown(59_001))
        assertEquals("1", AcceptSurface.countdown(1))
        assertEquals("0", AcceptSurface.countdown(0))
        assertEquals("0", AcceptSurface.countdown(-500))
    }

    @Test
    fun countdownFractionRunsFromFullToEmpty() {
        assertEquals(1f, AcceptSurface.fractionLeft(120_000, 120_000), 0f)
        assertEquals(0.5f, AcceptSurface.fractionLeft(60_000, 120_000), 0f)
        assertEquals(0f, AcceptSurface.fractionLeft(-1, 120_000), 0f)
        assertEquals(1f, AcceptSurface.fractionLeft(200_000, 120_000), 0f)
    }

    @Test
    fun shareLineCountsItemsAndSize() {
        assertEquals("wants to share 1 item · 1.0 KB", AcceptSurface.shareLine(IncomingOffer("PC", listOf(file("a.txt", 1024)))))
        val four = IncomingOffer("PC", List(4) { file("p$it.jpg", 16_000_000) })
        assertEquals("wants to share 4 items · ${com.fastshare.android.model.Sizes.format(64_000_000)}", AcceptSurface.shareLine(four))
    }

    @Test
    fun riskyBadgeNamesAnAppOrAProgramAndNothingOtherwise() {
        assertEquals("⚠ Includes an app", AcceptSurface.riskyBadge(listOf("photo.jpg", "game.apk")))
        assertEquals("⚠ Includes a program", AcceptSurface.riskyBadge(listOf("setup.exe")))
        assertNull(AcceptSurface.riskyBadge(listOf("photo.jpg")))
    }

    @Test
    fun blockLineOnlyForADeviceThatIsNotPaired() {
        val stranger = IncomingOffer("Studio PC", listOf(file("a.txt", 1)), senderFingerprint = "ab")
        assertEquals("Block Studio PC · Not paired", AcceptSurface.blockLine(stranger))
        assertNull(AcceptSurface.blockLine(stranger.copy(paired = true)))
        assertNull(AcceptSurface.blockLine(stranger.copy(senderFingerprint = null)))
    }

    @Test
    fun thePlayBadgeFollowsTheFileThePictureCameFrom() {
        // First preview a photo that didn't decode, the picture shown is the video's: the badge goes by the video.
        val offer = IncomingOffer("PC", listOf(OfferedFile("1", "IMG_1.jpg", 1, "image/jpeg"), OfferedFile("2", "VID_2.mp4", 1, "video/mp4")))
        org.junit.Assert.assertTrue(AcceptSurface.picturedIsVideo(offer, "VID_2.mp4"))
        org.junit.Assert.assertFalse(AcceptSurface.picturedIsVideo(offer, "IMG_1.jpg"))
        org.junit.Assert.assertFalse("a name not in the offer", AcceptSurface.picturedIsVideo(offer, "other.mp4"))
    }
}
