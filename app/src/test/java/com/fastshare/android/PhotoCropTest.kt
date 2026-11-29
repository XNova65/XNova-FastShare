package com.fastshare.android

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Random

class PhotoCropTest {
    @Test
    fun withoutZoomOrMoveTheMiddleSquareOfALandscapePictureIsShown() {
        // 400x200 picture in a 100 px window: the shorter side fills the window, so the square is 200 wide, centred.
        val region = PhotoCrop.region(400, 200, 100f, 1f, 0f, 0f)
        assertEquals(200f, region.side, 0.001f)
        assertEquals(100f, region.left, 0.001f)
        assertEquals(0f, region.top, 0.001f)
    }

    @Test
    fun zoomingInShowsASmallerPartOfThePicture() {
        val region = PhotoCrop.region(400, 200, 100f, 2f, 0f, 0f)
        assertEquals(100f, region.side, 0.001f)
        assertEquals(150f, region.left, 0.001f)
        assertEquals(50f, region.top, 0.001f)
    }

    @Test
    fun draggingThePictureRightRevealsMoreOfItsLeftSide() {
        val still = PhotoCrop.region(400, 200, 100f, 1f, 0f, 0f)
        val dragged = PhotoCrop.region(400, 200, 100f, 1f, 20f, 0f)
        assertTrue(dragged.left < still.left)
        assertEquals(still.top, dragged.top, 0.001f)
    }

    @Test
    fun aLandscapePictureCanOnlyMoveSidewaysUntilItIsZoomed() {
        val (x, y) = PhotoCrop.maxMove(400, 200, 100f, 1f)
        assertEquals(50f, x, 0.001f)
        assertEquals(0f, y, 0.001f)
        val (zoomedX, zoomedY) = PhotoCrop.maxMove(400, 200, 100f, 2f)
        assertEquals(150f, zoomedX, 0.001f)
        assertEquals(50f, zoomedY, 0.001f)
    }

    @Test
    fun noMoveOrZoomCanShowEmptySpaceOutsideThePicture() {
        val random = Random(3)
        repeat(2000) {
            val width = 100 + random.nextInt(3000)
            val height = 100 + random.nextInt(3000)
            val window = 100f + random.nextInt(900)
            val zoom = 1f + random.nextFloat() * (PhotoCrop.MAX_ZOOM - 1f)
            val move = PhotoCrop.clampMove(width, height, window, zoom, (random.nextFloat() - 0.5f) * 20_000f, (random.nextFloat() - 0.5f) * 20_000f)
            val region = PhotoCrop.region(width, height, window, zoom, move.x, move.y)
            assertTrue("left ${region.left} for ${width}x$height", region.left >= -0.01f)
            assertTrue("top ${region.top} for ${width}x$height", region.top >= -0.01f)
            assertTrue("right for ${width}x$height", region.left + region.side <= width + 0.01f)
            assertTrue("bottom for ${width}x$height", region.top + region.side <= height + 0.01f)
        }
    }
}
