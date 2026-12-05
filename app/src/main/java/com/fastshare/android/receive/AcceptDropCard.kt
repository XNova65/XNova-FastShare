package com.fastshare.android.receive

import android.content.Context
import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.annotation.VisibleForTesting
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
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
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.fastshare.android.AppLog
import com.fastshare.android.FileIcon
import com.fastshare.android.IncomingPrompt
import com.fastshare.android.OfferPictures
import com.fastshare.android.model.IncomingOffer
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/**
 * "Someone wants to send" over whatever app is open (Penpot board 30, "Accept over apps · C · drops from the top"):
 * a dark card drops from the top, the app below keeps working, and Decline or Accept answers it. Swiping it up
 * leaves the question in the notification. It goes away when the offer is answered anywhere or times out.
 */
object AcceptDropCard {
    /** What the card does when tapped; called on the main thread. */
    class Answers(val accept: () -> Unit, val decline: () -> Unit, val block: () -> Unit)

    private class Shown {
        val leaving = MutableStateFlow(false)
        var holder: OverlayWindow? = null
    }

    private val main = Handler(Looper.getMainLooper())
    private var current: Shown? = null

    /** Tests only: the slide in never moves, as when the frames that drive it stop, so only the safety check can land it. */
    @VisibleForTesting internal var stallSlideInForTest = false

    /**
     * Puts the card up over the app in front. Call off the main thread (the first preview is decoded here).
     * [deadline] is when the offer times out, on the [SystemClock.elapsedRealtime] clock. [onResult] runs on the
     * main thread with whether the card is really on screen.
     */
    fun show(context: Context, offer: IncomingOffer, deadline: Long, totalMillis: Long, answers: Answers, onResult: (Boolean) -> Unit) {
        val app = context.applicationContext
        // The picture and the name of the file it shows stay together (the first preview may not decode).
        val picture = OfferPictures.first(offer.previews)
        main.post {
            closeNow()
            val density = app.resources.displayMetrics.density
            val screen = app.resources.displayMetrics.widthPixels
            // The window spans the screen and the card sits 10 dp inside it (10 dp above, 18 dp below), so the card is 10 dp from the edges
            // with room left for its shadow.
            val width = minOf(screen, (532 * density).roundToInt())
            val top = maxOf((36 * density).roundToInt(), statusBarHeight(app) - (2 * density).roundToInt())
            val hidden = -(320 * density).roundToInt()
            val reduce = ReceiveFx.reduceMotion(app)
            val shown = Shown()
            val window = OverlayWindow(app, OverlayWindow.drop(width, hidden), arriveAt = top) {
                DropHost(shown, offer, picture, deadline, totalMillis, top, reduce, answers)
            }
            shown.holder = window
            val up = window.show()
            AppLog.i("Accept card: ${if (up) "dropped from the top" else "could not be shown"}")
            if (up) {
                current = shown
                FxHaptics.incoming(app)
            }
            onResult(up)
        }
    }

    /** Slides the card away, if it is up. Safe from any thread. */
    fun dismiss() = main.post {
        val shown = current ?: return@post
        // Not brought in by the safety check while it is on its way out.
        shown.holder?.cancelArrival()
        shown.leaving.value = true
        // In case the slide never runs (the window stopped drawing), close it anyway.
        main.postDelayed({ gone(shown) }, 700)
    }

    private fun gone(shown: Shown) {
        shown.holder?.close()
        shown.holder = null
        if (current === shown) current = null
    }

    private fun closeNow() {
        current?.let(::gone)
    }

    private fun statusBarHeight(context: Context): Int {
        val id = context.resources.getIdentifier("status_bar_height", "dimen", "android")
        return if (id > 0) context.resources.getDimensionPixelSize(id) else 0
    }

    @Composable
    private fun DropHost(
        shown: Shown, offer: IncomingOffer, picture: Pair<String, Bitmap>?, deadline: Long, totalMillis: Long,
        top: Int, reduce: Boolean, answers: Answers,
    ) {
        val density = LocalDensity.current
        val y = remember { Animatable(-(320 * density.density)) }
        var height by remember { mutableIntStateOf(0) }
        val leaving by shown.leaving.collectAsState()
        val drag = remember { Animatable(0f) }
        val scope = rememberCoroutineScope()

        // The window itself moves, so the card slides in from above the screen; the app below never stops. If the frames
        // stop on the way, the window's own safety check (DropArrival) lands it.
        LaunchedEffect(Unit) { snapshotFlow { y.value }.collect { shown.holder?.moveTo(it.roundToInt()) } }
        LaunchedEffect(height > 0, leaving) {
            if (leaving) {
                // Put at its place by the safety check (its slide never ran): leave from there, not from where the slide stopped.
                shown.holder?.let { if (it.pinned) y.snapTo(top.toFloat()); it.release() }
                if (!reduce && height > 0) y.animateTo(-(height + top).toFloat(), tween(220, easing = FastOutLinearInEasing))
                gone(shown)
            } else if (height > 0) {
                y.snapTo(-height.toFloat())
                shown.holder?.slideStarted()
                if (stallSlideInForTest) return@LaunchedEffect
                if (reduce) y.snapTo(top.toFloat())
                else y.animateTo(top.toFloat(), spring(dampingRatio = DropArrival.DAMPING, stiffness = DropArrival.STIFFNESS))
            }
        }

        // One answer per card: a second tap while it slides away does nothing.
        var answered by remember { mutableStateOf(false) }
        fun answer(action: () -> Unit) {
            if (answered) return
            answered = true
            action()
            dismiss()
        }

        Box(
            Modifier
                .padding(start = 10.dp, end = 10.dp, top = 10.dp, bottom = 18.dp)
                .onSizeChanged { if (height == 0) height = it.height }
                .graphicsLayer {
                    translationY = drag.value
                    alpha = (1f + drag.value / (220 * density.density)).coerceIn(0f, 1f)
                }
                // Swipe up: away to the notification, unanswered. The content moves, not the window, so the finger stays put.
                .pointerInput(Unit) {
                    detectVerticalDragGestures(
                        onDragEnd = {
                            scope.launch {
                                if (drag.value < -48 * density.density) dismiss()
                                else drag.animateTo(0f, spring(dampingRatio = 0.8f, stiffness = 500f))
                            }
                        },
                        onDragCancel = { scope.launch { drag.animateTo(0f) } },
                    ) { change, dy ->
                        change.consume()
                        scope.launch { drag.snapTo((drag.value + dy).coerceAtMost(0f)) }
                    }
                },
        ) {
            Card(offer, picture, deadline, totalMillis, enabled = !answered,
                onDecline = { answer(answers.decline) }, onAccept = { answer(answers.accept) }, onBlock = { answer(answers.block) })
        }
    }

    @Composable
    internal fun Card(
        offer: IncomingOffer, picture: Pair<String, Bitmap>?, deadline: Long, totalMillis: Long, enabled: Boolean = true,
        onDecline: () -> Unit, onAccept: () -> Unit, onBlock: () -> Unit,
    ) {
        val shape = RoundedCornerShape(34.dp)
        val first = offer.files.firstOrNull()
        val badge = remember(offer) { AcceptSurface.riskyBadge(offer.files.map { it.name }) }
        val block = remember(offer) { AcceptSurface.blockLine(offer) }
        val image = remember(picture) { picture?.second?.asImageBitmap() }
        Column(
            Modifier
                .fillMaxWidth()
                .shadow(10.dp, shape, ambientColor = Color.Black, spotColor = Color.Black)
                .clip(shape)
                .background(CARD)
                .border(1.dp, Color.White.copy(alpha = 0.06f), shape)
                .padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = if (block != null) 12.dp else 16.dp),
        ) {
            Row(verticalAlignment = Alignment.Top) {
                if (image != null) {
                    // A video's frame carries the play badge: decided by the file this picture was decoded from.
                    val video = remember(offer, picture) { picture != null && AcceptSurface.picturedIsVideo(offer, picture.first) }
                    com.fastshare.android.FilePicture(image, video = video, radius = 16.dp, modifier = Modifier.size(64.dp),
                        badge = com.fastshare.android.playBadgeSize(64.dp), background = Color.White.copy(alpha = 0.08f))
                } else Box(
                    Modifier.size(64.dp).clip(RoundedCornerShape(16.dp)).background(Color.White.copy(alpha = 0.08f)),
                    contentAlignment = Alignment.Center,
                ) {
                    FileIcon(first?.name.orEmpty(), IncomingPrompt.isFolder(offer), Modifier.size(44.dp))
                }
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f).padding(top = 4.dp)) {
                    BasicText(offer.senderName, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        style = TextStyle(color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.Bold))
                    Spacer(Modifier.height(3.dp))
                    BasicText(AcceptSurface.shareLine(offer), maxLines = 2, overflow = TextOverflow.Ellipsis,
                        style = TextStyle(color = Color.White.copy(alpha = 0.7f), fontSize = 13.sp))
                    if (badge != null) {
                        Spacer(Modifier.height(8.dp))
                        BasicText(badge,
                            modifier = Modifier.clip(RoundedCornerShape(50)).background(AMBER.copy(alpha = 0.16f))
                                .padding(horizontal = 10.dp, vertical = 4.dp),
                            style = TextStyle(color = AMBER, fontSize = 12.sp, fontWeight = FontWeight.SemiBold))
                    }
                }
                Spacer(Modifier.width(10.dp))
                Countdown(deadline, totalMillis)
            }
            Spacer(Modifier.height(16.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Button("Decline", Color.White.copy(alpha = 0.12f), Color.White, Modifier.weight(1f), enabled, onDecline)
                Button("Accept", Color.White, CARD, Modifier.weight(1f), enabled, onAccept)
            }
            if (block != null) {
                BasicText(block,
                    modifier = Modifier.fillMaxWidth().padding(top = 12.dp).clip(RoundedCornerShape(12.dp))
                        .clickable(enabled = enabled, role = Role.Button, onClickLabel = "Decline and block") { onBlock() }
                        .padding(vertical = 4.dp),
                    style = TextStyle(color = Color.White.copy(alpha = 0.5f), fontSize = 13.sp, textAlign = TextAlign.Center))
            }
        }
    }

    @Composable
    private fun Button(label: String, fill: Color, text: Color, modifier: Modifier, enabled: Boolean, onClick: () -> Unit) {
        val shape = RoundedCornerShape(50)
        Box(
            modifier.height(46.dp).clip(shape).background(fill)
                .then(if (fill.alpha < 1f) Modifier.border(1.dp, Color.White.copy(alpha = 0.1f), shape) else Modifier)
                .clickable(enabled = enabled, role = Role.Button) { onClick() },
            contentAlignment = Alignment.Center,
        ) {
            BasicText(label, style = TextStyle(color = text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold))
        }
    }

    /** A small ring that empties as the time to answer runs out, with the seconds left inside. */
    @Composable
    private fun Countdown(deadline: Long, totalMillis: Long) {
        var now by remember { mutableLongStateOf(SystemClock.elapsedRealtime()) }
        LaunchedEffect(deadline) {
            while (true) {
                now = SystemClock.elapsedRealtime()
                if (now >= deadline) break
                kotlinx.coroutines.delay(250)
            }
        }
        val left = deadline - now
        val text = AcceptSurface.countdown(left)
        Box(Modifier.size(34.dp).semantics { contentDescription = "$text seconds left to answer" }, contentAlignment = Alignment.Center) {
            Canvas(Modifier.size(34.dp)) {
                val stroke = 3.dp.toPx()
                val inset = stroke / 2
                val arc = Size(size.width - stroke, size.height - stroke)
                drawArc(Color.White.copy(alpha = 0.14f), 0f, 360f, false, Offset(inset, inset), arc, style = Stroke(stroke))
                drawArc(VIOLET, -90f, 360f * AcceptSurface.fractionLeft(left, totalMillis), false, Offset(inset, inset), arc,
                    style = Stroke(stroke, cap = StrokeCap.Round))
            }
            BasicText(text, style = TextStyle(color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.SemiBold))
        }
    }

    private val CARD = Color(0xFF16181F)
    private val VIOLET = Color(0xFFB9A7FF)
    private val AMBER = Color(0xFFFFB648)
}
