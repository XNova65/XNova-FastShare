package com.fastshare.android

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CropMathTest {
    private val eps = 0.0001f

    private fun assertBoxInside(box: CropBox) {
        assertTrue("$box left", box.left >= -eps)
        assertTrue("$box top", box.top >= -eps)
        assertTrue("$box right", box.right <= 1f + eps)
        assertTrue("$box bottom", box.bottom <= 1f + eps)
        assertTrue("$box width", box.width >= CropMath.MIN - eps)
        assertTrue("$box height", box.height >= CropMath.MIN - eps)
    }

    @Test
    fun movingStopsAtTheEdgesAndKeepsTheSize() {
        val box = CropBox(0.2f, 0.2f, 0.6f, 0.5f)
        val moved = CropMath.move(box, 5f, -5f)
        assertEquals(0.4f, moved.width, eps)
        assertEquals(0.3f, moved.height, eps)
        assertEquals(1f, moved.right, eps)
        assertEquals(0f, moved.top, eps)
        val back = CropMath.move(box, 0.1f, 0.1f)
        assertEquals(0.3f, back.left, eps)
        assertEquals(0.3f, back.top, eps)
    }

    @Test
    fun aCornerCanNeverCrossOrLeaveThePicture() {
        for (corner in 0..3) for (dx in listOf(-9f, -0.3f, 0f, 0.3f, 9f)) for (dy in listOf(-9f, -0.3f, 0f, 0.3f, 9f)) {
            assertBoxInside(CropMath.resize(CropBox(0.25f, 0.25f, 0.75f, 0.75f), corner, dx, dy, null))
            assertBoxInside(CropMath.resize(CropBox(0.25f, 0.25f, 0.75f, 0.75f), corner, dx, dy, 1.5f))
        }
    }

    @Test
    fun withAShapeTheOppositeCornerStaysAndTheShapeHolds() {
        val ratio = 0.75f
        val resized = CropMath.resize(CropBox(0.1f, 0.1f, 0.7f, 0.9f), 3, -0.2f, -0.05f, ratio)
        assertEquals(0.1f, resized.left, eps)   // the top left corner did not move
        assertEquals(0.1f, resized.top, eps)
        assertEquals(ratio, resized.width / resized.height, 0.001f)
        val fromTopLeft = CropMath.resize(CropBox(0.1f, 0.1f, 0.7f, 0.9f), 0, 0.1f, 0.3f, ratio)
        assertEquals(0.7f, fromTopLeft.right, eps) // the bottom right corner did not move
        assertEquals(0.9f, fromTopLeft.bottom, eps)
        assertEquals(ratio, fromTopLeft.width / fromTopLeft.height, 0.001f)
    }

    @Test
    fun aPictureShapeIsConvertedToFractions() {
        // A square crop of a 4:3 picture is 0.75 as wide as the picture is wide, when it is as tall as the picture.
        assertEquals(0.75f, CropMath.ratioFor(1f, 4000, 3000)!!, eps)
        assertEquals(null, CropMath.ratioFor(null, 4000, 3000))
    }

    @Test
    fun fittingAShapeKeepsTheCentreAndStaysInside() {
        val ratio = CropMath.ratioFor(1f, 4000, 3000)!!
        val fitted = CropMath.fit(CropBox.Full, ratio)
        assertBoxInside(fitted)
        assertEquals(ratio, fitted.width / fitted.height, 0.001f)
        assertEquals(0.5f, (fitted.left + fitted.right) / 2, eps)
        val small = CropMath.fit(CropBox(0.6f, 0.1f, 0.95f, 0.4f), 2f)
        assertBoxInside(small)
        assertEquals(2f, small.width / small.height, 0.001f)
    }
}
