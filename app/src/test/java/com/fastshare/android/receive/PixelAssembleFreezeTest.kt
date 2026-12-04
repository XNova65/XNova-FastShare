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
    fun aSavedFileIsFoundByItsIdSoSameNamedFilesKeepTheirOwnPictures() {
        // The picture is read from the copy FastShare just wrote, without waiting for a media lookup; files are told
        // apart by id, looked up once per receive, never by scanning the names.
        val ids = PixelAssemble.byFileId(listOf("id-a", "id-b", "id-a2", "id-c"))
        assertEquals(0, ids["id-a"])
        assertEquals(2, ids["id-a2"])
        assertEquals(3, ids["id-c"])
        assertEquals(null, ids["other"])
    }

    @Test
    fun picturesAreReadFromTheSavedFileAndTheMediaStoreIsAskedOnlyOnceAllAreSaved() {
        // Seen on a Redmi (Android 12): every card fell back to the file-type tile. A media-store lookup made while a
        // file was still being saved held that file, so the exact place the save returned was never read.
        val plan = PixelAssemble.picturePlan(candidates = listOf(0, 1, 2, 3), saved = setOf(1, 3), final = false)
        assertEquals(listOf(1, 3), plan.fromSaved)
        assertEquals(emptyList<Int>(), plan.lookUp)
        // Once every file is saved, anything FastShare didn't see saved (an earlier try's file) is looked up.
        val last = PixelAssemble.picturePlan(candidates = listOf(0, 2), saved = setOf(1, 3), final = true)
        assertEquals(emptyList<Int>(), last.fromSaved)
        assertEquals(listOf(0, 2), last.lookUp)
    }

    @Test
    fun onlyAReadMadeOnceAllFilesAreSavedMayGiveAPictureUp() {
        // A read that began before the end and finishes after it must not turn its pictures into file-type tiles:
        // they are read again, now from where they were saved.
        assertEquals(emptySet<Int>(), PixelAssemble.givenUp(jobWasFinal = false, wanted = listOf(0, 1, 2), found = setOf(1)))
        assertEquals(setOf(0, 2), PixelAssemble.givenUp(jobWasFinal = true, wanted = listOf(0, 1, 2), found = setOf(1)))
    }

    @Test
    fun aReadThatEndsDecidesWhatIsGivenUpAndWhatIsReadAgain() {
        val wanted = listOf(0, 1, 2)
        val found = setOf(1)
        // A read made once all files are saved gives up what it didn't find: those cards use the file-type tile.
        val last = PixelAssemble.readEnd(jobWasFinal = true, endCameFor = 7L, jobSession = 7L, currentSession = 7L, wanted = wanted, found = found)
        assertEquals(setOf(0, 2), last.givenUp)
        assertEquals(emptyList<Int>(), last.readAgain)
        // An earlier read that ends before the end: nothing given up, nothing read again yet.
        val early = PixelAssemble.readEnd(jobWasFinal = false, endCameFor = 0L, jobSession = 7L, currentSession = 7L, wanted = wanted, found = found)
        assertEquals(emptySet<Int>(), early.givenUp)
        assertEquals(emptyList<Int>(), early.readAgain)
        // The end came while an earlier read was running: what it didn't get is read again, as part of the end.
        val during = PixelAssemble.readEnd(jobWasFinal = false, endCameFor = 7L, jobSession = 7L, currentSession = 7L, wanted = wanted, found = found)
        assertEquals(emptySet<Int>(), during.givenUp)
        assertEquals(listOf(0, 2), during.readAgain)
        // A newer receive began meanwhile: this one's places mean nothing to it, so nothing is read again.
        val newer = PixelAssemble.readEnd(jobWasFinal = false, endCameFor = 7L, jobSession = 7L, currentSession = 9L, wanted = wanted, found = found)
        assertEquals(emptyList<Int>(), newer.readAgain)
        val newerEnd = PixelAssemble.readEnd(jobWasFinal = false, endCameFor = 9L, jobSession = 7L, currentSession = 9L, wanted = wanted, found = found)
        assertEquals(emptyList<Int>(), newerEnd.readAgain)
    }

    private fun photos(n: Int) = (1..n).map { FxFile("p$it.jpg", 100, "image/jpeg", FileKind.PHOTO) }

    @Test
    fun theStageCountsCardsByArrivedFilesNotByTheBarsIndex() {
        // During the bar's replay the index is back at 0 while all six files are saved and their pictures are in.
        val s = FxState(phase = FxPhase.RECEIVING, files = photos(6), index = 0, arrived = 6, thumbMissing = (0 until 6).toSet())
        assertEquals(6, PixelAssemble.ready(s, PixelAssemble.items(s.files)))
        // A file not yet arrived holds its card back even if its index has been passed.
        val early = s.copy(index = 4, arrived = 2)
        assertEquals(2, PixelAssemble.ready(early, PixelAssemble.items(early.files)))
    }

    @Test
    fun onceTheFilesAreSavedAllCountAsArrivedThroughTheReplay() {
        val s = FxState(phase = FxPhase.RECEIVING, files = photos(6), index = 3, arrived = 3)
        val saved = PixelAssemble.allSaved(s)
        assertEquals(6, saved.arrived)
        // The replay moves the index back; arrived stays.
        val replay = saved.copy(index = 0, arrived = PixelAssemble.arrived(saved.arrived, 0))
        assertEquals(6, replay.arrived)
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
