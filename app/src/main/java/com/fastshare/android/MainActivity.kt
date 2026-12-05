package com.fastshare.android

import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.border
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import android.Manifest
import android.app.DownloadManager
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.service.quicksettings.TileService
import android.util.Size
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import com.fastshare.android.model.ScreenLayout
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.foundation.indication
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.Typography
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.core.content.pm.ShortcutManagerCompat
import com.fastshare.android.model.ShareTargets
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size as CanvasSize
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import com.fastshare.android.model.IncomingOffer
import com.fastshare.android.model.NearbyReceiver
import com.fastshare.android.model.SelectedFile
import com.fastshare.android.model.TransferProgress
import com.fastshare.android.model.UiState
import com.fastshare.android.network.ReceiveChoice
import com.fastshare.android.turbo.TurboOffer
import com.fastshare.android.turbo.TurboScanner
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.util.Locale

// Fallback colors from the "FastShare v2" Figma tokens, used below Android 12.
private val LightFallback = lightColorScheme(
    primary = Color(0xFF2F5FD0), onPrimary = Color.White,
    primaryContainer = Color(0xFFDCE6FF), onPrimaryContainer = Color(0xFF12306F),
    background = Color(0xFFF6F7FB), onBackground = Color(0xFF1A1C21),
    surface = Color(0xFFF6F7FB), onSurface = Color(0xFF1A1C21),
    surfaceContainerLowest = Color.White, surfaceContainerHigh = Color(0xFFECEEF4),
    onSurfaceVariant = Color(0xFF5C6370), outlineVariant = Color(0xFFDDE0E8),
)
private val DarkFallback = darkColorScheme(
    primary = Color(0xFFAFC6FF), onPrimary = Color(0xFF0F2A66),
    primaryContainer = Color(0xFF24386B), onPrimaryContainer = Color(0xFFD9E3FF),
    background = Color(0xFF111318), onBackground = Color(0xFFE3E5EC),
    surface = Color(0xFF111318), onSurface = Color(0xFFE3E5EC),
    surfaceContainerLowest = Color(0xFF1B1E25), surfaceContainerHigh = Color(0xFF272A32),
    onSurfaceVariant = Color(0xFFA4AAB8), outlineVariant = Color(0xFF3A3E48),
)

/** Green used only for the finished state, so success reads the same on any wallpaper. */
@Composable private fun successColor() = Color(0xFF7DF0B5)
@Composable private fun onSuccessColor() = Color(0xFF00391F)

/** Simple line icons, drawn from the same paths as the Figma file. */
private object Glyphs {
    private fun build(name: String, vararg paths: String) = ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f).apply {
        paths.forEach { data ->
            addPath(
                pathData = addPathNodes(data), stroke = SolidColor(Color.Black), strokeLineWidth = 1.8f,
                strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round,
            )
        }
    }.build()

    val Laptop = build("laptop", "M6 5h12a2 2 0 0 1 2 2v7a2 2 0 0 1-2 2H6a2 2 0 0 1-2-2V7a2 2 0 0 1 2-2Z", "M2 19h20")
    val Send = build("send", "M12 19V6", "M6 12l6-6 6 6")
    val Receive = build("receive", "M12 5v13", "M6 12l6 6 6-6")
    val Phone = build("phone", "M9.5 3h5A2.5 2.5 0 0 1 17 5.5v13a2.5 2.5 0 0 1-2.5 2.5h-5A2.5 2.5 0 0 1 7 18.5v-13A2.5 2.5 0 0 1 9.5 3Z", "M11 18h2")
    val Qr = build(
        "qr", "M5 4h4a1 1 0 0 1 1 1v4a1 1 0 0 1-1 1H5a1 1 0 0 1-1-1V5a1 1 0 0 1 1-1Z",
        "M15 4h4a1 1 0 0 1 1 1v4a1 1 0 0 1-1 1h-4a1 1 0 0 1-1-1V5a1 1 0 0 1 1-1Z",
        "M5 14h4a1 1 0 0 1 1 1v4a1 1 0 0 1-1 1H5a1 1 0 0 1-1-1v-4a1 1 0 0 1 1-1Z", "M14 14h2v2", "M20 14v2", "M14 20h2", "M18 18h2v2",
    )
    val Add = build("add", "M12 5v14", "M5 12h14")
    val Clock = build("clock", "M12 21a9 9 0 1 0 0-18 9 9 0 0 0 0 18Z", "M12 7v5l3 2")
    val File = build("file", "M14 3H7a2 2 0 0 0-2 2v14a2 2 0 0 0 2 2h10a2 2 0 0 0 2-2V8l-5-5Z", "M14 3v5h5")
    val Close = build("close", "M6 6l12 12", "M18 6L6 18")
    val Check = build("check", "M5 12.5l4.5 4.5L19 7")
    val Settings = build(
        "settings", "M12 15a3 3 0 1 0 0-6 3 3 0 0 0 0 6Z",
        "M19.4 15a1.7 1.7 0 0 0 .3 1.8l.1.1a2 2 0 1 1-2.8 2.8l-.1-.1a1.7 1.7 0 0 0-1.8-.3 1.7 1.7 0 0 0-1 1.5V21a2 2 0 1 1-4 0v-.1a1.7 1.7 0 0 0-1.1-1.5 1.7 1.7 0 0 0-1.8.3l-.1.1a2 2 0 1 1-2.8-2.8l.1-.1a1.7 1.7 0 0 0 .3-1.8 1.7 1.7 0 0 0-1.5-1H3a2 2 0 1 1 0-4h.1a1.7 1.7 0 0 0 1.5-1.1 1.7 1.7 0 0 0-.3-1.8l-.1-.1a2 2 0 1 1 2.8-2.8l.1.1a1.7 1.7 0 0 0 1.8.3H9a1.7 1.7 0 0 0 1-1.5V3a2 2 0 1 1 4 0v.1a1.7 1.7 0 0 0 1 1.5 1.7 1.7 0 0 0 1.8-.3l.1-.1a2 2 0 1 1 2.8 2.8l-.1.1a1.7 1.7 0 0 0-.3 1.8V9a1.7 1.7 0 0 0 1.5 1H21a2 2 0 1 1 0 4h-.1a1.7 1.7 0 0 0-1.5 1Z",
    )
}

// FragmentActivity (a ComponentActivity) so Double Snap can show the phone's own lock to confirm the owner.
class MainActivity : androidx.fragment.app.FragmentActivity() {
    private val controller = TransferController.shared

    private companion object {
        const val HANDLED = "com.fastshare.android.SHARE_HANDLED"
    }
    /** Goes up each time the Quick Settings tile asks for the Receive tab with its time picker. */
    private val receivePickAsked = mutableIntStateOf(0)

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(androidx.activity.SystemBarStyle.dark(android.graphics.Color.TRANSPARENT), androidx.activity.SystemBarStyle.dark(android.graphics.Color.TRANSPARENT))
        super.onCreate(savedInstanceState)
        AppLog.init(this)
        controller.attach(this)
        // Android hands the same share over again when the screen is rebuilt (turning the phone, dark mode) or reopened from
        // Recents: it was dealt with the first time.
        val fresh = ShareTargets.isNewShare(restored = savedInstanceState != null,
            fromRecents = intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0, handled = intent.getBooleanExtra(HANDLED, false))
        if (fresh) {
            handleShareIntent(intent)
            handleTileIntent(intent)
        }
        handleDebugTurboIntent(intent)
        setContent { FastShareApp(controller, receivePickAsked.intValue) }
        // Every screen paints its own full-screen backdrop, so the window's plain background under it is
        // wasted drawing on each frame (noticeable on slower phones).
        window.setBackgroundDrawable(null)
    }

    override fun onStart() {
        super.onStart()
        controller.setAppVisible(true)
        com.fastshare.android.update.Updater.checkIfDue(this)
    }

    override fun onStop() {
        controller.setAppVisible(false)
        super.onStop()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleShareIntent(intent)
        handleTileIntent(intent)
        handleDebugTurboIntent(intent)
    }

    /** A long press on the Quick Settings tile. */
    private fun handleTileIntent(intent: Intent?) {
        if (intent?.action == TileService.ACTION_QS_TILE_PREFERENCES) receivePickAsked.intValue++
    }

    /** Files shared from Gallery, Files and other apps through the system Share menu, or to a paired device listed there. */
    private fun handleShareIntent(intent: Intent?) {
        if (intent?.action == Intent.ACTION_SEND || intent?.action == Intent.ACTION_SEND_MULTIPLE) markHandled(intent)
        // Other apps can put anything here: only the id of a device that is paired now counts.
        val device = controller.shareTarget(intent?.getStringExtra(ShortcutManagerCompat.EXTRA_SHORTCUT_ID))
        val uris: List<Uri> = when (intent?.action) {
            Intent.ACTION_SEND -> listOfNotNull(streamExtra(intent))
            Intent.ACTION_SEND_MULTIPLE -> streamListExtra(intent)
            else -> emptyList()
        }
        if (uris.isNotEmpty()) {
            controller.selectUris(uris, target = device)
            return
        }
        // Text or a link shared from a browser or notes app has no file: send it as a small text file.
        if (intent?.action == Intent.ACTION_SEND) {
            val text = intent.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString()
            val file = text?.let { com.fastshare.android.model.TextShare.createFile(this, it) }
            if (file != null) controller.selectUris(listOf(Uri.fromFile(file)), target = device)
        }
    }

    /** Marks this share as dealt with, also in the copy Android keeps for Recents within this run of the app. */
    private fun markHandled(intent: Intent) {
        intent.putExtra(HANDLED, true)
        if (intent === this.intent) setIntent(intent)
    }

    @Suppress("DEPRECATION")
    private fun streamExtra(intent: Intent): Uri? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
        else intent.getParcelableExtra(Intent.EXTRA_STREAM)

    @Suppress("DEPRECATION")
    private fun streamListExtra(intent: Intent): List<Uri> =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM, Uri::class.java).orEmpty()
        else intent.getParcelableArrayListExtra<Uri>(Intent.EXTRA_STREAM).orEmpty()

    /**
     * Test hook for driving Turbo over ADB. Debug builds only: there is deliberately no deep link
     * in release, so other apps and web pages cannot make the phone join a network.
     */
    private fun handleDebugTurboIntent(intent: Intent?) {
        if (applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE == 0) return
        if (intent?.getBooleanExtra("turbo_auto_send", false) == true) controller.debugAutoSend = true
        controller.debugTarget = intent?.getStringExtra("debug_target")
        if (intent?.hasExtra("debug_auto_accept") == true) controller.debugAutoAccept = intent.getBooleanExtra("debug_auto_accept", false)
        if (intent?.hasExtra("debug_as_stranger") == true) {
            com.fastshare.android.network.LanTransferServer.debugTreatAsStranger = intent.getBooleanExtra("debug_as_stranger", false)
        }
        // Screenshots of the "Show my code" card on an emulator (no Wi-Fi Direct there): "live" or "expired".
        intent?.getStringExtra("debug_code_preview")?.let(controller::debugPreviewCode)
        intent?.getStringExtra("turbo_file_uri")?.let { controller.selectUris(listOf(Uri.parse(it))) }
        val text = intent?.getStringExtra("turbo_uri") ?: return
        TurboOffer.parse(text)?.let(controller::onTurboOffer)
    }
}

@Composable
private fun fastShareColors(): ColorScheme = GlassColors

@Composable
private fun FastShareApp(controller: TransferController, receivePickAsked: Int) {
    val state by controller.state.collectAsStateWithLifecycle()
    val folderPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { tree ->
        if (tree != null) controller.selectFolder(tree)
    }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) controller.selectUris(uris) else controller.pickerCancelled()
    }
    val startupPermissions = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { controller.applyBluetooth() }
    val cameraPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) controller.openTurboScanner()
    }
    LaunchedEffect(Unit) {
        startupPermissions.launch(StartupPermissions.forSdk(Build.VERSION.SDK_INT).toTypedArray())
    }
    LaunchedEffect(state.turboNeedsFiles) {
        if (state.turboNeedsFiles) {
            controller.turboFilePickerShown()
            picker.launch(arrayOf("*/*"))
        }
    }
    var tab by rememberSaveable { mutableStateOf(0) }
    // Kept out here, beside the tab, so leaving the Send tab or turning the phone doesn't make it scroll again.
    val nearbyReveal = rememberSaveable(stateSaver = NearbyRevealSaver) { mutableStateOf(com.fastshare.android.model.NearbyReveal.Memory()) }
    val receiving = state.incomingOffer != null || state.transfer?.receiving == true ||
        (state.doneTitle?.startsWith("Received") == true) ||
        (state.turboActive && state.activeDeviceId == null && state.selectedFiles.isEmpty())
    LaunchedEffect(receiving) { if (receiving) tab = 1 }
    var showSettings by rememberSaveable { mutableStateOf(false) }
    // Opened from the "left out" note's Location settings link: Settings scrolls to the location switch.
    var settingsAtLocation by rememberSaveable { mutableStateOf(false) }
    // However Settings closes (Back, Close, files shared in), the next opening starts at the top.
    LaunchedEffect(showSettings) { if (!showSettings) settingsAtLocation = false }
    // Files just chosen (from the picker or another app's Share menu): show them, wherever you were.
    val hasFiles = state.selectedFiles.isNotEmpty()
    LaunchedEffect(hasFiles) { if (hasFiles) { tab = 0; showSettings = false } }
    // Asked for from the Quick Settings tile; kept until the Receive tab has opened its picker.
    var receivePick by remember { mutableStateOf(false) }
    LaunchedEffect(receivePickAsked) { if (receivePickAsked > 0) { receivePick = true; tab = 1; showSettings = false } }
    // Keep looking for devices while the app is on screen and nothing is moving. Never in the background.
    val idle = !state.busy && state.doneTitle == null && !state.turboScanning && !showSettings
    val lifecycle = androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(idle) {
        if (idle) lifecycle.repeatOnLifecycle(androidx.lifecycle.Lifecycle.State.STARTED) {
            // Quick at first so new devices appear fast, then calmer to save battery and airtime.
            var rounds = 0
            while (true) {
                controller.findNearbyReceivers()
                delay(if (rounds++ < 3) 3_000 else 8_000)
            }
        }
    }
    val colors = fastShareColors()
    MaterialTheme(colorScheme = colors, typography = Typography()) {
        GlassBackdrop(state.selectedFiles) {
        Box(Modifier.fillMaxSize()) {
            val layout = LocalScreenLayout.current
            // Sideways, the camera cutout and the button bar sit at the sides: keep content clear of them, and of the keyboard.
            Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal)).imePadding()) {
                TopBar(onQr = { cameraPermission.launch(Manifest.permission.CAMERA) }, onSettings = { showSettings = true },
                    narrow = layout.narrow, modifier = Modifier.align(Alignment.CenterHorizontally))
                // The tab bar floats over the bottom of the tab, so content shows through its glass while scrolling;
                // its measured height goes to the tab as room at the end of the scroll, so nothing stays hidden under it.
                val density = androidx.compose.ui.platform.LocalDensity.current
                var barSpace by remember { mutableStateOf(0.dp) }
                Box(Modifier.weight(1f).fillMaxWidth()) {
                CompositionLocalProvider(LocalBottomBarSpace provides barSpace) {
                AnimatedContent(
                    targetState = tab,
                    modifier = Modifier.fillMaxSize(),
                    transitionSpec = {
                        val forward = targetState > initialState
                        (slideInHorizontally(spring(dampingRatio = 0.9f, stiffness = Spring.StiffnessMediumLow)) { width -> if (forward) width / 5 else -width / 5 } +
                            fadeIn(tween(220, delayMillis = 40))) togetherWith
                            (slideOutHorizontally(tween(180)) { width -> if (forward) -width / 8 else width / 8 } + fadeOut(tween(140)))
                    },
                    label = "tab",
                ) { current ->
                    when (current) {
                        0 -> SendTab(state, controller, nearbyReveal, onPick = { picker.launch(arrayOf("*/*")) }, onPickFolder = { folderPicker.launch(null) },
                            onLocationSettings = { settingsAtLocation = true; showSettings = true })
                        1 -> ReceiveTab(state, controller, onSeeAll = { tab = 2 }, pickAsked = receivePick, onPickShown = { receivePick = false },
                            onScan = { cameraPermission.launch(Manifest.permission.CAMERA) })
                        else -> HistoryTab(state)
                    }
                }
                }
                TabBar(tab, { tab = it }, layout,
                    Modifier.align(Alignment.BottomCenter).onSizeChanged { barSpace = with(density) { it.height.toDp() } })
                }
            }
            val context = LocalContext.current
            AnimatedVisibility(showsDevelop(state), enter = fadeIn(tween(320)), exit = fadeOut(tween(260))) {
                DevelopScreen(
                    state, onStop = { AppLog.i("Phase: Stop pressed on the transfer screen"); controller.stopTransfer() }, onDone = controller::dismissDone,
                    onAdd = { picker.launch(arrayOf("*/*")) },
                    onOpenDownloads = {
                        openReceivedPlace(context, com.fastshare.android.model.SaveFolder.allInGallery(state.incomingFiles))
                        controller.dismissDone()
                    },
                )
            }
            AnimatedVisibility(
                showSettings,
                enter = slideInVertically(spring(dampingRatio = 0.88f, stiffness = Spring.StiffnessLow)) { it / 3 } + fadeIn(tween(180)),
                exit = slideOutVertically(tween(200)) { it / 4 } + fadeOut(tween(160)),
            ) {
                SettingsScreen(state, controller, onClose = { showSettings = false }, atLocation = settingsAtLocation)
            }
            val offer = state.incomingOffer
            // Matched by certificate, never by name: a sender can claim any name.
            val sender = offer?.senderFingerprint?.let { fp -> state.nearbyReceivers.firstOrNull { it.certificateFingerprint.equals(fp, ignoreCase = true) } }
                ?.takeIf { r -> state.trustedDevices.none { it.fingerprint == r.certificateFingerprint } }
            val snap by com.fastshare.android.snap.SnapSettings.prefs.collectAsState()
            // The catch belongs to the offer it was started for: it shows only while that very offer is on screen, so it
            // can never accept the next one, not even for a frame.
            var catchingFor by remember { mutableStateOf<com.fastshare.android.model.IncomingOffer?>(null) }
            IncomingSheet(
                offer, canTrust = sender != null, onAccept = controller::acceptOffer, onReject = controller::rejectOffer,
                onAlways = {
                    controller.acceptOffer()
                    sender?.let(controller::pair)
                },
                onSnapCatch = if (snap.catchOn) ({ catchingFor = offer }) else null,
                onBlock = controller::declineAndBlock,
                senderIsPhone = offer?.senderFingerprint?.let { fp -> state.nearbyReceivers.firstOrNull { it.certificateFingerprint.equals(fp, ignoreCase = true) } }?.isPhone == true,
            )
            // Double Snap: catching a snap-sent file. Accepts only this offer, the one on screen.
            if (offer != null && catchingFor === offer) {
                val first = offer.files.first()
                com.fastshare.android.snap.SnapScreen(
                    mode = com.fastshare.android.snap.SnapMode.Catch, peer = offer.senderName,
                    fileLine = "From ${offer.senderName} · " + (if (offer.files.size == 1) first.name else "${offer.files.size} files") + " · " + formatBytes(offer.files.sumOf { it.size }),
                    preview = { CatchPreview(offer) },
                    onSuccess = { catchingFor = null; controller.acceptOffer() },
                    onWithoutSnap = { catchingFor = null; controller.acceptOffer() },
                    onCancel = { catchingFor = null },
                )
            }
            // Double Snap: sending after a double snap.
            val snapTarget by controller.snapTarget.collectAsState()
            snapTarget?.let { target ->
                val files = state.selectedFiles
                val first = files.firstOrNull()
                com.fastshare.android.snap.SnapScreen(
                    mode = com.fastshare.android.snap.SnapMode.Send, peer = target.displayName,
                    fileLine = "To ${target.displayName} · " + (if (files.size == 1) first?.name.orEmpty() else "${files.size} files") + " · " + formatBytes(files.sumOf { it.size }),
                    preview = { first?.let { PreviewTile(rememberRealPreview(it.name, it.mimeType, it.uri, receiving = false, saved = true), it.name, it.mimeType, 140.dp, 24.dp) } },
                    onSuccess = { controller.finishSnapSend(send = true, withSnap = true) },
                    onWithoutSnap = { controller.finishSnapSend(send = true, withSnap = false) },
                    onCancel = { controller.finishSnapSend(send = false, withSnap = false) },
                )
            }
            com.fastshare.android.tap.TapConfirmSheet(state, controller::answerTapConfirm)
            PairingDialog(state.pairingPrompt, controller::answerPairing)
        }
            AnimatedVisibility(state.turboScanning, enter = fadeIn(tween(200)), exit = fadeOut(tween(160))) {
                ScannerScreen(controller::onTurboOffer, controller::closeTurboScanner)
            }
        }
    }
}

private val TabNames = listOf("Send", "Receive", "History")
private val TabGlyphs = listOf(Glyphs.Send, Glyphs.Receive, Glyphs.Clock)

/**
 * The three tabs, as a floating glass capsule over the content (Penpot "27 · 1"): inset 16 dp from the sides, fully
 * round, clear of the gesture bar, and never wider than the content column. A short window (a phone held sideways)
 * gets a thin capsule instead, icon and label on one line, so it keeps room for content.
 */
@Composable
internal fun TabBar(tab: Int, onTab: (Int) -> Unit, layout: ScreenLayout, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    val thin = layout.thinBottomBar
    Box(
        modifier.fillMaxWidth().navigationBarsPadding().padding(start = 16.dp, end = 16.dp, bottom = if (thin) 6.dp else 12.dp),
        contentAlignment = Alignment.Center,
    ) {
        // The glass itself takes every touch, its rim and the gaps between tabs included, so a tap there never reaches
        // the card scrolled under it: being hit is enough, as Compose then gives the touch to no sibling below. It
        // consumes nothing, so a tab's own tap is never cancelled by a slight finger move. The margins around the
        // capsule (this Box's padding) still let touches through.
        val capsule = Modifier.widthIn(max = ScreenLayout.CONTENT_MAX_DP.dp).fillMaxWidth().glass(CircleShape)
            .pointerInput(Unit) { awaitPointerEventScope { while (true) awaitPointerEvent() } }
        if (thin) {
            Row(capsule.padding(horizontal = 6.dp, vertical = 3.dp).selectableGroup(), verticalAlignment = Alignment.CenterVertically) {
                TabNames.forEachIndexed { i, name ->
                    val selected = tab == i
                    Box(
                        Modifier.weight(1f).heightIn(min = 48.dp).clip(CircleShape)
                            .selectable(selected, role = androidx.compose.ui.semantics.Role.Tab) { onTab(i) },
                        contentAlignment = Alignment.Center,
                    ) {
                        val tint = if (selected) Color(0xFF101830) else colors.onSurfaceVariant
                        val weight = if (selected) FontWeight.SemiBold else FontWeight.Medium
                        if (layout.thinBarSideBySide) Row(
                            Modifier.clip(CircleShape).background(if (selected) Color.White else Color.Transparent).padding(horizontal = 14.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Icon(TabGlyphs[i], null, Modifier.size(18.dp), tint = tint)
                            Text(name, color = tint, fontSize = 13.sp, fontWeight = weight, maxLines = 1, softWrap = false)
                        } else Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            // Too narrow for icon and label side by side: the label goes under a small icon, still in a thin bar.
                            Box(Modifier.clip(CircleShape).background(if (selected) Color.White else Color.Transparent).padding(horizontal = 12.dp, vertical = 2.dp)) {
                                Icon(TabGlyphs[i], null, Modifier.size(18.dp), tint = tint)
                            }
                            FitText(name, 11.sp, color = if (selected) Color.White else colors.onSurfaceVariant, weight = weight)
                        }
                    }
                }
            }
            return@Box
        }
        // Drawn here rather than with NavigationBar items, so the selected tab is a true capsule (fully round ends).
        Row(capsule.heightIn(min = 78.dp).padding(horizontal = 8.dp, vertical = 6.dp).selectableGroup(), verticalAlignment = Alignment.CenterVertically) {
            TabNames.forEachIndexed { i, name ->
                val selected = tab == i
                val pill by animateColorAsState(if (selected) Color.White else Color.Transparent, label = "tabPill")
                val press = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
                Column(
                    Modifier.weight(1f).heightIn(min = 64.dp)
                        .selectable(selected, interactionSource = press, indication = null,
                            role = androidx.compose.ui.semantics.Role.Tab) { onTab(i) },
                    horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center,
                ) {
                    Box(
                        Modifier.size(width = 68.dp, height = 34.dp).clip(CircleShape)
                            .indication(press, androidx.compose.material3.ripple()).background(pill),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(TabGlyphs[i], null, Modifier.size(24.dp), tint = if (selected) Color(0xFF101830) else colors.onSurfaceVariant)
                    }
                    // Shrinks to fit its tab rather than run under the next one or the rim (a narrow phone with large text).
                    FitText(name, 12.sp, Modifier.padding(start = 4.dp, top = 4.dp, end = 4.dp), color = if (selected) Color.White else colors.onSurfaceVariant,
                        weight = if (selected) FontWeight.SemiBold else FontWeight.Medium)
                }
            }
        }
    }
}

/** The content column: centred, and at most [ScreenLayout.CONTENT_MAX_DP] wide however wide the window. */
fun Modifier.contentColumn(): Modifier = wrapContentWidth(Alignment.CenterHorizontally).widthIn(max = ScreenLayout.CONTENT_MAX_DP.dp)

@Composable
private fun TopBar(onQr: () -> Unit, onSettings: () -> Unit, narrow: Boolean, modifier: Modifier = Modifier) {
    Row(
        modifier.widthIn(max = (ScreenLayout.CONTENT_MAX_DP + 32).dp).fillMaxWidth().statusBarsPadding()
            .padding(start = if (narrow) 16.dp else 20.dp, end = if (narrow) 8.dp else 16.dp, top = 12.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // So narrow (for the text size) that the icon would squeeze the name: the name keeps the room.
        if (!narrow) {
            AppIcon(Modifier.size(36.dp))
            Spacer(Modifier.width(12.dp))
        }
        Column(Modifier.weight(1f)) {
            if (narrow) FitText("FastShare", 18.sp, weight = FontWeight.Bold)
            else Text("FastShare", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, maxLines = 1, softWrap = false)
            Text("Visible as ${DeviceName.value}", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        FilledTonalIconButton(onClick = onQr) { Icon(Glyphs.Qr, "Scan a code", Modifier.size(20.dp)) }
        Spacer(Modifier.width(if (narrow) 0.dp else 8.dp))
        FilledTonalIconButton(onClick = onSettings) { Icon(Glyphs.Settings, "Settings and my devices", Modifier.size(20.dp)) }
    }
}

@Composable
private fun Card(modifier: Modifier = Modifier, radius: Int = 24, content: @Composable () -> Unit) {
    Box(modifier.fillMaxWidth().glass(RoundedCornerShape(radius.dp))) { content() }
}

@Composable
private fun SendTab(
    state: UiState, controller: TransferController, nearbyReveal: androidx.compose.runtime.MutableState<com.fastshare.android.model.NearbyReveal.Memory>,
    onPick: () -> Unit, onPickFolder: () -> Unit, onLocationSettings: () -> Unit) {
    val scroll = rememberScrollState()
    val nearbyRow = rememberNearbyReveal(state, scroll, nearbyReveal)
    val context = LocalContext.current
    val reduceMotion = remember { com.fastshare.android.receive.ReceiveFx.reduceMotion(context) }
    @OptIn(ExperimentalFoundationApi::class)
    CompositionLocalProvider(
        androidx.compose.foundation.gestures.LocalBringIntoViewSpec provides
            if (reduceMotion) InstantBringIntoView else androidx.compose.foundation.gestures.LocalBringIntoViewSpec.current,
    ) {
    Column(
        Modifier.fillMaxSize().verticalScroll(scroll).padding(horizontal = 16.dp, vertical = 8.dp)
            .padding(bottom = LocalBottomBarSpace.current).contentColumn(),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        val choosing = !state.busy && state.multiSend?.running != true
        // 26 · 11: the newest photos, a tap chooses or unchooses one.
        RecentPhotosStrip(state.selectedFiles.takeIf { state.doneTitle == null }.orEmpty(), enabled = choosing, controller::originalUri, controller::toggleRecentPhoto)
        FilesCard(state.selectedFiles, enabled = !state.busy && state.doneTitle == null, onPick, controller::clearSelection,
            controller::removeSelected, controller::removeSelectedFolder,
            note = state.leftOutNote, onCloseNote = controller::closeLeftOutNote, onLocationSettings = onLocationSettings)
        // 29 · A: Folder, Contact and Clipboard as one row of glass pills right under Choose files.
        val pickContact = rememberContactPicker(controller)
        val chips = sendChipsFor(noFiles = state.selectedFiles.isEmpty(), busy = state.busy,
            contactDraft = state.contactDraft != null, paired = state.trustedDevices.isNotEmpty())
        // The last pills shown stay in the row while it slides away, so it doesn't go empty first.
        val lastChips = remember { androidx.compose.runtime.mutableStateOf(chips) }
        if (chips.isNotEmpty()) lastChips.value = chips
        AnimatedVisibility(chips.isNotEmpty()) {
            SendChipsRow(lastChips.value, onTap = { chip ->
                when (chip) {
                    SendChip.Folder -> onPickFolder()
                    SendChip.Contact -> pickContact()
                    // The app has focus here, so it may read the clipboard; the text goes to the paired device last sent to.
                    SendChip.Clipboard -> {
                        val text = runCatching { ClipboardSendActivity.copiedText(context) }.getOrNull()
                        android.widget.Toast.makeText(context, controller.sendClipboard(text), android.widget.Toast.LENGTH_SHORT).show()
                    }
                }
            })
        }
        state.contactDraft?.let { ContactDraftCard(it, state.contactDraftComplete, controller) }
        com.fastshare.android.tap.TapToShare(state)
        if (rememberSlowWifi()) SlowWifiCard()
        DevicesCard(state, controller, onAdd = onPick, rowModifier = nearbyRow)
        val active = state.activeDeviceId != null
        DetailsCard(state.transfer?.takeIf { !it.receiving && active }, state.viaDirectLink)
        DoneLine(state.doneTitle?.takeIf { active }, state.turboSummary)
        FetchingLine(state.fetching)
        ErrorLine(listOfNotNull(state.error, state.addedNotice).joinToString("\n").ifEmpty { null })
        state.waitingShares.forEach { share -> WaitingShareRow(share, controller) }
        state.unsentNotice?.let { UnsentRow(it, controller) }
        Spacer(Modifier.weight(1f))
        AnimatedContent(
            when {
                state.doneTitle != null && active -> 2
                state.busy && active -> 1
                else -> 0
            },
            label = "action",
        ) { action ->
            when (action) {
                1 -> QuietButton("Cancel", controller::stopTransfer)
                2 -> MainButton("Send more", controller::dismissDone)
                else -> Spacer(Modifier.fillMaxWidth().height(0.dp))
            }
        }
    }
    }
}

/** Scrolls at once, for people who turned animations off. */
@OptIn(ExperimentalFoundationApi::class)
private val InstantBringIntoView = object : androidx.compose.foundation.gestures.BringIntoViewSpec {
    @Suppress("OVERRIDE_DEPRECATION")
    override val scrollAnimationSpec: androidx.compose.animation.core.AnimationSpec<Float> = androidx.compose.animation.core.snap()
}

private val NearbyRevealSaver = androidx.compose.runtime.saveable.listSaver<com.fastshare.android.model.NearbyReveal.Memory, Boolean>(
    save = { com.fastshare.android.model.NearbyReveal.save(it) },
    restore = { com.fastshare.android.model.NearbyReveal.restore(it) },
)

/**
 * The tab bar floats over the end of the Send tab, so the Nearby devices row (the thing to tap) can start
 * hidden behind it. Once per selection (see [com.fastshare.android.model.NearbyReveal]) this brings the
 * row into view with the bar's room below it: not during a send or on the done view, and not once the
 * person has scrolled the tab themselves. Returns the modifier for the row.
 */
@Composable
@OptIn(ExperimentalFoundationApi::class)
private fun rememberNearbyReveal(
    state: UiState, scroll: androidx.compose.foundation.ScrollState,
    memory: androidx.compose.runtime.MutableState<com.fastshare.android.model.NearbyReveal.Memory>,
): Modifier {
    val reveal = com.fastshare.android.model.NearbyReveal
    val requester = remember { androidx.compose.foundation.relocation.BringIntoViewRequester() }
    val rowSize = remember { intArrayOf(0, 0) }
    var asked by remember { mutableIntStateOf(0) }
    val filesChosen = state.selectedFiles.isNotEmpty()
    val devicesShown = state.nearbyReceivers.isNotEmpty()
    val mayScroll = !state.busy && state.multiSend?.running != true && state.doneTitle == null
    val mayScrollNow by rememberUpdatedState(mayScroll)
    LaunchedEffect(filesChosen, devicesShown, mayScroll) {
        val (next, go) = reveal.next(memory.value, filesChosen, devicesShown, mayScroll)
        memory.value = next
        if (go) asked++
    }
    // The person's own drags end the automatic scrolls for this selection.
    LaunchedEffect(scroll) {
        scroll.interactionSource.interactions.collect {
            if (it is androidx.compose.foundation.interaction.DragInteraction.Start) memory.value = reveal.dragged(memory.value)
        }
    }
    val density = androidx.compose.ui.platform.LocalDensity.current
    val room by rememberUpdatedState(with(density) { (LocalBottomBarSpace.current + 12.dp).toPx() })
    val keepAbove = with(density) { 96.dp.toPx() }
    LaunchedEffect(asked) {
        if (asked == 0) return@LaunchedEffect
        // Wait for the buttons that fold away once files are chosen: until the scroll length holds still
        // for a moment, at most a little over a second.
        val begun = androidx.compose.runtime.withFrameMillis { it }
        var last = -1
        var steadySince = begun
        while (true) {
            val now = androidx.compose.runtime.withFrameMillis { it }
            if (scroll.maxValue != last) { last = scroll.maxValue; steadySince = now }
            if (now - steadySince >= 150 || now - begun >= 1_200) break
        }
        if (!mayScrollNow || !reveal.mayStillScroll(memory.value) || scroll.isScrollInProgress || rowSize[1] == 0) return@LaunchedEffect
        val height = reveal.revealHeight(rowSize[1].toFloat(), room, scroll.viewportSize.toFloat(), keepAbove)
        requester.bringIntoView(androidx.compose.ui.geometry.Rect(0f, 0f, rowSize[0].toFloat(), height))
    }
    return Modifier.bringIntoViewRequester(requester).onSizeChanged { rowSize[0] = it.width; rowSize[1] = it.height }
}

/** Shares lost to an earlier end of FastShare: said once, kept until the person closes it. */
@Composable
private fun UnsentRow(message: String, controller: TransferController) {
    LaunchedEffect(message) { controller.unsentShown() }
    Card(radius = 20) {
        Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(message, fontSize = 14.sp, modifier = Modifier.weight(1f))
            androidx.compose.material3.TextButton(onClick = controller::dismissUnsent) { Text("OK", color = Color.White) }
        }
    }
}

/** A share waiting for its device: what and for whom, to send now or remove. */
@Composable
private fun WaitingShareRow(share: com.fastshare.android.model.WaitingShareInfo, controller: TransferController) {
    Card(radius = 20) {
        Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(com.fastshare.android.model.ShareTargets.waitingLine(share.count, share.deviceName), fontSize = 14.sp,
                maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            androidx.compose.material3.TextButton(onClick = { controller.sendWaitingNow(share.id) }) { Text("Send now", color = Color.White) }
            androidx.compose.material3.TextButton(onClick = { controller.removeWaiting(share.id) }) { Text("Remove", color = Color.White) }
        }
    }
}

@Composable
private fun MainButton(label: String, onClick: () -> Unit) {
    Button(
        onClick = onClick, modifier = Modifier.fillMaxWidth().height(52.dp), shape = FsShape.Round,
        colors = androidx.compose.material3.ButtonDefaults.buttonColors(containerColor = Color.White, contentColor = Color(0xFF101318)),
    ) {
        Text(label, fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
    }
}

@Composable
private fun QuietButton(label: String, onClick: () -> Unit, modifier: Modifier = Modifier.fillMaxWidth()) {
    androidx.compose.material3.TextButton(onClick = onClick, modifier = modifier.height(52.dp).glass(FsShape.Round), shape = FsShape.Round) {
        Text(label, fontWeight = FontWeight.SemiBold, fontSize = 15.sp, color = Color.White)
    }
}

/** Soft press response used on every tappable card and device. */
@Composable
private fun pressScale(source: MutableInteractionSource): Float {
    val pressed by source.collectIsPressedAsState()
    val scale by animateFloatAsState(if (pressed) 0.96f else 1f, spring(stiffness = Spring.StiffnessMediumLow), label = "press")
    return scale
}

@Composable
internal fun FilesCard(
    files: List<SelectedFile>, enabled: Boolean, onPick: () -> Unit, onClear: () -> Unit,
    onRemove: (android.net.Uri) -> Unit = {}, onRemoveFolder: (String) -> Unit = {},
    note: com.fastshare.android.model.LeftOutNote? = null, onCloseNote: () -> Unit = {}, onLocationSettings: () -> Unit = {},
) {
    val source = remember { MutableInteractionSource() }
    Card(Modifier.scale(pressScale(source))) {
      Column(Modifier.fillMaxWidth()) {
        // Only the files part opens the picker: a tap on the note never does.
        Crossfade(files.isEmpty(), Modifier.clickable(source, null, enabled = enabled, onClick = onPick), label = "files") { empty ->
            Row(Modifier.fillMaxWidth().padding(14.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                if (empty) {
                    // So narrow (for the text size) that the box would squeeze "Choose files" into broken words: the words keep the room.
                    if (!LocalScreenLayout.current.narrow) Box(
                        Modifier.size(52.dp).clip(RoundedCornerShape(14.dp)).background(MaterialTheme.colorScheme.primaryContainer),
                        contentAlignment = Alignment.Center,
                    ) { Icon(Glyphs.Add, null, tint = MaterialTheme.colorScheme.onPrimaryContainer) }
                    Column(Modifier.weight(1f)) {
                        Text("Choose files", fontWeight = FontWeight.Medium, fontSize = 16.sp)
                        Text("Photos, videos, documents, any size", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 13.sp)
                    }
                } else {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        val folders = files.mapNotNull { it.folder?.substringBefore('/') }.distinct()
                        val loose = files.filter { it.folder == null }
                        val items = folders.size + loose.size
                        Column {
                            Text("${if (items == 1) "1 item" else "$items items"} · ${formatBytes(files.sumOf { it.size })}", fontWeight = FontWeight.SemiBold, fontSize = 16.sp)
                            val kinds = (loose.map { com.fastshare.android.receive.FileKind.of(it.name, it.mimeType).noun.lowercase() } + if (folders.isNotEmpty()) listOf("folder") else emptyList()).distinct()
                            Text(kinds.joinToString(", ").replaceFirstChar { it.uppercase() }, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        // Room at the top and the end so the corner X of the last tile isn't cut off.
                        Row(Modifier.horizontalScroll(rememberScrollState()).padding(top = 6.dp, end = 8.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            folders.forEach { name ->
                                key("folder-$name") { Removable(enabled, "Remove $name", { onRemoveFolder(name) }) { PreviewTile(null, name, "", 56.dp, 15.dp, folder = true) } }
                            }
                            loose.take(30).forEach { f ->
                                key(f.uri) {
                                    Removable(enabled, "Remove ${f.name}", { onRemove(f.uri) }) {
                                        PreviewTile(rememberRealPreview(f.name, f.mimeType, f.uri, receiving = false, saved = true), f.name, f.mimeType, 56.dp, 15.dp)
                                    }
                                }
                            }
                            if (loose.size > 30) Box(Modifier.size(56.dp), contentAlignment = Alignment.Center) {
                                Text("+${loose.size - 30}", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 13.sp)
                            }
                        }
                    }
                    // Wrong files chosen: start again.
                    if (enabled) androidx.compose.material3.TextButton(onClick = onClear, modifier = Modifier.align(Alignment.Top)) {
                        Text("Cancel", color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
                    }
                }
            }
        }
        // 27 · 3: photos or videos left out for their location; stays until closed or new files are chosen.
        // The last note shown, kept (outside composition, no state write) so it can fade out after it is closed.
        val last = remember { arrayOfNulls<com.fastshare.android.model.LeftOutNote>(1) }
        SideEffect { if (note != null) last[0] = note }
        AnimatedVisibility(note != null, enter = fadeIn(tween(200)) + expandVertically(), exit = fadeOut(tween(160)) + shrinkVertically()) {
            (note ?: last[0])?.let { LeftOutNoteBox(it, onCloseNote, onLocationSettings, Modifier.padding(start = 14.dp, end = 14.dp, bottom = 14.dp)) }
        }
      }
    }
}

/** Design 27 · 3: amber note inside the files card, saying which photos or videos were left out and why. */
@Composable
internal fun LeftOutNoteBox(note: com.fastshare.android.model.LeftOutNote, onClose: () -> Unit, onLocationSettings: () -> Unit, modifier: Modifier = Modifier) {
    val amber = Color(0xFFFFB547)
    val shape = RoundedCornerShape(16.dp)
    Box(
        modifier.fillMaxWidth().heightIn(min = 92.dp).clip(shape).background(amber.copy(alpha = 0.14f))
            .border(1.dp, amber.copy(alpha = 0.45f), shape),
    ) {
        Row(Modifier.fillMaxWidth().padding(start = 14.dp, top = 14.dp, end = 40.dp, bottom = 12.dp)) {
            Box(Modifier.size(28.dp).clip(CircleShape).background(amber), contentAlignment = Alignment.Center) {
                Text("!", color = Color(0xFF111318), fontWeight = FontWeight.ExtraBold, fontSize = 16.sp, lineHeight = 16.sp)
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(note.title, color = Color.White, fontWeight = FontWeight.Bold, fontSize = 15.sp, lineHeight = 19.sp)
                Text(note.body, color = Color.White.copy(alpha = 0.78f), fontWeight = FontWeight.Medium, fontSize = 13.sp, lineHeight = 17.sp,
                    modifier = Modifier.padding(top = 2.dp))
                Text(
                    "Location settings", color = Color(0xFFFFC877), fontWeight = FontWeight.Bold, fontSize = 13.sp, lineHeight = 17.sp,
                    modifier = Modifier.padding(top = 3.dp).clip(RoundedCornerShape(6.dp)).clickable(role = androidx.compose.ui.semantics.Role.Button, onClick = onLocationSettings),
                )
            }
        }
        Box(
            Modifier.align(Alignment.TopEnd).size(48.dp).clip(CircleShape).clickable(onClick = onClose)
                .semantics { contentDescription = "Close" },
            contentAlignment = Alignment.Center,
        ) { Icon(Glyphs.Close, null, Modifier.size(12.dp), tint = Color.White.copy(alpha = 0.7f)) }
    }
}

/** The file being caught with Double Snap: the sender's own preview when the offer carries one (as on the Accept sheet). */
@Composable
internal fun CatchPreview(offer: com.fastshare.android.model.IncomingOffer) {
    val first = offer.files.first()
    val pictured by produceState<Pair<com.fastshare.android.protocol.OfferPreview, Bitmap>?>(null, offer) {
        value = withContext(Dispatchers.Default) { offer.previews.firstNotNullOfOrNull { p -> OfferPictures.decode(p)?.let { p to it } } }
    }
    val shown = pictured
    val file = shown?.let { (p, _) -> offer.files.firstOrNull { it.name == p.name } } ?: first
    PreviewTile(shown?.second?.let { com.fastshare.android.receive.FilePreview.Picture(it.asImageBitmap()) }, file.name, file.mimeType, 140.dp, 24.dp)
}

/** A chosen file's tile with a small X on its corner to take just that one out. */
@Composable
private fun Removable(enabled: Boolean, label: String, onRemove: () -> Unit, content: @Composable () -> Unit) {
    Box {
        content()
        if (enabled) Box(
            Modifier.align(Alignment.TopEnd).offset(x = 6.dp, y = (-6).dp).size(22.dp).clip(CircleShape)
                .background(Color(0xFF1B1D24)).border(1.dp, Color.White.copy(alpha = 0.25f), CircleShape)
                .clickable(onClick = onRemove).semantics { contentDescription = label },
            contentAlignment = Alignment.Center,
        ) { Icon(Glyphs.Close, null, Modifier.size(10.dp), tint = Color.White) }
    }
}

/** The file's real preview, or a plain file icon when it doesn't have one. */
@Composable
private fun Thumbnail(file: SelectedFile) {
    val context = LocalContext.current
    val bitmap by produceState<Bitmap?>(null, file.uri) {
        value = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) withContext(Dispatchers.IO) {
            runCatching { context.contentResolver.loadThumbnail(com.fastshare.android.transfer.NoLocationVideos.previewUri(file.uri), Size(200, 200), null) }.getOrNull()
        } else null
    }
    Box(
        Modifier.size(52.dp).clip(RoundedCornerShape(14.dp)).background(MaterialTheme.colorScheme.surfaceContainerHigh),
        contentAlignment = Alignment.Center,
    ) {
        Icon(Glyphs.File, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        val fade by animateFloatAsState(if (bitmap != null) 1f else 0f, tween(240), label = "thumb")
        bitmap?.let {
            Image(it.asImageBitmap(), null, Modifier.fillMaxSize().alpha(fade), contentScale = ContentScale.Crop)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DevicesCard(state: UiState, controller: TransferController, onAdd: () -> Unit, rowModifier: Modifier = Modifier) {
    // Send to several devices: a long press (or "Pick several") starts picking, and a tap then picks or unpicks.
    var picking by rememberSaveable { mutableStateOf(false) }
    var picked by rememberSaveable { mutableStateOf(listOf<String>()) }
    val several = state.multiSend
    val present = picked.filter { id -> state.nearbyReceivers.any { it.deviceId == id } }
    LaunchedEffect(several != null) { if (several != null) { picking = false; picked = emptyList() } }
    if (picking) BackHandler { picking = false; picked = emptyList() }
    val pickable = several == null && !state.busy && state.activeDeviceId == null
    Card {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        if (several != null) com.fastshare.android.model.MultiSendCopy.title(several.deviceIds.map(several::of)) else "Nearby devices",
                        fontWeight = FontWeight.SemiBold, fontSize = 15.sp,
                    )
                    Text(
                        when {
                            several != null -> com.fastshare.android.model.AddedFilesCopy.subtitle(state.addedCount)
                                ?: com.fastshare.android.model.MultiSendCopy.subtitle(several.sendingTo, several.eachBytes)
                            picking -> "Tap several devices"
                            state.nearbyReceivers.isEmpty() -> "Looking for devices. Open FastShare on your PC."
                            state.trustedDevices.isNotEmpty() -> "Tap one to send. Your own devices accept automatically."
                            else -> "Tap one to send. They choose whether to accept."
                        },
                        color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 13.sp,
                    )
                }
                when {
                    several?.running == true -> {
                        if (state.addedCount != null) PillButton("+ Add", filled = true, onClick = onAdd)
                        PillButton("Stop", filled = false, onClick = controller::stopTransfer)
                    }
                    picking && present.isNotEmpty() -> PillButton("Send to ${present.size}", filled = true) {
                        controller.sendToSeveral(present.mapNotNull { id -> state.nearbyReceivers.firstOrNull { it.deviceId == id } })
                        if (present.size == 1) { picking = false; picked = emptyList() }
                    }
                    picking -> androidx.compose.material3.TextButton(onClick = { picking = false; picked = emptyList() }) {
                        Text("Cancel", color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                    }
                    pickable && state.nearbyReceivers.size >= 2 -> androidx.compose.material3.TextButton(onClick = { picking = true }) {
                        Text("Pick several", color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Medium, fontSize = 14.sp)
                    }
                }
            }
            // The row to tap: the send tab brings it into view above the floating tab bar.
            Box(rowModifier) {
            if (state.nearbyReceivers.isEmpty()) {
                SearchingPlaceholders()
            } else {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    state.nearbyReceivers.forEachIndexed { index, receiver ->
                        key(receiver.deviceId) {
                            DeviceTile(
                                receiver, state, controller, index,
                                picking = picking, picked = receiver.deviceId in present,
                                onPick = { picked = if (receiver.deviceId in picked) picked - receiver.deviceId else picked + receiver.deviceId },
                                onStartPicking = if (pickable) ({ picking = true; picked = listOf(receiver.deviceId) }) else null,
                            )
                        }
                    }
                }
            }
            }
            // The way in for a device that can't see this phone (no shared Wi-Fi): its code.
            val camera = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
                if (granted) controller.openTurboScanner()
            }
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).clickable { camera.launch(Manifest.permission.CAMERA) }
                    .padding(vertical = 8.dp, horizontal = 4.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Icon(Glyphs.Qr, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.primary)
                Text(if (state.nearbyReceivers.isEmpty()) "Device not showing? Scan the code on its screen" else "Not in the list? Scan the code on its screen",
                    color = MaterialTheme.colorScheme.primary, fontSize = 14.sp, fontWeight = FontWeight.Medium)
            }
        }
    }
}

/** Soft pulsing outlines where devices will appear, instead of a blank space. */
@Composable
private fun SearchingPlaceholders() {
    val transition = rememberInfiniteTransition(label = "searching")
    val pulse by transition.animateFloat(0.35f, 0.9f, infiniteRepeatable(tween(900, easing = FastOutSlowInEasing), RepeatMode.Reverse), label = "pulse")
    val tone = MaterialTheme.colorScheme.surfaceContainerHigh
    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        repeat(3) { index ->
            Column(Modifier.width(96.dp).alpha(if (index == 1) 1.25f * pulse * 0.8f else pulse), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Box(Modifier.size(72.dp).clip(CircleShape).background(tone))
                Box(Modifier.size(width = 56.dp, height = 10.dp).clip(CircleShape).background(tone))
            }
        }
    }
}

private enum class TileState { Idle, Connecting, Sending, Sent }

/** Violet ring of a device picked for sending to several at once, and green of its own progress while they send. */
private val PickedRing = Color(0xFFB9A7FF)
private val SeveralRing = Color(0xFF7EE2A8)

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun DeviceTile(receiver: NearbyReceiver, state: UiState, controller: TransferController, order: Int = 0,
                        picking: Boolean = false, picked: Boolean = false, onPick: () -> Unit = {}, onStartPicking: (() -> Unit)? = null) {
    val several = state.multiSend
    if (several != null) return SeveralTile(receiver, several, order)
    val isTarget = state.activeDeviceId == receiver.deviceId
    val tileState = when {
        !isTarget -> TileState.Idle
        state.doneTitle != null -> TileState.Sent
        state.transfer != null -> TileState.Sending
        else -> TileState.Connecting
    }
    val appear = remember { Animatable(0f) }
    val haptics = LocalHapticFeedback.current
    LaunchedEffect(Unit) {
        delay(order.coerceAtMost(6) * 60L)
        appear.animateTo(1f, spring(dampingRatio = 0.72f, stiffness = Spring.StiffnessMediumLow))
    }
    LaunchedEffect(tileState) { if (tileState == TileState.Sent) haptics.performHapticFeedback(HapticFeedbackType.LongPress) }
    val dimmed by animateFloatAsState(if (state.activeDeviceId != null && !isTarget) 0.4f else 1f, tween(240), label = "dim")
    val source = remember { MutableInteractionSource() }
    val tappable = state.activeDeviceId == null && !state.busy
    Column(
        Modifier.width(96.dp).alpha(appear.value * dimmed).scale((0.9f + 0.1f * appear.value) * pressScale(source))
            .combinedClickable(
                source, null, enabled = tappable,
                onLongClick = when {
                    picking -> ({ haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove); onPick() })
                    onStartPicking != null -> ({ haptics.performHapticFeedback(HapticFeedbackType.LongPress); onStartPicking() })
                    else -> null
                },
            ) {
                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                // Picking several: a tap picks or unpicks. Otherwise a tap sends to this device at once, as always.
                if (picking) onPick() else controller.tapDevice(receiver)
            },
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        val tileContext = LocalContext.current
        val photoVersion by DeviceProfile.version.collectAsState()
        val photo = remember(receiver.certificateFingerprint, receiver.avatarTag, photoVersion) {
            DeviceProfile.peerBitmap(tileContext, receiver.certificateFingerprint)?.asImageBitmap()
        }
        PickedMark(picked) {
            DeviceAvatar(
                photo = photo,
                glyph = if (receiver.isPhone) Glyphs.Phone else Glyphs.Laptop,
                size = 72,
                progress = when (tileState) {
                    TileState.Sending -> state.transfer?.fraction ?: 0f
                    else -> null
                },
                spinning = tileState == TileState.Connecting,
                done = tileState == TileState.Sent,
            )
        }
        Text(receiver.displayName, fontWeight = FontWeight.Medium, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
        val label = when (tileState) {
            TileState.Idle -> if (state.trustedDevices.any { it.fingerprint == receiver.certificateFingerprint } && state.linkMode != com.fastshare.android.model.LinkMode.WIFI) (if (state.linkReady) "Link ready" else "Direct link") else "Same Wi-Fi"
            TileState.Connecting -> "Connecting…"
            TileState.Sending -> "Sending · ${((state.transfer?.fraction ?: 0f) * 100).toInt()}%"
            TileState.Sent -> "Sent"
        }
        val tint by animateColorAsState(
            when (tileState) {
                TileState.Idle -> if (state.trustedDevices.any { it.fingerprint == receiver.certificateFingerprint } && state.linkMode != com.fastshare.android.model.LinkMode.WIFI) successColor() else MaterialTheme.colorScheme.onSurfaceVariant
                TileState.Sent -> successColor()
                else -> MaterialTheme.colorScheme.primary
            },
            label = "state",
        )
        // The status sits in a dark glass pill, so green and grey stay readable over the bright sky on the glass.
        Text(
            label, color = tint, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.clip(FsShape.Round).background(Color(0xA60B0D14))
                .border(1.dp, Color(0x40FFFFFF), FsShape.Round).padding(horizontal = 10.dp, vertical = 3.dp),
        )
    }
}

/** A device while sending to several at once: a chosen one fills its green ring with its own progress, the rest fade back. */
@Composable
private fun SeveralTile(receiver: NearbyReceiver, several: com.fastshare.android.model.MultiSendState, order: Int) {
    val chosen = receiver.deviceId in several.deviceIds
    val progress = several.of(receiver.deviceId)
    val appear = remember { Animatable(0f) }
    LaunchedEffect(Unit) {
        delay(order.coerceAtMost(6) * 60L)
        appear.animateTo(1f, spring(dampingRatio = 0.72f, stiffness = Spring.StiffnessMediumLow))
    }
    val dimmed by animateFloatAsState(if (chosen) 1f else 0.35f, tween(240), label = "dim")
    val ring by animateFloatAsState(com.fastshare.android.model.MultiSendCopy.ring(progress), tween(360, easing = LinearEasing), label = "ring")
    val tileContext = LocalContext.current
    val photoVersion by DeviceProfile.version.collectAsState()
    val photo = remember(receiver.certificateFingerprint, receiver.avatarTag, photoVersion) {
        DeviceProfile.peerBitmap(tileContext, receiver.certificateFingerprint)?.asImageBitmap()
    }
    Column(
        Modifier.width(96.dp).alpha(appear.value * dimmed).scale(0.9f + 0.1f * appear.value),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Box(Modifier.size(72.dp), contentAlignment = Alignment.Center) {
            val track = MaterialTheme.colorScheme.surfaceContainerHigh
            if (chosen) Canvas(Modifier.fillMaxSize()) {
                val stroke = 4.dp.toPx()
                val inset = stroke / 2
                val arcSize = CanvasSize(size.width - stroke, size.height - stroke)
                drawArc(track, 0f, 360f, false, Offset(inset, inset), arcSize, style = Stroke(stroke))
                drawArc(SeveralRing, -90f, 360f * ring, false, Offset(inset, inset), arcSize, style = Stroke(stroke, cap = StrokeCap.Round))
            }
            Box(
                Modifier.size(if (chosen) 58.dp else 72.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primaryContainer),
                contentAlignment = Alignment.Center,
            ) {
                if (photo != null) Image(photo, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                else Icon(if (receiver.isPhone) Glyphs.Phone else Glyphs.Laptop, null, Modifier.size(30.dp), tint = MaterialTheme.colorScheme.onPrimaryContainer)
            }
        }
        Text(receiver.displayName, fontWeight = FontWeight.Medium, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
        if (chosen) {
            val finished = progress as? com.fastshare.android.transfer.DeviceProgress.Finished
            val tint = when (finished?.result) {
                com.fastshare.android.transfer.DeviceResult.Done -> SeveralRing
                null -> Color.White
                else -> MaterialTheme.colorScheme.onSurfaceVariant
            }
            Text(
                com.fastshare.android.model.MultiSendCopy.deviceLabel(progress), color = tint, fontSize = 12.sp, fontWeight = FontWeight.SemiBold,
                maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.clip(FsShape.Round).background(Color(0xA60B0D14))
                    .border(1.dp, Color(0x40FFFFFF), FsShape.Round).padding(horizontal = 10.dp, vertical = 3.dp),
            )
        }
    }
}

/** A device picked for sending to several: a violet ring around it and a small check on its corner. */
@Composable
private fun PickedMark(picked: Boolean, content: @Composable () -> Unit) {
    val shown by animateFloatAsState(if (picked) 1f else 0f, spring(dampingRatio = 0.62f, stiffness = Spring.StiffnessMedium), label = "picked")
    Box {
        content()
        if (shown > 0f) {
            Box(Modifier.matchParentSize().alpha(shown).border(2.5.dp, PickedRing, CircleShape))
            Box(
                Modifier.align(Alignment.TopEnd).offset(x = 2.dp, y = (-2).dp).size(22.dp).scale(shown).clip(CircleShape)
                    .background(PickedRing).border(2.dp, Color(0xFF0B0D14), CircleShape),
                contentAlignment = Alignment.Center,
            ) { Icon(Glyphs.Check, "Picked", Modifier.size(13.dp), tint = Color(0xFF1B1446)) }
        }
    }
}

/** A small rounded button for the top-right of the device card: white when it sends, glass when it stops. */
@Composable
private fun PillButton(label: String, filled: Boolean, onClick: () -> Unit) {
    val shape = FsShape.Round
    androidx.compose.material3.TextButton(
        onClick = onClick, shape = shape,
        modifier = Modifier.height(36.dp).then(if (filled) Modifier.clip(shape).background(Color.White) else Modifier.glass(shape)),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 16.dp),
    ) {
        Text(label, color = if (filled) Color(0xFF0B0D14) else Color.White, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
    }
}

/**
 * A device circle that shows everything about its transfer: a spinning arc while connecting,
 * a ring that fills while files move, then a green badge with a tick that draws itself.
 */
@Composable
private fun DeviceAvatar(glyph: ImageVector, size: Int, progress: Float?, spinning: Boolean, done: Boolean,
                         photo: androidx.compose.ui.graphics.ImageBitmap? = null) {
    val colors = MaterialTheme.colorScheme
    val ring by animateFloatAsState(progress ?: 0f, tween(360, easing = LinearEasing), label = "ring")
    val ringAlpha by animateFloatAsState(if (progress != null || spinning) 1f else 0f, tween(220), label = "ringAlpha")
    val inner by animateFloatAsState(if (progress != null || spinning) 0.78f else 1f, spring(stiffness = Spring.StiffnessMediumLow), label = "inner")
    val transition = rememberInfiniteTransition(label = "spin")
    val spin by transition.animateFloat(0f, 360f, infiniteRepeatable(tween(1_100, easing = LinearEasing)), label = "spinAngle")
    val success = successColor()
    val onSuccess = onSuccessColor()
    Box(Modifier.size(size.dp), contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize().alpha(ringAlpha)) {
            val stroke = 4.dp.toPx()
            val inset = stroke / 2
            val arcSize = CanvasSize(this.size.width - stroke, this.size.height - stroke)
            drawArc(colors.surfaceContainerHigh, 0f, 360f, false, Offset(inset, inset), arcSize, style = Stroke(stroke))
            if (spinning) {
                drawArc(colors.primary, spin, 80f, false, Offset(inset, inset), arcSize, style = Stroke(stroke, cap = StrokeCap.Round))
            } else {
                drawArc(colors.primary, -90f, 360f * ring, false, Offset(inset, inset), arcSize, style = Stroke(stroke, cap = StrokeCap.Round))
            }
        }
        Box(
            Modifier.size(size.dp).scale(inner).clip(CircleShape).background(colors.primaryContainer),
            contentAlignment = Alignment.Center,
        ) {
            // A paired device's own photo, when it has shared one; otherwise the plain device icon.
            if (photo != null) androidx.compose.foundation.Image(photo, null, Modifier.fillMaxSize(),
                contentScale = androidx.compose.ui.layout.ContentScale.Crop)
            else Icon(glyph, null, Modifier.size((size * 0.42f).dp), tint = colors.onPrimaryContainer)
        }
        if (done) SuccessBadge(size, success, onSuccess)
    }
}

@Composable
private fun SuccessBadge(size: Int, color: Color, tickColor: Color) {
    val badge = remember { Animatable(0.4f) }
    val tick = remember { Animatable(0f) }
    LaunchedEffect(Unit) { badge.animateTo(1f, spring(dampingRatio = 0.62f, stiffness = Spring.StiffnessLow)) }
    LaunchedEffect(Unit) {
        delay(120)
        tick.animateTo(1f, tween(320, easing = FastOutSlowInEasing))
    }
    // Sent: the ring around the device closes in green; the device icon stays visible.
    Canvas(Modifier.size(size.dp)) {
        val stroke = 4.dp.toPx()
        val inset = stroke / 2
        drawArc(color, -90f, 360f * tick.value, false, Offset(inset, inset),
            CanvasSize(this.size.width - stroke, this.size.height - stroke), style = Stroke(stroke, cap = StrokeCap.Round))
    }
}

/** Speed stays visible but quiet: it counts smoothly instead of jumping. */
@Composable
private fun DetailsCard(transfer: TransferProgress?, direct: Boolean) {
    var last by remember { mutableStateOf(TransferProgress()) }
    if (transfer != null) last = transfer
    AnimatedVisibility(transfer != null, enter = expandVertically(tween(280)) + fadeIn(tween(280)), exit = shrinkVertically(tween(200)) + fadeOut(tween(160))) {
        val speed by animateFloatAsState((last.bytesPerSecond / 1e6).toFloat(), tween(600), label = "speed")
        Card {
            Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                DetailRow("Speed", String.format(Locale.US, "%.0f MB/s", speed))
                DetailRow("Progress", "${formatBytes(last.completedBytes)} of ${formatBytes(last.totalBytes)}")
                timeLeft(last)?.let { DetailRow("Time left", it) }
                DetailRow("Connection", if (direct) "Direct link" else "Same Wi-Fi")
            }
        }
    }
}

@Composable
private fun DetailRow(label: String, value: String) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 14.sp)
        Text(value, fontWeight = FontWeight.Medium, fontSize = 14.sp)
    }
}

@Composable
private fun DoneLine(title: String?, summary: String?) {
    AnimatedVisibility(title != null, enter = fadeIn(tween(300, delayMillis = 160)) + expandVertically(), exit = fadeOut()) {
        Text(
            listOfNotNull(title, summary).joinToString(". ") + ". Every file passed its integrity check.",
            color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 14.sp, lineHeight = 20.sp,
            modifier = Modifier.padding(horizontal = 4.dp),
        )
    }
}

@Composable
private fun ErrorLine(error: String?) {
    AnimatedVisibility(error != null, enter = fadeIn() + expandVertically(), exit = fadeOut() + shrinkVertically()) {
        Text(error.orEmpty(), color = MaterialTheme.colorScheme.error, fontSize = 14.sp, lineHeight = 20.sp, modifier = Modifier.padding(horizontal = 4.dp))
    }
}

/** Chosen files being downloaded from a cloud app first: one quiet line, like the error line but not in its colour. */
@Composable
private fun FetchingLine(text: String?) {
    AnimatedVisibility(text != null, enter = fadeIn() + expandVertically(), exit = fadeOut() + shrinkVertically()) {
        Text(text.orEmpty(), color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 14.sp, lineHeight = 20.sp,
            modifier = Modifier.padding(horizontal = 4.dp))
    }
}

/** Which panel the hero card's chips have open under it. */
private enum class ReceivePanel { None, Setup, Pick, Open }

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ReceiveTab(state: UiState, controller: TransferController, onSeeAll: () -> Unit, pickAsked: Boolean, onPickShown: () -> Unit,
                       onScan: () -> Unit) {
    val context = LocalContext.current
    val myCode by controller.myCode.collectAsStateWithLifecycle()
    // The code is only up while this tab is on screen.
    DisposableEffect(controller) { onDispose { controller.hideMyCode() } }
    val transfer = state.transfer?.takeIf { it.receiving }
    val done = state.doneTitle?.startsWith("Received") == true
    val connecting = transfer == null && !done && state.turboActive
    // The hero card's status chips and the panel each one opens below it.
    val setup = rememberSetupStatus(state, controller)
    val windowLeft = rememberWindowRemaining(state)
    val receiveChoice = ReceiveChoice.current(state.onlyMyDevices, controller.receiveWindow)
    val windowTotal = remember(state.receiveOpenUntil) { (state.receiveOpenUntil - System.currentTimeMillis()).coerceAtLeast(1L) }
    var panel by rememberSaveable { mutableStateOf(ReceivePanel.None) }
    LaunchedEffect(pickAsked) {
        if (pickAsked) {
            panel = if (windowLeft > 0L) ReceivePanel.Open else ReceivePanel.Pick
            onPickShown()
        }
    }
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp)
            .padding(bottom = LocalBottomBarSpace.current).contentColumn(),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // The code card (mockups 26 · 8 and 27) takes the hero card's place while it is up.
        val codeShown = myCode?.takeIf { !done && transfer == null && !connecting && state.incomingOffer == null }
        if (codeShown != null) {
            MyCodeCard(codeShown, onScanInstead = { controller.hideMyCode(); onScan() }, onClose = controller::hideMyCode,
                onShowAgain = controller::showMyCode)
        } else {
            Card(radius = 28) {
                val layout = LocalScreenLayout.current
                val title = when {
                    done -> state.doneTitle.orEmpty()
                    transfer != null -> "Receiving · ${(transfer.fraction * 100).toInt()}%"
                    connecting -> state.turboStatus ?: "Connecting…"
                    else -> "Ready to receive"
                }
                val body = when {
                    done -> listOfNotNull(state.turboSummary, "Saved to your FastShare folders.").joinToString(". ")
                    transfer != null -> "From ${state.lastSender ?: "nearby device"}. You can leave the app; this keeps going."
                    connecting -> "Linking directly to your PC."
                    else -> if (state.backgroundEnabled) "Visible as ${DeviceName.value}. Your devices can send even when FastShare is closed."
                        else "Visible to nearby devices as ${DeviceName.value} while FastShare is open."
                }
                // Sideways there's width but little height: the icon goes beside the text, which then reads from the left.
                val beside = layout.heroBeside
                val align = if (beside) TextAlign.Start else TextAlign.Center
                val words: @Composable () -> Unit = {
                    AnimatedContent(title.substringBefore(" ·"), transitionSpec = { fadeIn(tween(200)) togetherWith fadeOut(tween(120)) }, label = "title") {
                        Text(title.takeIf { t -> t.startsWith(it) } ?: it, fontWeight = FontWeight.Bold, fontSize = 22.sp, lineHeight = 28.sp, textAlign = align)
                    }
                    Text(body, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 14.sp, lineHeight = 20.sp, textAlign = align)
                    if (transfer == null && !done && !connecting) {
                        // Status chips like the style guide: a small icon, white when all is well, amber when something needs doing.
                        // They wrap to a new line rather than squeeze, and each label stays on one line.
                        val showSetup = setup.needsAttention
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp, if (beside) Alignment.Start else Alignment.CenterHorizontally),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            if (windowLeft > 0L) FsChip("Open to anyone · ${countdownText(windowLeft)}", chipIconFor(windowOpen = true, choice = receiveChoice)) {
                                panel = if (panel == ReceivePanel.Open) ReceivePanel.None else ReceivePanel.Open
                            } else FsChip(if (receiveChoice == ReceiveChoice.Always) "Open to anyone · always" else "Only your devices", chipIconFor(windowOpen = false, choice = receiveChoice)) {
                                panel = if (panel == ReceivePanel.Pick) ReceivePanel.None else ReceivePanel.Pick
                            }
                            if (showSetup) FsChip("${setup.missing} ${if (setup.missing == 1) "setting" else "settings"} left", ChipIcon.Warning, tint = ChipAmber) {
                                panel = if (panel == ReceivePanel.Setup) ReceivePanel.None else ReceivePanel.Setup
                            }
                        }
                    }
                }
                if (beside) {
                    Row(Modifier.fillMaxWidth().padding(20.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                        DeviceAvatar(Glyphs.Phone, 72, transfer?.fraction, connecting, done)
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(10.dp)) { words() }
                    }
                } else {
                    Column(Modifier.fillMaxWidth().padding(if (layout.short) 18.dp else 24.dp), horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(14.dp)) {
                        DeviceAvatar(Glyphs.Phone, if (layout.short) 72 else 104, transfer?.fraction, connecting, done)
                        words()
                    }
                }
            }
            DetailsCard(transfer, state.viaDirectLink)
            // A contact that just arrived: its card, with Save contact.
            if (done) state.receivedContact?.let { ReceivedContactCard(it, controller::dismissReceivedContact) }
            // What a chip in the hero card opens, right under it.
            AnimatedVisibility(panel == ReceivePanel.Setup && setup.needsAttention) { SetupPanel(setup) { panel = ReceivePanel.None } }
            AnimatedVisibility(panel == ReceivePanel.Pick && windowLeft == 0L) { WindowPickPanel(receiveChoice, controller) { panel = ReceivePanel.None } }
            AnimatedVisibility(panel == ReceivePanel.Open && windowLeft > 0L) { WindowOpenPanel(windowLeft, windowTotal, controller) { panel = ReceivePanel.None } }
            if (!done && transfer == null && !connecting && state.incomingOffer == null) QuietButton("Show my code", controller::showMyCode)
            if (!done && transfer == null && !connecting) RecentlyReceived(state, onSeeAll)
        }
        ErrorLine(state.error.takeIf { state.activeDeviceId == null })
        Spacer(Modifier.weight(1f))
        when {
            done -> {
                val inGallery = com.fastshare.android.model.SaveFolder.allInGallery(state.incomingFiles)
                MainButton(if (inGallery) "Open in Gallery" else "View downloads") { openReceivedPlace(context, inGallery) }
                QuietButton("Done", controller::dismissDone)
            }
            transfer != null || connecting -> QuietButton("Cancel", controller::stopTransfer)
        }
    }
}

@Composable
private fun ScannerScreen(onOffer: (TurboOffer) -> Unit, onClose: () -> Unit) {
    BackHandler(onBack = onClose)
    Box(Modifier.fillMaxSize().background(Color.Black)) {
        TurboScanner(Modifier.fillMaxSize(), onOffer)
        // The aiming frame sits in the camera area beside or above the sheet, never on it: the reader looks at the
        // whole picture, so the frame only shows where to point, and it shrinks to whatever room there is.
        androidx.compose.foundation.layout.BoxWithConstraints(Modifier.fillMaxSize()) {
            if (maxWidth > maxHeight && maxWidth >= 480.dp) {
                // Sideways: the camera on the start side, the instructions in a solid panel on the end side.
                Row(Modifier.fillMaxSize()) {
                    AimingArea(Modifier.weight(1f).fillMaxHeight().statusBarsPadding().navigationBarsPadding())
                    ScannerSheet(onClose, Modifier.widthIn(max = 400.dp).fillMaxWidth(0.48f).fillMaxHeight(), sideways = true)
                }
            } else {
                Column(Modifier.fillMaxSize()) {
                    AimingArea(Modifier.weight(1f).fillMaxWidth().statusBarsPadding())
                    ScannerSheet(onClose, Modifier.fillMaxWidth().heightIn(max = 520.dp), sideways = false)
                }
            }
        }
    }
}

@Composable
private fun AimingArea(modifier: Modifier) {
    androidx.compose.foundation.layout.BoxWithConstraints(modifier.padding(16.dp), contentAlignment = Alignment.Center) {
        val side = minOf(248.dp, maxWidth, maxHeight)
        if (side >= 48.dp) ViewfinderCorners(Modifier.size(side))
    }
}

@Composable
private fun ViewfinderCorners(modifier: Modifier) {
        Canvas(modifier) {
            val l = 44.dp.toPx()
            val r = 20.dp.toPx()
            val s = this.size.width
            val corners = Path().apply {
                moveTo(0f, l); lineTo(0f, r); quadraticTo(0f, 0f, r, 0f); lineTo(l, 0f)
                moveTo(s - l, 0f); lineTo(s - r, 0f); quadraticTo(s, 0f, s, r); lineTo(s, l)
                moveTo(s, s - l); lineTo(s, s - r); quadraticTo(s, s, s - r, s); lineTo(s - l, s)
                moveTo(l, s); lineTo(r, s); quadraticTo(0f, s, 0f, s - r); lineTo(0f, s - l)
            }
            drawPath(corners, Color.White, style = Stroke(width = 4.dp.toPx(), cap = StrokeCap.Round))
        }
}

@Composable
private fun ScannerSheet(onClose: () -> Unit, modifier: Modifier, sideways: Boolean) {
        val shape = if (sideways) RoundedCornerShape(topStart = 28.dp, bottomStart = 28.dp) else RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)
        // Solid, so the camera picture never shows through the text (the theme's colour is see-through).
        Column(
            modifier.clip(shape).background(Color.Black).background(MaterialTheme.colorScheme.surfaceContainerLowest)
                .verticalScroll(rememberScrollState())
                .then(if (sideways) Modifier.statusBarsPadding() else Modifier).navigationBarsPadding().padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Text("Scan a FastShare code", fontWeight = FontWeight.Bold, fontSize = 20.sp)
            Text("For a PC or phone that doesn't appear nearby, such as when you're not on the same Wi-Fi.", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 14.sp)
            Text("On the PC, open FastShare, go to Settings, and under \"Direct link with a code\" choose Send with a code or Receive with a code. " +
                "On another phone, open FastShare, go to Receive and tap Show my code. Then point this camera at the code.",
                fontSize = 14.sp, lineHeight = 20.sp)
            QuietButton("Cancel", onClose)
        }
}

private fun timeLeft(transfer: TransferProgress): String? {
    if (transfer.bytesPerSecond <= 0) return null
    val seconds = (transfer.totalBytes - transfer.completedBytes).coerceAtLeast(0) / transfer.bytesPerSecond
    return if (seconds >= 60) "${seconds / 60} min ${seconds % 60} s" else "$seconds s"
}

private fun formatBytes(bytes: Long): String = com.fastshare.android.model.Sizes.format(bytes)

/** Where the received files went: the gallery app when every one of them is a photo or video there, else Downloads. */
internal fun openReceivedPlace(context: android.content.Context, inGallery: Boolean) {
    if (inGallery) {
        val gallery = Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_GALLERY).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (runCatching { context.startActivity(gallery) }.isSuccess) return
    }
    runCatching { context.startActivity(Intent(DownloadManager.ACTION_VIEW_DOWNLOADS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
}
