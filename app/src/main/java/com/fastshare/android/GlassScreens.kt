package com.fastshare.android

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.fastshare.android.model.Filter
import com.fastshare.android.model.History
import com.fastshare.android.model.HistoryEntry
import com.fastshare.android.model.IncomingOffer
import com.fastshare.android.model.UiState
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

// Readable (4.5:1) on veiled glass even over the bright horizon of the backdrop; see GlassContrast.
private val Muted = Color(com.fastshare.android.model.GlassContrast.MUTED_ON_GLASS)
private val Veil = Color(com.fastshare.android.model.GlassContrast.VEIL_ALPHA shl 24)
private val Good = Color(0xFF4FD18B)
private val Accent = Color(0xFFAFC6FF)

@Composable
private fun GlassCard(modifier: Modifier = Modifier, radius: Int = 24, veil: Boolean = false, content: @Composable () -> Unit) {
    // [veil]: a light dark layer for cards with small text, so it stays readable over the bright part of the wallpaper.
    val shape = RoundedCornerShape(radius.dp)
    Column(modifier.fillMaxWidth().glass(shape).then(if (veil) Modifier.background(Veil, shape) else Modifier)) { content() }
}

fun groupBytes(bytes: Long): String {
    if (bytes < 1000) return "$bytes B"
    val units = arrayOf("KB", "MB", "GB", "TB")
    var value = bytes.toDouble(); var i = -1
    do { value /= 1000.0; i++ } while (value >= 1000 && i < units.lastIndex)
    return String.format(Locale.US, "%.1f %s", value, units[i])
}

private fun speed(bytesPerSecond: Long) = String.format(Locale.US, if (bytesPerSecond < 10_000_000) "%.1f MB/s" else "%.0f MB/s", bytesPerSecond / 1e6)

private fun dayLabel(time: Long, short: Boolean = false): String {
    val day = Calendar.getInstance().apply { timeInMillis = time }
    val today = Calendar.getInstance()
    fun same(a: Calendar, b: Calendar) = a.get(Calendar.YEAR) == b.get(Calendar.YEAR) && a.get(Calendar.DAY_OF_YEAR) == b.get(Calendar.DAY_OF_YEAR)
    if (same(day, today)) return "Today"
    today.add(Calendar.DAY_OF_YEAR, -1)
    if (same(day, today)) return "Yesterday"
    return SimpleDateFormat(if (short) "EEE" else "EEEE, d MMM", Locale.getDefault()).format(Date(time))
}

/** One finished transfer. A received photo, video or app shows its real picture once it is saved. */
@Composable
private fun HistoryRow(entry: HistoryEntry, short: Boolean) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val uri = remember(entry.firstUri) { entry.firstUri?.let(android.net.Uri::parse) }
    // A received contact opens as its card, with Save contact.
    val contact = entry.received && entry.folder == null && entry.count == 1 &&
        com.fastshare.android.model.VCard.isContactFile(entry.firstName, entry.firstMime)
    var showContact by remember { mutableStateOf(false) }
    if (showContact) com.fastshare.android.ReceivedContactDialog(entry.firstName) { showContact = false }
    // Tap to open the file (a whole folder opens the FastShare downloads).
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).clickable {
            if (entry.folder != null) com.fastshare.android.FileOpen.showDownloads(context)
            else if (contact) showContact = true
            else com.fastshare.android.FileOpen.open(context, entry.firstName, entry.firstMime, uri)
        }.padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        val preview = if (entry.folder == null) rememberRealPreview(entry.firstName, entry.firstMime, uri, receiving = entry.received, saved = true) else null
        PreviewTile(preview, entry.firstName, entry.firstMime, 44.dp, 12.dp, folder = entry.folder != null)
        Column(Modifier.weight(1f)) {
            val title = entry.folder ?: (entry.firstName + if (entry.count > 1) " + ${entry.count - 1}" else "")
            Text(title, fontWeight = FontWeight.Medium, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            val parts = buildList {
                if (!short) add(if (entry.received) "From ${entry.peer}" else "Sent to ${entry.peer}")
                if (entry.folder != null) add("${String.format(Locale.US, "%,d", entry.count)} files")
                add(groupBytes(entry.bytes))
                if (short) add(dayLabel(entry.time, short = true))
                else entry.speed?.takeIf { entry.bytes > 20_000_000 }?.let { add(speed(it)) }
            }
            Text(parts.joinToString(" · "), color = Muted, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** 05 · "Recently received", under Ready to receive. */
@Composable
fun RecentlyReceived(state: UiState, onSeeAll: () -> Unit) {
    val recent = state.history.filter { it.received }.take(3)
    GlassCard(veil = true) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Recently received", fontWeight = FontWeight.SemiBold, fontSize = 17.sp, modifier = Modifier.weight(1f))
                if (state.history.isNotEmpty()) {
                    Text("See all", color = Accent, fontSize = 14.sp, fontWeight = FontWeight.Medium,
                        modifier = Modifier.clip(CircleShape).clickable(onClick = onSeeAll).padding(horizontal = 6.dp, vertical = 4.dp))
                }
            }
            if (recent.isEmpty()) Text("Nothing yet. Files you receive show up here.", color = FsSoftText, fontSize = 13.sp)
            recent.forEach { HistoryRow(it, short = true) }
        }
    }
}

/** The search box on the History tab: a magnifier, what you typed and a clear button, on glass. */
@Composable
private fun HistorySearchField(query: String, onQuery: (String) -> Unit) {
    val line = Color(0xD9FFFFFF)
    Row(
        Modifier.fillMaxWidth().height(48.dp).glass(CircleShape).padding(start = 16.dp, end = 6.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        androidx.compose.foundation.Canvas(Modifier.size(20.dp)) {
            val w = size.width
            val stroke = androidx.compose.ui.graphics.drawscope.Stroke(1.8.dp.toPx(), cap = androidx.compose.ui.graphics.StrokeCap.Round)
            drawCircle(line, radius = w * 0.3f, center = androidx.compose.ui.geometry.Offset(w * 0.43f, w * 0.43f), style = stroke)
            drawLine(line, androidx.compose.ui.geometry.Offset(w * 0.66f, w * 0.66f), androidx.compose.ui.geometry.Offset(w * 0.9f, w * 0.9f), stroke.width, androidx.compose.ui.graphics.StrokeCap.Round)
        }
        androidx.compose.foundation.text.BasicTextField(
            value = query, onValueChange = onQuery, singleLine = true,
            textStyle = androidx.compose.ui.text.TextStyle(color = Color.White, fontSize = 15.sp),
            cursorBrush = androidx.compose.ui.graphics.SolidColor(Color.White),
            modifier = Modifier.weight(1f),
            decorationBox = { inner ->
                Box(contentAlignment = Alignment.CenterStart) {
                    if (query.isEmpty()) Text("Search files or devices", color = Muted, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    inner()
                }
            },
        )
        if (query.isNotEmpty()) {
            Box(
                Modifier.size(36.dp).clip(CircleShape).clickable { onQuery("") }.semantics { contentDescription = "Clear search" },
                contentAlignment = Alignment.Center,
            ) {
                androidx.compose.foundation.Canvas(Modifier.size(12.dp)) {
                    val stroke = 1.8.dp.toPx()
                    drawLine(line, androidx.compose.ui.geometry.Offset(0f, 0f), androidx.compose.ui.geometry.Offset(size.width, size.height), stroke, androidx.compose.ui.graphics.StrokeCap.Round)
                    drawLine(line, androidx.compose.ui.geometry.Offset(size.width, 0f), androidx.compose.ui.geometry.Offset(0f, size.height), stroke, androidx.compose.ui.graphics.StrokeCap.Round)
                }
            }
        }
    }
}

/** 07 · History, in the app's glass style, with search (26 · 11). */
@Composable
fun HistoryTab(state: UiState) {
    var filter by rememberSaveable { mutableStateOf(Filter.All) }
    var query by rememberSaveable { mutableStateOf("") }
    val shown = remember(state.history, query, filter) { History.filter(state.history, query, filter) }
    // A lazy list: only the rows on screen are built (and load their previews), not all 200 at once.
    androidx.compose.foundation.lazy.LazyColumn(
        Modifier.fillMaxSize(),
        // Each item sits in the same centred column, at most 600 dp, as the other tabs; the whole width still scrolls.
        contentPadding = androidx.compose.foundation.layout.PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 20.dp),
    ) {
      item(key = "header") {
       Column(Modifier.fillMaxWidth().contentColumn(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        HistorySearchField(query) { query = it }
        // Each filter takes a quarter of the row; with large text they grow to fit their label and the row scrolls sideways.
        androidx.compose.foundation.layout.BoxWithConstraints(Modifier.fillMaxWidth().heightIn(min = 44.dp).glass(CircleShape)) {
            val quarter = (maxWidth - 8.dp) / Filter.entries.size
            Row(Modifier.horizontalScroll(rememberScrollState()).padding(4.dp)) {
                Filter.entries.forEach { f ->
                    val fill by animateColorAsState(if (f == filter) Color.White else Color.Transparent, label = "seg")
                    Box(
                        Modifier.widthIn(min = quarter).heightIn(min = 36.dp).clip(CircleShape).background(fill).clickable { filter = f }
                            .padding(horizontal = 12.dp, vertical = 4.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(f.label, color = if (f == filter) Color(0xFF101318) else Color(0xD9FFFFFF), fontSize = 13.sp, fontWeight = FontWeight.SemiBold,
                            maxLines = 1, softWrap = false)
                    }
                }
            }
        }
        val searching = query.isNotBlank() || filter != Filter.All
        if (state.history.isNotEmpty()) Text(
            if (searching) "${shown.size} of ${state.history.size} ${if (state.history.size == 1) "transfer" else "transfers"}"
            else "${state.history.size} ${if (state.history.size == 1) "transfer" else "transfers"} · ${groupBytes(state.history.sumOf { it.bytes })} moved",
            color = Muted, fontSize = 13.sp, modifier = Modifier.padding(horizontal = 4.dp),
        )
        if (shown.isEmpty()) {
            GlassCard(veil = true) {
                Text(
                    when {
                        state.history.isNotEmpty() -> "No transfers match."
                        else -> "Every transfer you make appears here."
                    },
                    color = Muted, fontSize = 14.sp, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth().padding(28.dp),
                )
            }
        }
       }
      }
        shown.groupBy { dayLabel(it.time) }.forEach { (day, entries) ->
            item(key = "day-$day") {
                Text(day, color = Muted, fontSize = 13.sp, fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.fillMaxWidth().contentColumn().fillMaxWidth().padding(start = 4.dp, top = 16.dp, bottom = 10.dp))
            }
            // One card per day, built a row at a time: only rows on screen are created.
            items(entries.size, key = { "e-$day-$it-${entries[it].time}" }) { i ->
                val first = i == 0; val last = i == entries.lastIndex
                val shape = RoundedCornerShape(topStart = if (first) 24.dp else 0.dp, topEnd = if (first) 24.dp else 0.dp,
                    bottomStart = if (last) 24.dp else 0.dp, bottomEnd = if (last) 24.dp else 0.dp)
                Box(Modifier.fillMaxWidth().contentColumn().fillMaxWidth().glassSlice(first, last).background(Veil, shape)
                    .padding(start = 16.dp, end = 16.dp, top = if (first) 13.dp else 3.dp, bottom = if (last) 13.dp else 3.dp)) {
                    HistoryRow(entries[i], short = false)
                }
            }
        }
    }
}

/**
 * 06 · Incoming (Penpot 26 · 1): who is sending, then up to four tiles with the sender's previews of photos and videos and an
 * amber mark on apps and programs, a warning when one is included, Decline / Accept, and "Decline and block" for a device that
 * isn't paired.
 */
@Composable
fun IncomingSheet(offer: IncomingOffer?, canTrust: Boolean, onAccept: () -> Unit, onReject: () -> Unit, onAlways: () -> Unit,
                  onSnapCatch: (() -> Unit)? = null, onBlock: (() -> Unit)? = null, senderIsPhone: Boolean = false) {
    val haptics = LocalHapticFeedback.current
    var shown by remember { mutableStateOf<IncomingOffer?>(null) }
    if (offer != null) shown = offer
    LaunchedEffect(offer) { if (offer != null) haptics.performHapticFeedback(HapticFeedbackType.LongPress) }
    if (offer != null) BackHandler(onBack = onReject)
    AnimatedVisibility(offer != null, enter = fadeIn(tween(200)), exit = fadeOut(tween(200))) {
        Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.42f)).clickable(remember { MutableInteractionSource() }, null) {})
    }
    Box(Modifier.fillMaxSize().windowInsetsPadding(androidx.compose.foundation.layout.WindowInsets.safeDrawing), contentAlignment = Alignment.BottomCenter) {
        AnimatedVisibility(
            offer != null,
            enter = slideInVertically(spring(dampingRatio = 0.86f, stiffness = Spring.StiffnessLow)) { it } + fadeIn(tween(120)),
            exit = slideOutVertically(tween(220)) { it } + fadeOut(tween(180)),
        ) {
            val current = shown ?: return@AnimatedVisibility
            data class Row(val name: String, val mime: String, val detail: String, val folder: Boolean)
            val rows = buildList {
                val folders = LinkedHashMap<String, MutableList<com.fastshare.android.model.OfferedFile>>()
                current.files.forEach { f ->
                    val top = f.folder?.substringBefore('/')
                    if (top != null) folders.getOrPut(top) { mutableListOf() }.add(f)
                    else add(Row(f.name, f.mimeType, "${com.fastshare.android.receive.FileKind.of(f.name, f.mimeType).noun} · ${groupBytes(f.size)}", false))
                }
                folders.forEach { (name, files) -> add(0, Row(name, "", "Folder · ${String.format(Locale.US, "%,d", files.size)} files", true)) }
            }
            // The sender's previews, decoded off the main thread; any that won't decode are just not shown.
            val pictures by produceState(emptyMap<String, ImageBitmap>(), current) {
                value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
                    OfferPictures.decodeAll(current.previews).mapValues { (_, bitmap) -> bitmap.asImageBitmap() }
                }
            }
            val riskyNote = com.fastshare.android.model.RiskyFiles.note(current.files.map { it.name })
            val layout = com.fastshare.android.LocalScreenLayout.current
            // A short window, or text so large the buttons stack: the sheet drops its handle, the badge shrinks, the name leads,
            // the risky-file note comes right under it, and the smaller links scroll with the details, so who is sending and
            // any warning stay in view above Decline and Accept. Sideways, details and buttons sit side by side.
            val tight = layout.short || layout.stackButtons
            val sideBySide = tight && layout.heroBeside
            val count = if (rows.size == 1) "1 item" else "${rows.size} items"
            val total = groupBytes(current.files.sumOf { it.size })
            val summary = if (current.paired) "$count · $total · to ${com.fastshare.android.model.SaveFolder.describe(current.files)}" else "Not paired · $count · $total"
            val snap = current.sentWithSnap && onSnapCatch != null
            val blockable = onBlock != null && !current.paired && current.senderFingerprint != null
            val note: @Composable (Int) -> Unit = { lines ->
                if (riskyNote != null) Text(riskyNote, color = Color(0xFFFFF1DC), fontSize = 13.sp, lineHeight = 18.sp, maxLines = lines, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Color(0x33F5A524))
                        .border(1.dp, ChipAmber.copy(alpha = 0.45f), RoundedCornerShape(14.dp))
                        .padding(horizontal = 14.dp, vertical = 10.dp))
            }
            val previews: @Composable () -> Unit = {
                PreviewRow(rows.take(4).map { r ->
                    PreviewRowTile(r.name, r.mime, r.folder, if (r.folder) null else pictures[r.name],
                        if (!r.folder && com.fastshare.android.model.RiskyFiles.isRisky(r.name)) com.fastshare.android.model.RiskyFiles.label(r.name) else null)
                })
            }
            val snapButton: @Composable () -> Unit = {
                // The camera only starts when this is tapped, never on its own.
                Button(onClick = { onSnapCatch?.invoke() }, modifier = Modifier.fillMaxWidth().heightIn(min = if (tight) 46.dp else 54.dp), shape = FsShape.Round,
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFB79BFF), contentColor = Color(0xFF14101F))) {
                    Text("Snap to catch", fontWeight = FontWeight.SemiBold, fontSize = 16.sp, maxLines = 1, softWrap = false)
                }
            }
            val decline: @Composable (Modifier) -> Unit = { m ->
                TextButton(onClick = onReject, modifier = m.heightIn(min = if (tight) 46.dp else 54.dp).glass(FsShape.Round), shape = FsShape.Round) {
                    Text("Decline", fontWeight = FontWeight.SemiBold, fontSize = 16.sp, color = Color.White, maxLines = 1, softWrap = false)
                }
            }
            val accept: @Composable (Modifier) -> Unit = { m ->
                Button(onClick = onAccept, modifier = m.heightIn(min = if (tight) 46.dp else 54.dp), shape = FsShape.Round,
                    colors = ButtonDefaults.buttonColors(containerColor = Color.White, contentColor = Color(0xFF101318))) {
                    Text("Accept", fontWeight = FontWeight.SemiBold, fontSize = 16.sp, maxLines = 1, softWrap = false)
                }
            }
            val links: @Composable () -> Unit = {
                if (canTrust) {
                    TextButton(onClick = onAlways, modifier = Modifier.padding(top = 4.dp)) {
                        Text("Always accept from ${current.senderName}", color = Accent, fontSize = 14.sp, fontWeight = FontWeight.Medium,
                            maxLines = 2, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
                    }
                }
                // Only for a device that isn't paired: a paired one is removed from My devices instead.
                if (blockable) {
                    TextButton(onClick = { onBlock?.invoke() }, modifier = Modifier.padding(top = if (canTrust) 0.dp else 4.dp)) {
                        Text("Decline and block ${current.senderName}", color = Muted, fontSize = 14.sp, fontWeight = FontWeight.Medium,
                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
            val sheet = Modifier.widthIn(max = com.fastshare.android.model.ScreenLayout.SHEET_MAX_DP.dp).fillMaxWidth().padding(if (tight) 8.dp else 12.dp)
                .glass(RoundedCornerShape(if (tight) 26.dp else 34.dp), strength = 1.6f).padding(horizontal = if (tight) 14.dp else 20.dp)
            if (!tight) Column(sheet, horizontalAlignment = Alignment.CenterHorizontally) {
                Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()), horizontalAlignment = Alignment.CenterHorizontally) {
                    Spacer(Modifier.height(12.dp))
                    Box(Modifier.size(40.dp, 5.dp).clip(CircleShape).background(Color(0x40FFFFFF)))
                    Spacer(Modifier.height(18.dp))
                    SenderBadge(senderIsPhone)
                    Spacer(Modifier.height(14.dp))
                    Text("${current.senderName} wants to share", fontWeight = FontWeight.SemiBold, fontSize = 22.sp, textAlign = TextAlign.Center)
                    // Double Snap: sent with a snap, and this phone catches snaps.
                    if (snap) {
                        Spacer(Modifier.height(6.dp))
                        Text("Your turn. Snap twice to catch.", color = Color(0xFFCDB8FF), fontWeight = FontWeight.SemiBold, fontSize = 16.sp, textAlign = TextAlign.Center)
                    }
                    Spacer(Modifier.height(6.dp))
                    Text(summary, color = Muted, fontSize = 13.sp, textAlign = TextAlign.Center)
                    Spacer(Modifier.height(18.dp))
                    previews()
                    if (riskyNote != null) {
                        Spacer(Modifier.height(14.dp))
                        note(Int.MAX_VALUE)
                    }
                    Spacer(Modifier.height(18.dp))
                }
                if (snap) {
                    snapButton()
                    Spacer(Modifier.height(12.dp))
                }
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    decline(Modifier.weight(1f))
                    accept(Modifier.weight(1f))
                }
                links()
                Spacer(Modifier.height(if (canTrust || blockable) 6.dp else 20.dp))
            } else {
                val details: @Composable (Modifier) -> Unit = { m ->
                    Column(m.verticalScroll(rememberScrollState()), horizontalAlignment = if (sideBySide) Alignment.Start else Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Spacer(Modifier.height(4.dp))
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Box(Modifier.size(36.dp)) { Box(Modifier.requiredSize(60.dp).align(Alignment.Center).graphicsLayer { scaleX = 0.6f; scaleY = 0.6f }) { SenderBadge(senderIsPhone) } }
                            Text(current.senderName, fontWeight = FontWeight.SemiBold, fontSize = 17.sp, lineHeight = 21.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        }
                        note(Int.MAX_VALUE)
                        Text("wants to share · $summary", color = Muted, fontSize = 13.sp, textAlign = if (sideBySide) TextAlign.Start else TextAlign.Center)
                        if (snap) Text("Your turn. Snap twice to catch.", color = Color(0xFFCDB8FF), fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
                        previews()
                        links()
                        Spacer(Modifier.height(4.dp))
                    }
                }
                if (sideBySide) Row(sheet.padding(vertical = 10.dp), horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
                    details(Modifier.weight(1f))
                    Column(Modifier.width(150.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        if (snap) snapButton()
                        accept(Modifier.fillMaxWidth())
                        decline(Modifier.fillMaxWidth())
                    }
                } else Column(sheet.padding(vertical = 8.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    details(Modifier.weight(1f, fill = false))
                    if (snap) snapButton()
                    if (layout.stackButtons) {
                        accept(Modifier.fillMaxWidth())
                        decline(Modifier.fillMaxWidth())
                    } else Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        decline(Modifier.weight(1f))
                        accept(Modifier.weight(1f))
                    }
                }
            }
        }
    }
}

/** Who is sending: a phone or a PC, in the app's purple. */
@Composable
private fun SenderBadge(phone: Boolean) {
    Box(
        Modifier.size(60.dp).clip(CircleShape)
            .background(androidx.compose.ui.graphics.Brush.linearGradient(listOf(Color(0xFFB9A4FF), Color(0xFF7C5CFF)))),
        contentAlignment = Alignment.Center,
    ) {
        androidx.compose.foundation.Canvas(Modifier.size(24.dp)) {
            val u = size.width / 24f
            val line = androidx.compose.ui.graphics.drawscope.Stroke(1.8f * u, cap = androidx.compose.ui.graphics.StrokeCap.Round)
            val ink = Color(0xFF14101F)
            if (phone) {
                drawRoundRect(ink, androidx.compose.ui.geometry.Offset(7 * u, 3 * u), androidx.compose.ui.geometry.Size(10 * u, 18 * u),
                    androidx.compose.ui.geometry.CornerRadius(2.5f * u), style = line)
                drawLine(ink, androidx.compose.ui.geometry.Offset(11 * u, 18 * u), androidx.compose.ui.geometry.Offset(13 * u, 18 * u), 1.8f * u, androidx.compose.ui.graphics.StrokeCap.Round)
            } else {
                drawRoundRect(ink, androidx.compose.ui.geometry.Offset(4 * u, 5 * u), androidx.compose.ui.geometry.Size(16 * u, 11 * u),
                    androidx.compose.ui.geometry.CornerRadius(2 * u), style = line)
                drawLine(ink, androidx.compose.ui.geometry.Offset(2 * u, 19 * u), androidx.compose.ui.geometry.Offset(22 * u, 19 * u), 1.8f * u, androidx.compose.ui.graphics.StrokeCap.Round)
            }
        }
    }
}

/** One tile of the incoming row: the sender's preview when there is one, and "⚠ App" / "⚠ Program" on files that run. */
private class PreviewRowTile(val name: String, val mime: String, val folder: Boolean, val picture: ImageBitmap?, val warning: String?)

/** Penpot 26 · 1: up to four tall tiles side by side, rising in one after another as the sheet arrives. */
@Composable
private fun PreviewRow(tiles: List<PreviewRowTile>) {
    val arrive = remember { Animatable(0f) }
    LaunchedEffect(Unit) {
        delay(100)
        arrive.animateTo(1f, spring(dampingRatio = 0.8f, stiffness = Spring.StiffnessLow))
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        // Always four slots, so one or two files keep the same tile size instead of stretching.
        repeat(4) { i ->
            val tile = tiles.getOrNull(i)
            val shown = ((arrive.value * 4f) - i * 0.6f).coerceIn(0f, 1f)
            Box(
                Modifier.weight(1f).aspectRatio(0.78f).offset(y = (10f * (1f - shown)).dp).alpha(if (tile == null) 0f else shown)
                    .clip(RoundedCornerShape(14.dp)).background(Color(0xFF1C1F29))
                    .border(1.dp, Color(0x29FFFFFF), RoundedCornerShape(14.dp)),
                contentAlignment = Alignment.Center,
            ) {
                if (tile == null) return@Box
                val picture = tile.picture
                if (picture != null) {
                    androidx.compose.foundation.Image(picture, tile.name, Modifier.fillMaxSize(),
                        contentScale = androidx.compose.ui.layout.ContentScale.Crop)
                    if (com.fastshare.android.receive.FileKind.of(tile.name, tile.mime) == com.fastshare.android.receive.FileKind.VIDEO)
                        PlayMark(Modifier.align(Alignment.Center), 26.dp)
                } else {
                    FileIcon(tile.name, tile.folder, Modifier.size(44.dp).offset(y = if (tile.warning != null) (-6).dp else 0.dp))
                }
                tile.warning?.let { warning ->
                    Text("⚠ $warning", color = Color(0xFF1A1405), fontSize = 11.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center,
                        maxLines = 1, modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth().background(ChipAmber).padding(vertical = 2.dp))
                }
            }
        }
    }
}
