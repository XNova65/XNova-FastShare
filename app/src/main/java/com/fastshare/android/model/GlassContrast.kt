package com.fastshare.android.model

import kotlin.math.pow

/** Keeps small text on glass readable (at least 4.5:1) even where the glass sits over the brightest part of the backdrop. */
object GlassContrast {
    /** The brightest glass measured on screen: the dusk scene's glowing horizon through a History card. */
    const val BRIGHTEST_GLASS = 0xFFC18870.toInt()

    /** The dark veil laid over glass cards that carry small text (40% black). */
    const val VEIL_ALPHA = 0x66

    /** Secondary text on glass. */
    const val MUTED_ON_GLASS = 0xFFD0D4DE.toInt()

    /** [color] with the veil over it. */
    fun veiled(color: Int): Int {
        val keep = 1f - VEIL_ALPHA / 255f
        fun ch(shift: Int) = (((color shr shift) and 0xFF) * keep).toInt().coerceIn(0, 255)
        return (0xFF shl 24) or (ch(16) shl 16) or (ch(8) shl 8) or ch(0)
    }

    /** WCAG contrast ratio of two opaque colours. */
    fun ratio(foreground: Int, background: Int): Double {
        val a = luminance(foreground); val b = luminance(background)
        return (maxOf(a, b) + 0.05) / (minOf(a, b) + 0.05)
    }

    private fun luminance(color: Int): Double {
        fun ch(shift: Int): Double {
            val v = ((color shr shift) and 0xFF) / 255.0
            return if (v <= 0.04045) v / 12.92 else ((v + 0.055) / 1.055).pow(2.4)
        }
        return 0.2126 * ch(16) + 0.7152 * ch(8) + 0.0722 * ch(0)
    }
}
