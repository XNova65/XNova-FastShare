package com.fastshare.android.tap

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The words on "Send to <name>?" and on the hold panel above it (Penpot 27 · Tap to Share). */
class TapConfirmTextTest {
    @Test
    fun theTitleNamesThePhone() {
        assertEquals("Send to Galaxy A35?", TapConfirmText.title("Galaxy A35"))
    }

    @Test
    fun photosOnlyAreCountedAsPhotos() {
        assertEquals("Not paired · 2 photos · 6.1 MB", TapConfirmText.subtitle(listOf("image/jpeg", "image/png"), 6_100_000))
        assertEquals("Not paired · 1 photo · 512 B", TapConfirmText.subtitle(listOf("image/heic"), 512))
    }

    @Test
    fun videosOnlyAreCountedAsVideos() {
        assertEquals("Not paired · 3 videos · 1.2 GB", TapConfirmText.subtitle(listOf("video/mp4", "video/mp4", "video/webm"), 1_200_000_000))
        assertEquals("Not paired · 1 video · 2.0 MB", TapConfirmText.subtitle(listOf("video/mp4"), 2_000_000))
    }

    @Test
    fun anythingElseOrAMixIsCountedAsFiles() {
        assertEquals("Not paired · 2 files · 1.5 KB", TapConfirmText.subtitle(listOf("image/jpeg", "application/pdf"), 1_500))
        assertEquals("Not paired · 1 file · 10.0 KB", TapConfirmText.subtitle(listOf("application/zip"), 10_000))
        assertEquals("Not paired · 2 files · 2.0 KB", TapConfirmText.subtitle(listOf("image/jpeg", "video/mp4"), 2_000))
    }

    @Test
    fun theQuietLineSaysNothingGoesYet() {
        assertEquals("Nothing is sent until you tap Send", TapConfirmText.QUIET)
    }

    @Test
    fun theHoldPanelSaysHoldSteadyWhileReading() {
        assertEquals("Hold steady…" to null, TapConfirmText.holdPanel(holding = true, askingName = null))
    }

    @Test
    fun theHoldPanelNamesThePhoneOnceTheQuestionIsShown() {
        assertEquals("Galaxy A35" to "Phones touched", TapConfirmText.holdPanel(holding = false, askingName = "Galaxy A35"))
        assertEquals("Galaxy A35" to "Phones touched", TapConfirmText.holdPanel(holding = true, askingName = "Galaxy A35"))
    }

    @Test
    fun theHoldPanelDoesNotNameAPhoneWhoseQuestionIsHidden() {
        // An incoming Accept sheet hides "Send to <name>?" until the controller closes it.
        assertNull(TapConfirmText.holdPanel(holding = false, askingName = "Galaxy A35", questionHidden = true))
        assertEquals("Hold steady…" to null, TapConfirmText.holdPanel(holding = true, askingName = "Galaxy A35", questionHidden = true))
    }

    @Test
    fun theHoldPanelIsGoneOtherwise() {
        assertNull(TapConfirmText.holdPanel(holding = false, askingName = null))
    }
}
