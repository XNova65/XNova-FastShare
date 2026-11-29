package com.fastshare.android

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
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
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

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
 * A status chip from the style guide: a coloured dot and a short label in a soft pill. Green means all is well, amber means something
 * needs doing. Tapping it (when [onClick] is given) opens the details under the card it sits in.
 */
@Composable
fun FsChip(label: String, dot: Color, modifier: Modifier = Modifier, onClick: (() -> Unit)? = null) {
    val shape = RoundedCornerShape(14.dp)
    val tap = if (onClick != null) Modifier.clickable(role = Role.Button, onClickLabel = label, onClick = onClick) else Modifier
    Row(
        modifier.clip(shape).background(Color(0x1AFFFFFF)).border(1.dp, Color(0x38FFFFFF), shape).then(tap)
            .padding(horizontal = 11.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp),
    ) {
        Box(Modifier.size(7.dp).clip(CircleShape).background(dot))
        Text(label, fontSize = 12.5.sp, fontWeight = FontWeight.Medium)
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
