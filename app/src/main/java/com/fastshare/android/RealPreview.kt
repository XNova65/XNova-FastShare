package com.fastshare.android

import android.net.Uri
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.fastshare.android.network.PartialFileStore
import com.fastshare.android.receive.Content
import com.fastshare.android.receive.FileKind
import com.fastshare.android.receive.FilePreview
import com.fastshare.android.receive.Previews
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/**
 * What a file really contains, read from the file itself: the photo, the video frame, the album
 * art, the PDF page, a document's first lines, a sheet's cells, the app's icon.
 * Sent files are read where they are; received files once they are saved in Pictures, Movies or Download/FastShare.
 * A photo that is still arriving shows the part that has arrived.
 */
@Composable
fun rememberRealPreview(name: String, mime: String, uri: Uri?, receiving: Boolean, saved: Boolean, arriving: Boolean = false): FilePreview? {
    val context = LocalContext.current
    val kind = remember(name, mime) { FileKind.of(name, mime) }
    var partial by remember(name) { mutableStateOf<ImageBitmap?>(null) }
    if (arriving && kind == FileKind.PHOTO) {
        LaunchedEffect(name) {
            while (true) {
                PartialFileStore.arriving?.let { u ->
                    withContext(Dispatchers.IO) { Previews.partialPhoto(context, u) }?.let { partial = it }
                }
                delay(700)
            }
        }
    }
    val cacheKey = "$name|$uri"
    // Already seen (another tab, scrolled back): show it on the very first frame instead of decoding again.
    val full by produceState(if (saved || uri != null) PreviewCache.get(cacheKey) else null, name, uri, saved) {
        if (value != null) return@produceState
        var source = uri
        // A received small file reaches Downloads a moment after it's verified: look again for a few seconds.
        if (source == null && receiving && saved) {
            var tries = 0
            while (source == null && tries++ < 12) {
                source = withContext(Dispatchers.IO) { Previews.findSaved(context, listOf(name))[name] }
                if (source == null) delay(500)
            }
        }
        value = source?.let { withContext(Dispatchers.IO) { Content.read(context, it, kind, name) } }
        if (saved || uri != null) value?.let { PreviewCache.put(cacheKey, it) }
    }
    return full ?: partial?.let { FilePreview.Picture(it) }
}

/** Previews already read, so switching tabs or scrolling back doesn't decode the same files again. */
private object PreviewCache {
    private val entries = android.util.LruCache<String, FilePreview>(60)
    fun get(key: String): FilePreview? = entries.get(key)
    fun put(key: String, preview: FilePreview) { entries.put(key, preview) }
}

/** A small square of the file: its picture, cover or icon when it has one, otherwise its type badge. */
@Composable
fun PreviewTile(preview: FilePreview?, name: String, mime: String, size: Dp, radius: Dp = 12.dp, folder: Boolean = false) {
    val kind = if (folder) FileKind.FOLDER else FileKind.of(name, mime)
    val picture: ImageBitmap? = when (preview) {
        is FilePreview.Picture -> preview.image
        is FilePreview.Song -> preview.art
        is FilePreview.App -> preview.icon
        else -> null
    }
    val shape = RoundedCornerShape(radius)
    val lines: List<String>? = when (preview) {
        is FilePreview.Document -> listOfNotNull(preview.heading) + preview.paragraphs
        is FilePreview.Slide -> listOfNotNull(preview.title) + preview.lines
        is FilePreview.Sheet -> preview.rows.map { it.joinToString("  ") }
        is FilePreview.Archive -> preview.entries.map { it.first }
        is FilePreview.Text -> preview.lines
        else -> null
    }
    if (picture == null && lines != null && size >= 40.dp) {
        // A tiny real page: the file's own first lines, with a coloured edge for its kind.
        val color = kindTone(kind)
        Column(
            Modifier.size(size).clip(shape).background(Paper).padding(start = size * 0.12f, end = size * 0.08f, top = size * 0.12f),
            verticalArrangement = Arrangement.spacedBy(size * 0.03f),
        ) {
            Box(Modifier.size(size * 0.36f, size * 0.05f).clip(CircleShape).background(color))
            lines.take(6).forEachIndexed { i, text ->
                Text(text, color = if (i == 0) PaperInk else PaperMute, fontSize = (size.value * 0.085f).sp, lineHeight = (size.value * 0.1f).sp,
                    fontWeight = if (i == 0) FontWeight.Bold else FontWeight.Normal, maxLines = if (i == 0) 2 else 1, overflow = TextOverflow.Clip,
                    fontFamily = if (preview is FilePreview.Sheet || preview is FilePreview.Text || preview is FilePreview.Archive) FontFamily.Monospace else null)
            }
        }
    } else if (picture != null) {
        FilePicture(picture, video = kind == FileKind.VIDEO, radius = radius, modifier = Modifier.size(size), fit = preview is FilePreview.App)
    } else {
        FileIcon(name, folder || kind == FileKind.FOLDER, Modifier.size(size))
    }
}

/** Colour per kind, the same set the badges always used. */
fun kindTone(kind: FileKind): Color = when (kind) {
    FileKind.PHOTO -> Color(0xFFFF9A62)
    FileKind.VIDEO -> Color(0xFF7B8CFF)
    FileKind.MUSIC -> Color(0xFFFF6FB5)
    FileKind.PDF, FileKind.WORD -> Color(0xFF5FB4FF)
    FileKind.EXCEL -> Color(0xFF4FD18B)
    FileKind.SLIDES -> Color(0xFFFFB547)
    FileKind.ARCHIVE -> Color(0xFFC79BFF)
    FileKind.APP -> Color(0xFF38D6C9)
    FileKind.CODE -> Color(0xFFA6E36B)
    FileKind.FOLDER -> Color(0xFF9FB3D9)
    FileKind.OTHER -> Color(0xFFE3E5EC)
}

/** The big version, for the transfer screen: a real page for documents, the picture for media. */
@Composable
fun PreviewCard(preview: FilePreview, name: String, mime: String, modifier: Modifier = Modifier) {
    val kind = FileKind.of(name, mime)
    val shape = RoundedCornerShape(22.dp)
    when (preview) {
        is FilePreview.Picture -> FilePicture(preview.image, video = kind == FileKind.VIDEO, radius = 22.dp, modifier = modifier.size(220.dp), badge = 52.dp)
        is FilePreview.Song -> Column(modifier.size(200.dp, 220.dp).clip(shape).background(Color(0xFF1C1F29))) {
            Box(Modifier.fillMaxWidth().height(160.dp).background(kindTone(kind).copy(alpha = 0.2f)), contentAlignment = Alignment.Center) {
                if (preview.art != null) Image(preview.art, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                else PreviewTile(null, name, mime, 72.dp, 18.dp)
            }
            Column(Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
                Line(preview.title ?: name.substringBeforeLast('.'), 14.sp, Color.White, FontWeight.SemiBold)
                Line(preview.artist ?: preview.album ?: "Audio", 12.sp, Color(0xFF9BA1B2))
            }
        }
        is FilePreview.App -> Column(
            modifier.size(200.dp, 220.dp).clip(shape).background(Color(0xFF1C1F29)).padding(18.dp),
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center,
        ) {
            if (preview.icon != null) Image(preview.icon, null, Modifier.size(84.dp).clip(RoundedCornerShape(22.dp)))
            else PreviewTile(null, name, mime, 72.dp, 18.dp)
            Spacer(Modifier.height(14.dp))
            Line(preview.name, 16.sp, Color.White, FontWeight.SemiBold, center = true)
            preview.version?.let { Line("Version $it", 12.sp, Color(0xFF9BA1B2), mono = true, center = true) }
        }
        else -> Column(modifier.size(176.dp, 224.dp).clip(RoundedCornerShape(16.dp)).background(Paper).padding(16.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
            PaperContent(preview)
        }
    }
}

/**
 * A file with nothing to show yet (or nothing readable): a plain sheet of paper with its corner folded and
 * the file type written small at the bottom, or a folder's outline. No coloured badge.
 */
@Composable
fun BlankSheet(name: String, folder: Boolean, modifier: Modifier) {
    val ext = name.substringAfterLast('.', "").lowercase().take(4)
    BoxWithConstraints(modifier.background(Color(0x14FFFFFF)), contentAlignment = Alignment.Center) {
        val side = if (maxWidth < maxHeight) maxWidth else maxHeight
        if (folder) {
            Canvas(Modifier.size(side * 0.62f, side * 0.5f)) {
                val w = size.width; val h = size.height; val r = w * 0.08f
                val round = PathEffect.cornerPathEffect(r)
                val back = Path().apply { moveTo(0f, 0f); lineTo(w * 0.4f, 0f); lineTo(w * 0.5f, h * 0.16f); lineTo(w, h * 0.16f); lineTo(w, h); lineTo(0f, h); close() }
                roundFill(back, Color(0xFF8E9BB5), round)
                val front = Path().apply { moveTo(0f, h * 0.3f); lineTo(w, h * 0.3f); lineTo(w, h); lineTo(0f, h); close() }
                roundFill(front, Color(0xFFB4C0D6), round)
            }
        } else {
            Box(Modifier.size(side * 0.56f, side * 0.7f)) {
                Canvas(Modifier.fillMaxSize()) {
                    val w = size.width; val h = size.height; val f = w * 0.3f
                    val round = PathEffect.cornerPathEffect(w * 0.08f)
                    val page = Path().apply { moveTo(0f, 0f); lineTo(w - f, 0f); lineTo(w, f); lineTo(w, h); lineTo(0f, h); close() }
                    roundFill(page, Paper, round)
                    val fold = Path().apply { moveTo(w - f, 0f); lineTo(w - f, f); lineTo(w, f); close() }
                    roundFill(fold, Color(0xFFD6D4CD), PathEffect.cornerPathEffect(w * 0.04f))
                }
                if (ext.isNotBlank() && side >= 34.dp) Text(
                    ext, Modifier.align(Alignment.BottomStart).padding(start = side * 0.07f, bottom = side * 0.06f),
                    color = PaperMute, fontSize = (side.value * 0.13f).coerceIn(7f, 15f).sp, fontWeight = FontWeight.SemiBold, maxLines = 1,
                )
            }
        }
    }
}

/** Fills a path with its corners rounded (a fill can't take a path effect directly). */
private fun androidx.compose.ui.graphics.drawscope.DrawScope.roundFill(path: Path, color: Color, effect: PathEffect) =
    drawIntoCanvas { it.drawPath(path, androidx.compose.ui.graphics.Paint().apply { this.color = color; pathEffect = effect }) }

private val Paper = Color(0xFFF4F3EF)
private val PaperInk = Color(0xFF1B1D22)
private val PaperMute = Color(0xFF6B6F78)

@Composable
private fun Line(text: String, size: TextUnit, color: Color, weight: FontWeight = FontWeight.Normal, lines: Int = 1,
                 mono: Boolean = false, center: Boolean = false, modifier: Modifier = Modifier, lineHeight: TextUnit = TextUnit.Unspecified) {
    Text(text, modifier, color = color, fontSize = size, fontWeight = weight, maxLines = lines, overflow = TextOverflow.Ellipsis,
        fontFamily = if (mono) FontFamily.Monospace else null, textAlign = if (center) TextAlign.Center else null, lineHeight = lineHeight)
}

@Composable
private fun PaperContent(p: FilePreview) {
    when (p) {
        is FilePreview.Document -> {
            p.heading?.let { Line(it, 13.sp, PaperInk, FontWeight.Bold, lines = 2, lineHeight = 16.sp) }
            p.paragraphs.forEach { Line(it, 8.sp, PaperMute, lines = 6, lineHeight = 11.sp) }
        }
        is FilePreview.Sheet -> p.rows.take(9).forEachIndexed { r, row ->
            Row(Modifier.fillMaxWidth()) {
                row.take(4).forEach { cell ->
                    Line(cell, 7.sp, if (r == 0) PaperInk else PaperMute, if (r == 0) FontWeight.SemiBold else FontWeight.Normal, mono = true, modifier = Modifier.weight(1f))
                }
            }
        }
        is FilePreview.Slide -> {
            Spacer(Modifier.height(24.dp))
            Line(p.title ?: "", 15.sp, PaperInk, FontWeight.Bold, lines = 3, lineHeight = 18.sp)
            p.lines.forEach { Line(it, 9.sp, PaperMute, lines = 3, lineHeight = 12.sp) }
        }
        is FilePreview.Archive -> {
            Line("${p.total} files inside", 11.sp, PaperInk, FontWeight.SemiBold)
            p.entries.forEach { (entry, size) ->
                Row(Modifier.fillMaxWidth()) {
                    Line(entry, 8.sp, PaperInk, mono = true, modifier = Modifier.weight(1f))
                    Line(size, 8.sp, PaperMute, mono = true)
                }
            }
        }
        is FilePreview.Text -> p.lines.forEach { Line(it, 7.sp, PaperInk, mono = true) }
        else -> Unit
    }
}

/**
 * A rounded box for a file's picture or icon, with an optional outline. The content is clipped to the box, and with a
 * [frame] it is clipped half the frame's width further in, under the middle of the line: so the picture's soft edge
 * never shows outside the frame and the frame is even all round, corners included. [modifier] must give the size.
 */
@Composable
fun FramedBox(
    radius: Dp, modifier: Modifier = Modifier, frame: androidx.compose.foundation.BorderStroke? = null,
    background: Color = Color.Transparent, content: @Composable androidx.compose.foundation.layout.BoxScope.() -> Unit,
) {
    val inset = if (frame != null) frame.width / 2 else 0.dp
    Box(modifier) {
        Box(Modifier.matchParentSize().padding(inset).clip(RoundedCornerShape((radius - inset).coerceAtLeast(0.dp))).background(background),
            contentAlignment = Alignment.Center, content = content)
        if (frame != null) Box(Modifier.matchParentSize().border(frame, RoundedCornerShape(radius)))
    }
}

/** The play badge's size on a picture [side] across: 38% of it, at most 52 dp; none below 40 dp, where it would hide it. */
fun playBadgeSize(side: Dp): Dp = if (side >= 40.dp) minOf(side * 0.38f, 52.dp) else 0.dp

/**
 * A file's picture, drawn the same way everywhere: it fills its rounded box edge to edge (cropped, so no square corner or
 * gap shows), sits cleanly inside its [frame] (see [FramedBox]), and a video carries the play badge ([playBadgeSize]
 * unless [badge] is given).
 */
@Composable
fun FilePicture(
    image: ImageBitmap, video: Boolean, radius: Dp, modifier: Modifier = Modifier,
    fit: Boolean = false, badge: Dp = Dp.Unspecified, frame: androidx.compose.foundation.BorderStroke? = null,
    background: Color = Color(0x26FFFFFF), description: String? = null,
) {
    FramedBox(radius, modifier, frame, background) {
        BoxWithConstraints(Modifier.fillMaxSize()) {
            Image(image, description, Modifier.fillMaxSize(), contentScale = if (fit) ContentScale.Fit else ContentScale.Crop)
            val mark = if (badge != Dp.Unspecified) badge else playBadgeSize(minOf(maxWidth, maxHeight))
            if (video && mark > 0.dp) PlayMark(Modifier.align(Alignment.Center), mark)
        }
    }
}

@Composable
fun PlayMark(modifier: Modifier, size: Dp) {
    Box(modifier.size(size).clip(CircleShape).background(Color(0x99000000)), contentAlignment = Alignment.Center) {
        androidx.compose.foundation.Canvas(Modifier.size(size * 0.38f).offset(x = size * 0.04f)) {
            val path = Path().apply { moveTo(0f, 0f); lineTo(this@Canvas.size.width, this@Canvas.size.height / 2); lineTo(0f, this@Canvas.size.height); close() }
            drawPath(path, Color.White)
        }
    }
}
