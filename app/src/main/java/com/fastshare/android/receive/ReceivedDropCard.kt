package com.fastshare.android.receive

import android.content.Context
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.fastshare.android.FileIcon
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/**
 * "Received" over whatever app is open (Penpot board 32, "Received card · A · opens by itself, no permission"):
 * once the liquid bar has shown it is done, it steps aside and this card drops from the top. Open, Share, or tap
 * the card for FastShare; swipe it up or leave it for 6 s and it goes. It shows [ReceiveFx]'s state while that is
 * in [FxMode.CARD]; [ReceiveFx] owns the window and closes it on every way out.
 */
object ReceivedDropCard {
    private const val PREFS = "settings"
    private const val KEY = "receivedCard"

    /** "Show a card when files arrive", on unless turned off. */
    fun enabled(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY, true)

    fun setEnabled(context: Context, on: Boolean) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY, on).apply()
    }

    private class Holder { var window: OverlayWindow? = null }

    /** The card's window, placed above the screen; it slides itself in once shown. Call on the main thread. */
    fun window(context: Context): OverlayWindow {
        val app = context.applicationContext
        val density = app.resources.displayMetrics.density
        val screen = app.resources.displayMetrics.widthPixels
        // As with the Accept card: the window is 4 dp in from each side and the card 6 dp inside it, so the card sits
        // 10 dp from the edges with room for its shadow, and only the card takes touches.
        val width = minOf(screen - (8 * density).roundToInt(), (520 * density).roundToInt())
        val top = maxOf((46 * density).roundToInt(), statusBarHeight(app) + (8 * density).roundToInt())
        val reduce = ReceiveFx.reduceMotion(app)
        val holder = Holder()
        return OverlayWindow(app, OverlayWindow.drop(width, -(360 * density).roundToInt()), arriveAt = top) { Host(holder, top, reduce) }
            .also { holder.window = it }
    }

    private fun statusBarHeight(context: Context): Int {
        val id = context.resources.getIdentifier("status_bar_height", "dimen", "android")
        return if (id > 0) context.resources.getDimensionPixelSize(id) else 0
    }

    @Composable
    private fun Host(holder: Holder, top: Int, reduce: Boolean) {
        val s by ReceiveFx.state.collectAsState()
        val showing = s.visible && s.mode == FxMode.CARD
        val density = LocalDensity.current
        val y = remember { Animatable(-(360 * density.density)) }
        var height by remember { mutableIntStateOf(0) }
        val drag = remember { Animatable(0f) }
        val scope = rememberCoroutineScope()

        // The window itself moves, so the card slides in from above the screen; the app below never stops. If the frames
        // stop on the way, the window's own safety check (DropArrival) lands it.
        LaunchedEffect(Unit) { snapshotFlow { y.value }.collect { holder.window?.moveTo(it.roundToInt()) } }
        LaunchedEffect(height > 0, showing) {
            if (!showing) {
                // Leaving: [ReceiveFx.dismiss] closes the window once this has played. If the safety check put it at its
                // place (its slide never ran), it leaves from there.
                holder.window?.let { if (it.pinned) y.snapTo(top.toFloat()); it.release() }
                if (!reduce && height > 0) y.animateTo(-(height + top).toFloat(), tween(220, easing = FastOutLinearInEasing))
                else y.snapTo(-(height + top).toFloat())
            } else if (height > 0) {
                y.snapTo(-height.toFloat())
                holder.window?.slideStarted()
                if (reduce) y.snapTo(top.toFloat())
                else y.animateTo(top.toFloat(), spring(dampingRatio = DropArrival.DAMPING, stiffness = DropArrival.STIFFNESS))
            }
        }

        if (s.files.isEmpty()) return
        Box(
            Modifier
                .padding(start = 6.dp, end = 6.dp, bottom = 14.dp)
                .onSizeChanged { if (height == 0) height = it.height }
                .graphicsLayer {
                    translationY = drag.value
                    alpha = (1f + drag.value / (220 * density.density)).coerceIn(0f, 1f)
                }
                // Swipe up: away. The content moves, not the window, so the finger stays put. Held, it doesn't time out.
                .pointerInput(Unit) {
                    detectVerticalDragGestures(
                        onDragStart = { ReceiveFx.holdOpen() },
                        onDragEnd = {
                            scope.launch {
                                if (drag.value < -48 * density.density) ReceiveFx.dismiss()
                                else { drag.animateTo(0f, spring(dampingRatio = 0.8f, stiffness = 500f)); ReceiveFx.cardIdle() }
                            }
                        },
                        onDragCancel = { scope.launch { drag.animateTo(0f); ReceiveFx.cardIdle() } },
                    ) { change, dy ->
                        change.consume()
                        scope.launch { drag.snapTo((drag.value + dy).coerceAtMost(0f)) }
                    }
                },
        ) {
            Card(s)
        }
    }

    @Composable
    internal fun Card(s: FxState) {
        val context = LocalContext.current
        val shape = RoundedCornerShape(30.dp)
        val first = s.files.first()
        val picture = s.picture(first.name)
        Column(
            Modifier
                .fillMaxWidth()
                .shadow(22.dp, shape, ambientColor = Color.Black, spotColor = Color.Black)
                .clip(shape)
                .background(CARD)
                .border(1.dp, GREEN.copy(alpha = 0.55f), shape)
                .clickable(role = Role.Button, onClickLabel = "Open FastShare") { ReceiveFx.openApp(context) }
                .padding(16.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (picture != null) {
                    com.fastshare.android.FilePicture(picture, video = first.kind == FileKind.VIDEO, radius = 18.dp,
                        modifier = Modifier.size(84.dp), badge = com.fastshare.android.playBadgeSize(84.dp), background = Color.White.copy(alpha = 0.08f))
                } else Box(
                    Modifier.size(84.dp).clip(RoundedCornerShape(18.dp)).background(Color.White.copy(alpha = 0.08f)),
                    contentAlignment = Alignment.Center,
                ) {
                    FileIcon(first.name, s.fromFolder, Modifier.size(56.dp))
                }
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    BasicText(ReceivedSurface.title(s.files.map { it.name }), maxLines = 2, overflow = TextOverflow.Ellipsis,
                        style = TextStyle(color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.Bold))
                    Spacer(Modifier.height(3.dp))
                    BasicText(ReceivedSurface.fromLine(s.sender, s.total), maxLines = 1, overflow = TextOverflow.Ellipsis,
                        style = TextStyle(color = Color.White.copy(alpha = 0.7f), fontSize = 13.sp))
                    Spacer(Modifier.height(6.dp))
                    BasicText(ReceivedSurface.savedLine(s.savedToGallery), maxLines = 1, overflow = TextOverflow.Ellipsis,
                        style = TextStyle(color = GREEN, fontSize = 13.sp, fontWeight = FontWeight.SemiBold))
                }
            }
            Spacer(Modifier.height(16.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Button("Open", Color.White, CARD, Modifier.weight(1f)) { ReceiveFx.openReceived(context) }
                Button("Share", Color.White.copy(alpha = 0.12f), Color.White, Modifier.weight(1f)) { ReceiveFx.share(context) }
            }
        }
    }

    @Composable
    private fun Button(label: String, fill: Color, text: Color, modifier: Modifier, onClick: () -> Unit) {
        val shape = RoundedCornerShape(50)
        Box(
            modifier.height(46.dp).clip(shape).background(fill)
                .then(if (fill.alpha < 1f) Modifier.border(1.dp, Color.White.copy(alpha = 0.1f), shape) else Modifier)
                .clickable(role = Role.Button) { onClick() },
            contentAlignment = Alignment.Center,
        ) {
            BasicText(label, style = TextStyle(color = text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold))
        }
    }

    private val CARD = Color(0xFF16181F)
    private val GREEN = Color(0xFF45D38A)
}
