package com.fastshare.android.receive

import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * "Pixel Assemble" (Penpot board 37): on the home screen, when several files arrive at once, each one is built
 * on a glowing card from small square pieces of itself that fly in from the left and snap into place, the card
 * filling from right to left. Done files shrink into a row of tiles; at the end a grid of everything shows.
 * This is the plain logic behind it (when it plays, where each piece comes from, the words); the drawing is in
 * PixelAssembleUi.
 */
object PixelAssemble {
    /** No more pieces than this on one card, so the frame stays light. */
    const val MAX_PIECES = 120
    /** The done grid shows up to this many tiles; past it the last tile says "+n". */
    const val GRID_MAX = 12

    /** The four glows a flying piece may have. */
    private val GLOWS = longArrayOf(0xFF4D8DFF, 0xFF7D6BFF, 0xFF3FE0FF, 0xFFA98BFF)

    data class Grid(val cols: Int, val rows: Int) { val count get() = cols * rows }

    /** A piece's part of the picture, in the picture's own pixels. */
    data class Src(val left: Int, val top: Int, val width: Int, val height: Int)

    /** One thing on screen: a single file, or a whole sent folder ([files] are indices into the transfer's files). */
    data class Item(val name: String, val kind: FileKind, val files: List<Int>)

    /** How many tiles the done grid shows, and how many more the "+n" tile stands for. */
    data class Tiles(val shown: Int, val extra: Int) { val label get() = if (extra > 0) "+$extra" else "" }

    /** Only on the home screen, and only for several files: a single file keeps today's home effect. */
    fun plays(surface: ReceivedSurface, fileCount: Int): Boolean = surface == ReceivedSurface.HOME_EFFECT && fileCount >= 2

    /** Pieces about [piece] wide across a [cardW] x [cardH] card, made bigger if there would be more than [cap]. */
    fun grid(cardW: Float, cardH: Float, piece: Float, cap: Int = MAX_PIECES): Grid {
        var cols = max(2, (cardW / piece).roundToInt())
        var rows = max(2, (cardH / piece).roundToInt())
        if (cols * rows > cap) {
            val bigger = piece * sqrt(cols * rows / cap.toFloat())
            cols = max(2, floor(cardW / bigger + 1e-3f).toInt())
            rows = max(2, floor(cardH / bigger + 1e-3f).toInt())
            while (cols * rows > cap) if (cols >= rows) cols-- else rows--
        }
        return Grid(cols, rows)
    }

    /** The part of an [imgW] x [imgH] picture that piece ([col], [row]) shows; the picture is cropped from its centre to the card's shape. */
    fun source(grid: Grid, col: Int, row: Int, imgW: Int, imgH: Int, cardW: Float, cardH: Float): Src {
        val aspect = cardW / cardH
        val cropW: Int
        val cropH: Int
        if (imgW.toFloat() / imgH > aspect) { cropH = imgH; cropW = min(imgW, (imgH * aspect).roundToInt()) }
        else { cropW = imgW; cropH = min(imgH, (imgW / aspect).roundToInt()) }
        val x0 = (imgW - cropW) / 2
        val y0 = (imgH - cropH) / 2
        val left = x0 + col * cropW / grid.cols
        val right = x0 + (col + 1) * cropW / grid.cols
        val top = y0 + row * cropH / grid.rows
        val bottom = y0 + (row + 1) * cropH / grid.rows
        return Src(left, top, max(1, right - left), max(1, bottom - top))
    }

    /** When a piece lands: the rightmost column first, top to bottom, then the next column to its left. */
    fun order(grid: Grid, col: Int, row: Int): Int = (grid.cols - 1 - col) * grid.rows + row

    /** How many pieces are in the air at once. */
    fun window(grid: Grid): Int = min(min(grid.rows * 2, grid.count), MAX_PIECES)

    /**
     * Where the piece landing [order]th is when the card is [progress] (0 to 1) built: 0 not yet set off,
     * between 0 and 1 on its way in from the left, 1 in its place.
     */
    fun landing(grid: Grid, order: Int, progress: Float): Float {
        val window = window(grid).coerceAtLeast(1)
        val head = progress.coerceIn(0f, 1f) * (grid.count + window)
        return ((head - order) / window).coerceIn(0f, 1f)
    }

    /** The glow colour (ARGB) of the piece landing [order]th. */
    fun glow(order: Int): Long = GLOWS[Math.floorMod(order, GLOWS.size)]

    /**
     * Moves the on-screen position (item number plus how built the card is) toward [target] over [dt] seconds.
     * It never goes back, takes at least about 0.9 s a file, and catches up quickly when files arrive faster.
     */
    fun cursorStep(cursor: Float, target: Float, dt: Float): Float {
        if (target <= cursor) return cursor
        val speed = max(1f / 0.9f, (target - cursor) / 1.2f)
        return min(target, cursor + speed * dt)
    }

    /** The part of each item's stretch of the cursor spent building its card; the rest is it shrinking into the row. */
    const val BUILD = 0.8f

    /** Where the cursor heads: item [itemIndex] building as its bytes arrive, or past every item once all are saved. */
    fun target(itemIndex: Int, itemProgress: Float, done: Boolean, count: Int): Float =
        if (done) count.toFloat() else itemIndex + BUILD * itemProgress.coerceIn(0f, 1f)

    /** How built the card at [cursor] is, 0 to 1. */
    fun built(cursor: Float): Float = ((cursor - floor(cursor)) / BUILD).coerceIn(0f, 1f)

    /** How far the whole card at [cursor] has shrunk toward the row, 0 to 1. */
    fun shrunk(cursor: Float): Float = ((cursor - floor(cursor) - BUILD) / (1f - BUILD)).coerceIn(0f, 1f)

    /** The files as they are shown: each sent folder is one item, named after its top folder. */
    fun items(files: List<FxFile>): List<Item> {
        val out = ArrayList<Item>()
        val folders = HashMap<String, Int>()
        files.forEachIndexed { i, file ->
            val top = file.folder?.substringBefore('/')?.takeIf { it.isNotEmpty() }
            if (top == null) out += Item(file.name, file.kind, listOf(i))
            else {
                val at = folders[top]
                if (at == null) { folders[top] = out.size; out += Item(top, FileKind.FOLDER, listOf(i)) }
                else out[at] = out[at].copy(files = out[at].files + i)
            }
        }
        return out
    }

    /** Which item the [fileIndex]th file belongs to. */
    fun itemOf(items: List<Item>, fileIndex: Int): Int = items.indexOfFirst { fileIndex in it.files }

    /** How much of the item holding file [fileIndex] has arrived, when that file is [fileFraction] in. */
    fun itemProgress(items: List<Item>, files: List<FxFile>, fileIndex: Int, fileFraction: Float): Float {
        val item = items.getOrNull(itemOf(items, fileIndex)) ?: return fileFraction
        val bytes = item.files.sumOf { files[it].size }
        if (bytes <= 0) return fileFraction.coerceIn(0f, 1f)
        val done = item.files.filter { it < fileIndex }.sumOf { files[it].size } + fileFraction * files[fileIndex].size
        return (done / bytes).coerceIn(0f, 1f)
    }

    /** "7 photos · 3 videos · 1 PDF · 1 folder · saved". */
    fun summary(items: List<Item>): String {
        fun count(n: Int, one: String, many: String) = if (n == 0) null else "$n ${if (n == 1) one else many}"
        val named = setOf(FileKind.PHOTO, FileKind.VIDEO, FileKind.MUSIC, FileKind.PDF, FileKind.FOLDER)
        val parts = listOfNotNull(
            count(items.count { it.kind == FileKind.PHOTO }, "photo", "photos"),
            count(items.count { it.kind == FileKind.VIDEO }, "video", "videos"),
            count(items.count { it.kind == FileKind.MUSIC }, "song", "songs"),
            count(items.count { it.kind == FileKind.PDF }, "PDF", "PDFs"),
            count(items.count { it.kind !in named }, "file", "files"),
            count(items.count { it.kind == FileKind.FOLDER }, "folder", "folders"),
        )
        return (parts + "saved").joinToString(" · ")
    }

    fun tiles(count: Int, max: Int = GRID_MAX): Tiles = if (count <= max) Tiles(count, 0) else Tiles(max - 1, count - (max - 1))

    fun receivingTitle(n: Int, sender: String) = "Receiving $n files from $sender"

    /** "1 of 12 · venice.jpg", for the [index]th item (from 0). */
    fun stepLine(index: Int, n: Int, name: String) = "${index + 1} of $n · $name"

    fun doneTitle(n: Int, sender: String) = "$n files from $sender"
}
