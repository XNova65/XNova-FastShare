package com.fastshare.android.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ScreenLayoutTest {
    @Test
    fun widthClassesFollowAndroidsWindowSizes() {
        assertEquals(WindowWidth.Compact, ScreenLayout.from(599f, 800f).width)
        assertEquals(WindowWidth.Medium, ScreenLayout.from(600f, 800f).width)
        assertEquals(WindowWidth.Medium, ScreenLayout.from(839f, 800f).width)
        assertEquals(WindowWidth.Expanded, ScreenLayout.from(840f, 800f).width)
    }

    @Test
    fun aWindowUnder480DpTallIsShort() {
        assertTrue(ScreenLayout.from(914f, 479f).short)
        assertFalse(ScreenLayout.from(914f, 480f).short)
    }

    @Test
    fun anOrdinaryPhoneKeepsTheUsualLayout() {
        for (width in listOf(360f, 393f, 412f)) {
            val layout = ScreenLayout.from(width, 780f)
            assertEquals(WindowWidth.Compact, layout.width)
            assertFalse(layout.short)
            assertFalse(layout.narrow)
            assertFalse(layout.thinBottomBar)
            assertTrue(layout.floatingBottomBar)
            assertFalse(layout.heroBeside)
            assertTrue(layout.roomy)
        }
    }

    @Test
    fun sidewaysGetsAThinBarAndTheHeroIconBesideItsText() {
        val layout = ScreenLayout.from(914f, 411f)
        assertTrue(layout.thinBottomBar)
        assertTrue(layout.heroBeside)
        assertFalse(layout.floatingBottomBar)
        assertFalse(layout.roomy)
    }

    @Test
    fun theThinBarPutsLabelsBesideIconsOnlyWhenEachTabHasTheRoom() {
        assertTrue(ScreenLayout.from(914f, 411f).thinBarSideBySide)
        assertTrue(ScreenLayout.from(480f, 320f).thinBarSideBySide)
        assertFalse(ScreenLayout.from(480f, 320f, fontScale = 2f).thinBarSideBySide)
        assertFalse(ScreenLayout.from(300f, 300f).thinBarSideBySide)
        assertFalse(ScreenLayout.from(220f, 400f).thinBarSideBySide)
    }

    @Test
    fun sideBySideButtonsStackOnlyWhenTheirLabelsWouldBeCut() {
        assertFalse(ScreenLayout.from(360f, 780f).stackButtons)
        assertFalse(ScreenLayout.from(320f, 568f).stackButtons)
        assertFalse(ScreenLayout.from(360f, 780f, fontScale = 1.3f).stackButtons)
        assertTrue(ScreenLayout.from(320f, 568f, fontScale = 2f).stackButtons)
        assertTrue(ScreenLayout.from(220f, 400f).stackButtons)
    }

    @Test
    fun aSmallSquareWindowIsShortButTooNarrowForTheHeroBeside() {
        val layout = ScreenLayout.from(300f, 300f)
        assertTrue(layout.thinBottomBar)
        assertFalse(layout.heroBeside)
        assertFalse(layout.narrow)
    }

    @Test
    fun wideWindowsCentreAColumnOfAtMost600Dp() {
        val tablet = ScreenLayout.from(800f, 1280f)
        assertEquals(600, ScreenLayout.CONTENT_MAX_DP)
        assertTrue(tablet.floatingBottomBar)
    }

    @Test
    fun phonesHeldUprightUseTheFloatingCapsuleBarNotAnEdgeToEdgeSlab() {
        // The design (Penpot "27 · 1") floats the tab bar as an inset, fully round glass capsule on a phone.
        for ((w, h, font) in listOf(Triple(411f, 914f, 1f), Triple(360f, 640f, 1f), Triple(360f, 780f, 1.3f), Triple(320f, 568f, 2f))) {
            val layout = ScreenLayout.from(w, h, font)
            assertTrue("$w x $h at $font", layout.floatingBottomBar)
            assertFalse("$w x $h at $font", layout.thinBottomBar)
        }
    }

    @Test
    fun everyWindowGetsExactlyOneKindOfBar() {
        for ((w, h) in listOf(411f to 914f, 914f to 411f, 300f to 300f, 800f to 1280f, 1280f to 800f, 599f to 479f)) {
            val layout = ScreenLayout.from(w, h)
            assertTrue("$w x $h", layout.floatingBottomBar != layout.thinBottomBar)
        }
    }

    @Test
    fun theTransferViewScrollsWhenTheWindowOrTextLeavesNoRoom() {
        assertTrue(ScreenLayout.from(360f, 780f).roomy)
        assertFalse(ScreenLayout.from(320f, 568f).roomy)
        assertFalse(ScreenLayout.from(360f, 780f, fontScale = 1.3f).roomy)
        assertTrue(ScreenLayout.from(360f, 880f, fontScale = 1.3f).roomy)
        assertFalse(ScreenLayout.from(360f, 880f, fontScale = 2f).roomy)
    }

    @Test
    fun narrowWindowsDropTheAppIconFromTheTopBar() {
        assertFalse(ScreenLayout.from(320f, 568f).narrow)
        assertTrue(ScreenLayout.from(320f, 568f, fontScale = 1.3f).narrow)
        assertTrue(ScreenLayout.from(220f, 400f).narrow)
        assertFalse(ScreenLayout.from(360f, 780f, fontScale = 1.3f).narrow)
    }
}
