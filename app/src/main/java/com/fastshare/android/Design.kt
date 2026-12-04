package com.fastshare.android

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.layout.layout
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.fastshare.android.network.ReceiveChoice

/**
 * The shared shapes of the app's glass screens, so a new card is built from the same few sizes as the old ones: big cards, rows inside
 * them, pill buttons, small chips. (Older screens still use a few other radii; new and reworked screens use these.)
 */
object FsShape {
    val Card = RoundedCornerShape(28.dp)
    val Row = RoundedCornerShape(20.dp)
    val Pill = RoundedCornerShape(24.dp)
    val Chip = RoundedCornerShape(16.dp)

    /** Fully round ends, whatever the height: buttons, small chips and status pills. */
    val Round = RoundedCornerShape(50)
}

private val Ink = Color(0xFF0E1014)

/** The app's main action: a white pill with dark text, like "Pull to phone" and "Choose files". */
@Composable
fun FsPillButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, height: Dp = 48.dp) {
    Button(
        onClick = onClick, modifier = modifier.heightIn(min = height), shape = FsShape.Pill,
        colors = ButtonDefaults.buttonColors(containerColor = Color.White, contentColor = Ink),
    ) { Text(text, fontWeight = FontWeight.Bold, fontSize = 14.sp) }
}

/** A tick, drawn: the same weight and shape everywhere, and not at the mercy of which font the phone has. */
@Composable
fun CheckGlyph(modifier: Modifier = Modifier, color: Color = Ink, size: Dp = 16.dp) {
    Canvas(modifier.size(size)) {
        val stroke = Stroke(width = size.toPx() * 0.16f, cap = StrokeCap.Round)
        drawLine(color, Offset(this.size.width * 0.18f, this.size.height * 0.54f), Offset(this.size.width * 0.42f, this.size.height * 0.76f), stroke.width, StrokeCap.Round)
        drawLine(color, Offset(this.size.width * 0.42f, this.size.height * 0.76f), Offset(this.size.width * 0.82f, this.size.height * 0.26f), stroke.width, StrokeCap.Round)
    }
}

/** A closed padlock, drawn. */
@Composable
fun LockGlyph(modifier: Modifier = Modifier, color: Color = Color.White, size: Dp = 20.dp) {
    Canvas(modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        val line = w * 0.11f
        drawArc(color, 180f, 180f, false, topLeft = Offset(w * 0.27f, h * 0.10f), size = Size(w * 0.46f, h * 0.46f), style = Stroke(line, cap = StrokeCap.Round))
        drawRoundRect(color, Offset(w * 0.18f, h * 0.42f), Size(w * 0.64f, h * 0.46f), CornerRadius(w * 0.1f))
    }
}

/** A small arrow for "opens" and "closes"; [rotation] 0 points right, 90 points down, -90 points up. */
@Composable
fun ChevronGlyph(modifier: Modifier = Modifier, color: Color = Color.White, size: Dp = 16.dp, rotation: Float = 0f) {
    Canvas(modifier.size(size).graphicsLayer { rotationZ = rotation }) {
        val w = this.size.width
        val h = this.size.height
        val line = w * 0.14f
        drawLine(color, Offset(w * 0.36f, h * 0.2f), Offset(w * 0.68f, h * 0.5f), line, StrokeCap.Round)
        drawLine(color, Offset(w * 0.68f, h * 0.5f), Offset(w * 0.36f, h * 0.8f), line, StrokeCap.Round)
    }
}

/**
 * One line of text that shrinks (down to [minSize]) rather than be cut when its space is too small: the app name and tab
 * labels in a tiny window with large text. Where it fits, it is drawn at [size] like any other text.
 */
@Composable
fun FitText(text: String, size: androidx.compose.ui.unit.TextUnit, modifier: Modifier = Modifier, color: Color = Color.Unspecified,
            weight: FontWeight? = null, minSize: androidx.compose.ui.unit.TextUnit = 8.sp) {
    // Starts again from [size] whenever the space changes, so it grows back when the window gets wider.
    var room by androidx.compose.runtime.remember { androidx.compose.runtime.mutableIntStateOf(-1) }
    var shown by androidx.compose.runtime.remember(text, size, room) { androidx.compose.runtime.mutableStateOf(size) }
    var ready by androidx.compose.runtime.remember(text, size, room) { androidx.compose.runtime.mutableStateOf(false) }
    Text(
        text,
        modifier.layout { measurable, constraints ->
            if (constraints.maxWidth != room) room = constraints.maxWidth
            val placeable = measurable.measure(constraints)
            layout(placeable.width, placeable.height) { placeable.place(0, 0) }
        }.drawWithContent { if (ready) drawContent() },
        color = color, fontSize = shown, fontWeight = weight,
        maxLines = 1, softWrap = false,
        onTextLayout = { layout ->
            if (layout.didOverflowWidth && shown.value > minSize.value) shown = (shown.value * 0.9f).coerceAtLeast(minSize.value).sp
            else ready = true
        },
    )
}

/** The small picture on a status chip: who can send to this phone right now, or what needs doing. */
enum class ChipIcon { Anyone, MyDevices, Timer, Warning }

/** The amber of "something needs doing". */
val ChipAmber = Color(0xFFF5A524)

/** Which picture the receive chip wears: the stopwatch while a window is open, else waves for always open, else the lock. */
fun chipIconFor(windowOpen: Boolean, choice: ReceiveChoice): ChipIcon = when {
    windowOpen -> ChipIcon.Timer
    choice == ReceiveChoice.Always -> ChipIcon.Anyone
    else -> ChipIcon.MyDevices
}

/** White icons are drawn a little soft (90%); a colour such as the amber is drawn as given. */
fun chipGlyphColor(tint: Color): Color = if (tint == Color.White) tint.copy(alpha = 0.9f) else tint

/**
 * A status chip from the style guide: a small line icon and a short label in a soft pill. White means all is well, amber means something
 * needs doing. Tapping it (when [onClick] is given) opens the details under the card it sits in.
 */
@Composable
fun FsChip(label: String, icon: ChipIcon, modifier: Modifier = Modifier, tint: Color = Color.White, onClick: (() -> Unit)? = null) {
    // Fully round ends at any height: a fixed 14 dp radius left flat sides once larger text made the chip taller.
    val shape = FsShape.Round
    val tap = if (onClick != null) Modifier.clickable(role = Role.Button, onClickLabel = label, onClick = onClick) else Modifier
    Row(
        modifier.clip(shape).background(Color(0x1AFFFFFF)).border(1.dp, Color(0x38FFFFFF), shape).then(tap)
            .padding(horizontal = 11.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp),
    ) {
        ChipGlyph(icon, chipGlyphColor(tint))
        // One line always: a chip too long for its row wraps to the next row (FlowRow); only one wider than the whole row ends in "…".
        Text(label, fontSize = 12.5.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
    }
}

/** One of the four chip icons, drawn as thin round-capped lines like the other glyphs. */
@Composable
private fun ChipGlyph(icon: ChipIcon, color: Color, size: Dp = 14.dp) {
    Canvas(Modifier.size(size)) {
        val w = this.size.width
        val line = w * 0.11f
        val stroke = Stroke(line, cap = StrokeCap.Round, join = StrokeJoin.Round)
        fun at(x: Float, y: Float) = Offset(w * x, w * y)
        when (icon) {
            ChipIcon.Anyone -> {
                // A dot with two waves going out each side.
                drawCircle(color, line * 0.9f, at(0.5f, 0.5f))
                for (r in listOf(0.26f, 0.44f)) {
                    val box = Size(w * r * 2, w * r * 2)
                    val topLeft = at(0.5f - r, 0.5f - r)
                    drawArc(color, -45f, 90f, false, topLeft, box, style = stroke)
                    drawArc(color, 135f, 90f, false, topLeft, box, style = stroke)
                }
            }
            ChipIcon.MyDevices -> {
                // A padlock: an open ring on top of an outlined body.
                drawArc(color, 180f, 180f, false, at(0.3f, 0.1f), Size(w * 0.4f, w * 0.4f), style = stroke)
                drawLine(color, at(0.3f, 0.3f), at(0.3f, 0.45f), line, StrokeCap.Round)
                drawLine(color, at(0.7f, 0.3f), at(0.7f, 0.45f), line, StrokeCap.Round)
                drawRoundRect(color, at(0.17f, 0.44f), Size(w * 0.66f, w * 0.46f), CornerRadius(w * 0.1f), style = stroke)
            }
            ChipIcon.Timer -> {
                // A stopwatch: a ring, a button on top and one hand.
                drawCircle(color, w * 0.33f, at(0.5f, 0.58f), style = stroke)
                drawLine(color, at(0.5f, 0.08f), at(0.5f, 0.25f), line, StrokeCap.Round)
                drawLine(color, at(0.38f, 0.08f), at(0.62f, 0.08f), line, StrokeCap.Round)
                drawLine(color, at(0.5f, 0.58f), at(0.64f, 0.45f), line, StrokeCap.Round)
            }
            ChipIcon.Warning -> {
                // A rounded triangle with an exclamation mark.
                val tri = Path().apply {
                    moveTo(w * 0.5f, w * 0.12f)
                    lineTo(w * 0.92f, w * 0.84f)
                    lineTo(w * 0.08f, w * 0.84f)
                    close()
                }
                drawPath(tri, color, style = stroke)
                drawLine(color, at(0.5f, 0.4f), at(0.5f, 0.6f), line, StrokeCap.Round)
                drawCircle(color, line * 0.6f, at(0.5f, 0.72f))
            }
        }
    }
}

/** A circular arrow, drawn: turn the picture [clockwise] or not. The same stroke weight as the other icons. */
@Composable
fun RotateGlyph(clockwise: Boolean, modifier: Modifier = Modifier, color: Color = Color.White, size: Dp = 18.dp) {
    Canvas(modifier.size(size).graphicsLayer { scaleX = if (clockwise) 1f else -1f }) {
        val w = this.size.width
        val line = w * 0.12f
        val center = Offset(w / 2f, w / 2f)
        val radius = w * 0.32f
        drawArc(color, 30f, 280f, false, topLeft = Offset(center.x - radius, center.y - radius), size = Size(radius * 2, radius * 2),
            style = Stroke(line, cap = StrokeCap.Round))
        // The arrow head at the end of the arc, pointing the way the arc is going.
        val end = Math.toRadians(310.0)
        val tip = Offset(center.x + radius * Math.cos(end).toFloat(), center.y + radius * Math.sin(end).toFloat())
        val along = Offset((-Math.sin(end)).toFloat(), Math.cos(end).toFloat())
        fun back(deg: Double): Offset {
            val a = Math.toRadians(deg)
            val x = (-along.x * Math.cos(a) + along.y * Math.sin(a)).toFloat()
            val y = (-along.x * Math.sin(a) - along.y * Math.cos(a)).toFloat()
            return Offset(tip.x + x * w * 0.26f, tip.y + y * w * 0.26f)
        }
        drawLine(color, tip, back(38.0), line, StrokeCap.Round)
        drawLine(color, tip, back(-38.0), line, StrokeCap.Round)
    }
}

/** Helper text on glass: soft white, readable on the warm sunset part of the backdrop where the old blue-grey faded away. */
val FsSoftText = Color(0xD9FFFFFF)

/**
 * Glass for panels that carry a lot of text. The app's frosted glass plus a light dark veil, so small text stays readable wherever
 * the wallpaper behind it is bright.
 */
fun Modifier.fsPanel(shape: Shape = FsShape.Card): Modifier = glass(shape).background(Color(0x40000000), shape)
