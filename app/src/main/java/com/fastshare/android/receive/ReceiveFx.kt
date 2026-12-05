package com.fastshare.android.receive

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import com.fastshare.android.AppLog
import com.fastshare.android.MainActivity
import com.fastshare.android.model.OfferedFile
import com.fastshare.android.model.TransferProgress
import com.fastshare.android.network.PartialFileStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withPermit

enum class FxPhase { ARRIVING, RECEIVING, DONE, FAILED }
/** CARD: over another app, once the bar has shown it is done, the received card takes over from it. */
enum class FxMode { STAGE, BAR, CARD }

/** [folder] is the folder path the file sits in when a whole folder was sent. */
data class FxFile(val name: String, val size: Long, val mime: String, val kind: FileKind, val folder: String? = null)

data class FxState(
    val visible: Boolean = false,
    val mode: FxMode = FxMode.BAR,
    val phase: FxPhase = FxPhase.ARRIVING,
    val sender: String = "",
    val files: List<FxFile> = emptyList(),
    val fromFolder: Boolean = false,
    val completed: Long = 0,
    val total: Long = 0,
    val speed: Long = 0,
    val index: Int = 0,
    val fileFraction: Float = 0f,
    /** The photo being received, decoded from what has arrived so far. */
    val live: ImageBitmap? = null,
    /** What the first few files contain, read from them once saved, by file name. */
    val content: Map<String, FilePreview> = emptyMap(),
    /** The colour the screen takes on, sampled from the file arriving. */
    val tone: androidx.compose.ui.graphics.Color = androidx.compose.ui.graphics.Color(0xFF8E8B85),
    val savedUri: Uri? = null,
    val savedMime: String = "",
    val expanded: Boolean = false,
    /** Changes on every arrival, so a running animation restarts for a new transfer. */
    val session: Long = 0,
    /** How long the whole transfer took, in seconds, once saved. */
    val took: Float = 0f,
    /** One of your own (paired) devices: files arrive without asking. */
    val trusted: Boolean = false,
    val senderIsPhone: Boolean = false,
    /** Arriving over the direct link rather than through the router. */
    val direct: Boolean = false,
    /** Pixel Assemble (Penpot board 37) plays on the home screen for this receive, under the liquid bar. */
    val assemble: Boolean = false,
    /** Small pictures of the files that have arrived, for Pixel Assemble only, by the file's place in [files]. */
    val thumbs: Map<Int, ImageBitmap> = emptyMap(),
    /** Files (by place) whose picture could not be had once everything was saved: built from their type's tile. */
    val thumbMissing: Set<Int> = emptySet(),
    /** Pixel Assemble was tapped away during the build: it stays off for this receive. */
    val assembleOff: Boolean = false,
    /** The phone reached the home screen only once the files were saved: Pixel Assemble shows its grid at once. */
    val gridNow: Boolean = false,
    /** Files fully arrived, for Pixel Assemble's queue; unlike [index] it never goes back (PixelAssemble.arrived). */
    val arrived: Int = 0,
) {
    /** "Direct link · 64 MB/s" or "Same Wi-Fi · 12 MB/s". */
    fun linkLabel(): String {
        val route = if (direct) "Direct link" else "Same Wi-Fi"
        return if (speed > 0) "$route · ${String.format(java.util.Locale.US, if (speed < 10_000_000) "%.1f" else "%.0f", speed / 1e6)} MB/s" else route
    }

    /** Every file is saved to the gallery (Pictures or Movies), by the same rule that picks the folder; a sent folder never is. */
    val savedToGallery get() = !fromFolder &&
        com.fastshare.android.model.SaveFolder.allInGallery(files.map { com.fastshare.android.model.SaveFolder.forName(it.name, it.mime) })

    val fraction get() = if (total <= 0) 0f else (completed.toFloat() / total).coerceIn(0f, 1f)
    val current get() = files.getOrNull(index)
    val batchKind get() = FileKind.ofBatch(files.map { it.kind }, fromFolder)
    fun picture(name: String): ImageBitmap? = when (val c = content[name]) {
        is FilePreview.Picture -> c.image
        is FilePreview.Song -> c.art
        is FilePreview.App -> c.icon
        else -> null
    }
}

/**
 * The receive effect while FastShare isn't on screen: the full "developing" stage on the home screen,
 * or the liquid bar and edge light over any other app. Driven by the receiver's callbacks.
 */
object ReceiveFx {
    private val _state = MutableStateFlow(FxState())
    val state: StateFlow<FxState> = _state
    private val main = Handler(Looper.getMainLooper())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var stage: OverlayWindow? = null
    private var bar: OverlayWindow? = null
    private var edge: OverlayWindow? = null
    private var card: OverlayWindow? = null
    private var developing: Job? = null
    private var startedAt = 0L
    private var app: Context? = null
    private val autoHide = Runnable { dismiss() }

    var onStop: (() -> Unit)? = null

    fun canShow(context: Context) = Settings.canDrawOverlays(context) && HomeDetector.inUse(context)

    /** Turned off in the phone's developer options ("Remove animations"): use plain fades. */
    fun reduceMotion(context: Context) = runCatching {
        Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
    }.getOrDefault(false)

    fun begin(context: Context, sender: String, offered: List<OfferedFile>, trusted: Boolean = false, senderIsPhone: Boolean = false, direct: Boolean = false) {
        val appContext = context.applicationContext
        app = appContext
        if (!canShow(appContext)) {
            AppLog.i("Receive effect: can't show (overlay=${Settings.canDrawOverlays(appContext)}, inUse=${HomeDetector.inUse(appContext)})")
            return
        }
        val files = offered.map { FxFile(it.name, it.size, it.mimeType, FileKind.of(it.name, it.mimeType, it.folder != null), it.folder) }
        val now = _state.value
        // The same transfer moving onto the direct link restarts its receiver; keep the effect going.
        if (now.visible && now.sender == sender && now.phase != FxPhase.DONE && now.files.map { it.name } == files.map { it.name }) return
        main.removeCallbacks(autoHide)
        // While files arrive it's always the liquid bar (L1, L2 when tapped, L4); on the home screen the
        // saved card (H3) takes over at the end.
        val mode = FxMode.BAR
        // Several files with the phone known to be on its home screen: Pixel Assemble plays under the bar.
        val assemble = files.size >= 2 && PixelAssemble.plays(surface(appContext, onHome = HomeDetector.onHomeScreen(appContext)), files.size, android.os.Build.VERSION.SDK_INT)
        AppLog.i("Receive effect: $mode for ${files.size} file(s) from $sender${if (assemble) ", Pixel Assemble" else ""}")
        startedAt = System.currentTimeMillis()
        thumbsLoading = HashSet()
        thumbsFinalFor = 0L
        val session = startedAt
        // Only Pixel Assemble listens for each saved file; any other receive adds nothing to the save workers.
        if (assemble) {
            val uris = java.util.concurrent.ConcurrentHashMap<Int, Uri>()
            val byId = PixelAssemble.byFileId(offered.map { it.fileId })
            savedUris = uris
            PartialFileStore.saved = { fileId, uri -> onSaved(appContext, session, byId, uris, fileId, uri) }
        } else {
            savedUris = emptyMap()
            PartialFileStore.saved = null
        }
        _state.value = FxState(
            visible = true, mode = mode, phase = FxPhase.ARRIVING, sender = sender, files = files,
            fromFolder = offered.any { it.folder != null }, total = files.sumOf { it.size }, session = startedAt,
            tone = Content.toneOf(files.firstOrNull()?.kind ?: FileKind.OTHER),
            trusted = trusted, senderIsPhone = senderIsPhone, direct = direct, assemble = assemble,
        )
        // A received card still up from the last transfer makes way for this one's bar. Pixel Assemble's layer
        // goes on first; a bar or edge light still up from the last receive is taken down and put back after it,
        // so both always sit above the layer, as they are today.
        main.post {
            card?.close(); card = null
            if (assemble) { bar?.close(); bar = null; edge?.close(); edge = null; showAssemble(appContext) }
            showWindows(appContext, mode)
        }
        FxHaptics.incoming(appContext)
        startDeveloping(appContext)
        if (assemble) watchHome(appContext, startedAt)
    }

    fun progress(progress: TransferProgress) {
        val now = _state.value
        if (!now.visible || now.phase == FxPhase.DONE) return
        val files = now.files
        var index = now.index
        if (progress.currentFile.isNotEmpty() && files.getOrNull(index)?.name != progress.currentFile) {
            val next = files.indexOfFirst { it.name == progress.currentFile }
            if (next >= 0 && next != index) {
                app?.let { if (next > index) FxHaptics.fileDone(it); FxHaptics.fileStart(it) }
                index = next
            }
        }
        if (index != now.index) app?.let { context ->
            val nowMs = System.currentTimeMillis()
            if (nowMs - lastPreviewLoad > 900) { lastPreviewLoad = nowMs; loadArrived(context, files.take(index)) }
            // Each finished photo or video is read at once: its card waits for its real picture.
            if (now.assemble) loadThumbs(context, index)
        }
        val start = files.take(index).sumOf { it.size }
        val size = files.getOrNull(index)?.size ?: 0L
        val fileFraction = if (size <= 0) 1f else ((progress.completedBytes - start).toFloat() / size).coerceIn(0f, 1f)
        // Arrival plays for at least a moment before the photo takes over.
        val phase = if (System.currentTimeMillis() - startedAt < 1_100 && now.phase == FxPhase.ARRIVING) FxPhase.ARRIVING else FxPhase.RECEIVING
        _state.update {
            it.copy(phase = phase, completed = progress.completedBytes, total = progress.totalBytes.takeIf { t -> t > 0 } ?: it.total,
                speed = if (progress.bytesPerSecond > 0) progress.bytesPerSecond else it.speed,
                index = index, arrived = PixelAssemble.arrived(it.arrived, index), fileFraction = fileFraction, live = if (index != now.index) null else it.live,
                tone = if (index != now.index) files.getOrNull(index)?.let { f -> Content.toneOf(f.kind) } ?: it.tone else it.tone)
        }
    }

    /**
     * The files are saved. [sender] and [offered] describe them for the received card when no bar was showing
     * (the receive began on a locked phone or with FastShare in front, or the bar was swiped away).
     */
    fun finish(context: Context, savedUri: Uri?, savedMime: String, sender: String = "", offered: List<OfferedFile> = emptyList()) {
        val appContext = context.applicationContext
        if (!_state.value.visible) { cardWithoutBar(appContext, sender, offered, savedUri, savedMime); return }
        developing?.cancel()
        val took = (System.currentTimeMillis() - startedAt) / 1000f
        // Every file is saved now, even while the bar replays the arrival below (its index goes back to the first file).
        _state.update { PixelAssemble.allSaved(it).copy(savedUri = savedUri, savedMime = savedMime, took = took) }
        if (_state.value.assemble) loadThumbs(appContext, _state.value.files.size)
        loadContent(appContext, savedUri)
        // Most files arrive faster than the eye can follow. They still land, develop and then settle,
        // so the moment is always seen; big files have already played this along with their progress.
        scope.launch(Dispatchers.Main) {
            val elapsed = System.currentTimeMillis() - startedAt
            if (_state.value.phase != FxPhase.RECEIVING || elapsed < 1_500) {
                delay((ARRIVING_MS - elapsed).coerceAtLeast(0))
                if (!_state.value.visible) return@launch
                _state.update { it.copy(phase = FxPhase.RECEIVING, index = 0, fileFraction = 0.02f) }
                FxHaptics.fileStart(appContext)
                delay(160)
                _state.update { it.copy(fileFraction = 1f, completed = it.total) }
                delay(SWEEP_MS)
            }
            if (!_state.value.visible) return@launch
            _state.update { it.copy(phase = FxPhase.DONE, completed = it.total, fileFraction = 1f) }
            homeWatch?.cancel()
            val done = _state.value
            val view = PixelAssemble.atDone(onHome = !done.assembleOff && HomeDetector.onHomeScreen(appContext), fileCount = done.files.size,
                sdk = android.os.Build.VERSION.SDK_INT, assembling = done.assemble, tappedAway = done.assembleOff)
            val grid = view == PixelAssemble.DoneView.FINISH_BUILD || view == PixelAssemble.DoneView.GRID_NOW
            if (view != PixelAssemble.DoneView.BAR) {
                // Several files on the home screen end in Pixel Assemble's grid (straight away if the phone only
                // reached the home screen now); one file keeps today's saved card.
                _state.update { it.copy(mode = FxMode.STAGE, expanded = false, assemble = grid, gridNow = view == PixelAssemble.DoneView.GRID_NOW) }
                if (grid) loadThumbs(appContext, done.files.size, final = true)
                bar?.close(); bar = null; edge?.close(); edge = null
                showWindows(appContext, FxMode.STAGE)
            } else if (done.assemble) leaveAssemble()
            AppLog.i("Receive effect: state DONE ($view)")
            FxHaptics.success(appContext)
            main.removeCallbacks(autoHide)
            // Pixel Assemble's grid counts its 8 s from when it appears (gridShown); this is only the backstop.
            main.postDelayed(autoHide, if (_state.value.mode == FxMode.STAGE) (if (grid) GRID_FALLBACK_MS else HOME_DONE_MS) else 6_000)
            // Over another app the bar shows it is done as always, then steps aside for the received card.
            if (_state.value.mode == FxMode.BAR && surface(appContext) == ReceivedSurface.DROP_CARD) {
                val session = _state.value.session
                // Found while the bar shows it is done, so Share can start straight from the card.
                lookUpShareUris(appContext, session)
                delay(ReceivedSurface.BAR_DONE_BEFORE_CARD_MS)
                if (stillDoneInBar(session) && surface(appContext) == ReceivedSurface.DROP_CARD) showCard(appContext, session)
            }
        }
    }

    /**
     * No bar was showing while the files arrived: when the card is wanted now, it drops in on its own with the
     * details filled in here. Locked, on the home screen, in FastShare or without the overlay: the notification alone.
     */
    private fun cardWithoutBar(appContext: Context, sender: String, offered: List<OfferedFile>, savedUri: Uri?, savedMime: String) {
        if (offered.isEmpty()) return
        val surface = surface(appContext, onHome = HomeDetector.onHomeScreen(appContext))
        AppLog.i("Received with no bar showing: $surface")
        if (surface != ReceivedSurface.DROP_CARD) return
        val files = offered.map { FxFile(it.name, it.size, it.mimeType, FileKind.of(it.name, it.mimeType, it.folder != null)) }
        val total = files.sumOf { it.size }
        val session = System.currentTimeMillis()
        main.removeCallbacks(autoHide)
        _state.value = FxState(
            visible = true, mode = FxMode.CARD, phase = FxPhase.DONE, sender = sender, files = files,
            fromFolder = offered.any { it.folder != null }, completed = total, total = total, fileFraction = 1f, session = session,
            tone = Content.toneOf(files.first().kind), savedUri = savedUri, savedMime = savedMime,
        )
        loadContent(appContext, savedUri)
        scope.launch {
            lookUpShareUris(appContext, session).join()
            main.post {
                val now = _state.value
                if (!now.visible || now.session != session || now.mode != FxMode.CARD) return@post
                // FastShare may have come to the front, or the phone been locked, while the files were being found.
                if (surface(appContext) != ReceivedSurface.DROP_CARD) { dismiss(); return@post }
                putUpCard(appContext)
                FxHaptics.success(appContext)
            }
        }
    }

    /** Where the end of this receive shows; with the bar up, the home screen was handled before this is asked. */
    private fun surface(context: Context, onHome: Boolean = false) = ReceivedSurface.choose(
        cardOn = ReceivedDropCard.enabled(context),
        overlayAllowed = Settings.canDrawOverlays(context),
        locked = !HomeDetector.inUse(context),
        onHome = onHome,
        appInFront = com.fastshare.android.TransferController.shared.appVisible,
    )

    private fun stillDoneInBar(session: Long) = _state.value.let {
        it.visible && it.session == session && it.phase == FxPhase.DONE && it.mode == FxMode.BAR && !it.expanded && session != acceptCameAt
    }

    /** The bar slides away with its own exit, and once it has gone the card drops in: one of them at a time. Main thread. */
    private fun showCard(context: Context, session: Long) {
        main.removeCallbacks(autoHide)
        _state.update { it.copy(mode = FxMode.CARD, expanded = false) }
        main.postDelayed({
            val now = _state.value
            if (!now.visible || now.session != session || now.mode != FxMode.CARD) return@postDelayed
            putUpCard(context)
        }, BAR_EXIT_MS)
    }

    /** Main thread. Any other effect window still attached goes first, so only the card is on screen. */
    private fun putUpCard(context: Context) {
        stage?.close(); stage = null; bar?.close(); bar = null; edge?.close(); edge = null
        val window = card ?: ReceivedDropCard.window(context).also { card = it }
        val up = window.show()
        AppLog.i("Received card: ${if (up) "dropped from the top" else "could not be shown"}")
        main.removeCallbacks(autoHide)
        if (up) main.postDelayed(autoHide, CARD_IDLE_MS)
        else { card = null; dismiss() }
    }

    /** The saved files Share hands on, for the session they belong to. */
    @Volatile private var shareUris: Pair<Long, List<Uri>>? = null

    private fun lookUpShareUris(appContext: Context, session: Long): Job = scope.launch {
        val now = _state.value
        if (now.session != session) return@launch
        val names = now.files.map { it.name }
        val found = runCatching { Previews.findSaved(appContext, names) }.getOrDefault(emptyMap())
        shareUris = session to ReceivedSurface.shareUris(names, found, now.savedUri)
    }

    /** The session whose done bar was showing when an Accept card came; that bar doesn't turn into a card. */
    @Volatile private var acceptCameAt = 0L

    /** An Accept card is about to drop in: the received card goes first, and a bar that is done won't become one. */
    fun makeWayForAccept() = main.post {
        val now = _state.value
        if (!now.visible) return@post
        if (now.mode == FxMode.CARD) dismiss()
        else if (now.phase == FxPhase.DONE) acceptCameAt = now.session
    }

    /** The received card was let go without being swiped away: it leaves after [CARD_IDLE_MS] untouched. */
    fun cardIdle() {
        main.removeCallbacks(autoHide)
        if (_state.value.visible && _state.value.mode == FxMode.CARD) main.postDelayed(autoHide, CARD_IDLE_MS)
    }

    /** The received card's Open: one file opens straight away, several open FastShare's received view. */
    fun openReceived(context: Context) {
        if (ReceivedSurface.opensInApp(_state.value.files.size)) openApp(context) else open(context)
    }

    /**
     * The received card's Share: the Android share sheet with every saved file. Started while the card is still on
     * screen (Android 15+ lets an app start an activity from the background only while its overlay is visible),
     * then the card goes. Main thread.
     */
    fun share(context: Context) {
        val now = _state.value
        val uris = shareUris?.takeIf { it.first == now.session }?.second ?: listOfNotNull(now.savedUri)
        if (uris.isEmpty()) AppLog.w("Couldn't find the received files to share")
        else {
            val send = if (uris.size == 1) Intent(Intent.ACTION_SEND).putExtra(Intent.EXTRA_STREAM, uris[0])
                else Intent(Intent.ACTION_SEND_MULTIPLE).putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(uris))
            send.setType(ReceivedSurface.shareType(now.files.map { it.mime })).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            send.clipData = android.content.ClipData.newRawUri(null, uris[0]).apply { uris.drop(1).forEach { addItem(android.content.ClipData.Item(it)) } }
            val chooser = Intent.createChooser(send, null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            runCatching { context.startActivity(chooser) }.onFailure { AppLog.w("Couldn't share the received files", it) }
        }
        dismiss()
    }

    @Volatile private var lastPreviewLoad = 0L

    /** Previews of files that have already arrived, so the bar shows a real picture while the rest comes in. */
    private fun loadArrived(context: Context, arrived: List<FxFile>) {
        val wanted = arrived.filter { it.kind == FileKind.PHOTO || it.kind == FileKind.VIDEO }.takeLast(2)
            .filter { _state.value.content[it.name] == null }
        if (wanted.isEmpty()) return
        scope.launch {
            val saved = Previews.findSaved(context, wanted.map { it.name })
            val found = wanted.mapNotNull { file -> saved[file.name]?.let { uri -> Content.read(context, uri, file.kind, file.name)?.let { file.name to it } } }
            if (found.isNotEmpty()) _state.update { it.copy(content = it.content + found) }
        }
    }

    private const val ARRIVING_MS = 750L
    private const val SWEEP_MS = 1_050L
    /** The bar's exit (240 ms) and the edge light's fade (300 ms) have played before the card drops in. */
    private const val BAR_EXIT_MS = 320L
    private const val CARD_IDLE_MS = 6_000L

    /** Reads what actually arrived (pictures, words, cells, entries) so it's ready when "Saved" appears. */
    private fun loadContent(appContext: Context, savedUri: Uri?) {
        scope.launch {
            val now = _state.value
            val names = now.files.take(4).map { it.name }
            val saved = Previews.findSaved(appContext, names).toMutableMap()
            if (savedUri != null) now.files.firstOrNull()?.let { saved.putIfAbsent(it.name, savedUri) }
            val content = LinkedHashMap<String, FilePreview>()
            now.files.take(4).forEach { file -> saved[file.name]?.let { uri -> Content.read(appContext, uri, file.kind, file.name)?.let { content[file.name] = it } } }
            val first = now.files.firstOrNull()
            val tone = first?.let { f -> _state.value.copy(content = content).picture(f.name)?.let(Content::toneOf) } ?: _state.value.tone
            _state.update { it.copy(content = content, tone = tone) }
        }
    }

    fun fail(context: Context) {
        if (!_state.value.visible || _state.value.phase == FxPhase.DONE) return
        developing?.cancel()
        if (_state.value.assemble) main.post { leaveAssemble() }
        _state.update { it.copy(phase = FxPhase.FAILED) }
        FxHaptics.warning(context.applicationContext)
        main.removeCallbacks(autoHide)
        main.postDelayed(autoHide, 4_000)
    }

    /**
     * The stage steps aside into the liquid bar. A tap on Pixel Assemble while it builds turns it off for this
     * receive: no full-screen grid comes back, and the bar's own done flow follows.
     */
    fun hide() {
        val context = app ?: return
        val tap = PixelAssemble.tap(assembling = _state.value.assemble, done = _state.value.phase == FxPhase.DONE)
        val off = tap != PixelAssemble.Tap.AS_TODAY
        _state.update { it.copy(mode = FxMode.BAR, expanded = false, assemble = if (off) false else it.assemble,
            assembleOff = it.assembleOff || off) }
        if (off) { homeWatch?.cancel(); clearThumbs() }
        // Saved, with the grid not up yet: the bar shows it is done for its usual 6 s (the grid's 8 s never start).
        if (tap == PixelAssemble.Tap.BAR_DONE) { main.removeCallbacks(autoHide); main.postDelayed(autoHide, 6_000) }
        main.post { stage?.close(); stage = null; showWindows(context, FxMode.BAR) }
    }

    fun toggleExpanded() {
        app?.let { FxHaptics.tap(it) }
        main.removeCallbacks(autoHide)
        _state.update { it.copy(expanded = !it.expanded) }
        if (_state.value.phase == FxPhase.DONE) main.postDelayed(autoHide, 6_000)
    }

    fun stop() {
        onStop?.invoke()
        dismiss()
    }

    fun holdOpen() = main.removeCallbacks(autoHide)

    fun dismiss() {
        developing?.cancel()
        homeWatch?.cancel()
        main.removeCallbacks(autoHide)
        _state.update { it.copy(visible = false) }
        // The card is on its way out: its safety check must not bring it back in.
        main.post { card?.cancelArrival() }
        // Let the exit animation play before the windows go; Pixel Assemble's pictures go with them.
        main.postDelayed({
            if (_state.value.visible) return@postDelayed
            stage?.close(); bar?.close(); edge?.close(); card?.close()
            stage = null; bar = null; edge = null; card = null
            clearThumbs()
        }, 350)
    }

    /**
     * Pixel Assemble's grid has just appeared: it stays the same 8 s today's home effect does, counted from now
     * rather than from when the files were saved.
     */
    fun gridShown(session: Long) = main.post {
        val now = _state.value
        if (!now.visible || now.session != session || now.mode != FxMode.STAGE) return@post
        main.removeCallbacks(autoHide)
        main.postDelayed(autoHide, HOME_DONE_MS)
    }

    fun open(context: Context) {
        val now = _state.value
        val uri = now.savedUri
        val intent = when {
            // A photo or video opens straight in the viewer; anything else lets the person pick the app.
            uri != null && now.files.size == 1 && now.savedToGallery -> Intent(Intent.ACTION_VIEW)
                .setDataAndType(uri, now.savedMime.ifBlank { "*/*" }).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            uri != null && now.files.size == 1 -> Intent.createChooser(
                Intent(Intent.ACTION_VIEW).setDataAndType(uri, now.savedMime.ifBlank { "*/*" }).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), "Open with")
            uri != null && now.batchKind == FileKind.PHOTO -> Intent(Intent.ACTION_VIEW).setDataAndType(uri, "image/*").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            else -> Intent(android.app.DownloadManager.ACTION_VIEW_DOWNLOADS)
        }
        runCatching { context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
            .onFailure { AppLog.w("Couldn't open received file", it) }
        dismiss()
    }

    fun showFiles(context: Context) {
        runCatching { context.startActivity(Intent(android.app.DownloadManager.ACTION_VIEW_DOWNLOADS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
        dismiss()
    }

    fun openApp(context: Context) {
        runCatching { context.startActivity(Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)) }
            .onFailure { AppLog.w("Couldn't open FastShare", it) }
        dismiss()
    }

    private fun showWindows(context: Context, mode: FxMode) {
        if (!_state.value.visible) return
        if (mode == FxMode.STAGE) {
            val window = stage ?: OverlayWindow(context, OverlayWindow.stage()) { HomeStage() }.also { stage = it }
            if (!window.show()) { stage = null; _state.update { it.copy(mode = FxMode.BAR) }; showWindows(context, FxMode.BAR) }
        } else {
            val edgeShown = (edge ?: OverlayWindow(context, OverlayWindow.edge()) { EdgeLight() }.also { edge = it }).show()
            val barShown = (bar ?: OverlayWindow(context, OverlayWindow.bar()) { LiquidBar() }.also { bar = it }).show()
            AppLog.i("Receive effect: bar shown=$barShown edge shown=$edgeShown")
        }
    }

    /**
     * Pixel Assemble's layer, put up before the edge light and the bar so they stay above it. It covers the home
     * screen the way the saved stage does; a tap steps it aside into the bar ([hide]). Main thread.
     */
    private fun showAssemble(context: Context) {
        stage?.close()
        val window = OverlayWindow(context, OverlayWindow.stage()) { HomeStage() }.also { stage = it }
        if (!window.show()) { stage = null; _state.update { it.copy(assemble = false) } }
    }

    /** Someone left the home screen (or the receive failed): Pixel Assemble goes and the bar carries on as today. Main thread. */
    private fun leaveAssemble() {
        _state.update { it.copy(assemble = false) }
        if (_state.value.mode != FxMode.STAGE) { stage?.close(); stage = null }
    }

    /**
     * Pixel Assemble's look at the home screen, about every 600 ms while files arrive. It reads only the usage events
     * since the last look, so it stays cheap. Another app in front, or the phone locked, and the layer goes.
     */
    private fun watchHome(context: Context, session: Long) {
        homeWatch?.cancel()
        homeWatch = scope.launch {
            var since = System.currentTimeMillis() - 1_000
            // Looked up once for the whole receive.
            val launcher = HomeDetector.launcher(context)
            var lastLook = 0L
            while (isActive) {
                delay(HOME_CHECK_MS)
                val now = _state.value
                if (!now.visible || now.session != session || !now.assemble || now.phase == FxPhase.DONE || now.phase == FxPhase.FAILED) break
                val at = System.currentTimeMillis()
                if (!HomeDetector.inUse(context) || HomeDetector.leftHomeSince(context, since, launcher)) {
                    AppLog.i("Pixel Assemble: left the home screen")
                    main.post { leaveAssemble() }
                    break
                }
                since = at - 200
                // A picture that wasn't readable a moment ago (still being saved) is tried again, at most every 2 s.
                if (PixelAssemble.mayLookAgain(lastLook, at)) { lastLook = at; loadThumbs(context, maxOf(now.index, now.arrived)) }
            }
        }
    }

    private var homeWatch: Job? = null

    /** Where each file of this receive was saved, by its place in the transfer, as FastShare wrote it. */
    @Volatile private var savedUris: Map<Int, Uri> = emptyMap()

    /**
     * A file was just saved: Pixel Assemble reads its picture straight from the copy FastShare wrote, rather than waiting
     * for the phone's media lookup to list it. Its card still waits for the file to count as arrived (progress, finish):
     * files are saved in parallel, so one saved early says nothing about the files before it.
     */
    private fun onSaved(context: Context, session: Long, byId: Map<String, Int>, uris: MutableMap<Int, Uri>, fileId: String, uri: Uri) {
        val now = _state.value
        if (!now.assemble || !now.visible || now.session != session || savedUris !== uris) return
        val index = byId[fileId] ?: return
        uris[index] = uri
        loadThumbs(context, listOf(index))
    }

    /** Files whose pictures are being read for this receive; a new set for each receive. */
    @Volatile private var thumbsLoading: MutableSet<Int> = HashSet()
    /** The receive whose files have all been saved: a picture not found from then on counts as missing. */
    @Volatile private var thumbsFinalFor = 0L
    /** At most two pictures are read at once. */
    private val thumbSlots = kotlinx.coroutines.sync.Semaphore(2)

    /** Drops every picture Pixel Assemble holds, and anything still being read. */
    private fun clearThumbs() {
        PartialFileStore.saved = null
        savedUris = emptyMap()
        thumbsLoading = HashSet()
        thumbsFinalFor = 0L
        _state.update { it.copy(thumbs = emptyMap(), thumbMissing = emptySet()) }
    }

    /**
     * Small pictures (the photo, or a video's frame) of the first [upTo] files (those that have arrived, or all once
     * [final]), kept apart from the bar's own previews and keyed by each file's place in the transfer, so two files
     * with the same name keep their own pictures. A picture not found yet is tried again later; once everything is
     * saved it counts as missing, and its card is built from the file-type tile rather than waiting for ever.
     */
    private fun loadThumbs(context: Context, upTo: Int, final: Boolean = false) =
        loadThumbs(context, (0 until upTo.coerceAtMost(_state.value.files.size)).toList(), final)

    private fun loadThumbs(context: Context, indices: List<Int>, final: Boolean = false, forSession: Long? = null) {
        val now = _state.value
        // A read again for one receive never touches a newer one.
        if (forSession != null && now.session != forSession) return
        val session = now.session
        val loading = thumbsLoading
        val written = savedUris
        val candidates = indices.filter { i -> i in now.files.indices }.filter { i ->
            val f = now.files[i]
            (f.kind == FileKind.PHOTO || f.kind == FileKind.VIDEO) && f.folder == null && i !in now.thumbs && i !in now.thumbMissing
        }
        val room = (MAX_THUMBS - now.thumbs.size).coerceAtLeast(0)
        val over = candidates.drop(room)
        if (over.isNotEmpty()) _state.update { if (it.session == session) it.copy(thumbMissing = it.thumbMissing + over) else it }
        // Read from where each file was saved; the media store only once all are saved. Only what is read now is
        // held, so a file saved a moment later is never kept waiting behind a lookup.
        val plan = PixelAssemble.picturePlan(candidates.take(room), written.keys, final)
        val wanted = synchronized(loading) {
            if (final) thumbsFinalFor = session
            (plan.fromSaved + plan.lookUp).filter { loading.add(it) }
        }
        if (wanted.isEmpty()) return
        scope.launch(Dispatchers.IO) {
            var found: Map<Int, ImageBitmap> = emptyMap()
            val names = now.files.map { it.name }
            try {
                val unknown = wanted.filter { it !in written }
                val counts = unknown.map { names[it] }.distinct().associateWith { n -> names.count { it == n } }
                // Only copies saved by this receive, so a same-named file from an earlier one is never picked.
                val saved = if (counts.isEmpty()) emptyMap()
                    else runCatching { Previews.findSavedAll(context, counts, addedSinceSeconds = Previews.addedSince(session)) }.getOrDefault(emptyMap())
                val looked = PixelAssemble.matchSaved(names, saved)
                found = wanted.mapNotNull { i ->
                    val exact = written[i]
                    val from = if (exact != null) "the saved file" else "the media store"
                    val uri = exact ?: looked[i] ?: run {
                        AppLog.w("Pixel Assemble: picture ${i + 1} of ${names.size} not loaded (not found in $from)")
                        return@mapNotNull null
                    }
                    var (image, why) = thumbSlots.withPermit { Previews.loadOrWhy(context, uri, now.files[i].kind) }
                    if (image == null) {
                        // A just-saved file can be briefly busy; one more try before giving up on it for now.
                        delay(250)
                        val again = thumbSlots.withPermit { Previews.loadOrWhy(context, uri, now.files[i].kind) }
                        image = again.first; why = again.second ?: why
                    }
                    if (image == null) AppLog.w("Pixel Assemble: picture ${i + 1} of ${names.size} not loaded from $from ($why)")
                    image?.let { i to shrink(it) }
                }.toMap()
            } finally {
                val end = synchronized(loading) {
                    loading.removeAll(wanted.toSet())
                    // A read begun before all files were saved never gives a picture up; if the end came meanwhile,
                    // what it didn't get is read once more as part of the end (this receive's only).
                    PixelAssemble.readEnd(final, thumbsFinalFor, session, _state.value.session, wanted, found.keys)
                }
                val missing = end.givenUp
                val readAgain = end.readAgain
                if (missing.isNotEmpty()) AppLog.w("Pixel Assemble: ${missing.size} of ${names.size} pictures given up, shown as file-type tiles")
                // A picture landing after a tap-away, a dismiss or a newer receive is let go, not kept.
                _state.update {
                    if (PixelAssemble.keepLoaded(it.session, session, it.visible, it.assemble)) it.copy(thumbs = it.thumbs + found, thumbMissing = it.thumbMissing + missing)
                    else it
                }
                if (readAgain.isNotEmpty()) loadThumbs(context, readAgain, final = true, forSession = session)
            }
        }
    }

    private const val HOME_CHECK_MS = 600L
    private const val HOME_DONE_MS = 8_000L
    /** If the grid never reports itself (its window couldn't show), the effect still goes after the build's longest time. */
    private val GRID_FALLBACK_MS = HOME_DONE_MS + (PixelAssemble.FINISH_SECONDS * 1000).toLong() + 2_000

    private fun shrink(image: ImageBitmap): ImageBitmap {
        val edge = maxOf(image.width, image.height)
        if (edge <= THUMB_EDGE) return image
        val scale = THUMB_EDGE.toFloat() / edge
        return runCatching {
            android.graphics.Bitmap.createScaledBitmap(image.asAndroidBitmap(), (image.width * scale).toInt().coerceAtLeast(1),
                (image.height * scale).toInt().coerceAtLeast(1), true).asImageBitmap()
        }.getOrDefault(image)
    }

    private const val MAX_THUMBS = 60
    private const val THUMB_EDGE = 256

    /** Re-decodes the arriving photo a couple of times a second so it visibly develops. */
    private fun startDeveloping(context: Context) {
        developing?.cancel()
        developing = scope.launch {
            while (isActive) {
                delay(650)
                val now = _state.value
                if (!now.visible || now.phase == FxPhase.DONE || now.phase == FxPhase.FAILED) break
                if (now.current?.kind != FileKind.PHOTO) continue
                val uri = PartialFileStore.arriving ?: continue
                Previews.partialPhoto(context, uri)?.let { bitmap ->
                    if (_state.value.index == now.index) {
                        val tone = if (now.live == null) Content.toneOf(bitmap) else now.tone
                        _state.update { it.copy(live = bitmap, tone = tone) }
                    }
                }
            }
        }
    }
}
