package com.fastshare.android.model

import kotlin.math.max

/** Android's window width classes: compact under 600 dp, medium 600-839 dp, expanded from 840 dp. */
enum class WindowWidth { Compact, Medium, Expanded }

/**
 * How the app lays itself out in a window of this size. Decided once at the app's root from the window (never the
 * kind of device) and handed down, so every screen agrees and all of it follows the window live as it changes.
 */
data class ScreenLayout(val widthDp: Int, val heightDp: Int, val fontScale: Float = 1f) {
    val width: WindowWidth = when {
        widthDp < 600 -> WindowWidth.Compact
        widthDp < 840 -> WindowWidth.Medium
        else -> WindowWidth.Expanded
    }

    /** Under 480 dp tall (a phone held sideways, a small split screen). */
    val short: Boolean = heightDp < 480

    /** So narrow (for its text size) that the top bar drops the app icon to keep the name on one line. */
    val narrow: Boolean = widthDp / fontScale.coerceAtLeast(1f) < 260f

    /** Two buttons that normally sit side by side go one above the other, so neither label is cut. */
    val stackButtons: Boolean = widthDp / fontScale.coerceAtLeast(1f) < 260f

    /** A thin bottom bar, icon and label on one line, so a short window keeps room for content. */
    val thinBottomBar: Boolean get() = short

    /** In the thin bar, icon and label sit side by side when each tab has room for both (about 120 dp of normal text). */
    val thinBarSideBySide: Boolean get() = widthDp / fontScale.coerceAtLeast(1f) >= 360f

    /** On a wide, tall window the bottom bar floats under the content column instead of spanning the screen. */
    val floatingBottomBar: Boolean get() = !short && widthDp >= 600

    /** The Receive hero puts its icon beside the text when the window is short but has the width for it. */
    val heroBeside: Boolean get() = short && widthDp >= 480

    /** Enough height for the transfer view to fit without scrolling (more is needed as text grows). */
    val roomy: Boolean = heightDp >= 640f * fontScale.coerceAtLeast(1f)

    /** Space on each side of the content column: 16 dp, or more to centre a column of [CONTENT_MAX_DP]. */
    val sideMarginDp: Int get() = max(16, (widthDp - CONTENT_MAX_DP) / 2)

    companion object {
        /** Content never gets wider than this; cards stretched edge to edge on a tablet read badly. */
        const val CONTENT_MAX_DP = 600

        /** Sheets and cards over the app (the Accept sheet) stay at most this wide. */
        const val SHEET_MAX_DP = 480

        fun from(widthDp: Float, heightDp: Float, fontScale: Float = 1f) = ScreenLayout(widthDp.toInt(), heightDp.toInt(), fontScale)
    }
}
