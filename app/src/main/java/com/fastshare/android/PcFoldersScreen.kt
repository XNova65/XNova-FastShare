package com.fastshare.android

import android.graphics.Bitmap
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Image
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.geometry.Offset
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.foundation.Canvas
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.expandVertically
import kotlinx.coroutines.delay
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.animation.togetherWith
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.StartOffset
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.fastshare.android.model.UiState
import com.fastshare.android.network.PcEntry
import com.fastshare.android.network.PcFolderClient
import com.fastshare.android.network.TrustedDevice
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val Danger = Color(0xFFFF7A7A)

/** Like runCatching, but a cancelled coroutine stays cancelled instead of being reported as a failure. */
private inline fun <T> attempt(block: () -> T): Result<T> = try {
    Result.success(block())
} catch (cancelled: kotlinx.coroutines.CancellationException) {
    throw cancelled
} catch (failure: Exception) {
    Result.failure(failure)
}
private val Ink = Color(0xFF0E1014)

/**
 * Pull from PC: browse the folders a paired PC chose to share, see what is in them, pick files or folders, and have the PC
 * send them to this phone. Where the person turned changes on for a folder on the PC, files there can also be renamed,
 * deleted (to the PC's Recycle Bin), put in new folders, and text files edited. The PC decides; this screen only asks.
 */
@Composable
fun PcFoldersScreen(state: UiState, controller: TransferController, device: TrustedDevice, onClose: () -> Unit) {
    // Back goes up a folder first, and leaves the screen from the top.
    val trail = remember { mutableStateListOf<String>() }
    BackHandler { if (trail.isNotEmpty()) trail.removeAt(trail.lastIndex) else onClose() }
    val scope = rememberCoroutineScope()
    val path = trail.joinToString("/")
    var entries by remember { mutableStateOf<List<PcEntry>?>(null) }
    var truncated by remember { mutableStateOf(false) }
    var canChange by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var notice by remember { mutableStateOf<String?>(null) }
    var problem by remember { mutableStateOf<String?>(null) }
    var reload by remember { mutableStateOf(0) }
    val selected = remember { mutableStateListOf<String>() }

    // The PC's current address if it is on the network now, else where it was last seen.
    fun target(): Triple<String, Int, String>? {
        val live = state.nearbyReceivers.firstOrNull { it.certificateFingerprint == device.fingerprint }
        val address = live?.address ?: device.address ?: return null
        return Triple(address, live?.port ?: device.port, device.fingerprint)
    }

    LaunchedEffect(path) { notice = null; problem = null }
    LaunchedEffect(path, reload) {
        entries = null; error = null; selected.clear()
        val (address, port, fingerprint) = target() ?: run {
            error = "${device.name} isn't on the network right now. Open FastShare on it and try again."
            return@LaunchedEffect
        }
        attempt { withContext(Dispatchers.IO) { PcFolderClient.browse(address, port, fingerprint, path) } }
            .onSuccess { entries = it.entries; truncated = it.truncated; canChange = it.canChange }
            .onFailure { error = it.message?.takeIf(String::isNotBlank) ?: "Couldn't reach ${device.name}." }
    }

    fun pullPaths(paths: List<String>) {
        val (address, port, fingerprint) = target() ?: run { problem = "${device.name} isn't on the network right now."; return }
        problem = null
        notice = "Asking ${device.name} to send…"
        scope.launch {
            val results = withContext(Dispatchers.IO) {
                paths.map { p -> attempt { PcFolderClient.pull(address, port, fingerprint, p) } }
            }
            // Only what the PC accepted leaves the selection: if it refused, nothing has to be picked again.
            paths.forEachIndexed { i, p -> if (results[i].isSuccess) selected.remove(p) }
            val ok = results.mapNotNull { it.getOrNull() }
            val failed = results.firstOrNull { it.isFailure }?.exceptionOrNull()
            when {
                ok.isNotEmpty() && failed == null ->
                    notice = "${device.name} is sending ${ok.sumOf { it.fileCount }} file(s) (${humanSize(ok.sumOf { it.totalBytes })}). They arrive in Downloads/FastShare."
                ok.isNotEmpty() -> { notice = "Some files are on their way."; problem = "One was refused: ${failed?.message}" }
                else -> { notice = null; problem = failed?.message ?: "The PC didn't accept that." }
            }
        }
    }

    PcFoldersContent(
        deviceName = device.name, trail = trail.toList(), entries = entries, truncated = truncated, error = error, notice = notice,
        selected = selected.toSet(), canChange = canChange, problem = problem,
        onBack = { if (trail.isNotEmpty()) trail.removeAt(trail.lastIndex) else onClose() },
        onCrumb = { index -> while (trail.size > index + 1) trail.removeAt(trail.lastIndex) },
        onOpen = { trail.add(it.name) },
        onToggle = { entryPath -> if (entryPath in selected) selected.remove(entryPath) else selected.add(entryPath) },
        onRetry = { reload++ },
        onPull = { pullPaths(selected.toList()) },
        onPullOne = { pullPaths(listOf(it)) },
        loadThumb = load@{ entry, entryPath, size ->
            val (address, port, fingerprint) = target() ?: return@load null
            PcThumbnails.load("${device.fingerprint}|$entryPath|${entry.modifiedSeconds}|${entry.size}|$size") {
                PcFolderClient.thumbnail(address, port, fingerprint, entryPath, size)
            }
        },
        loadText = load@{ entryPath ->
            val (address, port, fingerprint) = target() ?: throw java.io.IOException("${device.name} isn't on the network right now.")
            withContext(Dispatchers.IO) { PcFolderClient.readText(address, port, fingerprint, entryPath) }
        },
        loadImage = { entryPath ->
            val (address, port, fingerprint) = target() ?: throw java.io.IOException("${device.name} isn't on the network right now.")
            withContext(Dispatchers.IO) { PcFolderClient.readImage(address, port, fingerprint, entryPath) }
        },
        saveImage = { folder, name, bytes, replace ->
            val (address, port, fingerprint) = target() ?: throw java.io.IOException("${device.name} isn't on the network right now.")
            val saved = withContext(Dispatchers.IO) { PcFolderClient.putImage(address, port, fingerprint, folder, name, bytes, replace) }
            notice = if (replace != null) "Replaced. The original is in the PC's Recycle Bin." else "Saved as \"$saved\" on the PC."
            problem = null
            reload++
            saved
        },
        onDeleteAll = deleteAll@{ paths ->
            val (address, port, fingerprint) = target() ?: run { problem = "${device.name} isn't on the network right now."; return@deleteAll }
            problem = null
            scope.launch {
                var moved = 0
                var firstFailure: String? = null
                for (entryPath in paths) {
                    attempt { withContext(Dispatchers.IO) { PcFolderClient.change(address, port, fingerprint, "delete", entryPath, null, null) } }
                        .onSuccess { moved++ }
                        .onFailure { if (firstFailure == null) firstFailure = it.message?.takeIf(String::isNotBlank) ?: "Couldn't delete one." }
                }
                notice = if (moved > 0) (if (moved == 1) "Moved to the PC's Recycle Bin." else "Moved $moved items to the PC's Recycle Bin.") else null
                problem = firstFailure
                reload++
            }
        },
        onChange = change@{ action, entryPath, newName, text, done ->
            val (address, port, fingerprint) = target() ?: run {
                problem = "${device.name} isn't on the network right now."; done(false); return@change
            }
            problem = null
            scope.launch {
                attempt { withContext(Dispatchers.IO) { PcFolderClient.change(address, port, fingerprint, action, entryPath, newName, text) } }
                    .onSuccess {
                        notice = when (action) {
                            "rename" -> "Renamed."
                            "delete" -> "Moved to the PC's Recycle Bin."
                            "mkdir" -> "Folder made."
                            else -> "Saved on the PC."
                        }
                        if (action != "writeText") reload++
                        done(true)
                    }
                    .onFailure { problem = it.message?.takeIf(String::isNotBlank) ?: "Couldn't do that."; done(false) }
            }
        },
    )
}

/**
 * What the PC folders screen shows, with no network or state of its own: the screen above feeds it, and a test can
 * show it with sample data. [onCrumb] gets the index of the breadcrumb tapped (-1 for the top, "Shared"). The loaders and
 * [onChange] default to doing nothing, so a plain listing still works.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PcFoldersContent(
    deviceName: String, trail: List<String>, entries: List<PcEntry>?, truncated: Boolean, error: String?, notice: String?,
    selected: Set<String>, onBack: () -> Unit, onCrumb: (Int) -> Unit, onOpen: (PcEntry) -> Unit, onToggle: (String) -> Unit,
    onRetry: () -> Unit, onPull: () -> Unit,
    canChange: Boolean = false, problem: String? = null, onPullOne: (String) -> Unit = {},
    loadThumb: suspend (PcEntry, String, Int) -> Bitmap? = { _, _, _ -> null },
    loadText: suspend (String) -> String = { "" },
    loadImage: suspend (String) -> ByteArray = { ByteArray(0) },
    saveImage: suspend (folder: String, name: String, bytes: ByteArray, replace: String?) -> String = { _, name, _, _ -> name },
    onChange: (action: String, path: String, newName: String?, text: String?, done: (Boolean) -> Unit) -> Unit = { _, _, _, _, _ -> },
    onDeleteAll: (List<String>) -> Unit = { paths -> paths.forEach { onChange("delete", it, null, null) { } } },
) {
    val colors = MaterialTheme.colorScheme
    val path = trail.joinToString("/")
    fun pathOf(entry: PcEntry) = if (path.isEmpty()) entry.name else "$path/${entry.name}"
    var viewing by remember { mutableStateOf<PcEntry?>(null) }
    var renaming by remember { mutableStateOf<PcEntry?>(null) }
    var deleting by remember { mutableStateOf<List<PcEntry>>(emptyList()) }
    var makingFolder by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf<PcEntry?>(null) }

    BackdropLayer()
    val context = androidx.compose.ui.platform.LocalContext.current
    // Turned off in the phone's developer options ("Remove animations"): fades only, nothing moves.
    val reduce = remember { com.fastshare.android.receive.ReceiveFx.reduceMotion(context) }
    val folders = entries.orEmpty().filter { it.isFolder }
    val files = entries.orEmpty().filter { !it.isFolder }
    // Opening a folder slides the list in from the right, going back brings it from the left.
    val enter = remember { Animatable(1f) }
    var lastDepth by remember { mutableStateOf(trail.size) }
    var direction by remember { mutableStateOf(1) }
    var firstShow by remember { mutableStateOf(true) }
    var played by remember(path) { mutableStateOf(false) }
    LaunchedEffect(path, entries != null) { if (entries != null) { delay(700); played = true } }
    LaunchedEffect(path) {
        direction = if (trail.size >= lastDepth) 1 else -1
        lastDepth = trail.size
        if (firstShow) { firstShow = false; return@LaunchedEffect }
        if (!reduce) { enter.snapTo(0f); enter.animateTo(1f, tween(240, easing = FastOutSlowInEasing)) }
    }
    val slidePx = with(LocalDensity.current) { 28.dp.toPx() }
    Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
        // A lazy list: only the rows on screen exist, so a folder of a thousand pictures scrolls as smoothly as one of ten.
        var pulled by remember { mutableStateOf(false) }
        LaunchedEffect(entries) { if (entries != null) pulled = false }
        PullToRefreshBox(
            isRefreshing = pulled && entries == null, onRefresh = { pulled = true; onRetry() },
            modifier = Modifier.weight(1f).fillMaxWidth(),
        ) {
        LazyColumn(
            Modifier.fillMaxSize().graphicsLayer {
                translationX = (1f - enter.value) * slidePx * direction
                alpha = 0.3f + 0.7f * enter.value
            },
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            item(key = "head") {
                val title = trail.lastOrNull() ?: "PC folders"
                val sub = buildString {
                    append(deviceName)
                    if (entries != null && entries.isNotEmpty()) {
                        append(" · ${entries.size} item" + if (entries.size == 1) "" else "s")
                        val total = entries.filter { !it.isFolder }.sumOf { it.size }
                        if (total > 0) append(" · ${humanSize(total)}")
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    Box(
                        Modifier.size(44.dp).clip(CircleShape).background(Color(0x1FFFFFFF)).clickable(role = Role.Button, onClickLabel = "Go back", onClick = onBack)
                            .semantics { contentDescription = "Back" },
                        contentAlignment = Alignment.Center,
                    ) {
                        Canvas(Modifier.size(18.dp)) {
                            val stroke = 2.5.dp.toPx()
                            drawLine(Color.White, Offset(size.width * 0.68f, size.height * 0.1f), Offset(size.width * 0.28f, size.height * 0.5f), stroke, StrokeCap.Round)
                            drawLine(Color.White, Offset(size.width * 0.28f, size.height * 0.5f), Offset(size.width * 0.68f, size.height * 0.9f), stroke, StrokeCap.Round)
                        }
                    }
                    Column(Modifier.weight(1f)) {
                        AnimatedContent(title, transitionSpec = { fadeIn(tween(180)) togetherWith fadeOut(tween(120)) }, label = "title") {
                            Text(it, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        Text(sub, color = colors.onSurfaceVariant, fontSize = 13.sp)
                    }
                }
            }
            // Where you are: tap a part to go back to it.
            item(key = "crumbs") {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Crumb("Shared", last = trail.isEmpty()) { onCrumb(-1) }
                    trail.forEachIndexed { index, part ->
                        Text("›", color = colors.onSurfaceVariant, modifier = Modifier.padding(horizontal = 2.dp))
                        Crumb(part, last = index == trail.lastIndex) { onCrumb(index) }
                    }
                }
            }
            if (error == null && !entries.isNullOrEmpty()) item(key = "actions") {
                val allFiles = files.isNotEmpty() && files.all { pathOf(it) in selected }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (files.isNotEmpty()) ActionChip(if (allFiles) "Clear" else "Select all") {
                        // Clear when every file is picked, otherwise pick the ones that are not. Folders stay as they are.
                        files.forEach { f -> val p = pathOf(f); if (allFiles == (p in selected)) onToggle(p) }
                    }
                    if (canChange && trail.isNotEmpty()) ActionChip("New folder") { makingFolder = true }
                    if (canChange) Text("You can change files here", color = successTone(), fontSize = 12.sp, modifier = Modifier.padding(start = 4.dp))
                }
            }
            when {
                error != null -> item(key = "state") {
                    StateCard(alert = true, title = "Can’t reach $deviceName", body = error, action = "Try again", onAction = onRetry)
                }
                entries == null -> items(7, key = { "skeleton$it" }) { SkeletonRow(it) }
                entries.isEmpty() && trail.isEmpty() -> item(key = "state") {
                    StateCard(alert = false, title = "Nothing is shared yet",
                        body = "On your PC open FastShare, then Settings, then “Share folders with my phone” and add a folder.", action = "Refresh", onAction = onRetry)
                }
                entries.isEmpty() -> item(key = "state") {
                    StateCard(alert = false, title = "Nothing here yet", body = "Files you add on the PC show up when you refresh.", action = "Refresh", onAction = onRetry)
                }
                else -> {
                    if (folders.isNotEmpty()) {
                        item(key = "folders-label") { SectionLabel("Folders · ${folders.size}") }
                        itemsIndexed(folders, key = { _, e -> "d/" + pathOf(e) }) { index, entry ->
                            val entryPath = pathOf(entry)
                            EntryRow(
                                entry, entryPath, selected = entryPath in selected, loadThumb = loadThumb, canChange = canChange,
                                open = { onOpen(entry) }, view = { viewing = entry }, toggle = { onToggle(entryPath) },
                                index = index, reduce = reduce || played, modifier = Modifier.animateItem(),
                            )
                        }
                    }
                    if (files.isNotEmpty()) {
                        item(key = "files-label") { SectionLabel("Files · ${files.size}") }
                        itemsIndexed(files, key = { _, e -> "f/" + pathOf(e) }) { index, entry ->
                            val entryPath = pathOf(entry)
                            EntryRow(
                                entry, entryPath, selected = entryPath in selected, loadThumb = loadThumb, canChange = canChange,
                                open = { onOpen(entry) }, view = { viewing = entry }, toggle = { onToggle(entryPath) },
                                index = folders.size + index, reduce = reduce || played, modifier = Modifier.animateItem(),
                            )
                        }
                    }
                    if (truncated) item(key = "more") {
                        Text("Showing the first ${entries.size} items.", color = colors.onSurfaceVariant, fontSize = 13.sp, modifier = Modifier.padding(8.dp))
                    }
                }
            }
        }
        }
        // What happened (sent, deleted, refused) stays in view above the action bar, whatever the folder's length.
        AnimatedVisibility(
            visible = notice != null || problem != null,
            enter = fadeIn(tween(160)) + expandVertically(), exit = fadeOut(tween(120)) + shrinkVertically(),
        ) {
            val isProblem = problem != null
            val tone = if (isProblem) Danger else successTone()
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp).clip(FsShape.Pill)
                    .background(tone.copy(alpha = 0.14f)).border(1.dp, tone.copy(alpha = 0.5f), FsShape.Pill)
                    .padding(horizontal = 14.dp, vertical = 12.dp).semantics { liveRegion = LiveRegionMode.Polite },
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Box(Modifier.size(26.dp).clip(CircleShape).background(tone), contentAlignment = Alignment.Center) {
                    Text(if (isProblem) "!" else "✓", color = Ink, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                }
                Text(problem ?: notice.orEmpty(), fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold)
            }
        }

        // The action bar slides up once something is picked.
        val chosen = entries.orEmpty().filter { pathOf(it) in selected }
        AnimatedVisibility(
            visible = selected.isNotEmpty(),
            enter = slideInVertically(spring(stiffness = Spring.StiffnessMediumLow)) { it } + fadeIn(),
            exit = slideOutVertically { it } + fadeOut(),
        ) {
            val bytes = chosen.filter { !it.isFolder }.sumOf { it.size }
            Column(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp)
                    .glass(RoundedCornerShape(28.dp)).padding(horizontal = 20.dp, vertical = 16.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                AnimatedContent("${selected.size} selected" + if (bytes > 0) " · ${humanSize(bytes)}" else "",
                    transitionSpec = { fadeIn(tween(140)) togetherWith fadeOut(tween(90)) }, label = "count") {
                    Text(it, fontWeight = FontWeight.Bold, fontSize = 17.sp)
                }
                Text("From $deviceName · sent the fast way", color = colors.onSurfaceVariant, fontSize = 13.sp)
                if (canChange) {
                    Spacer(Modifier.size(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilledTonalButton(onClick = { chosen.singleOrNull()?.let { renaming = it } }, enabled = chosen.size == 1) { Text("Rename") }
                        FilledTonalButton(onClick = { deleting = chosen }, enabled = chosen.isNotEmpty()) { Text("Delete", color = Danger) }
                    }
                }
                Spacer(Modifier.size(10.dp))
                Button(
                    onClick = onPull,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
                    shape = FsShape.Round,
                    colors = androidx.compose.material3.ButtonDefaults.buttonColors(containerColor = Color.White, contentColor = Ink),
                ) { Text("Pull to phone", fontWeight = FontWeight.SemiBold, fontSize = 16.sp) }
            }
        }
    }

    viewing?.let { entry ->
        val entryPath = pathOf(entry)
        FileViewer(
            entry = entry, entryPath = entryPath, deviceName = deviceName, canChange = canChange,
            loadThumb = loadThumb, loadText = loadText, onChange = onChange,
            onGet = { onPullOne(entryPath); viewing = null },
            onRename = { renaming = entry; viewing = null },
            onDelete = { deleting = listOf(entry); viewing = null },
            onEditImage = { editing = entry; viewing = null },
            onClose = { viewing = null },
        )
    }
    editing?.let { entry ->
        ImageEditor(
            entry = entry, entryPath = pathOf(entry), folderPath = path,
            loadImage = loadImage, saveImage = saveImage,
            onClose = { editing = null }, onSaved = { editing = null },
        )
    }
    renaming?.let { entry ->
        NameDialog(
            title = "Rename", confirm = "Rename", initial = entry.name,
            onDismiss = { renaming = null },
            onConfirm = { name -> onChange("rename", pathOf(entry), name, null) { }; renaming = null },
        )
    }
    if (makingFolder) {
        NameDialog(
            title = "New folder", confirm = "Make folder", initial = "",
            onDismiss = { makingFolder = false },
            onConfirm = { name -> onChange("mkdir", path, name, null) { }; makingFolder = false },
        )
    }
    if (deleting.isNotEmpty()) {
        val items = deleting
        AlertDialog(
            onDismissRequest = { deleting = emptyList() },
            containerColor = Color(0xFF1C1830),
            title = { Text("Move to Recycle Bin?", fontWeight = FontWeight.Bold) },
            text = {
                Text(
                    (if (items.size == 1) "\"${items[0].name}\"" else "${items.size} items") +
                        " goes to the PC's Recycle Bin. You can restore it there.",
                    color = colors.onSurfaceVariant,
                )
            },
            dismissButton = { TextButton(onClick = { deleting = emptyList() }) { Text("Cancel") } },
            confirmButton = {
                TextButton(onClick = {
                    onDeleteAll(items.map { pathOf(it) })
                    deleting = emptyList()
                }) { Text("Move", color = Danger, fontWeight = FontWeight.Bold) }
            },
        )
    }
}

@Composable
private fun NameDialog(title: String, confirm: String, initial: String, onDismiss: () -> Unit, onConfirm: (String) -> Unit) {
    var name by remember { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Color(0xFF1C1830),
        title = { Text(title, fontWeight = FontWeight.Bold) },
        text = { OutlinedTextField(value = name, onValueChange = { name = it }, singleLine = true, label = { Text("Name") }) },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
        confirmButton = { TextButton(onClick = { onConfirm(name.trim()) }, enabled = name.isNotBlank() && name.trim() != initial) { Text(confirm) } },
    )
}

/** One file, full screen: its picture or text, and what can be done with it. */
@Composable
private fun FileViewer(
    entry: PcEntry, entryPath: String, deviceName: String, canChange: Boolean,
    loadThumb: suspend (PcEntry, String, Int) -> Bitmap?, loadText: suspend (String) -> String,
    onChange: (String, String, String?, String?, (Boolean) -> Unit) -> Unit,
    onGet: () -> Unit, onRename: () -> Unit, onDelete: () -> Unit, onEditImage: () -> Unit, onClose: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val isText = PcThumbnails.isText(entry.name) && entry.size <= 128 * 1024
    var picture by remember { mutableStateOf<Bitmap?>(null) }
    var pictureDone by remember { mutableStateOf(false) }
    var original by remember { mutableStateOf<String?>(null) }
    var text by remember { mutableStateOf("") }
    var textFailed by remember { mutableStateOf<String?>(null) }
    var saving by remember { mutableStateOf(false) }
    var saved by remember { mutableStateOf(false) }

    LaunchedEffect(entryPath) {
        if (isText) {
            runCatching { loadText(entryPath) }
                .onSuccess { original = it; text = it }
                .onFailure { textFailed = it.message ?: "Couldn't open that." }
        } else if (PcThumbnails.mayHavePreview(entry.name)) {
            picture = loadThumb(entry, entryPath, 1024)
            pictureDone = true
        } else pictureDone = true
    }
    val shown by animateFloatAsState(if (picture != null || original != null) 1f else 0f, tween(280), label = "viewer")

    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Box(Modifier.fillMaxSize().background(Color(0xFF05060A))) {
            // A dialog is not given the system bar insets, so the edges keep their own room.
            Column(Modifier.fillMaxSize().padding(start = 20.dp, end = 20.dp, top = 40.dp, bottom = 44.dp)) {
                Text(entry.name, fontSize = 18.sp, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(humanSize(entry.size) + modified(entry.modifiedSeconds), color = colors.onSurfaceVariant, fontSize = 12.sp)
                Spacer(Modifier.size(12.dp))
                Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                    when {
                        isText -> when {
                            textFailed != null -> Text(textFailed!!, color = Danger)
                            original == null -> Text("Opening…", color = colors.onSurfaceVariant)
                            canChange -> OutlinedTextField(
                                value = text, onValueChange = { text = it; saved = false },
                                modifier = Modifier.fillMaxSize().graphicsLayer { alpha = shown }, label = { Text("Text") },
                            )
                            else -> Text(text, fontSize = 14.sp, modifier = Modifier.fillMaxSize().graphicsLayer { alpha = shown }.verticalScroll(rememberScrollState()))
                        }
                        picture != null -> Image(
                            picture!!.asImageBitmap(), contentDescription = "Preview of ${entry.name}", contentScale = ContentScale.Fit,
                            modifier = Modifier.fillMaxSize().graphicsLayer { alpha = shown },
                        )
                        !pictureDone -> Text("Loading the picture…", color = colors.onSurfaceVariant)
                        else -> {
                            val (label, tint) = badgeFor(entry)
                            Box(Modifier.size(120.dp).clip(RoundedCornerShape(30.dp)).background(tint.copy(alpha = 0.16f)), contentAlignment = Alignment.Center) {
                                Text(label, color = tint, fontSize = 28.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }
                Spacer(Modifier.size(12.dp))
                if (isText && canChange && original != null) {
                    Button(
                        onClick = {
                            saving = true
                            onChange("writeText", entryPath, null, text) { ok -> saving = false; if (ok) { original = text; saved = true } }
                        },
                        enabled = text != original && !saving,
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp), shape = RoundedCornerShape(24.dp),
                    ) { Text(if (saving) "Saving…" else if (saved) "Saved on the PC" else "Save on the PC") }
                    Spacer(Modifier.size(8.dp))
                }
                Row(
                    Modifier.fillMaxWidth().glass(FsShape.Card).padding(horizontal = 8.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                ) {
                    TextButton(onClick = onGet) { Text("Get", fontWeight = FontWeight.SemiBold) }
                    if (canChange) {
                        if (ImageEdit.isEditable(entry.name) && entry.size <= 40L * 1024 * 1024) {
                            TextButton(onClick = onEditImage) { Text("Edit", fontWeight = FontWeight.SemiBold) }
                        }
                        TextButton(onClick = onRename) { Text("Rename", fontWeight = FontWeight.SemiBold) }
                        TextButton(onClick = onDelete) { Text("Delete", color = Danger, fontWeight = FontWeight.SemiBold) }
                    }
                    TextButton(onClick = onClose) { Text("Close", fontWeight = FontWeight.SemiBold) }
                }
                Text(
                    if (canChange) "From $deviceName · changes are made on the PC" else "From $deviceName · Rename and Delete appear when the PC allows changes in this folder",
                    color = colors.onSurfaceVariant, fontSize = 11.sp, modifier = Modifier.padding(top = 8.dp, start = 4.dp),
                )
            }
        }
    }
}

@Composable
private fun Crumb(label: String, last: Boolean, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val fill by animateColorAsState(if (last) Color.White else Color(0x33FFFFFF), tween(180), label = "crumb")
    Text(
        label, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis,
        color = if (last) Ink else colors.onSurface,
        modifier = Modifier.clip(RoundedCornerShape(17.dp)).background(fill)
            .clickable(role = Role.Button, onClick = onClick).padding(horizontal = 14.dp, vertical = 8.dp),
    )
}

@Composable
private fun EntryRow(
    entry: PcEntry, entryPath: String, selected: Boolean, loadThumb: suspend (PcEntry, String, Int) -> Bitmap?, canChange: Boolean,
    open: () -> Unit, view: () -> Unit, toggle: () -> Unit, index: Int, reduce: Boolean, modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    // Pressing shrinks the row a touch and it springs back: the row feels like it is under the finger.
    val press by animateFloatAsState(if (pressed) 0.98f else 1f, spring(stiffness = Spring.StiffnessMedium), label = "press")
    // The first rows of a folder rise in one after another; rows further down just appear (nobody sees them arrive).
    val appear = remember(entryPath) { Animatable(if (reduce || index >= 10) 1f else 0f) }
    LaunchedEffect(entryPath) {
        if (appear.value < 1f) { delay(index * 28L); appear.animateTo(1f, tween(220, easing = FastOutSlowInEasing)) }
    }
    val rise = with(LocalDensity.current) { 12.dp.toPx() }
    val tint by animateColorAsState(if (selected) Color(0x29FFFFFF) else Color(0x12FFFFFF), tween(160), label = "rowTint")
    val edge by animateColorAsState(if (selected) Color(0x66FFFFFF) else Color(0x1FFFFFFF), tween(160), label = "rowEdge")
    val shape = FsShape.Row
    Row(
        modifier.fillMaxWidth().heightIn(min = 64.dp)
            .graphicsLayer { scaleX = press; scaleY = press; alpha = appear.value; translationY = (1f - appear.value) * rise }
            .clip(shape).background(tint).border(1.dp, edge, shape).padding(start = 12.dp, end = 12.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // The name and picture open the folder or the file. A sibling of the select control, never around it.
        Row(
            Modifier.weight(1f).clip(RoundedCornerShape(14.dp))
                .clickable(
                    interactionSource = interaction, indication = null, role = Role.Button,
                    onClickLabel = if (entry.isFolder) "Open folder" else "Preview", onClick = if (entry.isFolder) open else view,
                )
                .semantics { contentDescription = (if (entry.isFolder) "Folder " else "File ") + entry.name },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            EntryThumb(entry, entryPath, loadThumb)
            Spacer(Modifier.size(12.dp))
            Column(Modifier.weight(1f)) {
                Text(entry.name, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    if (entry.isFolder) "Folder" + modified(entry.modifiedSeconds) else humanSize(entry.size) + modified(entry.modifiedSeconds),
                    color = colors.onSurfaceVariant, fontSize = 12.sp,
                )
            }
        }
        if (entry.isFolder && !canChange) {
            // A folder opens on tap; this gets the whole thing at once.
            val fill by animateColorAsState(if (selected) Color.White else Color.Transparent, tween(160), label = "getAll")
            Box(
                Modifier.padding(start = 8.dp).clip(FsShape.Round).background(fill).border(1.dp, Color(0x80FFFFFF), FsShape.Round)
                    .clickable(role = Role.Checkbox, onClickLabel = if (selected) "Unselect ${entry.name}" else "Get all of ${entry.name}", onClick = toggle)
                    .semantics { stateDescription = if (selected) "Selected" else "Not selected" }
                    .padding(horizontal = 14.dp, vertical = 7.dp),
            ) {
                Text(if (selected) "Whole folder" else "Get all", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = if (selected) Ink else colors.onSurface)
            }
        } else {
            val fill by animateColorAsState(if (selected) Color.White else Color.Transparent, tween(160), label = "tick")
            val ring by animateColorAsState(if (selected) Color.White else Color(0x80FFFFFF), tween(160), label = "ring")
            val scale by animateFloatAsState(if (selected) 1f else 0.92f, spring(dampingRatio = 0.45f, stiffness = 500f), label = "pop")
            // A 48 dp target around the 26 dp circle, so picking is easy with a thumb.
            Box(
                Modifier.size(48.dp).clip(RoundedCornerShape(24.dp))
                    .clickable(role = Role.Checkbox, onClickLabel = if (selected) "Unselect ${entry.name}" else "Select ${entry.name}", onClick = toggle)
                    .semantics { stateDescription = if (selected) "Selected" else "Not selected" },
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    Modifier.size(26.dp).graphicsLayer { scaleX = scale; scaleY = scale }.clip(CircleShape)
                        .background(fill).border(1.5.dp, ring, CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    if (selected) CheckGlyph(size = 15.dp)
                }
            }
        }
    }
}

/** An empty folder, or a PC that can't be reached: a small picture, what is going on, and one button. */
@Composable
private fun StateCard(alert: Boolean, title: String, body: String, action: String, onAction: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Column(
        Modifier.fillMaxWidth().padding(top = 8.dp).clip(RoundedCornerShape(28.dp)).background(Color(0x0FFFFFFF))
            .border(1.dp, Color(0x1FFFFFFF), RoundedCornerShape(28.dp)).padding(horizontal = 24.dp, vertical = 28.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        if (alert) {
            Box(Modifier.size(60.dp).clip(CircleShape).background(Danger.copy(alpha = 0.16f)), contentAlignment = Alignment.Center) {
                Text("!", color = Danger, fontSize = 30.sp, fontWeight = FontWeight.Bold)
            }
        } else {
            Canvas(Modifier.size(64.dp, 52.dp)) {
                val tint = Color(0xFFA7B6D6)
                drawRoundRect(tint, Offset(0f, size.height * 0.2f), androidx.compose.ui.geometry.Size(size.width, size.height * 0.8f), androidx.compose.ui.geometry.CornerRadius(10.dp.toPx()))
                drawRoundRect(tint, Offset(0f, 0f), androidx.compose.ui.geometry.Size(size.width * 0.46f, size.height * 0.34f), androidx.compose.ui.geometry.CornerRadius(6.dp.toPx()))
            }
        }
        Text(title, fontWeight = FontWeight.Bold, fontSize = 18.sp, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
        Text(body, color = colors.onSurfaceVariant, fontSize = 13.sp, lineHeight = 18.sp, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
        Spacer(Modifier.size(4.dp))
        Button(
            onClick = onAction, shape = RoundedCornerShape(19.dp),
            colors = androidx.compose.material3.ButtonDefaults.buttonColors(containerColor = Color.White, contentColor = Ink),
        ) { Text(action, fontWeight = FontWeight.Bold) }
    }
}

/** A row-shaped placeholder that pulses softly while the PC answers: nothing jumps when the real rows arrive. */
@Composable
private fun SkeletonRow(index: Int) {
    val pulse = rememberInfiniteTransition(label = "skeleton").animateFloat(
        0.45f, 1f, infiniteRepeatable(tween(900, easing = LinearEasing), RepeatMode.Reverse, initialStartOffset = StartOffset(index * 90)), label = "pulse",
    )
    Row(
        Modifier.fillMaxWidth().heightIn(min = 64.dp).graphicsLayer { alpha = pulse.value }
            .clip(FsShape.Row).background(Color(0x12FFFFFF)).padding(horizontal = 12.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(52.dp).clip(RoundedCornerShape(14.dp)).background(Color(0x1AFFFFFF)))
        Spacer(Modifier.size(12.dp))
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Box(Modifier.size((120 + (index % 3) * 30).dp, 12.dp).clip(RoundedCornerShape(6.dp)).background(Color(0x1FFFFFFF)))
            Box(Modifier.size((90 + (index % 2) * 24).dp, 9.dp).clip(RoundedCornerShape(5.dp)).background(Color(0x14FFFFFF)))
        }
    }
}

@Composable
private fun ActionChip(label: String, onClick: () -> Unit) {
    Text(
        label, fontSize = 13.sp, fontWeight = FontWeight.SemiBold,
        modifier = Modifier.clip(FsShape.Chip).border(1.dp, Color(0x73FFFFFF), FsShape.Chip)
            .clickable(role = Role.Button, onClick = onClick).padding(horizontal = 14.dp, vertical = 8.dp),
    )
}

@Composable
private fun SectionLabel(text: String) {
    Text(
        text, fontSize = 12.sp, fontWeight = FontWeight.SemiBold,
        color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(start = 8.dp, top = 8.dp),
    )
}

/** The badge for the kind of file, with the PC's real picture fading in over it once it has arrived (and is on screen). */
@Composable
private fun EntryThumb(entry: PcEntry, entryPath: String, loadThumb: suspend (PcEntry, String, Int) -> Bitmap?) {
    val (label, tint) = badgeFor(entry)
    val wants = !entry.isFolder && PcThumbnails.mayHavePreview(entry.name)
    val key = "$entryPath|${entry.modifiedSeconds}|${entry.size}"
    var bitmap by remember(key) { mutableStateOf<Bitmap?>(null) }
    var onScreen by remember(key) { mutableStateOf(false) }
    val screenPx = with(LocalDensity.current) { LocalConfiguration.current.screenHeightDp.dp.toPx() }
    // Only what is on screen (or about to be) is asked for, so a folder of a thousand pictures costs nothing until scrolled.
    LaunchedEffect(key, onScreen) {
        if (wants && onScreen) {
            repeat(3) {
                if (bitmap == null) {
                    bitmap = loadThumb(entry, entryPath, 160)
                    if (bitmap == null) delay(2_000)
                }
            }
        }
    }
    val alpha by animateFloatAsState(if (bitmap != null) 1f else 0f, tween(260), label = "thumb")
    Box(
        Modifier.size(52.dp).clip(RoundedCornerShape(14.dp)).background(tint.copy(alpha = 0.14f))
            .onGloballyPositioned { onScreen = it.positionInWindow().y in -screenPx / 2..screenPx * 1.5f },
        contentAlignment = Alignment.Center,
    ) {
        Text(label, color = tint, fontSize = 11.sp, fontWeight = FontWeight.Bold, modifier = Modifier.graphicsLayer { this.alpha = 1f - alpha })
        bitmap?.let {
            Image(
                it.asImageBitmap(), contentDescription = null, contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize().graphicsLayer { this.alpha = alpha },
            )
        }
    }
}

private fun badgeFor(entry: PcEntry): Pair<String, Color> {
    if (entry.isFolder) return "DIR" to Color(0xFFA7B6D6)
    val ext = entry.name.substringAfterLast('.', "").lowercase()
    return when (ext) {
        "pdf" -> "PDF" to Color(0xFFE58B8B)
        "xls", "xlsx", "csv" -> "XLS" to Color(0xFF7FCB9A)
        "doc", "docx", "txt", "md" -> "DOC" to Color(0xFF8E9BE8)
        "mp4", "mkv", "mov", "avi", "webm" -> "MP4" to Color(0xFF8E9BE8)
        "mp3", "m4a", "wav", "flac" -> "MP3" to Color(0xFFB9A0DD)
        "jpg", "jpeg", "png", "heic", "webp", "gif" -> "IMG" to Color(0xFFE8A27A)
        "zip", "rar", "7z" -> "ZIP" to Color(0xFFE3C57E)
        "apk" -> "APK" to Color(0xFF7BC8C0)
        else -> (ext.take(3).uppercase().ifEmpty { "FILE" }) to Color(0xFF8E95A7)
    }
}

private fun modified(seconds: Long): String {
    if (seconds <= 0) return ""
    return " · " + java.text.SimpleDateFormat("d MMM yyyy", java.util.Locale.getDefault()).format(java.util.Date(seconds * 1000))
}

private fun humanSize(bytes: Long): String = when {
    bytes >= 1L shl 30 -> String.format(java.util.Locale.US, "%.1f GB", bytes / (1L shl 30).toDouble())
    bytes >= 1L shl 20 -> String.format(java.util.Locale.US, "%.1f MB", bytes / (1L shl 20).toDouble())
    bytes >= 1L shl 10 -> String.format(java.util.Locale.US, "%.0f KB", bytes / (1L shl 10).toDouble())
    else -> "$bytes B"
}
