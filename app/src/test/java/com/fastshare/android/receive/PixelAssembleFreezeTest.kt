package com.fastshare.android.receive

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Seen on a Galaxy M35: six photos arrived in 0.16 s, then the first card's pieces hung in the air for about 1.5 s.
 * The bar's end-of-receive replay sets the file index back to 0, which pulled the build target back below the cursor.
 */
class PixelAssembleFreezeTest {
    @Test
    fun filesThatHaveArrivedStayArrivedWhenTheIndexGoesBack() {
        // The bar's replay at the end of a fast receive moves the index back to the first file.
        assertEquals(6, PixelAssemble.arrived(previous = 6, index = 0))
        assertEquals(3, PixelAssemble.arrived(previous = 2, index = 3))
    }

    @Test
    fun whereTheCursorRestsNoPieceIsInFlight() {
        // The frame loop only rests when the cursor reaches its target, a whole number of cards; there every piece
        // of the next card is still waiting (0) and every piece of the last one has landed (it is in the row).
        val grid = PixelAssemble.grid(240f, 288f, 24f)
        for (cards in 0..12) {
            val built = PixelAssemble.built(cards.toFloat())
            for (order in 0 until grid.count) assertEquals(0f, PixelAssemble.landing(grid, order, built), 0f)
            assertEquals(0f, PixelAssemble.shrunk(cards.toFloat()), 0f)
        }
    }

    @Test
    fun aCardThatHasStartedIsAlwaysFinished() {
        // Even if the count of ready cards were to go back, the frame loop keeps going to the end of the started card.
        assertEquals(1f, PixelAssemble.goal(cursor = 0.3f, ready = 0), 0f)
        assertEquals(3f, PixelAssemble.goal(cursor = 2.01f, ready = 1), 0f)
        assertEquals(5f, PixelAssemble.goal(cursor = 2.5f, ready = 5), 0f)
        // At rest on a whole card nothing is in flight, so it waits for the next ready card.
        assertEquals(2f, PixelAssemble.goal(cursor = 2f, ready = 2), 0f)
        assertEquals(2f, PixelAssemble.goal(cursor = 2f, ready = 0), 0f)
    }

    @Test
    fun theFrameLoopRunsWheneverAPieceIsInFlight() {
        val grid = PixelAssemble.grid(240f, 288f, 24f)
        var c = 0f
        while (c < 1f) {
            val built = PixelAssemble.built(c)
            val inFlight = (0 until grid.count).any { PixelAssemble.landing(grid, it, built).let { l -> l > 0f && l < 1f } }
            if (inFlight) assert(PixelAssemble.goal(c, ready = 0) > c) { "the loop would rest at $c with pieces in flight" }
            c += 0.01f
        }
    }

    @Test
    fun noPiecesShowBeforeTheCardsPictureIsReady() {
        // Card 0 waits for its picture: only the words and the halo show.
        assertEquals(false, PixelAssemble.drawsCard(cursor = 0f, ready = 0, count = 6))
        assertEquals(true, PixelAssemble.drawsCard(cursor = 0f, ready = 1, count = 6))
        // A card on its way is drawn to its end.
        assertEquals(true, PixelAssemble.drawsCard(cursor = 0.4f, ready = 0, count = 6))
        // Card 2 is waiting: cards 0 and 1 are in the row, nothing on the stage.
        assertEquals(false, PixelAssemble.drawsCard(cursor = 2f, ready = 2, count = 6))
        assertEquals(false, PixelAssemble.drawsCard(cursor = 6f, ready = 6, count = 6))
    }

    @Test
    fun aSavedFileIsMatchedToTheFirstOfItsNameNotYetMatched() {
        // The picture is read from the copy FastShare just wrote, without waiting for a media lookup.
        val names = listOf("a.jpg", "b.jpg", "a.jpg", "c.mp4")
        assertEquals(1, PixelAssemble.savedIndex(names, "b.jpg", emptySet()))
        assertEquals(0, PixelAssemble.savedIndex(names, "a.jpg", emptySet()))
        assertEquals(2, PixelAssemble.savedIndex(names, "a.jpg", setOf(0)))
        assertEquals(null, PixelAssemble.savedIndex(names, "a.jpg", setOf(0, 2)))
        assertEquals(null, PixelAssemble.savedIndex(names, "z.jpg", emptySet()))
    }

    @Test
    fun theTargetIsAlwaysAWholeNumberOfCards() {
        val files = (1..6).map { FxFile("p$it.jpg", 100, "image/jpeg", FileKind.PHOTO) }
        val items = PixelAssemble.items(files)
        // As the files arrive (and after the index is moved back), the target only ever counts whole cards and never shrinks.
        var arrived = 0
        var last = 0
        for (index in listOf(1, 3, 6, 0, 0, 6)) {
            arrived = PixelAssemble.arrived(arrived, index)
            val ready = PixelAssemble.readyCount(items, arrived, done = false) { true }
            assert(ready >= last) { "target went back from $last to $ready at index $index" }
            last = ready
        }
        assertEquals(6, last)
    }
}
