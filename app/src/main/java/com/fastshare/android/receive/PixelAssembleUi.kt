package com.fastshare.android.receive

import android.graphics.Bitmap
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.flow.first
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.fastshare.android.FileIcons
import kotlin.math.floor
import kotlin.math.min
import kotlin.math.roundToInt

/** The home screen's overlay: Pixel Assemble when several files come in, otherwise today's saved stage. */
@Composable
fun HomeStage() {
    val s by ReceiveFx.state.collectAsState()
    if (s.assemble) PixelAssembleScreen() else StageScreen()
}

/* Penpot board 37's colours. */
private object PA {
    val night = Color(0xFF060A24)
    val halo = Color(0xFF2A4BFF)
    val edge = Color(0xFF9FD0FF)
    val glowBlue = Color(0xFF3D7BFF)
    val glowPurple = Color(0xFF7B5CFF)
    val ink = Color(0xFFF2F5FF)
    val mute = Color(0xFFAEB6E0)
    const val TILE_TOP = 0xFF1A2560.toInt()
    const val TILE_BOTTOM = 0xFF0B1236.toInt()
}

private val cardW = 240.dp
private val cardH = 288.dp
private val pieceDp = 24f
private val trayTile = 38.dp
private val trayGap = 8.dp
private const val TRAY_MAX = 8
private val gridTile = 70.dp
private val gridGap = 7.dp
private const val GRID_COLS = 4

/** Paths reused every frame (drawing happens on the main thread only), so no frame allocates new ones. */
private val tilePath = Path()
private val playPath = Path()
private val cardPath = Path()
private val edgePath = Path()

/** File-type tiles for files without a picture, made once per type: the app's own file icon on a night-blue tile. */
private val iconTiles = HashMap<String, ImageBitmap>()

private fun iconTile(name: String, folder: Boolean): ImageBitmap {
    val key = FileIcons.style(name, folder).id + "|" + FileIcons.label(name, folder)
    return iconTiles.getOrPut(key) {
        val w = 250; val h = 300
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = android.graphics.Canvas(out)
        canvas.drawRect(0f, 0f, w.toFloat(), h.toFloat(), Paint().apply {
            shader = LinearGradient(0f, 0f, 0f, h.toFloat(), PA.TILE_TOP, PA.TILE_BOTTOM, Shader.TileMode.CLAMP)
        })
        val icon = FileIcons.bitmap(name, folder, 170)
        canvas.drawBitmap(icon, (w - icon.width) / 2f, (h - icon.height) / 2f, Paint(Paint.FILTER_BITMAP_FLAG))
        icon.recycle()
        out.asImageBitmap()
    }
}

/**
 * What an item's pieces are cut from: a photo's or video's real picture, else its type's tile. A photo or video card
 * only starts once its picture is in ([PixelAssemble.readyCount]); the tile is for one whose picture couldn't be read.
 */
private fun imageOf(item: PixelAssemble.Item, s: FxState): ImageBitmap =
    (if (PixelAssemble.needsPicture(item)) s.thumbs[item.files.first()] else null) ?: iconTile(item.name, item.kind == FileKind.FOLDER)

/** A small number from 0 to 1 that is always the same for the same piece. */
private fun jitter(seed: Int): Float {
    var x = seed * -0x61c88647 + 0x7f4a7c15
    x = (x xor (x ushr 15)) * 0x2c1b3c6d
    x = x xor (x ushr 12)
    return (x ushr 8 and 0xFFFF) / 65535f
}

@Composable
fun PixelAssembleScreen() {
    val s by ReceiveFx.state.collectAsState()
    val context = LocalContext.current
    val reduce = remember { ReceiveFx.reduceMotion(context) }
    val items = remember(s.session, s.files) { PixelAssemble.items(s.files) }
    val done = s.phase == FxPhase.DONE
    // Cards are queued: each one starts once its file is fully in and, for a photo or video, its real picture is read.
    val ready = PixelAssemble.readyCount(items, arrived = s.arrived, done = done) { it.files.first() in s.thumbs || it.files.first() in s.thumbMissing }
    val target = rememberUpdatedState(ready)
    val doneNow by rememberUpdatedState(done)

    // The on-screen position (cards done plus how far the current one is): it only moves forward, about 0.9 s a card,
    // faster when the queue grows, but never under 0.35 s a card. Reaching the home screen only after the files were
    // saved starts at the end: the grid straight away.
    var cursor by remember(s.session) { mutableFloatStateOf(if (s.gridNow) items.size.toFloat() else 0f) }
    LaunchedEffect(s.session, reduce) {
        // Once done, the cards still to go are built within PixelAssemble.FINISH_SECONDS.
        var finishSpeed = 0f
        while (true) {
            // Nothing to do: wait without drawing frames until there is another card to build.
            // A card already on its way is always finished (PixelAssemble.goal): pieces never hang in mid-air.
            snapshotFlow { PixelAssemble.goal(cursor, target.value) }.first { it > cursor }
            var last = 0L
            while (cursor < PixelAssemble.goal(cursor, target.value)) {
                withFrameNanos { now ->
                    val dt = if (last == 0L) 0f else ((now - last) / 1e9f).coerceAtMost(0.05f)
                    last = now
                    if (doneNow && finishSpeed == 0f) finishSpeed = PixelAssemble.finishSpeed(items.size - cursor)
                    // The same pace with animations removed; then each card only fades (see the drawing below).
                    val next = PixelAssemble.cursorStep(cursor, PixelAssemble.goal(cursor, target.value), dt, finishSpeed)
                    if (next != cursor) cursor = next
                }
            }
        }
    }
    val finished by remember(s.session, items.size) { derivedStateOf { cursor >= items.size } }
    // "k of N" counts files exactly as the liquid bar above does.
    val n = s.files.size
    val k = PixelAssemble.shownIndex(s.index, s.fraction, n).coerceIn(1, n.coerceAtLeast(1))
    val showGrid = done && finished
    // The grid's 8 s count from when it appears.
    LaunchedEffect(s.session, showGrid) { if (showGrid && s.visible) ReceiveFx.gridShown(s.session) }

    AnimatedVisibility(s.visible && s.assemble && s.phase != FxPhase.FAILED, enter = fadeIn(tween(280)), exit = fadeOut(tween(240))) {
        BoxWithConstraints(Modifier.fillMaxSize().clickable(remember { MutableInteractionSource() }, null) {
            if (showGrid) ReceiveFx.dismiss() else ReceiveFx.hide()
        }) {
            val w = maxWidth
            val h = maxHeight
            val fit = min(1f, (w.value - 48f) / cardW.value)
            val cw = cardW * fit
            val ch = cardH * fit
            val cardX = (w - cw) / 2 + 12.dp
            val cardY = h * 0.40f - ch / 2
            val trayY = h * 0.80f
            val gridW = gridTile * GRID_COLS + gridGap * (GRID_COLS - 1)
            val tiles = PixelAssemble.tiles(items.size)
            val gridRows = (tiles.shown + (if (tiles.extra > 0) 1 else 0) + GRID_COLS - 1) / GRID_COLS
            val gridH = gridTile * gridRows + gridGap * (gridRows - 1).coerceAtLeast(0)
            val gridX = (w - gridW) / 2
            val gridY = h * 0.42f - gridH / 2
            val images = items.map { imageOf(it, s) }
            val gridIn by animateFloatAsState(if (showGrid) 1f else 0f, tween(if (reduce) 300 else 520), label = "grid")
            // The sparks drift only around the grid, and stand still with animations removed: no frames otherwise.
            val drift = if (showGrid && !reduce) {
                rememberInfiniteTransition(label = "sparks").animateFloat(0f, 1f, infiniteRepeatable(tween(6_000, easing = LinearEasing)), label = "drift").value
            } else 0f
            val measurer = rememberTextMeasurer()
            val plusText = remember(tiles.label) {
                measurer.measure(tiles.label, TextStyle(color = PA.ink, fontSize = 20.sp, fontWeight = FontWeight.SemiBold))
            }

            Canvas(Modifier.fillMaxSize()) {
                drawRect(PA.night.copy(alpha = 0.86f))
                val haloCenter = Offset(size.width / 2, (if (showGrid) gridY + gridH / 2 else cardY + ch / 2).toPx())
                val haloR = size.width * 0.85f
                drawCircle(Brush.radialGradient(listOf(PA.halo.copy(alpha = 0.38f), PA.halo.copy(alpha = 0.10f), Color.Transparent), haloCenter, haloR), haloR, haloCenter)

                val c = cursor
                val building = 1f - gridIn
                if (building > 0f) {
                    val card = Rect(Offset(cardX.toPx(), cardY.toPx()), Size(cw.toPx(), ch.toPx()))
                    val doneCount = min(floor(c).toInt(), items.size)
                    val current = floor(c).toInt()
                    val shrink = if (current < items.size) PixelAssemble.shrunk(c) else 0f
                    val trayCount = min(doneCount + (if (shrink > 0f) 1 else 0), TRAY_MAX)
                    val first = (doneCount + (if (shrink > 0f) 1 else 0) - trayCount).coerceAtLeast(0)
                    val slot = trayTile.toPx()
                    val gap = trayGap.toPx()
                    val rowW = trayCount * slot + (trayCount - 1).coerceAtLeast(0) * gap
                    fun slotRect(k: Int) = Rect(Offset((size.width - rowW) / 2 + k * (slot + gap), trayY.toPx()), Size(slot, slot))
                    for (k in 0 until trayCount) {
                        val i = first + k
                        if (i >= doneCount) continue
                        drawTile(images[i], slotRect(k), 9.dp.toPx(), building, items[i].kind == FileKind.VIDEO, 0.55f)
                    }
                    // A card whose picture isn't read yet shows nothing: only the words and the halo while it waits.
                    if (PixelAssemble.drawsCard(c, ready, items.size)) {
                        val img = images[current]
                        val built = PixelAssemble.built(c)
                        if (reduce) {
                            // Animations removed: the card fades in where it is, then fades out as its tile fades in below.
                            val fade = if (shrink > 0f) 1f - shrink else built
                            drawTile(img, card, 22.dp.toPx(), building * fade, items[current].kind == FileKind.VIDEO, 1f)
                            if (shrink > 0f) drawTile(img, slotRect(trayCount - 1), 9.dp.toPx(), building * shrink, items[current].kind == FileKind.VIDEO, 0.55f)
                        } else if (shrink > 0f) {
                            val to = slotRect(trayCount - 1)
                            val r = Rect(lerpF(card.left, to.left, ease(shrink)), lerpF(card.top, to.top, ease(shrink)),
                                lerpF(card.right, to.right, ease(shrink)), lerpF(card.bottom, to.bottom, ease(shrink)))
                            drawTile(img, r, lerpF(22.dp.toPx(), 9.dp.toPx(), shrink), building, items[current].kind == FileKind.VIDEO, 1f)
                        } else {
                            drawAssembling(img, card, built, current, building, items[current].kind == FileKind.VIDEO)
                        }
                    }
                }
                if (gridIn > 0f) {
                    val totalTiles = tiles.shown + (if (tiles.extra > 0) 1 else 0)
                    for (k in 0 until tiles.shown) {
                        val r = gridRect(k, totalTiles, gridX.toPx(), gridY.toPx(), gridTile.toPx(), gridGap.toPx())
                        val lift = if (reduce) 0f else (1f - gridIn) * 18.dp.toPx()
                        drawTile(images[k], r.translate(0f, lift), 12.dp.toPx(), gridIn, items[k].kind == FileKind.VIDEO, 0.8f)
                    }
                    if (tiles.extra > 0) {
                        val r = gridRect(tiles.shown, totalTiles, gridX.toPx(), gridY.toPx(), gridTile.toPx(), gridGap.toPx())
                        glow(r, 12.dp.toPx(), gridIn * 0.8f)
                        drawRoundRect(Color(0xFF15204F).copy(alpha = gridIn), r.topLeft, r.size, CornerRadius(12.dp.toPx()))
                        drawRoundRect(PA.edge.copy(alpha = gridIn), r.topLeft, r.size, CornerRadius(12.dp.toPx()), style = Stroke(1.5.dp.toPx()))
                        drawText(plusText, topLeft = Offset(r.center.x - plusText.size.width / 2, r.center.y - plusText.size.height / 2), alpha = gridIn)
                    }
                    // A few spark squares drifting up around the grid.
                    val area = Rect(gridX.toPx() - 24.dp.toPx(), gridY.toPx() - 50.dp.toPx(), gridX.toPx() + gridW.toPx() + 24.dp.toPx(), gridY.toPx() + gridH.toPx() + 50.dp.toPx())
                    for (k in 0 until 18) {
                        val x = area.left + jitter(k * 3 + 1) * area.width
                        val band = if (k % 2 == 0) area.top else area.bottom - 40.dp.toPx()
                        val rise = if (reduce) 0f else ((drift + jitter(k * 5 + 2)) % 1f)
                        val y = band + 40.dp.toPx() * (jitter(k * 7 + 3) - rise * 0.8f)
                        val side = (3 + 4 * jitter(k * 11 + 4)).dp.toPx()
                        val a = gridIn * (if (reduce) 0.7f else 0.9f * (1f - rise * 0.7f))
                        val col = Color(PixelAssemble.glow(k))
                        drawRect(col.copy(alpha = a * 0.35f), Offset(x - side * 0.6f, y - side * 0.6f), Size(side * 2.2f, side * 2.2f))
                        drawRect(col.copy(alpha = a), Offset(x, y), Size(side, side))
                    }
                }
            }

            // The words, as in the board: what is coming in and which file is forming, then what arrived.
            if (gridIn < 1f) Column(Modifier.fillMaxWidth().offset(y = cardY + ch + 46.dp).padding(horizontal = 24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Text(PixelAssemble.receivingTitle(n, s.sender), color = PA.ink.copy(alpha = 1f - gridIn), fontSize = 17.sp,
                    fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center, maxLines = 1, overflow = TextOverflow.Ellipsis)
                s.files.getOrNull(k - 1)?.let {
                    Text(PixelAssemble.stepLine(k, n, it.name), color = PA.mute.copy(alpha = 1f - gridIn), fontSize = 13.sp,
                        modifier = Modifier.padding(top = 6.dp), maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            if (gridIn > 0f) {
                Column(Modifier.fillMaxWidth().offset(y = gridY + gridH + 56.dp).padding(horizontal = 24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(PixelAssemble.doneTitle(n, s.sender), color = PA.ink.copy(alpha = gridIn), fontSize = 20.sp,
                        fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(PixelAssemble.summary(items), color = PA.mute.copy(alpha = gridIn), fontSize = 13.sp,
                        modifier = Modifier.padding(top = 6.dp), textAlign = TextAlign.Center, maxLines = 2)
                }
                // The grid itself opens what the received card opens; around it, a tap lets the effect go.
                Box(Modifier.offset(x = gridX, y = gridY).size(gridW, gridH)
                    .clickable(remember { MutableInteractionSource() }, null) { ReceiveFx.openReceived(context) })
            }
        }
    }
}

/** Tile [k] of [total] in the done grid; a last row that isn't full sits in the middle. */
private fun gridRect(k: Int, total: Int, x0: Float, y0: Float, tile: Float, gap: Float): Rect {
    val col = k % GRID_COLS
    val row = k / GRID_COLS
    val inRow = min(GRID_COLS, total - row * GRID_COLS)
    val shift = (GRID_COLS - inRow) * (tile + gap) / 2
    return Rect(Offset(x0 + shift + col * (tile + gap), y0 + row * (tile + gap)), Size(tile, tile))
}

private fun lerpF(a: Float, b: Float, t: Float) = a + (b - a) * t
private fun ease(t: Float) = 1f - (1f - t) * (1f - t) * (1f - t)

/** The blue and purple light around a card or tile: a few soft rings, no blur needed (works on every Android version). */
private fun DrawScope.glow(r: Rect, radius: Float, strength: Float) {
    if (strength <= 0f) return
    val rings = 8
    val step = 2.5.dp.toPx()
    for (k in 0 until rings) {
        val spread = (k + 1) * step
        val col = lerp(PA.glowBlue, PA.glowPurple, k / (rings - 1f))
        val fade = 1f - k / rings.toFloat()
        drawRoundRect(col.copy(alpha = strength * 0.13f * fade * fade), Offset(r.left - spread, r.top - spread),
            Size(r.width + 2 * spread, r.height + 2 * spread), CornerRadius(radius + spread), style = Stroke(step * 1.6f))
    }
}

/** A whole picture in a rounded tile with its neon edge and glow; a video gets its ▶. */
private fun DrawScope.drawTile(img: ImageBitmap, r: Rect, radius: Float, alpha: Float, video: Boolean, glowStrength: Float) {
    if (alpha <= 0f || r.width <= 0f) return
    glow(r, radius, alpha * glowStrength)
    val src = PixelAssemble.source(PixelAssemble.Grid(1, 1), 0, 0, img.width, img.height, r.width, r.height)
    val path = tilePath.apply { reset(); addRoundRect(RoundRect(r, CornerRadius(radius))) }
    clipPath(path) {
        drawImage(img, IntOffset(src.left, src.top), IntSize(src.width, src.height),
            IntOffset(r.left.roundToInt(), r.top.roundToInt()), IntSize(r.width.roundToInt(), r.height.roundToInt()), alpha = alpha)
    }
    drawRoundRect(PA.edge.copy(alpha = alpha * 0.95f), r.topLeft, r.size, CornerRadius(radius), style = Stroke((if (r.width > 100.dp.toPx()) 2f else 1.2f).dp.toPx()))
    if (video) playMark(r.center, min(r.width, r.height) * 0.30f, alpha)
}

private fun DrawScope.playMark(center: Offset, d: Float, alpha: Float) {
    drawCircle(Color(0xFF060A24).copy(alpha = 0.45f * alpha), d / 2, center)
    drawCircle(Color.White.copy(alpha = 0.9f * alpha), d / 2, center, style = Stroke(maxOf(1f, d * 0.05f)))
    val t = d * 0.32f
    val p = playPath.apply { reset();
        moveTo(center.x - t * 0.38f, center.y - t * 0.5f); lineTo(center.x + t * 0.55f, center.y); lineTo(center.x - t * 0.38f, center.y + t * 0.5f); close()
    }
    drawPath(p, Color.White.copy(alpha = alpha))
}

/**
 * The card being built: placed pieces fill it from the right, and the next ones fly in from the left, growing,
 * brightening and becoming solid as they near their place. One Canvas, every piece a sub-rect of one bitmap.
 */
private fun DrawScope.drawAssembling(img: ImageBitmap, card: Rect, built: Float, item: Int, alpha: Float, video: Boolean) {
    val grid = PixelAssemble.grid(card.width / density, card.height / density, pieceDp)
    val pw = card.width / grid.cols
    val ph = card.height / grid.rows
    val radius = 22.dp.toPx()
    if (built >= 1f) { drawTile(img, card, radius, alpha, video, 1f); return }

    // How far the placed part reaches to the left, for the glow and the neon edge around it.
    var leftmost = card.right
    for (col in grid.cols - 1 downTo 0) {
        if (PixelAssemble.landing(grid, PixelAssemble.order(grid, col, grid.rows - 1), built) >= 1f) leftmost = card.left + col * pw else break
    }
    val placedOrders = (built * (grid.count + PixelAssemble.window(grid)) - PixelAssemble.window(grid)).toInt()
    // Glow and edge only around whole columns already formed; the rest of the card is not drawn at all.
    val formed = leftmost < card.right
    if (formed) glow(Rect(leftmost, card.top, card.right, card.bottom), radius, alpha)
    val shape = cardPath.apply { reset();
        addRoundRect(RoundRect(card, CornerRadius.Zero, CornerRadius(radius), CornerRadius(radius), CornerRadius.Zero))
    }
    // Pieces already in their place.
    clipPath(shape) {
        for (col in 0 until grid.cols) for (row in 0 until grid.rows) {
            val order = PixelAssemble.order(grid, col, row)
            if (PixelAssemble.landing(grid, order, built) < 1f) continue
            val src = PixelAssemble.source(grid, col, row, img.width, img.height, card.width, card.height)
            val x = card.left + col * pw
            val y = card.top + row * ph
            drawImage(img, IntOffset(src.left, src.top), IntSize(src.width, src.height), IntOffset(x.roundToInt(), y.roundToInt()),
                IntSize((x + pw).roundToInt() - x.roundToInt(), (y + ph).roundToInt() - y.roundToInt()), alpha = alpha)
            // Only pieces that just landed still show a faint seam.
            if (order >= placedOrders - grid.rows) {
                drawRect(PA.edge.copy(alpha = 0.3f * alpha), Offset(x, y), Size(pw, ph), style = Stroke(1.dp.toPx()))
            }
        }
    }
    if (formed) {
        val placed = Rect(leftmost, card.top, card.right, card.bottom)
        drawPath(edgePath.apply { reset(); addRoundRect(RoundRect(placed, CornerRadius.Zero, CornerRadius(radius), CornerRadius(radius), CornerRadius.Zero)) },
            PA.edge.copy(alpha = alpha), style = Stroke(2.dp.toPx()))
    }
    // Pieces on their way in.
    for (col in 0 until grid.cols) for (row in 0 until grid.rows) {
        val order = PixelAssemble.order(grid, col, row)
        val t = PixelAssemble.landing(grid, order, built)
        if (t <= 0f || t >= 1f) continue
        val e = ease(t)
        val seed = order * 31 + item * 977
        val toX = card.left + col * pw
        val toY = card.top + row * ph
        val fromX = card.left * (0.05f + 0.55f * jitter(seed)) - pw
        val fromY = toY + (jitter(seed + 1) - 0.5f) * 170.dp.toPx()
        val scale = 0.45f + 0.55f * e
        val side = pw * scale
        val sideH = ph * scale
        val x = lerpF(fromX, toX, e)
        val y = lerpF(fromY, toY, e)
        val a = alpha * (0.25f + 0.75f * e)
        val col0 = Color(PixelAssemble.glow(order))
        val halo = 3.dp.toPx()
        drawRoundRect(col0.copy(alpha = a * 0.35f), Offset(x - halo, y - halo), Size(side + 2 * halo, sideH + 2 * halo), CornerRadius(4.dp.toPx()))
        val src = PixelAssemble.source(grid, col, row, img.width, img.height, card.width, card.height)
        drawImage(img, IntOffset(src.left, src.top), IntSize(src.width, src.height), IntOffset(x.roundToInt(), y.roundToInt()),
            IntSize(side.roundToInt().coerceAtLeast(1), sideH.roundToInt().coerceAtLeast(1)), alpha = a)
        drawRoundRect(col0.copy(alpha = a), Offset(x, y), Size(side, sideH), CornerRadius(2.dp.toPx()), style = Stroke(1.dp.toPx()))
    }
}
