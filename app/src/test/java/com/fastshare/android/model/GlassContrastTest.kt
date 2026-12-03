package com.fastshare.android.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GlassContrastTest {
    @Test
    fun ratioMatchesTheWcagFormula() {
        assertEquals(21.0, GlassContrast.ratio(0xFFFFFFFF.toInt(), 0xFF000000.toInt()), 0.01)
        assertEquals(1.0, GlassContrast.ratio(0xFF777777.toInt(), 0xFF777777.toInt()), 0.001)
    }

    @Test
    fun mutedTextOnVeiledGlassIsReadableOverTheBrightestPartOfTheBackdrop() {
        val background = GlassContrast.veiled(GlassContrast.BRIGHTEST_GLASS)
        assertTrue(GlassContrast.ratio(GlassContrast.MUTED_ON_GLASS, background) >= 4.5)
    }

    @Test
    fun theOldMutedGreyWasNot() {
        assertTrue(GlassContrast.ratio(0xFF9BA1B2.toInt(), GlassContrast.veiled(GlassContrast.BRIGHTEST_GLASS)) < 4.5)
    }
}
