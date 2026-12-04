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
    /**
     * Android 10 (API 29) and newer only: below it the saved pictures can't be found while files arrive, so the
     * cards could never be built from the real files.
     */
    fun plays(surface: ReceivedSurface, fileCount: Int, sdk: Int): Boolean =
        sdk >= MIN_SDK && surface == ReceivedSurface.HOME_EFFECT && fileCount >= 2

    private const val MIN_SDK = 29

    /** Once the receive is done, the cards still queued are built within about this long before the grid. */
    const val FINISH_SECONDS = 2.5f

    /** What the home screen shows when the receive is done. */
    enum class DoneView {
        /** Pixel Assemble was playing: the cards still queued are built quickly, then the grid. */
        FINISH_BUILD,
        /** Several files, and the phone reached the home screen only now: the grid straight away, no build from zero. */
        GRID_NOW,
        /** One file (or Android 9 and older) on the home screen: today's saved stage. */
        STAGE,
        /** Not on the home screen, or Pixel Assemble was tapped away: the liquid bar's own done flow, as today. */
        BAR,
    }

    fun atDone(onHome: Boolean, fileCount: Int, sdk: Int, assembling: Boolean, tappedAway: Boolean): DoneView = when {
        !onHome || tappedAway -> DoneView.BAR
        fileCount < 2 || sdk < MIN_SDK -> DoneView.STAGE
        assembling -> DoneView.FINISH_BUILD
        else -> DoneView.GRID_NOW
    }

    /** What a tap on the layer does (outside the grid, which opens the files). */
    enum class Tap {
        /** While the cards build: Pixel Assemble is off for this receive and the bar carries on. */
        OFF_FOR_RECEIVE,
        /** Saved, but the grid isn't up yet: the bar shows it is done, for its usual 6 s. */
        BAR_DONE,
        /** Today's saved stage (one file): as before. */
        AS_TODAY,
    }

    fun tap(assembling: Boolean, done: Boolean): Tap = when {
        !assembling -> Tap.AS_TODAY
        done -> Tap.BAR_DONE
        else -> Tap.OFF_FOR_RECEIVE
    }

    /** A picture not found yet is looked for again at most every 2 s, so the saved files aren't rescanned constantly. */
    fun mayLookAgain(lastMillis: Long, nowMillis: Long): Boolean = nowMillis - lastMillis >= LOOK_AGAIN_MS

    private const val LOOK_AGAIN_MS = 2_000L

    /** A picture read for [loadSession] is kept only while that receive's Pixel Assemble is still up. */
    fun keepLoaded(stateSession: Long, loadSession: Long, visible: Boolean, assembling: Boolean): Boolean =
        stateSession == loadSession && visible && assembling

    /** The least speed (cards a second) once done with [left] cards to go, so they all land within [FINISH_SECONDS]. */
    fun finishSpeed(left: Float): Float = max(1f / 0.9f, left / (FINISH_SECONDS - 0.05f))

    /**
     * Which saved copy is whose: [found] lists each name's copies newest first, and a name sent twice was saved twice,
     * the later one last. Keyed by the file's place in the transfer; a copy not found is left out.
     */
    fun <T> matchSaved(names: List<String>, found: Map<String, List<T>>): Map<Int, T> {
        val total = names.groupingBy { it }.eachCount()
        val seen = HashMap<String, Int>()
        val out = LinkedHashMap<Int, T>()
        names.forEachIndexed { i, name ->
            val k = seen.getOrDefault(name, 0)
            seen[name] = k + 1
            val copies = found[name] ?: return@forEachIndexed
            // The k-th of n files with this name is the (n - 1 - k)-th newest copy.
            copies.getOrNull(total.getValue(name) - 1 - k)?.let { out[i] = it }
        }
        return out
    }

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
     * It never goes back, takes about 0.9 s a card, and speeds up when files arrive faster, but never below 0.35 s a card.
     */
    fun cursorStep(cursor: Float, target: Float, dt: Float, minSpeed: Float = 0f): Float {
        if (target <= cursor) return cursor
        val speed = max(((target - cursor) / 1.2f).coerceIn(1f / 0.9f, 1f / 0.35f), minSpeed)
        return min(target, cursor + speed * dt)
    }

    /**
     * Where the frame loop heads: the [ready] cards, and always at least the end of a card already started, so it
     * never rests with pieces in mid-air.
     */
    fun goal(cursor: Float, ready: Int): Float {
        val whole = floor(cursor)
        return max(ready.toFloat(), if (cursor > whole) whole + 1f else cursor)
    }

    /** Pictures to read now: [fromSaved] from the place each save returned, [lookUp] found through the media store. */
    class PicturePlan(val fromSaved: List<Int>, val lookUp: List<Int>)

    /**
     * Which of [candidates] to read now. A file is read from where FastShare [saved] it; the media store is asked only
     * once all files are saved ([final]), for a file FastShare didn't see saved (one an earlier try already got).
     * Asking it earlier finds nothing (a file being saved is hidden) and only holds the file up.
     */
    fun picturePlan(candidates: List<Int>, saved: Set<Int>, final: Boolean): PicturePlan =
        PicturePlan(candidates.filter { it in saved }, if (final) candidates.filter { it !in saved } else emptyList())

    /** What a finished read leaves: pictures [givenUp] (file-type tiles) and pictures to [readAgain] as part of the end. */
    class ReadEnd(val givenUp: Set<Int>, val readAgain: List<Int>)

    /**
     * A picture read of receive [jobSession] has ended. Only a read made once all files were saved ([jobWasFinal]) gives
     * pictures up. An earlier read that saw the end come meanwhile ([endCameFor] is its receive) has what it missed read
     * again, unless a newer receive ([currentSession]) has begun since: the old places mean nothing to it.
     */
    fun readEnd(jobWasFinal: Boolean, endCameFor: Long, jobSession: Long, currentSession: Long, wanted: List<Int>, found: Set<Int>): ReadEnd {
        val missed = wanted.filter { it !in found }
        val again = !jobWasFinal && endCameFor == jobSession && currentSession == jobSession
        return ReadEnd(givenUp(jobWasFinal, wanted, found), if (again) missed else emptyList())
    }

    /** The pictures a read gives up on (their cards then use the file-type tile): only a read made once all are saved. */
    fun givenUp(jobWasFinal: Boolean, wanted: List<Int>, found: Set<Int>): Set<Int> =
        if (jobWasFinal) (wanted - found).toSet() else emptySet()

    /** Each file's place in the transfer by its id, built once per receive so a saved file is found without a scan. */
    fun byFileId(ids: List<String>): Map<String, Int> = ids.withIndex().associate { (i, id) -> id to i }

    /**
     * Cards ready to build: counted by the files that have [FxState.arrived], never by the bar's [FxState.index],
     * which its end-of-receive replay moves back to the first file.
     */
    fun ready(s: FxState, items: List<Item>): Int =
        readyCount(items, arrived = s.arrived, done = s.phase == FxPhase.DONE) { it.files.first() in s.thumbs || it.files.first() in s.thumbMissing }

    /** All files are saved: every one counts as arrived, through the bar's replay too. */
    fun allSaved(s: FxState): FxState = s.copy(arrived = s.files.size)

    /** The current card is drawn only once its picture is in ([ready]), or when it is already on its way. */
    fun drawsCard(cursor: Float, ready: Int, count: Int): Boolean {
        val current = floor(cursor).toInt()
        return current < count && (current < ready || cursor > current)
    }

    /** The part of each item's stretch of the cursor spent building its card; the rest is it shrinking into the row. */
    const val BUILD = 0.8f

    /** How built the card at [cursor] is, 0 to 1. */
    fun built(cursor: Float): Float = ((cursor - floor(cursor)) / BUILD).coerceIn(0f, 1f)

    /** How far the whole card at [cursor] has shrunk toward the row, 0 to 1. */
    fun shrunk(cursor: Float): Float = ((cursor - floor(cursor) - BUILD) / (1f - BUILD)).coerceIn(0f, 1f)

    /**
     * How many files have fully arrived: the files before the one arriving now, and never fewer than before, as the
     * bar's end-of-receive replay moves its index back to the first file.
     */
    fun arrived(previous: Int, index: Int): Int = max(previous, index)

    /** A photo or a video is built only from its real picture; anything else from its file-type tile. */
    fun needsPicture(item: Item) = item.kind == FileKind.PHOTO || item.kind == FileKind.VIDEO

    /**
     * How many cards, in order, may be built: each one's files have all arrived (the first [arrived] files, or all
     * once [done]) and, for a photo or video, its [pictured] picture is ready. A card waiting holds back those after it.
     */
    fun readyCount(items: List<Item>, arrived: Int, done: Boolean, pictured: (Item) -> Boolean): Int {
        var n = 0
        for (item in items) {
            val inFull = done || item.files.all { it < arrived }
            if (!inFull || (needsPicture(item) && !pictured(item))) break
            n++
        }
        return n
    }

    /** The "k" of "k of N", worked out as the liquid bar does it. */
    fun shownIndex(index: Int, fraction: Float, n: Int): Int = if (fraction >= 0.999f) n else index + 1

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
            count(items.count { it.kind == FileKind.FOLDER }, "folder", "folders")?.let { folders ->
                // What the folders hold, so the parts add up to the file count in the headline.
                val held = items.filter { it.kind == FileKind.FOLDER }.sumOf { it.files.size }
                "$folders ($held ${if (held == 1) "file" else "files"})"
            },
        )
        return (parts + "saved").joinToString(" · ")
    }

    fun tiles(count: Int, max: Int = GRID_MAX): Tiles = if (count <= max) Tiles(count, 0) else Tiles(max - 1, count - (max - 1))

    fun receivingTitle(n: Int, sender: String) = "Receiving $n files from $sender"

    /** "1 of 12 · venice.jpg"; [k] counts from 1, as the bar shows it. */
    fun stepLine(k: Int, n: Int, name: String) = "$k of $n · $name"

    fun doneTitle(n: Int, sender: String) = "$n files from $sender"
}
