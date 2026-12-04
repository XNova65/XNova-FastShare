package com.fastshare.android.receive

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PixelAssembleTest {
    private val Q = 29
    private fun surface(home: Boolean = false, front: Boolean = false, locked: Boolean = false) =
        ReceivedSurface.choose(cardOn = true, overlayAllowed = true, locked = locked, onHome = home, appInFront = front)

    private fun file(name: String, size: Long = 100, folder: String? = null): FxFile {
        val kind = FileKind.of(name, "", folder != null)
        return FxFile(name, size, "", kind, folder)
    }

    /* ------------------------------------------------------------ when it plays */

    @Test
    fun homeScreenWithSeveralFilesPlays() = assertTrue(PixelAssemble.plays(surface(home = true), 2, Q))

    @Test
    fun homeScreenWithManyFilesPlays() = assertTrue(PixelAssemble.plays(surface(home = true), 12, Q))

    @Test
    fun anotherAppInFrontDoesNotPlay() = assertFalse(PixelAssemble.plays(surface(home = false), 5, Q))

    @Test
    fun fastShareInFrontDoesNotPlay() = assertFalse(PixelAssemble.plays(surface(home = true, front = true), 5, Q))

    @Test
    fun aSingleFileKeepsTodaysHomeEffect() = assertFalse(PixelAssemble.plays(surface(home = true), 1, Q))

    @Test
    fun homeUnknownDoesNotPlay() {
        // Without Usage access the phone is never taken to be on the home screen.
        assertFalse(PixelAssemble.plays(surface(home = false), 3, Q))
    }

    @Test
    fun lockedDoesNotPlay() = assertFalse(PixelAssemble.plays(surface(home = true, locked = true), 3, Q))

    /* ------------------------------------------------------------ the pieces */

    @Test
    fun aCardOf240By288In24dpPiecesIs10By12() {
        val grid = PixelAssemble.grid(240f, 288f, 24f)
        assertEquals(10, grid.cols)
        assertEquals(12, grid.rows)
    }

    @Test
    fun piecesNeverExceedTheCap() {
        val grid = PixelAssemble.grid(1080f, 1296f, 24f, cap = 120)
        assertTrue("${grid.cols}x${grid.rows}", grid.count <= 120)
        assertTrue(grid.cols >= 2 && grid.rows >= 2)
    }

    @Test
    fun theCapKeepsTheCardShape() {
        val grid = PixelAssemble.grid(720f, 864f, 24f, cap = 120)
        assertEquals(240f / 288f, grid.cols.toFloat() / grid.rows, 0.15f)
    }

    @Test
    fun piecesMapToTheirPartOfASameShapedPicture() {
        val grid = PixelAssemble.grid(240f, 288f, 24f)
        // Same aspect as the card (240:288 = 500:600): no crop, each piece is 50x50 of the picture.
        assertEquals(PixelAssemble.Src(0, 0, 50, 50), PixelAssemble.source(grid, 0, 0, 500, 600, 240f, 288f))
        assertEquals(PixelAssemble.Src(450, 550, 50, 50), PixelAssemble.source(grid, 9, 11, 500, 600, 240f, 288f))
        assertEquals(PixelAssemble.Src(150, 100, 50, 50), PixelAssemble.source(grid, 3, 2, 500, 600, 240f, 288f))
    }

    @Test
    fun aWidePictureIsCroppedFromItsCentre() {
        val grid = PixelAssemble.grid(240f, 288f, 24f)
        // 1000x600 into a 5:6 card: the middle 500 columns are used, starting at x = 250.
        assertEquals(PixelAssemble.Src(250, 0, 50, 50), PixelAssemble.source(grid, 0, 0, 1000, 600, 240f, 288f))
        val last = PixelAssemble.source(grid, 9, 11, 1000, 600, 240f, 288f)
        assertEquals(750, last.left + last.width)
        assertEquals(600, last.top + last.height)
    }

    @Test
    fun theRightmostColumnComesFirst() {
        val grid = PixelAssemble.grid(240f, 288f, 24f)
        assertEquals(0, PixelAssemble.order(grid, 9, 0))
        assertEquals(grid.count - 1, PixelAssemble.order(grid, 0, 11))
        assertTrue(PixelAssemble.order(grid, 9, 11) < PixelAssemble.order(grid, 8, 0))
    }

    @Test
    fun atZeroNothingIsPlacedAndAtOneEverythingIs() {
        val grid = PixelAssemble.grid(240f, 288f, 24f)
        for (col in 0 until grid.cols) for (row in 0 until grid.rows) {
            val order = PixelAssemble.order(grid, col, row)
            assertEquals(0f, PixelAssemble.landing(grid, order, 0f), 0f)
            assertEquals(1f, PixelAssemble.landing(grid, order, 1f), 0f)
        }
    }

    @Test
    fun theCardFillsFromRightToLeft() {
        val grid = PixelAssemble.grid(240f, 288f, 24f)
        var lastPlaced = -1
        for (step in 0..20) {
            val p = step / 20f
            val placed = (0 until grid.cols).map { col ->
                (0 until grid.rows).all { row -> PixelAssemble.landing(grid, PixelAssemble.order(grid, col, row), p) >= 1f }
            }
            // Every placed column lies to the right of every column still filling.
            val firstPlaced = placed.indexOfFirst { it }
            if (firstPlaced >= 0) assertTrue("p=$p", placed.drop(firstPlaced).all { it })
            val count = placed.count { it }
            assertTrue(count >= lastPlaced)
            lastPlaced = count
        }
        assertEquals(grid.cols, lastPlaced)
    }

    @Test
    fun midwayTheRightHalfIsInAndTheLeftIsStillOnItsWay() {
        val grid = PixelAssemble.grid(240f, 288f, 24f)
        assertEquals(1f, PixelAssemble.landing(grid, PixelAssemble.order(grid, 9, 5), 0.6f), 0f)
        assertEquals(0f, PixelAssemble.landing(grid, PixelAssemble.order(grid, 0, 5), 0.4f), 0f)
    }

    @Test
    fun onlyAFewPiecesFlyAtOnce() {
        val grid = PixelAssemble.grid(240f, 288f, 24f)
        for (step in 0..50) {
            val p = step / 50f
            val flying = (0 until grid.count).count { val t = PixelAssemble.landing(grid, it, p); t > 0f && t < 1f }
            assertTrue("p=$p flying=$flying", flying <= PixelAssemble.window(grid))
        }
        assertTrue(PixelAssemble.window(grid) <= PixelAssemble.MAX_PIECES)
    }

    @Test
    fun eachPieceGlowsInOneOfTheFourBlues() {
        val colours = (0 until 8).map { PixelAssemble.glow(it) }.toSet()
        assertEquals(setOf(0xFF4D8DFFL, 0xFF7D6BFFL, 0xFF3FE0FFL, 0xFFA98BFFL), colours)
    }

    /* ------------------------------------------------------------ pacing */

    @Test
    fun theCursorNeverGoesBack() = assertEquals(3.2f, PixelAssemble.cursorStep(3.2f, 1f, 0.1f), 0f)

    @Test
    fun theCursorMovesAtLeastAtTheSteadyPace() {
        val next = PixelAssemble.cursorStep(0f, 0.5f, 0.1f)
        assertTrue(next > 0f && next <= 0.5f)
    }

    @Test
    fun theCursorCatchesUpWhenFarBehind() {
        // Twelve files arrived at once: the cursor does not crawl one file per second.
        val near = PixelAssemble.cursorStep(0f, 1f, 0.1f)
        val far = PixelAssemble.cursorStep(0f, 12f, 0.1f)
        assertTrue(far > near * 2)
    }

    @Test
    fun evenFarBehindEachCardTakesAtLeast350ms() {
        // Never skipped: a card is built and put away in no less than 0.35 s.
        val far = PixelAssemble.cursorStep(0f, 100f, 0.1f)
        assertTrue("$far", far <= 0.1f / 0.35f + 1e-4f)
    }

    /* ------------------------------------------------------------ which cards may start */

    private val mixed = listOf(file("a.jpg"), file("b.mp4"), file("c.pdf"), file("x.txt", folder = "Trip"), file("d.jpg"))
    private val mixedItems = PixelAssemble.items(mixed)

    @Test
    fun nothingStartsBeforeTheFirstFileIsIn() =
        assertEquals(0, PixelAssemble.readyCount(mixedItems, arrived = 0, done = false) { true })

    @Test
    fun aPhotoWaitsForItsPicture() {
        assertEquals(0, PixelAssemble.readyCount(mixedItems, arrived = 1, done = false) { false })
        assertEquals(1, PixelAssemble.readyCount(mixedItems, arrived = 1, done = false) { it.name == "a.jpg" })
    }

    @Test
    fun aVideoWaitsForItsFrameAndHoldsTheQueue() {
        // c.pdf is in, but cards keep their order: it waits behind b.mp4.
        assertEquals(1, PixelAssemble.readyCount(mixedItems, arrived = 3, done = false) { it.name == "a.jpg" })
        assertEquals(3, PixelAssemble.readyCount(mixedItems, arrived = 3, done = false) { true })
    }

    @Test
    fun filesWithoutAPictureStartOnceTheirBytesAreIn() {
        // The PDF and the folder need no picture, so with a.jpg and b.mp4 pictured all four that are in may start.
        val pictured = setOf("a.jpg", "b.mp4")
        assertEquals(4, PixelAssemble.readyCount(mixedItems, arrived = 4, done = false) { it.name in pictured })
        // d.jpg is in too but has no picture yet.
        assertEquals(4, PixelAssemble.readyCount(mixedItems, arrived = 5, done = false) { it.name in pictured })
    }

    @Test
    fun theFileStillArrivingNeverStarts() =
        assertEquals(3, PixelAssemble.readyCount(mixedItems, arrived = 3, done = false) { true })

    @Test
    fun onceAllAreSavedEveryCardWithAPictureMayStart() =
        assertEquals(5, PixelAssemble.readyCount(mixedItems, arrived = 0, done = true) { true })

    @Test
    fun aFolderWaitsForAllItsFiles() {
        val files = listOf(file("a.pdf"), file("x.txt", folder = "T"), file("y.txt", folder = "T"), file("b.pdf"))
        val items = PixelAssemble.items(files)
        assertEquals(1, PixelAssemble.readyCount(items, arrived = 2, done = false) { true })
        assertEquals(2, PixelAssemble.readyCount(items, arrived = 3, done = false) { true })
    }

    @Test
    fun theStepCountsFilesLikeTheBar() {
        assertEquals(2, PixelAssemble.shownIndex(1, 0.4f, 10))
        assertEquals(10, PixelAssemble.shownIndex(3, 1f, 10))
    }

    @Test
    fun aCursorSplitsIntoBuildingThenShrinking() {
        assertEquals(0.5f, PixelAssemble.built(3f + PixelAssemble.BUILD * 0.5f), 0.001f)
        assertEquals(0f, PixelAssemble.shrunk(3f + PixelAssemble.BUILD * 0.5f), 0.001f)
        assertEquals(1f, PixelAssemble.built(3f + PixelAssemble.BUILD + 0.1f), 0.001f)
        assertEquals(0.5f, PixelAssemble.shrunk(3f + PixelAssemble.BUILD + (1 - PixelAssemble.BUILD) / 2), 0.001f)
    }

    @Test
    fun theCursorStopsAtTheTarget() = assertEquals(2f, PixelAssemble.cursorStep(1.99f, 2f, 1f), 0f)

    /* ------------------------------------------------------------ items and words */

    @Test
    fun aFolderIsOneItem() {
        val files = listOf(file("a.jpg"), file("x.txt", folder = "Trip"), file("y.txt", folder = "Trip/sub"), file("b.pdf"))
        val items = PixelAssemble.items(files)
        assertEquals(listOf("a.jpg", "Trip", "b.pdf"), items.map { it.name })
        assertEquals(FileKind.FOLDER, items[1].kind)
        assertEquals(listOf(1, 2), items[1].files)
    }

    @Test
    fun theSummaryCountsEachKind() {
        val files = (1..7).map { file("p$it.jpg") } + (1..3).map { file("v$it.mp4") } +
            file("doc.pdf") + file("a.txt", folder = "Notes") + file("b.txt", folder = "Notes")
        assertEquals("7 photos · 3 videos · 1 PDF · 1 folder (2 files) · saved", PixelAssemble.summary(PixelAssemble.items(files)))
    }

    @Test
    fun theSummaryUsesPlurals() {
        val files = listOf(file("a.pdf"), file("b.pdf"), file("x", folder = "A"), file("y", folder = "B"), file("s.mp3"), file("z.zip"))
        assertEquals("1 song · 2 PDFs · 1 file · 2 folders (2 files) · saved", PixelAssemble.summary(PixelAssemble.items(files)))
    }

    @Test
    fun twelveOrFewerAllShow() {
        assertEquals(PixelAssemble.Tiles(12, 0), PixelAssemble.tiles(12))
        assertEquals(PixelAssemble.Tiles(3, 0), PixelAssemble.tiles(3))
    }

    @Test
    fun moreThanTwelveShowElevenAndAPlusTile() {
        val tiles = PixelAssemble.tiles(15)
        assertEquals(PixelAssemble.Tiles(11, 4), tiles)
        assertEquals("+4", tiles.label)
    }

    @Test
    fun theWordsOnScreen() {
        assertEquals("Receiving 12 files from Studio PC", PixelAssemble.receivingTitle(12, "Studio PC"))
        assertEquals("1 of 12 · venice.jpg", PixelAssemble.stepLine(1, 12, "venice.jpg"))
        assertEquals("12 files from Studio PC", PixelAssemble.doneTitle(12, "Studio PC"))
    }
}
