package com.fastshare.android

import androidx.compose.foundation.layout.offset
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import android.graphics.Bitmap
import android.net.Uri
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.runtime.mutableStateOf
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.clickable
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.AnimatedVisibility
import com.fastshare.android.receive.FilePreview
import android.os.Build
import android.provider.Settings
import android.util.Size
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.requiredHeight
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.composed
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size as GeoSize
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import kotlin.math.cos
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.fastshare.android.model.UiState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.Locale
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import kotlin.random.Random

// "Develop" tokens, matching the Figma concept file.
private val DBg = Color(0x99070910)
private val DPanel = Color(0x26FFFFFF)
private val DHigh = Color(0x38FFFFFF)
private val DText = Color(0xFFF3F4F8)
private val DMuted = Color(0xFF9BA1B2)
private val DGood = Color(0xFF4FD18B)

/** Every file falls into one of these. Anything not recognised is [Other], which still sends normally. */
enum class FileKind(val label: String, val accent: Color) {
    Photo("Photo", Color(0xFFFF9A62)),
    Video("Video", Color(0xFF7B8CFF)),
    Document("Document", Color(0xFF5FB4FF)),
    Sheet("Spreadsheet", Color(0xFF4FD18B)),
    Slides("Presentation", Color(0xFFFFB547)),
    Audio("Audio", Color(0xFFFF6FB5)),
    Archive("Archive", Color(0xFFC79BFF)),
    App("App", Color(0xFF38D6C9)),
    Code("Code", Color(0xFFA6E36B)),
    Design("Design / 3D", Color(0xFFFF8A8A)),
    Other("File", Color(0xFFE3E5EC)),
    ;

    companion object {
        fun of(name: String, mime: String): FileKind {
            val ext = name.substringAfterLast('.', "").lowercase(Locale.US)
            return when {
                mime.startsWith("image/") || ext in setOf("jpg", "jpeg", "png", "heic", "heif", "webp", "gif", "bmp", "dng", "raw", "cr2", "nef", "arw") -> Photo
                mime.startsWith("video/") || ext in setOf("mp4", "mov", "mkv", "avi", "webm", "m4v", "3gp") -> Video
                mime.startsWith("audio/") || ext in setOf("mp3", "flac", "wav", "aac", "m4a", "ogg", "opus") -> Audio
                ext in setOf("xlsx", "xls", "csv", "ods", "numbers") -> Sheet
                ext in setOf("pptx", "ppt", "key", "odp") -> Slides
                ext in setOf("pdf", "docx", "doc", "rtf", "odt", "md", "txt", "epub") -> Document
                ext in setOf("zip", "rar", "7z", "tar", "gz", "bz2", "xz", "iso") -> Archive
                ext in setOf("apk", "apks", "xapk", "aab", "exe", "msi", "msix", "appx", "dmg") || mime == "application/vnd.android.package-archive" -> App
                ext in setOf("py", "js", "ts", "kt", "java", "c", "cpp", "cs", "go", "rs", "json", "xml", "html", "css", "sh", "log", "yaml", "yml", "sql") -> Code
                ext in setOf("psd", "ai", "fig", "sketch", "svg", "blend", "obj", "stl", "fbx", "gltf", "glb", "ttf", "otf", "dwg") -> Design
                else -> Other
            }
        }
    }
}

/** One file in the transfer, whichever direction it is going. */
data class DevelopItem(val name: String, val size: Long, val mime: String, val uri: Uri?, val folder: String?) {
    val kind = FileKind.of(name, mime)
    val extension = name.substringAfterLast('.', "").uppercase(Locale.US).take(4).ifBlank { "FILE" }
}

/** Should the full-screen Develop view be showing for this state? */
fun showsDevelop(state: UiState): Boolean =
    state.transfer != null || (state.doneTitle != null && developItems(state).isNotEmpty()) ||
        (state.busy && state.activeDeviceId != null)

private fun developItems(state: UiState): List<DevelopItem> {
    val receiving = state.transfer?.receiving ?: (state.doneTitle?.startsWith("Received") == true)
    return if (receiving) state.incomingFiles.map { DevelopItem(it.name, it.size, it.mimeType, null, it.folder) }
    else state.selectedFiles.map { DevelopItem(it.name, it.size, it.mimeType, it.uri, it.folder) }
}

/**
 * The transfer itself: the current file "develops" on screen, driven only by real bytes, with a
 * stream of grains whose density follows the real speed. Nothing here moves on its own.
 */
@Composable
fun DevelopScreen(state: UiState, onStop: () -> Unit, onDone: () -> Unit, onAdd: () -> Unit, onOpenDownloads: () -> Unit) {
    val items = developItems(state)
    val transfer = state.transfer
    val done = state.doneTitle != null && transfer == null
    val receiving = transfer?.receiving ?: (state.doneTitle?.startsWith("Received") == true)
    val total = items.sumOf { it.size }.coerceAtLeast(1)
    val completed = if (done) total else transfer?.completedBytes ?: 0L
    // Which file is moving now, worked out from the real byte count.
    var start = 0L
    var index = items.lastIndex.coerceAtLeast(0)
    for ((i, item) in items.withIndex()) {
        if (completed < start + item.size || i == items.lastIndex) { index = i; break }
        start += item.size
    }
    val current = items.getOrNull(index)
    val fileFraction = when {
        done -> 1f
        current == null || current.size <= 0 -> if (completed >= start) 1f else 0f
        else -> ((completed - start).toFloat() / current.size).coerceIn(0f, 1f)
    }
    val accent by animateColorAsState(current?.kind?.accent ?: Color(0xFF7B8CFF), tween(500), label = "accent")
    val haptics = LocalHapticFeedback.current
    val pulse = remember { Animatable(0f) }
    LaunchedEffect(done) {
        if (done) {
            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
            pulse.snapTo(1f)
            pulse.animateTo(0f, tween(1_100, easing = FastOutSlowInEasing))
        }
    }
    if (!done) BackHandler { }
    val context = LocalContext.current
    val reduceMotion = remember {
        Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
    }
    Box(Modifier.fillMaxSize()) {
        BackdropLayer()
        Box(Modifier.fillMaxSize().background(DBg))
        // Glow taken from the file being moved; it flares once when everything is verified.
        Canvas(Modifier.fillMaxSize()) {
            val center = Offset(size.width / 2, size.height * 0.3f)
            drawCircle(
                Brush.radialGradient(listOf(accent.copy(alpha = 0.30f + 0.35f * pulse.value), Color.Transparent), center, size.width * (0.7f + 0.3f * pulse.value)),
                radius = size.width * (0.7f + 0.3f * pulse.value), center = center,
            )
        }
        // Where the file and its ring sit on screen, so the grains circle it exactly.
        var ringCenter by remember { mutableStateOf<Offset?>(null) }
        if (!done && !reduceMotion) {
            Grains(
                Modifier.fillMaxSize(), accent,
                bytesPerSecond = transfer?.bytesPerSecond ?: 0L, receiving = receiving, center = ringCenter,
            )
        }
        val peerDevice = if (receiving) state.nearbyReceivers.firstOrNull { it.displayName == state.lastSender }
            else state.nearbyReceivers.firstOrNull { it.deviceId == state.activeDeviceId }
        val peer = if (receiving) state.lastSender else peerDevice?.displayName
        val peerIsPhone = peerDevice?.isPhone == true
        // Remember that a direct link was tried, so a fall back to Wi-Fi can be explained (design 10).
        var triedLink by remember { mutableStateOf(false) }
        var fallbackSeen by remember { mutableStateOf(false) }
        val status = state.turboStatus.orEmpty()
        if (transfer == null && (status.contains("direct", true) || status.contains("Joining") || status.contains("Linking"))) triedLink = true
        // Files can be added while sending; they go next, to the same device.
        val added = listOfNotNull(state.addedNotice.takeUnless { receiving }, com.fastshare.android.model.AddedFilesCopy.subtitle(state.addedCount))
            .joinToString("\n").ifEmpty { null }
        val addAction = onAdd.takeIf { state.addedCount != null && !receiving }
        if (transfer == null && !done) {
            Linking(peer, status, added, addAction, onStop)
            return@Box
        }
        val layout = LocalScreenLayout.current
        val roomy = layout.roomy
        // The file's picture is drawn smaller (scaled, once laid out) on a short or very narrow window, so the title,
        // numbers and buttons stay near it instead of a screen's scroll away.
        val stageScale = if (layout.short) 0.55f else ((layout.widthDp - 40) / 300f).coerceIn(0.6f, 1f)
        Column(
            Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing).scrollsUnless(roomy).padding(horizontal = 20.dp).contentColumn(),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Spacer(Modifier.height(16.dp))
            LinkPill(
                when {
                    done -> if (receiving) "Received from ${state.lastSender ?: "nearby device"}" else "Delivered to ${peer ?: "nearby device"}"
                    transfer == null -> state.turboStatus ?: "Connecting…"
                    state.sendingByTap && !receiving -> "Phones touched — sending over " + if (state.viaDirectLink) "the direct link" else "Wi-Fi"
                    else -> (if (state.viaDirectLink) "Direct link" else "Same Wi-Fi") + if (receiving) " · from ${state.lastSender ?: "nearby"}" else ""
                },
                accent, peerIsPhone,
            )
            Spacer(Modifier.height(if (layout.short) 12.dp else 24.dp))
            val stageHeight = if (done && items.size > 1) 268.dp else 232.dp
            Box(
                Modifier.fillMaxWidth().height(stageHeight * stageScale)
                    .onGloballyPositioned { ringCenter = it.boundsInRoot().center },
                contentAlignment = Alignment.Center,
            ) {
              Box(Modifier.requiredHeight(stageHeight).then(if (stageScale < 1f) Modifier.requiredWidth(300.dp) else Modifier).graphicsLayer { scaleX = stageScale; scaleY = stageScale }, contentAlignment = Alignment.Center) {
                when {
                    done && items.size > 1 -> FanStack(items, receiving)
                    current != null -> AnimatedContent(index, transitionSpec = { fadeIn(tween(300)) togetherWith fadeOut(tween(200)) }, label = "file") {
                        // The list can shrink mid-animation; a missing item simply isn't drawn.
                        items.getOrNull(it)?.let { item ->
                            Box(Modifier.opensFile(item, done || it < index, RoundedCornerShape(22.dp))) {
                                Stage(item, if (it == index) fileFraction else 1f, done, receiving, saved = done || it < index)
                            }
                        }
                    }
                }
                if (done && items.size <= 1) DoneOutline(Modifier.size(228.dp))
              }
            }
            Spacer(Modifier.height(20.dp))
            AnimatedContent(if (done) "done" else current?.name.orEmpty(), label = "title") { key ->
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    if (key == "done") {
                        Text(state.doneTitle.orEmpty(), color = DText, fontSize = 30.sp, lineHeight = 36.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
                        Text("Every file passed its integrity check", color = DMuted, fontSize = 14.sp, textAlign = TextAlign.Center)
                    } else {
                        Text(current?.name.orEmpty(), color = DText, fontSize = 18.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        val where = current?.folder?.let { " · in $it" }.orEmpty()
                        Text(
                            if (items.size > 1) "Item ${index + 1} of ${items.size} · ${current?.kind?.label}$where" else "${current?.kind?.label}$where",
                            color = DMuted, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
            Spacer(Modifier.height(12.dp))
            if (done) Summary(state.turboSummary, total)
            else {
                SpeedLine(transfer?.bytesPerSecond ?: 0L, transfer != null)
                Spacer(Modifier.height(18.dp))
                // The liquid pill (as on the PC and the receive bar): fills with the bytes; its X stops the transfer.
                LiquidPill(items, index, current, completed, total, transfer?.bytesPerSecond ?: 0L, peer, receiving, onStop)
                Spacer(Modifier.height(8.dp))
                Text("${bytes(completed)} of ${bytes(total)}", color = DText.copy(alpha = 0.8f), fontSize = 12.sp, fontFamily = FontFamily.Monospace)
            }
            Spacer(Modifier.height(16.dp))
            // A short window scrolls the whole view, so the list gets a height of its own instead of the rest of the screen.
            if (items.size > 1) Queue(items, index, fileFraction, done, receiving, if (roomy) Modifier.weight(1f) else Modifier.heightIn(max = 260.dp))
            else FlexGap(roomy)
            Spacer(Modifier.height(12.dp))
            if (done) {
                AddedLine(added)
                if (receiving) DevelopButton(if (com.fastshare.android.model.SaveFolder.allInGallery(state.incomingFiles)) "Open in Gallery" else "Open Downloads",
                    primary = true, onOpenDownloads)
                DevelopButton(if (receiving) "Done" else "Send more", primary = !receiving, onDone)
            } else {
                AddedLine(added)
                Text("You can leave the app. The transfer keeps going.", color = DMuted, fontSize = 12.sp)
                Spacer(Modifier.height(8.dp))
                StopRow("Stop", addAction, onStop)
            }
            Spacer(Modifier.height(12.dp))
        }
        AnimatedVisibility(
            triedLink && !fallbackSeen && transfer != null && !state.viaDirectLink && !done,
            enter = fadeIn(tween(260)) + slideInVertically { it / 3 }, exit = fadeOut(tween(200)),
        ) {
            // The advice depends on who is on the other side: a phone needs different tips than a PC.
            val otherIsPhone = state.nearbyReceivers.firstOrNull { it.deviceId == state.activeDeviceId }?.isPhone == true
            Fallback(peer, otherIsPhone) { fallbackSeen = true }
        }
    }
}

/**
 * A small icon that says what the status is, instead of a plain dot: a tick once files are in, a link
 * for the direct link, Wi-Fi waves for the router, a turning ring while connecting.
 */
@Composable
private fun StatusIcon(label: String, accent: Color, phone: Boolean) {
    val turn by rememberInfiniteTransition(label = "statusTurn").animateFloat(0f, 360f, infiniteRepeatable(tween(1000, easing = LinearEasing)), label = "turn")
    Canvas(Modifier.size(14.dp)) {
        val w = size.width; val h = size.height
        val stroke = Stroke(1.8.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
        when {
            label.startsWith("Received") || label.startsWith("Delivered") || label.startsWith("Sent") -> if (phone) {
                // The other device: a phone outline...
                drawRoundRect(accent, Offset(w * 0.26f, h * 0.04f), androidx.compose.ui.geometry.Size(w * 0.48f, h * 0.92f),
                    androidx.compose.ui.geometry.CornerRadius(w * 0.12f), style = stroke)
                drawLine(accent, Offset(w * 0.43f, h * 0.8f), Offset(w * 0.57f, h * 0.8f), stroke.width, StrokeCap.Round)
            } else {
                // ...or a laptop: screen and base.
                drawRoundRect(accent, Offset(w * 0.14f, h * 0.16f), androidx.compose.ui.geometry.Size(w * 0.72f, h * 0.52f),
                    androidx.compose.ui.geometry.CornerRadius(w * 0.07f), style = stroke)
                drawLine(accent, Offset(w * 0.02f, h * 0.84f), Offset(w * 0.98f, h * 0.84f), stroke.width, StrokeCap.Round)
            }
            label.startsWith("Direct link") -> {
                // Two links of a chain.
                drawRoundRect(accent, Offset(w * 0.04f, h * 0.36f), androidx.compose.ui.geometry.Size(w * 0.52f, h * 0.3f),
                    androidx.compose.ui.geometry.CornerRadius(h * 0.15f), style = stroke)
                drawRoundRect(accent, Offset(w * 0.44f, h * 0.36f), androidx.compose.ui.geometry.Size(w * 0.52f, h * 0.3f),
                    androidx.compose.ui.geometry.CornerRadius(h * 0.15f), style = stroke)
            }
            label.startsWith("Same Wi-Fi") -> {
                for (r in listOf(0.95f, 0.62f)) drawArc(accent, 225f, 90f, false, Offset(w / 2 - w * r / 2, h * 0.86f - h * r / 2),
                    androidx.compose.ui.geometry.Size(w * r, h * r), style = stroke)
                drawCircle(accent, 1.4.dp.toPx(), Offset(w / 2, h * 0.86f))
            }
            else -> drawArc(accent, turn, 270f, false, Offset(stroke.width, stroke.width),
                androidx.compose.ui.geometry.Size(w - 2 * stroke.width, h - 2 * stroke.width), style = stroke)
        }
    }
}

@Composable
private fun LinkPill(label: String, accent: Color, phone: Boolean = false) {
    Row(
        Modifier.clip(CircleShape).background(DPanel).border(1.dp, DHigh, CircleShape).padding(horizontal = 14.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        StatusIcon(label, accent, phone)
        Text(label, color = DText, fontSize = 13.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun SpeedLine(bytesPerSecond: Long, moving: Boolean) {
    val speed by animateFloatAsState((bytesPerSecond / 1e6).toFloat(), tween(600), label = "speed")
    Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(if (moving) String.format(Locale.US, if (speed < 10) "%.1f" else "%.0f", speed) else "—", color = DText, fontSize = 48.sp, fontWeight = FontWeight.Bold, lineHeight = 52.sp)
        Text("MB/s", color = DText.copy(alpha = 0.75f), fontSize = 17.sp, fontWeight = FontWeight.Medium, modifier = Modifier.padding(bottom = 9.dp))
    }
}

/** The liquid pill: the file's real picture, how far along, and an X to stop. Lavender liquid fills it left to right. */
@Composable
private fun LiquidPill(
    items: List<DevelopItem>, index: Int, current: DevelopItem?, completed: Long, total: Long, bytesPerSecond: Long,
    peer: String?, receiving: Boolean, onStop: () -> Unit,
) {
    val fraction by animateFloatAsState((completed.toFloat() / total).coerceIn(0f, 1f), tween(350, easing = LinearEasing), label = "liquid")
    val shape = FsShape.Card
    BoxWithConstraints(
        Modifier.fillMaxWidth().height(64.dp).clip(shape).background(Color(0xF014151A)).border(1.dp, Color.White.copy(alpha = 0.08f), shape),
    ) {
        Box(
            Modifier.fillMaxHeight().width((maxWidth * fraction).coerceAtLeast(64.dp)).clip(shape)
                .background(Brush.horizontalGradient(listOf(Color(0xFF8AA2FF).copy(alpha = 0.55f), Color(0xFFB79BFF).copy(alpha = 0.85f)))),
        )
        Row(Modifier.fillMaxSize().padding(start = 10.dp, end = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            if (current != null) {
                val preview = rememberRealPreview(current.name, current.mime, current.uri, receiving, saved = !receiving)
                PreviewTile(preview, current.name, current.mime, 44.dp, 13.dp)
            }
            Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                Text(if (items.size > 1) "${items.size} files · ${index + 1} of ${items.size}" else current?.name.orEmpty(),
                    color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                val left = if (bytesPerSecond > 0) (total - completed).coerceAtLeast(0) / bytesPerSecond else -1
                Text(listOfNotNull(peer, "${(fraction * 100).toInt()}%", if (left >= 0) (if (left < 1) "under 1 s left" else "${clock(left)} left") else null).joinToString(" · "),
                    color = Color.White.copy(alpha = 0.8f), fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Box(
                Modifier.padding(start = 4.dp).size(32.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.12f)).clickable(onClick = onStop)
                    .semantics { contentDescription = "Stop" },
                contentAlignment = Alignment.Center,
            ) {
                Canvas(Modifier.size(10.dp)) {
                    val w = 1.8.dp.toPx()
                    drawLine(Color.White, Offset.Zero, Offset(size.width, size.height), w, StrokeCap.Round)
                    drawLine(Color.White, Offset(size.width, 0f), Offset(0f, size.height), w, StrokeCap.Round)
                }
            }
        }
    }
}

@Composable
private fun Summary(summary: String?, total: Long) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        // Too quick to time (a few small files): "Under 1 s" and no speed, rather than "0.0 MB/s" or dashes.
        val parts = com.fastshare.android.model.DoneSummary.parts(summary)
        listOfNotNull(parts.speed?.let { it to "Average" }, parts.time to "Time", bytes(total) to "Size").forEach { (value, label) ->
            Column(
                Modifier.weight(1f).clip(RoundedCornerShape(18.dp)).background(DPanel).border(1.dp, DHigh, RoundedCornerShape(18.dp)).padding(vertical = 14.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(value, color = DText, fontSize = 17.sp, fontWeight = FontWeight.Bold, maxLines = 1, softWrap = false)
                Text(label, color = DMuted, fontSize = 12.sp)
            }
        }
    }
}

@Composable
private fun Queue(items: List<DevelopItem>, index: Int, fraction: Float, done: Boolean, receiving: Boolean, modifier: Modifier) {
    LazyColumn(
        modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(DPanel).border(1.dp, DHigh, RoundedCornerShape(24.dp)).padding(horizontal = 14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        itemsIndexed(items) { i, item ->
            Row(Modifier.fillMaxWidth().padding(vertical = if (i == 0) 12.dp else 0.dp).padding(bottom = if (i == items.lastIndex) 12.dp else 0.dp)
                .opensFile(item, done || i < index), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                val preview = rememberRealPreview(item.name, item.mime, item.uri, receiving, saved = done || i < index)
                PreviewTile(preview, item.name, item.mime, 40.dp, 11.dp)
                Column(Modifier.weight(1f)) {
                    Text(item.name, color = DText, fontSize = 14.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(listOfNotNull(bytes(item.size), item.folder).joinToString(" · "), color = DMuted, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                when {
                    done || i < index -> Text(if (receiving) "Saved" else "Sent", color = DGood, fontFamily = FontFamily.Monospace, fontSize = 12.sp)
                    i == index -> Text("${(fraction * 100).toInt()}%", color = item.kind.accent, fontFamily = FontFamily.Monospace, fontSize = 12.sp)
                    else -> Text("Next", color = DMuted, fontFamily = FontFamily.Monospace, fontSize = 12.sp)
                }
            }
        }
    }
}

/** Tap a finished file to open it in the app the phone uses for it. */
@Composable
private fun Modifier.opensFile(item: DevelopItem, enabled: Boolean, shape: androidx.compose.ui.graphics.Shape = RoundedCornerShape(12.dp)): Modifier {
    val context = LocalContext.current
    return if (!enabled) this else clip(shape).clickable { FileOpen.open(context, item.name, item.mime, item.uri) }
}

/**
 * Several files done: their real pictures fanned out like a hand of cards (the approved "Saved" design),
 * pictures first, the newest in front outlined in green. Tap a card to open that file.
 */
@Composable
private fun FanStack(items: List<DevelopItem>, receiving: Boolean) {
    val pictures = items.filter { it.kind == FileKind.Photo || it.kind == FileKind.Video }
    val shown = (pictures + items.filterNot { it in pictures }).take(4).reversed()
    val angles = listOf(-10f, -6f, -2.5f, 3f).takeLast(shown.size)
    Box(Modifier.size(width = 300.dp, height = 268.dp)) {
        shown.forEachIndexed { i, item ->
            val front = i == shown.lastIndex
            val settle = remember { Animatable(0f) }
            LaunchedEffect(Unit) {
                kotlinx.coroutines.delay(i * 70L)
                settle.animateTo(1f, spring(dampingRatio = 0.62f, stiffness = Spring.StiffnessLow))
            }
            val shape = RoundedCornerShape(22.dp)
            val preview = rememberRealPreview(item.name, item.mime, item.uri, receiving, saved = true)
            val picture = when (preview) {
                is FilePreview.Picture -> preview.image
                is FilePreview.Song -> preview.art
                else -> null
            }
            Box(
                Modifier.align(Alignment.Center)
                    .offset(x = ((i - (shown.size - 1) / 2f) * 22f).dp, y = ((shown.lastIndex - i) * 8f).dp)
                    .graphicsLayer { rotationZ = angles[i] * settle.value; alpha = settle.value.coerceIn(0f, 1f); val k = 0.9f + 0.1f * settle.value; scaleX = k; scaleY = k }
                    .size(width = 178.dp, height = 226.dp).shadow(14.dp, shape).clip(shape)
                    .opensFile(item, true, shape),
            ) {
                // The picture sits inside its outline (FramedBox), so no edge of it shows past the green line.
                val frame = if (front) androidx.compose.foundation.BorderStroke(2.dp, DGood) else androidx.compose.foundation.BorderStroke(1.dp, Color.White.copy(alpha = 0.12f))
                FramedBox(22.dp, Modifier.matchParentSize(), frame, DPanel) {
                    if (picture != null) FilePicture(picture, video = item.kind == FileKind.Video, radius = 22.dp, modifier = Modifier.fillMaxSize(),
                        badge = 44.dp, background = Color.Transparent, description = item.name)
                    else PreviewTile(preview, item.name, item.mime, 178.dp, 22.dp)
                }
            }
        }
        if (items.size > shown.size) Text("+${items.size - shown.size}", color = DText, fontSize = 13.sp, fontWeight = FontWeight.SemiBold,
            modifier = Modifier.align(Alignment.BottomEnd).padding(end = 12.dp).clip(RoundedCornerShape(10.dp)).background(Color(0xCC14151A)).padding(horizontal = 8.dp, vertical = 3.dp))
    }
}

@Composable
private fun DeliveredGrid(items: List<DevelopItem>, receiving: Boolean) {
    val shown = items.take(9)
    Column(verticalArrangement = Arrangement.spacedBy(10.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        shown.chunked(3).forEachIndexed { row, chunk ->
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                chunk.forEachIndexed { col, item ->
                    val appear = remember { Animatable(0f) }
                    LaunchedEffect(Unit) {
                        kotlinx.coroutines.delay(((row * 3 + col) * 45).toLong())
                        appear.animateTo(1f, spring(dampingRatio = 0.6f, stiffness = Spring.StiffnessMediumLow))
                    }
                    Box(Modifier.scale(appear.value).opensFile(item, true, RoundedCornerShape(14.dp))) {
                        PreviewTile(rememberRealPreview(item.name, item.mime, item.uri, receiving, saved = true), item.name, item.mime, 62.dp, 14.dp)
                        // Saved: the tile is outlined in green (no corner badge).
                        Box(Modifier.matchParentSize().border(2.dp, DGood.copy(alpha = appear.value.coerceIn(0f, 1f)), RoundedCornerShape(14.dp)))
                    }
                }
            }
        }
        if (items.size > shown.size) Text("and ${items.size - shown.size} more", color = DMuted, fontSize = 12.sp)
    }
}

@Composable
private fun DoneOutline(modifier: Modifier) {
    // Done: a green line traces once around the saved file instead of a tick badge.
    val draw = remember { Animatable(0f) }
    LaunchedEffect(Unit) { draw.animateTo(1f, tween(700, easing = FastOutSlowInEasing)) }
    Canvas(modifier) {
        val w = 2.5.dp.toPx()
        val outline = Path().apply {
            addRoundRect(androidx.compose.ui.geometry.RoundRect(w / 2, w / 2, size.width - w / 2, size.height - w / 2,
                androidx.compose.ui.geometry.CornerRadius(25.dp.toPx())))
        }
        val measure = PathMeasure().apply { setPath(outline, false) }
        val drawn = Path()
        measure.getSegment(0f, measure.length * draw.value, drawn, true)
        drawPath(drawn, DGood, style = Stroke(w, cap = StrokeCap.Round))
    }
}

/** "2 just added · they go next", while files added to this send wait. */
@Composable
private fun AddedLine(text: String?) {
    if (text == null) return
    Text(text, color = DText, fontSize = 13.sp, fontWeight = FontWeight.Medium, textAlign = TextAlign.Center)
    Spacer(Modifier.height(6.dp))
}

/** Stop, with a small "+ Add" beside it when files can be added to this send. */
@Composable
private fun StopRow(label: String, onAdd: (() -> Unit)?, onStop: () -> Unit) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        if (onAdd != null) DevelopButton("+ Add", primary = true, onAdd, Modifier.width(112.dp))
        DevelopButton(label, primary = false, onStop, Modifier.weight(1f))
    }
}

@Composable
private fun DevelopButton(label: String, primary: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier.fillMaxWidth()) {
    Button(
        onClick = onClick,
        modifier = modifier.height(54.dp).padding(vertical = 3.dp),
        shape = FsShape.Round,
        colors = ButtonDefaults.buttonColors(containerColor = if (primary) DText else DHigh, contentColor = if (primary) DBg else DText),
    ) { Text(label, fontWeight = FontWeight.SemiBold, fontSize = 16.sp) }
}

/**
 * Grains of light in a circle around the file's ring: when sending they leave the ring's edge and drift
 * outward evenly all the way round; when receiving they come in from every side and settle into the ring.
 * How many appear each second follows the real speed; when the transfer stalls, so do they.
 */
@Composable
private fun Grains(modifier: Modifier, color: Color, bytesPerSecond: Long, receiving: Boolean, center: Offset?) {
    // Polar, in dp from the ring's centre: angle, distance, outward speed, turn speed.
    class Grain(var a: Float, var r: Float, val vr: Float, val va: Float, var life: Float, val size: Float)
    val grains = remember { ArrayList<Grain>(220) }
    var frame by remember { mutableLongStateOf(0L) }
    var origin by remember { mutableStateOf(Offset.Zero) }
    // The stream keeps flowing as the speed changes, instead of restarting on every update.
    val rate by rememberUpdatedState((bytesPerSecond / 1e6f * 1.6f).coerceIn(0f, 140f))
    LaunchedEffect(Unit) {
        var last = 0L
        var owed = 0f
        while (true) {
            withFrameNanos { now ->
                val dt = if (last == 0L) 0.016f else ((now - last) / 1e9f).coerceAtMost(0.05f)
                last = now
                owed += rate * dt
                while (owed >= 1f && grains.size < 220) {
                    owed -= 1f
                    val angle = Random.nextFloat() * 2f * PI.toFloat()
                    grains += if (receiving) Grain(
                        a = angle, r = GRAIN_RING_DP + 90f + Random.nextFloat() * 50f,
                        vr = -(55f + Random.nextFloat() * 45f), va = (Random.nextFloat() - 0.5f) * 0.5f,
                        life = 1f, size = 1.5f + Random.nextFloat() * 2.5f,
                    ) else Grain(
                        a = angle, r = GRAIN_RING_DP + Random.nextFloat() * 6f,
                        vr = 30f + Random.nextFloat() * 45f, va = (Random.nextFloat() - 0.5f) * 0.5f,
                        life = 1f, size = 1.5f + Random.nextFloat() * 2.5f,
                    )
                }
                if (owed > 1f) owed = 1f
                val iterator = grains.iterator()
                while (iterator.hasNext()) {
                    val g = iterator.next()
                    g.r += g.vr * dt
                    g.a += g.va * dt
                    g.life -= dt * (if (receiving) 0.55f else 0.75f)
                    val arrived = receiving && g.r <= GRAIN_RING_DP
                    if (g.life <= 0f || arrived) iterator.remove()
                }
                frame = now
            }
        }
    }
    Canvas(modifier.onGloballyPositioned { origin = it.positionInRoot() }) {
        frame
        val c = (center ?: Offset(size.width / 2, size.height * 0.4f)) - origin
        grains.forEach { g ->
            val r = g.r.dp.toPx()
            drawCircle(
                color.copy(alpha = (g.life * 0.9f).coerceIn(0f, 1f)), radius = g.size.dp.toPx(),
                center = Offset(c.x + cos(g.a) * r, c.y + sin(g.a) * r),
            )
        }
    }
}

/** Just outside the 176dp progress ring. */
private const val GRAIN_RING_DP = 94f

/**
 * How a single file develops: its real content sharpens as the real bytes arrive. Photos and video
 * frames come into focus; documents, sheets, slides, songs and apps show their own page, cover or
 * icon. Until something can be read (a received file is still on its way), the file's badge fills.
 */
@Composable
private fun Stage(item: DevelopItem, p: Float, done: Boolean, receiving: Boolean, saved: Boolean) {
    val progress by animateFloatAsState(p, tween(320, easing = LinearEasing), label = "develop")
    val preview = rememberRealPreview(item.name, item.mime, item.uri, receiving, saved = saved || p >= 1f, arriving = receiving && !saved && p < 1f)
    val a = item.kind.accent
    val focus = if (done || saved) 1f else progress
    val blurRadius = 22f * (1f - focus)
    val develop = Modifier.then(
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) Modifier.blur(blurRadius.dp) else Modifier.alpha(0.35f + 0.65f * focus),
    )
    when (preview) {
        is FilePreview.Picture -> Box(Modifier.size(220.dp).clip(RoundedCornerShape(22.dp)).background(DPanel)) {
            Image(preview.image, null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize().then(develop))
            if (item.kind == FileKind.Video) {
                PlayMark(Modifier.align(Alignment.Center), 52.dp)
                Canvas(Modifier.fillMaxWidth().height(5.dp).align(Alignment.BottomCenter)) {
                    drawRect(Color.Black.copy(alpha = 0.4f))
                    drawRect(a, size = size.copy(width = size.width * focus))
                }
            }
        }
        null -> Box(Modifier.size(220.dp), contentAlignment = Alignment.Center) {
            // The progress ring only while the file is moving; once it's done, just the file (no leftover circle).
            if (!done && !saved) Canvas(Modifier.size(176.dp)) {
                drawArc(a.copy(alpha = 0.18f), 0f, 360f, false, style = Stroke(5.dp.toPx()))
                drawArc(a, -90f, 360f * progress, false, style = Stroke(5.dp.toPx(), cap = StrokeCap.Round))
            }
            // Done: the file fills the square, so it sits right inside the green outline.
            val full by animateFloatAsState(if (done || saved) 1f else 0f, spring(dampingRatio = 0.8f, stiffness = Spring.StiffnessMediumLow), label = "fill")
            PreviewTile(null, item.name, item.mime, 104.dp + (116.dp * full), 26.dp - (4.dp * full))
        }
        else -> Box(Modifier.size(232.dp), contentAlignment = Alignment.Center) { PreviewCard(preview, item.name, item.mime, develop) }
    }
}

@Composable
private fun thumbnail(item: DevelopItem): Bitmap? {
    val context = LocalContext.current
    val bitmap by produceState<Bitmap?>(null, item.uri) {
        value = if (item.uri != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q &&
            (item.kind == FileKind.Photo || item.kind == FileKind.Video)
        ) withContext(Dispatchers.IO) {
            runCatching { context.contentResolver.loadThumbnail(item.uri, Size(480, 480), null) }.getOrNull()
        } else null
    }
    return bitmap
}

/** Type illustrations from the "Any file" page of the Figma file, drawn so they fill with [p]. */
private fun DrawScope.drawKind(kind: FileKind, p: Float, a: Color) {
    val w = size.width
    val h = size.height
    val r = CornerRadius(14.dp.toPx())
    val pending = DHigh
    when (kind) {
        FileKind.Photo, FileKind.Video -> {
            drawRoundRect(Brush.verticalGradient(listOf(Color(0xFF2A1B5E), a, Color(0xFFFFD08A))), alpha = 0.25f + 0.75f * p, cornerRadius = r)
            if (kind == FileKind.Video) drawRect(a, Offset(0f, h - 8f), GeoSize(w * p, 8f))
        }
        FileKind.Document -> {
            val left = w * 0.18f
            drawRoundRect(Color(0xFFF3F4F8), Offset(left, 0f), GeoSize(w * 0.64f, h), r)
            drawRoundRect(Color(0xFF14161F), Offset(left + 18f, 24f), GeoSize(w * 0.32f, 12f), CornerRadius(4f))
            val lines = 14
            repeat(lines) { i ->
                val lw = w * 0.64f * listOf(0.8f, 0.74f, 0.78f, 0.5f)[i % 4] - 24f
                drawRoundRect(if (i.toFloat() / lines < p) Color(0xFF3A4258) else Color(0xFFDADDE6), Offset(left + 18f, 56f + i * (h - 76f) / lines), GeoSize(lw, 7f), CornerRadius(3f))
            }
        }
        FileKind.Sheet -> {
            val cols = 4; val rows = 9
            val cw = w / cols; val ch = h / rows
            for (row in 0 until rows) for (col in 0 until cols) {
                val on = (row * cols + col).toFloat() / (rows * cols) < p
                drawRoundRect(if (row == 0) a else if (on) a.copy(alpha = 0.45f) else pending, Offset(col * cw + 3f, row * ch + 3f), GeoSize(cw - 6f, ch - 6f), CornerRadius(4f))
            }
        }
        FileKind.Slides -> repeat(3) { i ->
            val on = i.toFloat() / 3 < p
            drawRoundRect(if (on) Color(0xFFFFF4E0) else pending, Offset(i * w * 0.1f, h * 0.12f + i * h * 0.16f), GeoSize(w * 0.78f, h * 0.48f), r)
            if (on) drawRoundRect(a, Offset(i * w * 0.1f + w * 0.52f, h * 0.36f + i * h * 0.16f), GeoSize(w * 0.18f, h * 0.18f), CornerRadius(6f))
        }
        FileKind.Audio -> {
            val bars = 30
            repeat(bars) { i ->
                val bh = h * (0.18f + abs(sin(i * 0.55f)) * 0.5f + (i * 37 % 11) / 60f)
                drawRoundRect(if (i.toFloat() / bars < p) a else pending, Offset(i * w / bars + 1f, (h - bh) / 2), GeoSize(w / bars - 3f, bh), CornerRadius(4f))
            }
        }
        FileKind.Archive -> {
            drawRoundRect(Color(0xFF2A2440), Offset(w * 0.15f, h * 0.38f), GeoSize(w * 0.7f, h * 0.58f), r)
            drawRect(a.copy(alpha = 0.35f), Offset(w * 0.46f, h * 0.38f), GeoSize(w * 0.08f, h * 0.58f))
            repeat(5) { i ->
                val on = i.toFloat() / 5 < p
                val drop = if (on) h * 0.22f else 0f
                drawRoundRect(a.copy(alpha = if (on) 1f else 0.25f), Offset(w * (0.14f + i * 0.15f), h * 0.02f + drop), GeoSize(w * 0.12f, h * 0.15f), CornerRadius(6f))
            }
        }
        FileKind.App -> {
            val n = 4; val s = w * 0.2f; val gap = 4f
            val ox = (w - n * s - (n - 1) * gap) / 2
            for (i in 0 until n * n) {
                val x = i % n; val y = i / n
                val on = i.toFloat() / (n * n) < p
                drawRoundRect(if (on) a else pending, Offset(ox + x * (s + gap), ox + y * (s + gap)), GeoSize(s, s), CornerRadius(if ((x == 0 || x == n - 1) && (y == 0 || y == n - 1)) 18f else 6f))
            }
        }
        FileKind.Code -> {
            drawRoundRect(Color(0xFF101219), cornerRadius = r)
            val lines = 9
            repeat(lines) { i ->
                val lw = w * listOf(0.55f, 0.7f, 0.45f, 0.62f, 0.5f, 0.38f, 0.66f, 0.42f, 0.2f)[i]
                val on = i.toFloat() / lines < p
                drawRoundRect(if (on) listOf(a, Color(0xFF5FB4FF), Color(0xFFC79BFF))[i % 3] else pending, Offset(26f + (if (i in 1..6) 22f else 0f), 22f + i * (h - 40f) / lines), GeoSize(lw, 9f), CornerRadius(4f))
            }
        }
        FileKind.Design -> {
            val top = Path().apply { moveTo(w / 2, h * 0.12f); lineTo(w * 0.82f, h * 0.3f); lineTo(w / 2, h * 0.48f); lineTo(w * 0.18f, h * 0.3f); close() }
            val leftFace = Path().apply { moveTo(w * 0.18f, h * 0.3f); lineTo(w / 2, h * 0.48f); lineTo(w / 2, h * 0.88f); lineTo(w * 0.18f, h * 0.7f); close() }
            val rightFace = Path().apply { moveTo(w * 0.82f, h * 0.3f); lineTo(w / 2, h * 0.48f); lineTo(w / 2, h * 0.88f); lineTo(w * 0.82f, h * 0.7f); close() }
            drawPath(rightFace, a, alpha = 0.18f * p)
            drawPath(top, a, alpha = 0.55f * p)
            drawPath(leftFace, a, alpha = 0.85f * p)
            listOf(top, leftFace, rightFace).forEach { drawPath(it, a.copy(alpha = 0.9f), style = Stroke(2.dp.toPx(), join = StrokeJoin.Round)) }
        }
        FileKind.Other -> {
            val vessel = GeoSize(w * 0.56f, h * 0.86f)
            val origin = Offset((w - vessel.width) / 2, (h - vessel.height) / 2)
            // A frosted page that fills with colour as the bytes arrive, so it never looks empty.
            drawRoundRect(Color.White.copy(alpha = 0.10f), origin, vessel, CornerRadius(26f))
            drawRoundRect(Color.White.copy(alpha = 0.35f), origin, vessel, CornerRadius(26f), style = Stroke(1.5.dp.toPx()))
            val fold = vessel.width * 0.24f
            drawPath(Path().apply {
                moveTo(origin.x + vessel.width - fold, origin.y)
                lineTo(origin.x + vessel.width - fold, origin.y + fold)
                lineTo(origin.x + vessel.width, origin.y + fold)
            }, Color.White.copy(alpha = 0.45f), style = Stroke(1.5.dp.toPx(), join = StrokeJoin.Round))
            repeat(4) { i ->
                drawRoundRect(Color.White.copy(alpha = 0.22f), Offset(origin.x + vessel.width * 0.16f, origin.y + fold + 26f + i * 30f),
                    GeoSize(vessel.width * (if (i == 3) 0.4f else 0.62f), 8f), CornerRadius(4f))
            }
            val level = vessel.height * p
            val outline = Path().apply { addRoundRect(androidx.compose.ui.geometry.RoundRect(origin.x, origin.y, origin.x + vessel.width, origin.y + vessel.height, CornerRadius(26f))) }
            val wave = Path().apply {
                val y0 = origin.y + vessel.height - level
                moveTo(origin.x, y0)
                var x = 0f
                while (x <= vessel.width) {
                    lineTo(origin.x + x, y0 + sin(x / vessel.width * 2 * PI.toFloat() * 1.5f) * 6f)
                    x += 6f
                }
                lineTo(origin.x + vessel.width, origin.y + vessel.height)
                lineTo(origin.x, origin.y + vessel.height)
                close()
            }
            clipPath(outline) { drawPath(wave, Brush.verticalGradient(listOf(a, Color(0xFF7D8394)))) }
            drawRoundRect(a.copy(alpha = 0.4f), origin, vessel, CornerRadius(26f), style = Stroke(1.5.dp.toPx()))
        }
    }
}

private fun bytes(value: Long): String = com.fastshare.android.model.Sizes.format(value)

private fun clock(seconds: Long): String = if (seconds >= 60) "${seconds / 60}:${String.format(Locale.US, "%02d", seconds % 60)}" else "${seconds}s"


/** 02 · Linking: what is happening while the direct link is set up, step by step. */
@Composable
private fun Linking(peer: String?, status: String, added: String?, onAdd: (() -> Unit)?, onCancel: () -> Unit) {
    // No link is being set up (another phone, or plain Wi-Fi): the other side only has to accept.
    val linking = status.contains("direct", true) || status.contains("Joining", true) ||
        status.contains("Linking", true) || status.contains("Opening", true) || status.contains("Waiting for files", true)
    val step = when {
        status.contains("Waiting", true) || status.contains("Sending", true) -> 2
        status.contains("direct", true) || status.contains("Joining", true) || status.contains("Linking", true) || status.contains("Opening", true) -> 1
        else -> 0
    }
    val spin = rememberInfiniteTransition(label = "linking").animateFloat(0f, 360f, infiniteRepeatable(tween(1_200, easing = LinearEasing)), label = "spin")
    val roomy = LocalScreenLayout.current.roomy
    Column(
        Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing).scrollsUnless(roomy).padding(horizontal = 20.dp).contentColumn(),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        FlexGap(roomy)
        Box(Modifier.size(112.dp), contentAlignment = Alignment.Center) {
            Canvas(Modifier.fillMaxSize()) {
                drawArc(DHigh, 0f, 360f, false, style = Stroke(4.dp.toPx()))
                drawArc(Color(0xFFC79BFF), spin.value, 90f, false, style = Stroke(4.dp.toPx(), cap = StrokeCap.Round))
            }
            Box(Modifier.size(84.dp).clip(CircleShape).background(DPanel), contentAlignment = Alignment.Center) {
                Canvas(Modifier.size(34.dp)) {
                    val w = size.width
                    val h = size.height
                    val stroke = Stroke(2.2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
                    drawRoundRect(
                        DText, Offset(w * 0.1f, h * 0.18f), androidx.compose.ui.geometry.Size(w * 0.8f, h * 0.5f),
                        androidx.compose.ui.geometry.CornerRadius(3.dp.toPx()), style = stroke,
                    )
                    drawLine(DText, Offset(0f, h * 0.82f), Offset(w, h * 0.82f), 2.2.dp.toPx(), StrokeCap.Round)
                }
            }
        }
        Spacer(Modifier.height(28.dp))
        Text(if (linking) "Linking to ${peer ?: "your device"}" else "Waiting for ${peer ?: "the other device"}",
            color = DText, fontSize = 22.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center)
        Spacer(Modifier.height(10.dp))
        Text(
            if (linking) "Connecting directly over private 5 GHz Wi-Fi. Your phone rejoins your normal Wi-Fi when the transfer ends."
            else "${peer ?: "They"} needs to accept on their screen. Files start moving the moment they do.",
            color = DMuted, fontSize = 15.sp, lineHeight = 21.sp, textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(26.dp))
        if (linking) Column(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(DPanel).border(1.dp, DHigh, RoundedCornerShape(24.dp))
                .padding(horizontal = 18.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            listOf("Found on your Wi-Fi", "Opening direct link", "Encrypting session").forEachIndexed { i, label ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(22.dp), contentAlignment = Alignment.Center) {
                        Box(Modifier.size(width = if (i == step) 16.dp else 12.dp, height = 3.dp).clip(RoundedCornerShape(2.dp))
                            .background(when { i < step -> DGood; i == step -> Color(0xFFC79BFF); else -> DMuted.copy(alpha = 0.4f) }))
                    }
                    Text(label, color = if (i <= step) DText else DMuted, fontSize = 14.sp, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f).padding(start = 14.dp))
                    Text(when { i < step -> "Done"; i == step -> "…"; else -> "Next" }, color = DMuted, fontSize = 12.sp)
                }
            }
        }
        FlexGap(roomy)
        AddedLine(added)
        StopRow("Cancel", onAdd, onCancel)
        Spacer(Modifier.height(12.dp))
    }
}

/** 10 · Fallback: the direct link didn't start, so the files go through the router instead. */
@Composable
private fun Fallback(peer: String?, otherIsPhone: Boolean, onContinue: () -> Unit) {
    val amber = Color(0xFFFFB547)
    // Fully solid: with a see-through panel the transfer screen behind (speed, file name, progress) showed through the tips
    // and the two texts overlapped.
    Box(Modifier.fillMaxSize().background(Color(0xFF070910)).clickable(remember { MutableInteractionSource() }, null) {}) {
        val roomy = LocalScreenLayout.current.roomy
        Column(
            Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing).scrollsUnless(roomy).padding(horizontal = 20.dp).contentColumn(),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Spacer(Modifier.height(16.dp))
            LinkPill("Same Wi-Fi · ${peer ?: "nearby device"}", amber)
            FlexGap(roomy)
            Box(Modifier.size(68.dp).clip(CircleShape).background(amber.copy(alpha = 0.14f)), contentAlignment = Alignment.Center) {
                Canvas(Modifier.size(30.dp)) {
                    val w = size.width
                    val h = size.height
                    val stroke = Stroke(2.4.dp.toPx(), cap = StrokeCap.Round)
                    for (r in listOf(1.1f, 0.72f, 0.36f)) {
                        drawArc(amber, 225f, 90f, false, Offset(w / 2 - w * r / 2, h * 0.8f - h * r / 2), androidx.compose.ui.geometry.Size(w * r, h * r), style = stroke)
                    }
                    drawCircle(amber, 2.4.dp.toPx(), Offset(w / 2, h * 0.8f))
                }
            }
            Spacer(Modifier.height(18.dp))
            Text("Using your Wi-Fi instead", color = DText, fontSize = 22.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(10.dp))
            Text(
                if (otherIsPhone) "The direct link to ${peer ?: "that phone"} couldn't start, so this transfer goes through your router. It still works, just slower. Nothing to do."
                else "The direct link couldn't start, so this transfer goes through your router. It still works, just slower. Nothing to do.",
                color = DMuted, fontSize = 14.sp, lineHeight = 20.sp, textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(24.dp))
            Column(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(DPanel).border(1.dp, DHigh, RoundedCornerShape(24.dp)).padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Text("For full speed next time", color = DText, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                // Phone to phone: both are already on Wi-Fi, so say what really helps. Sending the other way can link when this way
                // does not (the join is picky on some phones), and the app must be open on both phones for the first seconds.
                val tips = if (otherIsPhone) listOf("Keep FastShare open on both phones while they link", "Try sending from the other phone: it can link when this way does not", "Keep the two phones close together")
                else listOf("Keep Wi-Fi turned on on both devices", "Let your PC start its mobile hotspot", "Stay within a few metres")
                tips.forEach {
                    Text(it, color = DMuted, fontSize = 13.sp)
                }
            }
            FlexGap(roomy)
            DevelopButton("Continue", primary = true, onContinue)
            Spacer(Modifier.height(12.dp))
        }
    }
}

/** Takes the free height on a roomy window; on a short one (which scrolls instead) a fixed gap. */
@Composable
private fun androidx.compose.foundation.layout.ColumnScope.FlexGap(roomy: Boolean, gap: androidx.compose.ui.unit.Dp = 16.dp) =
    Spacer(if (roomy) Modifier.weight(1f) else Modifier.height(gap))

/** Scrolls when the window (or the text size) leaves no room to fit everything. */
private fun Modifier.scrollsUnless(roomy: Boolean): Modifier =
    if (roomy) this else composed { verticalScroll(androidx.compose.foundation.rememberScrollState()) }
