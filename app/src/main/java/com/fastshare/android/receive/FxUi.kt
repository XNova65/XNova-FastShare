package com.fastshare.android.receive

import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.draw.drawBehind

import com.fastshare.android.AppLog

import android.content.Context
import android.os.Build
import android.view.RoundedCorner
import android.view.WindowManager
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.key
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.scale
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import com.fastshare.android.R
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.util.Locale
import kotlin.math.abs
import kotlin.math.sin

/* Quiet, warm neutrals. The only colour on screen comes from the file that is arriving. */
private object V {
    val bg = Color(0xFF0E0E0F)
    val surf = Color(0xFF18181A)
    val surf2 = Color(0xFF202023)
    val line = Color(0xFF2A2A2D)
    val ink = Color(0xFFEDEBE6)
    val mute = Color(0xFF8E8B85)
    val faint = Color(0xFF5C5A56)
    val paper = Color(0xFFF4F3EF)
    val paperInk = Color(0xFF2B2B2E)
    val danger = Color(0xFFC9453E)
    val ok = Color(0xFF45D38A)
    // Bricolage Grotesque for headlines and the speed, Instrument Sans for text, Geist Mono for figures.
    val display = variable(R.font.bricolage_grotesque, 400, 500, 600, 700)
    val text = variable(R.font.instrument_sans, 400, 500, 600, 700)
    val mono = variable(R.font.geist_mono, 400, 500, 600)
}

@OptIn(ExperimentalTextApi::class)
private fun variable(res: Int, vararg weights: Int) = FontFamily(weights.map { w ->
    Font(res, FontWeight(w), variationSettings = FontVariation.Settings(FontVariation.weight(w)))
})

@Composable
private fun T(text: String, size: TextUnit, modifier: Modifier = Modifier, color: Color = V.ink, weight: FontWeight = FontWeight.Normal,
              family: FontFamily = V.text, spacing: TextUnit = TextUnit.Unspecified, lines: Int = 1, align: TextAlign? = null,
              lineHeight: TextUnit = TextUnit.Unspecified) {
    Text(text, modifier, color = color, fontSize = size, fontWeight = weight, fontFamily = family, letterSpacing = spacing, maxLines = lines,
        overflow = TextOverflow.Ellipsis, textAlign = align, lineHeight = lineHeight)
}

private fun bytes(value: Long) = Content.bytesShort(value)
private fun speed(value: Long) = if (value <= 0) "0.0" else String.format(Locale.US, "%.1f", value / 1e6)

private fun FxState.countLabel(): String =
    if (files.size == 1) files.first().name else "${files.size} ${FileKind.plural(batchKind, files.size)}"

private fun FxState.summary() = "${files.size} ${FileKind.plural(batchKind, files.size)}, ${bytes(total)}"

private fun primaryLabel(s: FxState) = if (s.savedToGallery) (if (s.files.size > 1) "Open in Gallery" else "Gallery") else when (s.batchKind) {
    FileKind.PHOTO -> if (s.files.size > 1) "Open in Gallery" else "Open"
    FileKind.VIDEO, FileKind.MUSIC -> "Play"
    FileKind.APP -> "Install"
    FileKind.FOLDER -> "Open folder"
    else -> "Open"
}

/* ------------------------------------------------------------ the developing scan line */

/** The part of a preview that hasn't arrived yet: softened under a veil, with a fine scan line in the file's colour. */
private fun Modifier.developing(fraction: Float, tone: Color, active: Boolean, glow: Float = 0.55f) = drawWithContent {
    drawContent()
    if (!active || fraction >= 0.999f) return@drawWithContent
    val cut = size.height * fraction.coerceIn(0.03f, 1f)
    drawRect(Brush.verticalGradient(listOf(V.bg.copy(alpha = 0.18f), V.bg.copy(alpha = 0.68f)), startY = cut, endY = size.height),
        Offset(0f, cut), Size(size.width, size.height - cut))
    val band = 18.dp.toPx()
    drawRect(Brush.verticalGradient(listOf(Color.Transparent, tone.copy(alpha = glow), Color.Transparent), startY = cut - band, endY = cut + band),
        Offset(0f, cut - band), Size(size.width, band * 2))
    drawRect(V.ink, Offset(0f, cut - 0.75.dp.toPx()), Size(size.width, 1.5.dp.toPx()), alpha = 0.95f)
}

/** How far the current file has developed, gliding between updates; and the scan light's slow breath. */
@Composable
private fun sweepOf(s: FxState): Pair<Float, Float> {
    val sweep by animateFloatAsState(s.fileFraction, tween(1000, easing = FastOutSlowInEasing), label = "sweep")
    val breath by rememberInfiniteTransition(label = "breath").animateFloat(0.38f, 0.78f,
        infiniteRepeatable(tween(1400, easing = FastOutSlowInEasing), RepeatMode.Reverse), label = "glow")
    return sweep to breath
}

/** Light from the file, pooled behind the preview. */
@Composable
private fun FileLight(tone: Color, modifier: Modifier = Modifier) {
    val color by animateColorAsState(tone, tween(600), label = "tone")
    Box(modifier.background(Brush.radialGradient(listOf(color.copy(alpha = 0.30f), color.copy(alpha = 0.08f), Color.Transparent))))
}

private fun Modifier.tinted(tone: Color, shape: Shape, elevation: Dp = 26.dp) =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) shadow(elevation, shape, clip = false, ambientColor = tone, spotColor = tone) else this

@Composable
private fun TextAction(label: String, color: Color = V.ink, onClick: () -> Unit) {
    val press = remember { MutableInteractionSource() }
    val pressed by press.collectIsPressedAsState()
    T(label, 17.sp, Modifier.alpha(if (pressed) 0.55f else 1f).clickable(press, null, onClick = onClick).padding(vertical = 10.dp, horizontal = 4.dp),
        color = color, weight = FontWeight.Medium)
}

@Composable
private fun SolidAction(label: String, modifier: Modifier = Modifier, height: Dp = 56.dp, radius: Dp = 18.dp, size: TextUnit = 17.sp, onClick: () -> Unit) {
    val press = remember { MutableInteractionSource() }
    val pressed by press.collectIsPressedAsState()
    val scale by animateFloatAsState(if (pressed) 0.97f else 1f, spring(stiffness = Spring.StiffnessMedium), label = "press")
    Box(modifier.height(height).scale(scale).clip(RoundedCornerShape(radius)).background(V.ink).clickable(press, null, onClick = onClick),
        contentAlignment = Alignment.Center) {
        T(label, size, color = Color(0xFF151516), weight = FontWeight.SemiBold)
    }
}

/* ------------------------------------------------------------ previews of real content */

/** Whatever the file actually is: the photo, the document's words, the sheet's cells, the zip's list. */
@Composable
fun FilePreviewView(file: FxFile, s: FxState, modifier: Modifier, compact: Boolean = false) {
    val content = s.content[file.name]
    val live = if (file == s.current && file.kind == FileKind.PHOTO) s.live else null
    Box(modifier.background(V.surf2)) {
        when {
            content is FilePreview.Picture -> Picture(content.image, file.kind == FileKind.VIDEO, compact)
            live != null -> Picture(live, false, compact)
            compact && content is FilePreview.Song && content.art != null -> Picture(content.art, false, true)
            compact && content is FilePreview.App && content.icon != null -> Picture(content.icon, false, true)
            compact -> Monogram(file)
            content is FilePreview.Song -> Song(content, s.tone)
            content is FilePreview.Document -> Document(content)
            content is FilePreview.Sheet -> SheetView(content)
            content is FilePreview.Slide -> SlideView(content, s.tone)
            content is FilePreview.Archive -> ArchiveView(content, s.tone)
            content is FilePreview.App -> AppView(content, s.tone)
            content is FilePreview.Text -> Code(content)
            s.fromFolder && file == s.files.firstOrNull() && s.files.count { s.picture(it.name) != null } > 1 -> FolderView(s)
            else -> Pending(file)
        }
    }
}

@Composable
private fun BoxScope.Picture(image: ImageBitmap, video: Boolean, compact: Boolean) {
    Image(image, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
    // The badge keeps the app's proportion (38% of the picture, at most 46 dp), so it doesn't cover a small tile.
    // Small tiles (the bar's) have a set badge, so no extra measuring pass there.
    if (video && compact) PlayMark(18.dp, Modifier.align(Alignment.Center))
    else if (video) androidx.compose.foundation.layout.BoxWithConstraints(Modifier.matchParentSize(), contentAlignment = Alignment.Center) {
        PlayMark(minOf(46.dp, maxOf(18.dp, minOf(maxWidth, maxHeight) * 0.38f)), Modifier)
    }
}

@Composable
private fun PlayMark(size: Dp, modifier: Modifier) {
    Box(modifier.size(size).clip(CircleShape).background(V.bg.copy(alpha = 0.55f)), contentAlignment = Alignment.Center) {
        Canvas(Modifier.size(size * 0.36f).offset(x = size * 0.03f)) {
            val p = Path().apply { moveTo(0f, 0f); lineTo(size.toPx() * 0.36f, size.toPx() * 0.18f); lineTo(0f, size.toPx() * 0.36f); close() }
            drawPath(p, V.ink)
        }
    }
}

/** For small tiles with no picture: the file-type icon (FileIcons). */
@Composable
private fun Monogram(file: FxFile) {
    com.fastshare.android.FileIcon(file.name, file.kind == FileKind.FOLDER, Modifier.fillMaxSize())
}

/** Before a file's contents can be read (most arrive as one piece), its type and size stand in. */
@Composable
private fun Pending(file: FxFile) {
    Column(Modifier.fillMaxSize().padding(24.dp), verticalArrangement = Arrangement.Bottom) {
        val ext = FileKind.extension(file.name).ifBlank { "file" }
        T(".$ext", 56.sp, color = V.ink, weight = FontWeight.SemiBold, spacing = (-2).sp, family = V.display)
        T(if (file.kind == FileKind.OTHER) "${bytes(file.size)} of data" else "${file.kind.noun}, ${bytes(file.size)}", 14.sp, color = V.mute)
    }
}

@Composable
private fun Song(song: FilePreview.Song, tone: Color) {
    Column(Modifier.fillMaxSize().padding(16.dp)) {
        Row(Modifier.weight(1f)) {
            Box(Modifier.fillMaxHeight().width(140.dp).clip(RoundedCornerShape(12.dp)).background(V.line)) {
                song.art?.let { Image(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
            }
            Column(Modifier.padding(start = 16.dp, top = 12.dp)) {
                T(song.title ?: "Untitled", 17.sp, weight = FontWeight.SemiBold, lines = 2, family = V.display)
                song.artist?.let { T(it, 13.sp, Modifier.padding(top = 8.dp), color = V.mute) }
                song.album?.let { T(it, 13.sp, Modifier.padding(top = 2.dp), color = V.mute) }
            }
        }
        Canvas(Modifier.fillMaxWidth().height(40.dp).padding(top = 10.dp)) {
            val bars = 48; val w = size.width / bars
            for (k in 0 until bars) {
                val h = (6 + abs(sin(k * 0.7) * 22 + sin(k * 1.9) * 9)).toFloat().dp.toPx().coerceAtMost(size.height)
                drawRoundRect(if (k < bars * 0.58) tone else V.faint, Offset(k * w, (size.height - h) / 2), Size(w * 0.5f, h), CornerRadius(4f))
            }
        }
    }
}

@Composable
private fun Document(doc: FilePreview.Document) {
    Column(Modifier.fillMaxSize().background(V.paper).padding(horizontal = 22.dp, vertical = 20.dp)) {
        doc.heading?.let { T(it, 15.sp, color = V.paperInk, weight = FontWeight.SemiBold, lines = 2, family = V.display) }
        doc.paragraphs.forEach { T(it, 9.sp, Modifier.padding(top = 10.dp), color = V.paperInk, lines = 5, lineHeight = 13.sp) }
    }
}

@Composable
private fun SheetView(sheet: FilePreview.Sheet) {
    Column(Modifier.fillMaxSize().background(Color.White).padding(6.dp)) {
        sheet.rows.forEachIndexed { r, row ->
            Row(Modifier.fillMaxWidth().weight(1f)) {
                row.take(5).forEachIndexed { c, v ->
                    val head = r == 0
                    val numeric = v.isNotEmpty() && v.all { it.isDigit() || it in ",.-" }
                    Box(Modifier.weight(if (c == 0) 1.3f else 1f).fillMaxHeight().background(if (head) Color(0xFFEEF2EE) else Color.White)
                        .border(0.5.dp, Color(0xFFDDE3DD)).padding(horizontal = 4.dp), contentAlignment = if (numeric) Alignment.CenterEnd else Alignment.CenterStart) {
                        T(v, 8.sp, color = V.paperInk, weight = if (head) FontWeight.SemiBold else FontWeight.Normal, family = if (numeric) V.mono else V.text)
                    }
                }
            }
        }
    }
}

@Composable
private fun SlideView(slide: FilePreview.Slide, tone: Color) {
    Box(Modifier.fillMaxSize().background(Color(0xFF241D19)).padding(12.dp), contentAlignment = Alignment.Center) {
        Row(Modifier.fillMaxWidth().fillMaxHeight(0.82f).clip(RoundedCornerShape(6.dp)).background(Color(0xFFF6EFE6))) {
            Box(Modifier.width(10.dp).fillMaxHeight().background(tone))
            Column(Modifier.padding(18.dp)) {
                T(slide.title ?: "", 20.sp, color = Color(0xFF2A1F1A), weight = FontWeight.Bold, lines = 2, spacing = (-0.4).sp, family = V.display)
                slide.lines.take(2).forEach { T(it, 9.sp, Modifier.padding(top = 6.dp), color = Color(0xFF5E5047), lines = 2) }
            }
        }
    }
}

@Composable
private fun ArchiveView(zip: FilePreview.Archive, tone: Color) {
    Column(Modifier.fillMaxSize().background(Color(0xFF151516)).padding(horizontal = 18.dp, vertical = 14.dp)) {
        zip.entries.forEach { (name, detail) ->
            Row(Modifier.fillMaxWidth().padding(vertical = 5.dp)) {
                T(name, 12.sp, Modifier.weight(1f), color = if (name.endsWith("/")) tone else V.ink, family = V.mono)
                T(detail, 11.sp, color = V.mute, family = V.mono)
            }
            Box(Modifier.fillMaxWidth().height(0.5.dp).background(V.line))
        }
        if (zip.total > zip.entries.size) T("and ${zip.total - zip.entries.size} more", 12.sp, Modifier.padding(top = 8.dp), color = V.mute)
    }
}

@Composable
private fun AppView(app: FilePreview.App, tone: Color) {
    Column(Modifier.fillMaxSize().background(Color(0xFF151516)).padding(22.dp), verticalArrangement = Arrangement.Center) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(84.dp).clip(RoundedCornerShape(22.dp)).background(V.surf2), contentAlignment = Alignment.Center) {
                if (app.icon != null) Image(app.icon, null, Modifier.fillMaxSize())
                else T(app.name.take(1), 40.sp, color = tone, weight = FontWeight.Bold)
            }
            Column(Modifier.padding(start = 18.dp)) {
                T(app.name, 21.sp, weight = FontWeight.SemiBold, family = V.display)
                app.version?.let { T("Version $it", 13.sp, Modifier.padding(top = 4.dp), color = V.mute) }
                T(app.packageName, 10.sp, Modifier.padding(top = 2.dp), color = V.faint, family = V.mono)
            }
        }
    }
}

@Composable
private fun Code(text: FilePreview.Text) {
    Column(Modifier.fillMaxSize().background(Color(0xFF121214)).padding(14.dp)) {
        text.lines.forEachIndexed { i, line ->
            Row(Modifier.padding(vertical = 2.dp)) {
                T("${i + 1}", 10.sp, Modifier.width(22.dp), color = V.faint, family = V.mono, align = TextAlign.End)
                T(line, 10.sp, Modifier.padding(start = 10.dp), color = Color(0xFFC9C3B8), family = V.mono)
            }
        }
    }
}

@Composable
private fun FolderView(s: FxState) {
    val pictures = s.files.take(4).mapNotNull { s.picture(it.name) }
    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        pictures.chunked(2).forEach { row ->
            Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                row.forEach { Image(it, null, Modifier.weight(1f).fillMaxHeight(), contentScale = ContentScale.Crop) }
            }
        }
    }
}

/* ------------------------------------------------------------ home screen */

@Composable
fun StageScreen() {
    val s by ReceiveFx.state.collectAsState()
    val context = LocalContext.current
    // Home screen only, once files are saved (design H3): while they arrive the liquid bar (L1/L2/L4) shows.
    AnimatedVisibility(s.visible && s.mode == FxMode.STAGE && s.phase == FxPhase.DONE,
        enter = fadeIn(tween(260)) + slideInVertically(spring(dampingRatio = 0.8f, stiffness = Spring.StiffnessMediumLow)) { -it / 6 },
        exit = fadeOut(tween(240))) {
        Box(Modifier.fillMaxSize().background(Color(0xFF07080C).copy(alpha = 0.42f)).clickable(remember { MutableInteractionSource() }, null) { ReceiveFx.dismiss() }) {
            GreenFrame()
            LiquidCard(s, context, Modifier.align(Alignment.TopCenter).padding(start = 16.dp, end = 16.dp, top = 60.dp))
        }
    }
}

/** The green light around the whole screen once everything is saved (as in L3 and H3). */
@Composable
private fun GreenFrame() {
    val context = LocalContext.current
    val radius = remember { cornerRadius(context) }
    val glow = remember { Animatable(0f) }
    LaunchedEffect(Unit) { glow.animateTo(1f, tween(600)) }
    Canvas(Modifier.fillMaxSize()) {
        val inset = 2.dp.toPx()
        val r = androidx.compose.ui.geometry.CornerRadius(radius - inset)
        drawRoundRect(V.ok.copy(alpha = 0.35f * glow.value), Offset(inset, inset), Size(size.width - 2 * inset, size.height - 2 * inset), r, style = Stroke(12.dp.toPx()))
        drawRoundRect(V.ok.copy(alpha = glow.value), Offset(inset, inset), Size(size.width - 2 * inset, size.height - 2 * inset), r, style = Stroke(3.dp.toPx()))
    }
}

/** H3: the saved view inside the liquid card, the liquid settled green at the bottom. */
@Composable
private fun LiquidCard(s: FxState, context: Context, modifier: Modifier) {
    val shape = RoundedCornerShape(32.dp)
    val settle = remember(s.session) { Animatable(0f) }
    // The liquid fills the card as it appears, then settles into a layer at the bottom.
    val fill = remember(s.session) { Animatable(0f) }
    LaunchedEffect(s.session) {
        fill.animateTo(1f, tween(850, easing = FastOutSlowInEasing))
        fill.animateTo(0.2f, spring(dampingRatio = 0.55f, stiffness = Spring.StiffnessVeryLow))
    }
    LaunchedEffect(s.session) { settle.animateTo(1f, spring(dampingRatio = 0.62f, stiffness = Spring.StiffnessLow)) }
    val wave by rememberInfiniteTransition(label = "wave").animateFloat(0f, 1f, infiniteRepeatable(tween(2600, easing = LinearEasing)), label = "phase")
    Column(
        modifier.fillMaxWidth().tinted(V.ok, shape, 22.dp).clip(shape).background(Color(0xFF14151A).copy(alpha = 0.96f))
            .border(1.dp, Color.White.copy(alpha = 0.08f), shape)
            .drawBehind {
                // The liquid, settled: a soft green layer with a slow wave on top.
                val level = size.height * fill.value
                val top = size.height - level
                val path = Path().apply {
                    moveTo(0f, top)
                    val steps = 24
                    for (k in 0..steps) {
                        val x = size.width * k / steps
                        val y = top + kotlin.math.sin((k.toFloat() / steps * 2f * Math.PI.toFloat()) + wave * 2f * Math.PI.toFloat()) * 6.dp.toPx()
                        lineTo(x, y)
                    }
                    lineTo(size.width, size.height); lineTo(0f, size.height); close()
                }
                drawPath(path, Brush.verticalGradient(listOf(V.ok.copy(alpha = 0.16f), Color(0xFF2E9E68).copy(alpha = 0.32f)), startY = top, endY = size.height))
            }
            .clickable(remember { MutableInteractionSource() }, null) { ReceiveFx.holdOpen() }
            .padding(start = 24.dp, end = 20.dp, top = 24.dp, bottom = 20.dp),
    ) {
        T("Saved from ${s.sender}", 15.sp, color = V.mute)
        T(s.countLabel(), if (s.files.size == 1) 30.sp else 44.sp, Modifier.padding(top = 2.dp), weight = FontWeight.SemiBold,
            spacing = (-1).sp, lines = 2, family = V.display)
        Box(Modifier.fillMaxWidth().height(300.dp).padding(top = 14.dp)) {
            val pictures = s.files.filter { s.picture(it.name) != null }.take(4)
            val shown = if (pictures.size > 1) pictures else listOfNotNull(s.files.firstOrNull())
            val angles = listOf(-9f, -5f, -2f, 4f).takeLast(shown.size)
            // The fan stays inside its 286 dp: the oldest card's tilted foot ends above the size line below
            // (at 40 dp down it ran over "2.3 MB in 0.6 seconds"), and the newest never climbs far into the title.
            val step = if (shown.size > 2) 8 else 14
            shown.forEachIndexed { i, f ->
                val cardShape = RoundedCornerShape(24.dp)
                // Fanned to the left behind the newest, as in the design.
                // The picture sits inside its outline (FramedBox), so no edge of it shows past the green line.
                com.fastshare.android.FramedBox(24.dp, Modifier.size(210.dp, 268.dp).offset(x = (16 + i * 24).dp, y = (8 - i * step).dp)
                    .rotate(angles[i] * settle.value).tinted(Color.Black, cardShape, 20.dp),
                    frame = androidx.compose.foundation.BorderStroke(if (i == shown.lastIndex) 2.dp else 1.dp,
                        if (i == shown.lastIndex) V.ok.copy(alpha = settle.value.coerceIn(0f, 1f)) else Color.White.copy(alpha = 0.1f))) {
                    FilePreviewView(f, s, Modifier.fillMaxSize(), compact = s.picture(f.name) == null && shown.size > 1)
                }
            }
        }
        T("${bytes(s.total)} in ${String.format(Locale.US, if (s.took < 10) "%.1f" else "%.0f", s.took)} seconds.", 17.sp, Modifier.padding(top = 12.dp), weight = FontWeight.Medium)
        T(if (s.files.size == 1) "Checked against the original." else "Every file checked against the original.", 15.sp, Modifier.padding(top = 4.dp), color = V.mute)
        val media = s.savedToGallery
        Row(Modifier.padding(top = 14.dp).clip(RoundedCornerShape(15.dp)).background(Color(0xFF0B0C10).copy(alpha = 0.55f))
            .border(1.dp, V.ok.copy(alpha = 0.35f), RoundedCornerShape(15.dp)).padding(horizontal = 12.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically) {
            // A tick: the files really are saved.
            Canvas(Modifier.size(12.dp)) {
                val p = Path().apply { moveTo(size.width * 0.1f, size.height * 0.55f); lineTo(size.width * 0.4f, size.height * 0.85f); lineTo(size.width * 0.92f, size.height * 0.18f) }
                drawPath(p, V.ok, style = Stroke(1.8.dp.toPx(), cap = StrokeCap.Round, join = androidx.compose.ui.graphics.StrokeJoin.Round))
            }
            T(if (media) "Saved to Gallery" else "Saved to Downloads/FastShare", 13.sp, Modifier.padding(start = 8.dp), weight = FontWeight.Medium)
        }
        Row(Modifier.fillMaxWidth().padding(top = 26.dp), verticalAlignment = Alignment.CenterVertically) {
            SolidAction(primaryLabel(s), Modifier.weight(1f), height = 54.dp, radius = 27.dp) { ReceiveFx.open(context) }
            Spacer(Modifier.width(24.dp))
            TextAction("Done", V.mute) { ReceiveFx.dismiss() }
            Spacer(Modifier.width(8.dp))
        }
    }
}

/* ------------------------------------------------------------ inside other apps */

@Composable
fun LiquidBar() {
    val s by ReceiveFx.state.collectAsState()
    val context = LocalContext.current
    AnimatedVisibility(s.visible && s.mode == FxMode.BAR,
        enter = slideInVertically(spring(dampingRatio = 0.78f, stiffness = Spring.StiffnessMediumLow)) { -it } + fadeIn(),
        exit = slideOutVertically(tween(240)) { -it } + fadeOut(tween(240))) {
        Column(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 40.dp, bottom = 20.dp)
            .pointerInput(Unit) { detectVerticalDragGestures { _, drag -> if (drag < -14) ReceiveFx.dismiss() } }) {
            AnimatedContent(when { s.phase == FxPhase.DONE -> 2; s.expanded -> 1; else -> 0 },
                transitionSpec = { fadeIn(tween(240)) + scaleIn(tween(320, easing = FastOutSlowInEasing), 0.95f) togetherWith fadeOut(tween(140)) },
                label = "bar") { view ->
                when (view) {
                    2 -> SavedCard(s, context)
                    1 -> OpenCard(s)
                    else -> Bar(s)
                }
            }
        }
    }
}

private val barShape = RoundedCornerShape(22.dp)

private fun Modifier.surface(tone: Color) = this.tinted(tone, barShape, 18.dp).clip(barShape).background(V.surf.copy(alpha = 0.97f))
    .border(1.dp, Color.White.copy(alpha = 0.07f), barShape)

@Composable
private fun Bar(s: FxState) {
    val fraction by animateFloatAsState(if (s.phase == FxPhase.ARRIVING) 0.02f else s.fraction, tween(500), label = "bar")
    val failed = s.phase == FxPhase.FAILED
    val file = s.current ?: s.files.firstOrNull() ?: return
    val shown = file.takeIf { s.picture(it.name) != null || (it == s.current && s.live != null) }
        ?: s.files.take(s.index).lastOrNull { s.picture(it.name) != null } ?: file
    val pill = RoundedCornerShape(26.dp)
    Box(Modifier.fillMaxWidth().height(52.dp).tinted(Liquid.end, pill, 16.dp).clip(pill).background(Color(0xFF14151A))
        .border(1.dp, Color.White.copy(alpha = 0.07f), pill).clickable { ReceiveFx.toggleExpanded() }) {
        // The liquid: fills left to right as the bytes arrive, its front edge a moving wave.
        LiquidFill(fraction.coerceIn(0.02f, 1f), if (failed) V.danger else Liquid.start, if (failed) V.danger else Liquid.end, Modifier.fillMaxSize())
        Row(Modifier.fillMaxSize().padding(start = 7.dp, end = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            Box {
                FilePreviewView(shown, s, Modifier.size(38.dp).clip(RoundedCornerShape(11.dp)), compact = true)
                if (s.files.size > 1) Box(
                    Modifier.align(Alignment.BottomStart).offset(x = 10.dp, y = 4.dp).clip(RoundedCornerShape(6.dp)).background(V.bg.copy(alpha = 0.9f))
                        .padding(horizontal = 4.dp, vertical = 1.dp),
                ) { T("+${s.files.size - 1}", 9.sp, weight = FontWeight.SemiBold) }
            }
            Column(Modifier.weight(1f).padding(horizontal = 10.dp)) {
                // All bytes in: the last file, not the one the last progress report named.
                val shownIndex = if (s.fraction >= 0.999f) s.files.size else s.index + 1
                T(if (failed) "Paused, will resume" else if (s.files.size > 1) "${s.countLabel()} · $shownIndex of ${s.files.size}" else file.name,
                    14.sp, weight = FontWeight.SemiBold)
                T(if (s.phase == FxPhase.ARRIVING) "${s.sender} · starting" else "${s.sender} · ${(s.fraction * 100).toInt()}%", 11.sp, color = V.ink.copy(alpha = 0.7f))
            }
            // Too quick for a speed reading: the real average so far, never 0.0.
            val shownSpeed = if (s.speed > 0) s.speed else s.completed * 1000 / (System.currentTimeMillis() - s.session).coerceAtLeast(1)
            T("${speed(shownSpeed)} MB/s", 13.sp, weight = FontWeight.SemiBold, family = V.mono)
            // Stop right here, without opening the bar first.
            if (s.phase == FxPhase.ARRIVING || s.phase == FxPhase.RECEIVING) Box(
                Modifier.padding(start = 8.dp).size(30.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.10f))
                    .clickable { ReceiveFx.stop() }.semantics { contentDescription = "Stop receiving" },
                contentAlignment = Alignment.Center,
            ) {
                Canvas(Modifier.size(10.dp)) {
                    val w = 1.8.dp.toPx()
                    drawLine(V.ink, Offset.Zero, Offset(size.width, size.height), w, androidx.compose.ui.graphics.StrokeCap.Round)
                    drawLine(V.ink, Offset(size.width, 0f), Offset(0f, size.height), w, androidx.compose.ui.graphics.StrokeCap.Round)
                }
            }
        }
    }
}

/**
 * Liquid that fills sideways: a body in the given colours whose front edge is a travelling wave, a
 * light sheen flowing through it and small bubbles rising, so it reads as liquid, not a progress bar.
 */
@Composable
private fun LiquidFill(level: Float, start: Color, end: Color, modifier: Modifier) {
    val flow by rememberInfiniteTransition(label = "flow").animateFloat(0f, 1f, infiniteRepeatable(tween(1400, easing = LinearEasing)), label = "flow")
    val sheen by rememberInfiniteTransition(label = "sheen").animateFloat(-0.3f, 1.3f, infiniteRepeatable(tween(2200, easing = LinearEasing)), label = "sheen")
    val bubbles = remember { List(9) { Triple(kotlin.random.Random.nextFloat(), kotlin.random.Random.nextFloat(), 1.2f + kotlin.random.Random.nextFloat() * 1.8f) } }
    Canvas(modifier) {
        val front = size.width * level
        val amp = 4.dp.toPx(); val wavelength = 22.dp.toPx()
        val body = Path().apply {
            moveTo(0f, 0f)
            lineTo(front, 0f)
            var y = 0f
            while (y <= size.height) {
                val x = front + kotlin.math.sin((y / wavelength + flow) * 2f * Math.PI.toFloat()) * amp
                lineTo(x, y); y += 2f
            }
            lineTo(front, size.height); lineTo(0f, size.height); close()
        }
        drawPath(body, Brush.horizontalGradient(listOf(start.copy(alpha = 0.50f), end.copy(alpha = 0.88f)), startX = 0f, endX = front.coerceAtLeast(1f)))
        // The crest: a brighter line along the wave.
        val crest = Path().apply {
            var y = 0f; moveTo(front + kotlin.math.sin(flow * 2f * Math.PI.toFloat()) * amp, 0f)
            while (y <= size.height) { lineTo(front + kotlin.math.sin((y / wavelength + flow) * 2f * Math.PI.toFloat()) * amp, y); y += 2f }
        }
        drawPath(crest, Color.White.copy(alpha = 0.75f), style = Stroke(1.4.dp.toPx()))
        // A sheen sliding through the liquid.
        val sx = sheen * front
        drawRect(Brush.horizontalGradient(listOf(Color.Transparent, Color.White.copy(alpha = 0.16f), Color.Transparent), startX = sx - 40.dp.toPx(), endX = sx + 40.dp.toPx()),
            Offset(0f, 0f), Size(front, size.height))
        // Bubbles drifting up inside the liquid.
        bubbles.forEach { (bx, phase, r) ->
            val p = (flow * 0.6f + phase) % 1f
            val x = bx * (front - 8.dp.toPx()).coerceAtLeast(0f) + 4.dp.toPx()
            val y = size.height * (1f - p)
            drawCircle(Color.White.copy(alpha = 0.35f * (1f - p)), r.dp.toPx(), Offset(x, y))
        }
    }
}

/** The design's liquid colour: lavender into violet. */
private object Liquid {
    val start = Color(0xFF8AA2FF)
    val end = Color(0xFFB79BFF)
}

@Composable
internal fun OpenCard(s: FxState) {
    val file = s.current ?: s.files.firstOrNull() ?: return
    val (sweep, breath) = sweepOf(s)
    val shape = RoundedCornerShape(24.dp)
    Column(Modifier.fillMaxWidth().tinted(Liquid.end, shape, 18.dp).clip(shape).background(Color(0xFF14151A))
        .border(1.dp, Color.White.copy(alpha = 0.07f), shape).padding(12.dp)) {
        FilePreviewView(file, s, Modifier.fillMaxWidth().height(170.dp).clip(RoundedCornerShape(16.dp))
            .developing(sweep, Liquid.end, s.phase != FxPhase.FAILED, breath))
        Row(Modifier.fillMaxWidth().padding(top = 12.dp, start = 4.dp, end = 4.dp), verticalAlignment = Alignment.Top) {
            Column(Modifier.weight(1f)) {
                T(file.name, 16.sp, weight = FontWeight.SemiBold)
                T("From ${s.sender}${if (s.files.size > 1) " · ${file.kind.noun.lowercase()} ${s.index + 1} of ${s.files.size}" else ""}",
                    12.sp, Modifier.padding(top = 2.dp), color = V.mute)
            }
            T("${speed(s.speed)} MB/s", 15.sp, weight = FontWeight.SemiBold, family = V.mono)
        }
        Box(Modifier.fillMaxWidth().padding(top = 12.dp, start = 4.dp, end = 4.dp).height(4.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.08f))) {
            Box(Modifier.fillMaxWidth(s.fraction.coerceIn(0.01f, 1f)).fillMaxHeight().clip(CircleShape)
                .background(Brush.horizontalGradient(listOf(Liquid.start, Liquid.end))))
        }
        val left = if (s.speed > 0) ((s.total - s.completed) / s.speed) else -1
        T("${bytes(s.completed)} of ${bytes(s.total)}${if (left >= 0) String.format(Locale.US, " · %d:%02d left", left / 60, left % 60) else ""}",
            11.sp, Modifier.padding(top = 6.dp, start = 4.dp), color = V.mute, family = V.mono)
        Row(Modifier.fillMaxWidth().padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedPill("Hide", V.ink, Modifier.weight(1f)) { ReceiveFx.toggleExpanded() }
            OutlinedPill("Stop", Color(0xFFFF6B5E), Modifier.weight(1f)) { ReceiveFx.stop() }
        }
    }
}

@Composable
private fun OutlinedPill(label: String, color: Color, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val shape = RoundedCornerShape(14.dp)
    Box(modifier.height(40.dp).clip(shape).border(1.dp, Color.White.copy(alpha = 0.12f), shape).clickable(onClick = onClick),
        contentAlignment = Alignment.Center) { T(label, 14.sp, color = color, weight = FontWeight.SemiBold) }
}

@Composable
internal fun SavedCard(s: FxState, context: Context) {
    val first = s.files.firstOrNull() ?: return
    val shape = RoundedCornerShape(22.dp)
    val media = s.savedToGallery
    Row(Modifier.fillMaxWidth().tinted(V.ok, shape, 16.dp).clip(shape).background(Color(0xFF14151A))
        .border(1.dp, Color.White.copy(alpha = 0.07f), shape).clickable { ReceiveFx.holdOpen() }.padding(10.dp),
        verticalAlignment = Alignment.CenterVertically) {
        // The picture sits inside its green outline (FramedBox), so no edge of it shows past the line.
        com.fastshare.android.FramedBox(14.dp, Modifier.size(72.dp), frame = androidx.compose.foundation.BorderStroke(2.dp, V.ok)) {
            FilePreviewView(first, s, Modifier.fillMaxSize(), compact = s.picture(first.name) == null)
        }
        Column(Modifier.weight(1f).padding(start = 12.dp)) {
            T("Received", 11.sp, color = V.ok, weight = FontWeight.SemiBold)
            T(s.countLabel(), 15.sp, Modifier.padding(top = 1.dp), weight = FontWeight.SemiBold)
            T("${s.sender} · ${bytes(s.total)} · checked", 11.sp, Modifier.padding(top = 1.dp), color = V.mute)
            Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Box(Modifier.height(30.dp).clip(RoundedCornerShape(15.dp)).background(V.ink).clickable { ReceiveFx.open(context) }.padding(horizontal = 20.dp),
                    contentAlignment = Alignment.Center) { T("Open", 13.sp, color = Color(0xFF151516), weight = FontWeight.SemiBold) }
                Box(Modifier.height(30.dp).clip(RoundedCornerShape(15.dp)).border(1.dp, Color.White.copy(alpha = 0.14f), RoundedCornerShape(15.dp))
                    .clickable { if (media) ReceiveFx.open(context) else ReceiveFx.showFiles(context) }.padding(horizontal = 18.dp),
                    contentAlignment = Alignment.Center) { T(if (media) "Gallery" else "Files", 13.sp, weight = FontWeight.SemiBold) }
            }
        }
    }
}

/* ------------------------------------------------------------ the edge light */

private fun cornerRadius(context: Context): Float {
    val fallback = 44f * context.resources.displayMetrics.density
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return fallback
    return runCatching {
        @Suppress("DEPRECATION")
        context.getSystemService(WindowManager::class.java).defaultDisplay.getRoundedCorner(RoundedCorner.POSITION_TOP_RIGHT)?.radius?.toFloat()
    }.getOrNull()?.takeIf { it > 0 } ?: fallback
}

/** A fine line of the file's colour that travels round the screen edge as it arrives, then glows once when saved. */
@Composable
fun EdgeLight() {
    val s by ReceiveFx.state.collectAsState()
    val context = LocalContext.current
    val radius = remember { cornerRadius(context) }
    val progress by animateFloatAsState(if (s.phase == FxPhase.ARRIVING) 0.02f else s.fraction, tween(500), label = "edge")
    // Received: the ring turns green and stays while the card is up (design L3), then fades.
    val tone by animateColorAsState(when (s.phase) { FxPhase.FAILED -> V.danger; FxPhase.DONE -> V.ok; else -> Liquid.end }, tween(500), label = "edgeTone")
    val fade = remember(s.session, s.phase) { Animatable(0f) }
    LaunchedEffect(s.session, s.phase) {
        if (s.phase == FxPhase.DONE) { kotlinx.coroutines.delay(3_800); fade.animateTo(1f, tween(1400)) }
        if (s.phase == FxPhase.FAILED) repeat(2) { fade.snapTo(0f); fade.animateTo(1f, tween(220)) }
    }
    AnimatedVisibility(s.visible && s.mode == FxMode.BAR, enter = fadeIn(tween(300)), exit = fadeOut(tween(300))) {
        Canvas(Modifier.fillMaxSize()) {
            val inset = 1.5.dp.toPx(); val r = (radius - inset).coerceAtLeast(8f); val w = size.width; val h = size.height
            val path = Path().apply {
                moveTo(w / 2, inset); lineTo(w - r - inset, inset)
                arcTo(Rect(w - 2 * r - inset, inset, w - inset, 2 * r + inset), -90f, 90f, false)
                lineTo(w - inset, h - r - inset)
                arcTo(Rect(w - 2 * r - inset, h - 2 * r - inset, w - inset, h - inset), 0f, 90f, false)
                lineTo(r + inset, h - inset)
                arcTo(Rect(inset, h - 2 * r - inset, 2 * r + inset, h - inset), 90f, 90f, false)
                lineTo(inset, r + inset)
                arcTo(Rect(inset, inset, 2 * r + inset, 2 * r + inset), 180f, 90f, false)
                close()
            }
            if (s.phase == FxPhase.DONE || s.phase == FxPhase.FAILED) {
                val a = 1f - fade.value
                drawPath(path, tone.copy(alpha = 0.35f * a), style = Stroke(12.dp.toPx()))
                drawPath(path, tone.copy(alpha = a), style = Stroke(3.dp.toPx()))
            } else {
                val measure = PathMeasure().apply { setPath(path, false) }
                val part = Path(); measure.getSegment(0f, measure.length * progress.coerceIn(0.01f, 1f), part, true)
                drawPath(part, tone.copy(alpha = 0.28f), style = Stroke(9.dp.toPx(), cap = StrokeCap.Round))
                drawPath(part, tone, style = Stroke(2.dp.toPx(), cap = StrokeCap.Round))
            }
        }
    }
}
