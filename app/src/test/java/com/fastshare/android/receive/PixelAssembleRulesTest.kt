package com.fastshare.android.receive

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The review round: when the grid comes, what each done moment shows, the summary adding up, and the pictures. */
class PixelAssembleRulesTest {
    private fun file(name: String, folder: String? = null) = FxFile(name, 100, "", FileKind.of(name, "", folder != null), folder)
    private val home = ReceivedSurface.HOME_EFFECT

    /* ------------------------------------------------------------ Android 10 and newer only */

    @Test
    fun androidNineAndOlderNeverPlay() {
        // Below Android 10 the saved pictures can't be found while files arrive, so the cards would never be real.
        assertFalse(PixelAssemble.plays(home, 5, 28))
        assertTrue(PixelAssemble.plays(home, 5, 29))
    }

    /* ------------------------------------------------------------ after the receive is done */

    /** Seconds until the cursor passes every card, at 60 frames a second, once the receive is done with [left] cards to go. */
    private fun secondsToGrid(left: Int): Float {
        val speed = PixelAssemble.finishSpeed(left.toFloat())
        var cursor = 0f
        var t = 0f
        while (cursor < left) { cursor = PixelAssemble.cursorStep(cursor, left.toFloat(), 1f / 60, speed); t += 1f / 60; if (t > 60f) break }
        return t
    }

    @Test
    fun theWorstCaseTimeFromDoneToTheGridIsAbout2AndAHalfSeconds() {
        for (left in listOf(1, 2, 5, 12, 16, 20, 40, 200)) {
            val t = secondsToGrid(left)
            assertTrue("$left cards took $t s", t <= PixelAssemble.FINISH_SECONDS + 0.05f)
        }
    }

    @Test
    fun aFewCardsLeftStillPlayAtTheirOwnPace() {
        // Two cards left: no need to rush them.
        assertEquals(1f / 0.9f, PixelAssemble.finishSpeed(2f), 0.001f)
    }

    @Test
    fun whileReceivingTheFloorIsStill350msACard() {
        val far = PixelAssemble.cursorStep(0f, 100f, 0.1f)
        assertTrue(far <= 0.1f / 0.35f + 1e-4f)
    }

    @Test
    fun doneOnHomeAfterBuildingFinishesTheBuild() =
        assertEquals(PixelAssemble.DoneView.FINISH_BUILD, PixelAssemble.atDone(onHome = true, fileCount = 4, sdk = 34, assembling = true, tappedAway = false))

    @Test
    fun arrivingHomeAfterTheReceiveGoesStraightToTheGrid() =
        assertEquals(PixelAssemble.DoneView.GRID_NOW, PixelAssemble.atDone(onHome = true, fileCount = 4, sdk = 34, assembling = false, tappedAway = false))

    @Test
    fun aTapDuringTheBuildLeavesTheBarsOwnDoneFlow() =
        assertEquals(PixelAssemble.DoneView.BAR, PixelAssemble.atDone(onHome = true, fileCount = 4, sdk = 34, assembling = false, tappedAway = true))

    @Test
    fun oneFileOnHomeKeepsTodaysStage() =
        assertEquals(PixelAssemble.DoneView.STAGE, PixelAssemble.atDone(onHome = true, fileCount = 1, sdk = 34, assembling = false, tappedAway = false))

    @Test
    fun severalFilesOnHomeBelowAndroidTenKeepTodaysStage() =
        assertEquals(PixelAssemble.DoneView.STAGE, PixelAssemble.atDone(onHome = true, fileCount = 4, sdk = 28, assembling = false, tappedAway = false))

    @Test
    fun notOnHomeIsTheBarAsToday() {
        assertEquals(PixelAssemble.DoneView.BAR, PixelAssemble.atDone(onHome = false, fileCount = 4, sdk = 34, assembling = true, tappedAway = false))
        assertEquals(PixelAssemble.DoneView.BAR, PixelAssemble.atDone(onHome = false, fileCount = 1, sdk = 34, assembling = false, tappedAway = false))
    }

    /* ------------------------------------------------------------ the summary adds up */

    private fun total(summary: String): Int {
        // "7 photos · 1 folder (2 files) · saved": the folder's own count is what it holds, in brackets.
        return summary.split(" · ").filter { it != "saved" }.sumOf { part ->
            Regex("\\((\\d+) files?\\)").find(part)?.groupValues?.get(1)?.toInt() ?: part.substringBefore(' ').toInt()
        }
    }

    @Test
    fun theSummaryAddsUpToEveryFile() {
        val sets = listOf(
            (1..7).map { file("p$it.jpg") } + (1..3).map { file("v$it.mp4") } + file("d.pdf") + file("a", "T") + file("b", "T"),
            listOf(file("a.pdf"), file("x", "A"), file("y", "B/c"), file("z", "B"), file("s.mp3"), file("k.zip")),
            listOf(file("one", "Only")),
            (1..30).map { file("f$it.txt", "Big/sub$it") },
        )
        for (files in sets) assertEquals(files.size, total(PixelAssemble.summary(PixelAssemble.items(files))))
    }

    @Test
    fun aFolderSaysWhatItHolds() {
        val files = listOf(file("a.jpg"), file("x", "Trip"), file("y", "Trip"), file("z", "Trip/more"))
        assertEquals("1 photo · 1 folder (3 files) · saved", PixelAssemble.summary(PixelAssemble.items(files)))
        assertEquals("1 folder (1 file) · saved", PixelAssemble.summary(PixelAssemble.items(listOf(file("x", "T")))))
    }

    /* ------------------------------------------------------------ leaving the home screen */

    @Test
    fun anotherAppComingToTheFrontMeansHomeWasLeft() =
        assertTrue(HomeDetector.leftHome(listOf("com.launcher", "com.chat"), "com.launcher"))

    @Test
    fun goingBackHomeAgainIsStillHome() =
        assertFalse(HomeDetector.leftHome(listOf("com.chat", "com.launcher"), "com.launcher"))

    @Test
    fun nothingNewMeansStillHome() = assertFalse(HomeDetector.leftHome(emptyList(), "com.launcher"))

    /* ------------------------------------------------------------ each file its own picture */

    @Test
    fun twoFilesWithTheSameNameEachGetTheirOwnSavedCopy() {
        // Newest first, as found: the later file of the two was saved last.
        val found = mapOf("a.jpg" to listOf("a (1)", "a"), "b.jpg" to listOf("b"))
        val names = listOf("a.jpg", "b.jpg", "a.jpg")
        assertEquals(mapOf(0 to "a", 1 to "b", 2 to "a (1)"), PixelAssemble.matchSaved(names, found))
    }

    @Test
    fun aCopyNotFoundIsLeftOut() {
        val found = mapOf("a.jpg" to listOf("a"))
        assertEquals(mapOf(1 to "a"), PixelAssemble.matchSaved(listOf("b.jpg", "a.jpg"), found))
    }

    /* ------------------------------------------------------------ decoding a fallback picture small */

    @Test
    fun aBigPhotoIsDecodedAtAFraction() {
        assertEquals(8, Previews.sampleSize(4000, 3000, 480))
        assertEquals(1, Previews.sampleSize(400, 300, 480))
        assertEquals(2, Previews.sampleSize(1000, 1000, 480))
    }
}
