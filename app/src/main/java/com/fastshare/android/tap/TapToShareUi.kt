package com.fastshare.android.tap

import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.nfc.NfcAdapter
import android.provider.Settings
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import com.fastshare.android.LocalScreenLayout
import com.fastshare.android.model.ScreenLayout
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.TextButton
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextAlign
import com.fastshare.android.FsShape
import com.fastshare.android.glass
import com.fastshare.android.FileIcon
import com.fastshare.android.model.SelectedFile
import android.graphics.Bitmap
import android.os.Build
import android.util.Size
import androidx.compose.foundation.Image
import androidx.compose.runtime.produceState
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import kotlinx.coroutines.Dispatchers
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import kotlinx.coroutines.withContext
import com.fastshare.android.model.UiState
import com.fastshare.android.receive.ReceiveFx

/**
 * Tap to Share on the Send tab (design 26 · 10). While files are chosen and nothing is moving, holding this phone to another phone
 * running FastShare sends them there. Hidden on phones without NFC; with NFC off, a small hint says how to turn it on.
 */
@Composable
fun TapToShare(state: UiState) {
    val context = LocalContext.current
    var availability by remember { mutableStateOf(TapReader.availability(context)) }
    if (availability == TapAvailability.NONE) return
    val ready = state.selectedFiles.isNotEmpty() && !state.busy && state.doneTitle == null
    val listening = ready && availability == TapAvailability.READY
    val activity = context as? Activity
    val lifecycle = LocalLifecycleOwner.current.lifecycle

    // NFC can be turned on or off from Quick Settings without leaving the app.
    DisposableEffect(context) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(c: Context, intent: Intent) { availability = TapReader.availability(c) }
        }
        val filter = IntentFilter(NfcAdapter.ACTION_ADAPTER_STATE_CHANGED)
        androidx.core.content.ContextCompat.registerReceiver(context, receiver, filter, androidx.core.content.ContextCompat.RECEIVER_NOT_EXPORTED)
        onDispose { runCatching { context.unregisterReceiver(receiver) } }
    }
    // Reader mode only while the Send tab is in front with files to send; Android drops it when the screen leaves anyway.
    DisposableEffect(listening, activity, lifecycle) {
        if (!listening || activity == null) return@DisposableEffect onDispose {}
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> TapReader.start(activity)
                Lifecycle.Event.ON_PAUSE -> TapReader.stop(activity)
                else -> Unit
            }
        }
        lifecycle.addObserver(observer)
        onDispose {
            lifecycle.removeObserver(observer)
            TapReader.stop(activity)
        }
    }

    AnimatedVisibility(ready && availability == TapAvailability.OFF, enter = fadeIn() + expandVertically(), exit = fadeOut() + shrinkVertically()) {
        Text(
            "Turn on NFC to tap phones together",
            color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 13.sp,
            modifier = Modifier.fillMaxWidth()
                .clickable { runCatching { context.startActivity(Intent(Settings.ACTION_NFC_SETTINGS)) } }
                .padding(horizontal = 4.dp, vertical = 6.dp),
        )
    }
    // While this phone listens it can't be read itself, so the other phone must not have files chosen too.
    // Once "Send to <name>?" is up, the panel names the touched phone instead of asking to hold steady.
    val panel = TapConfirmText.holdPanel(state.tapHolding, state.tapConfirm?.displayName, questionHidden = state.incomingOffer != null)
    var lastPanel by remember { mutableStateOf(panel) }
    if (panel != null) lastPanel = panel
    AnimatedVisibility(listening && panel == null, enter = fadeIn() + expandVertically(), exit = fadeOut() + shrinkVertically()) {
        Text(
            "Or hold it to another phone to send. That phone shouldn't have files chosen.",
            color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 13.sp, lineHeight = 18.sp,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 2.dp),
        )
    }
    AnimatedVisibility(listening && panel != null, enter = fadeIn() + expandVertically(), exit = fadeOut() + shrinkVertically()) {
        val (title, line) = lastPanel ?: return@AnimatedVisibility
        HoldSteady(title, line)
    }
}

/**
 * Tap to Share with a phone that isn't paired: anything can answer a touch, so the person sees who it is before any file goes.
 * Same glass sheet as the rest of the app; paired phones never see it.
 */
@Composable
fun TapConfirmSheet(state: UiState, onAnswer: (Boolean) -> Unit) {
    // Never under an incoming Accept sheet: the controller closes it then, and it is hidden in the meantime.
    val target = state.tapConfirm?.takeIf { state.incomingOffer == null }
    var shown by remember { mutableStateOf(target) }
    if (target != null) shown = target
    if (target != null) BackHandler { onAnswer(false) }
    AnimatedVisibility(target != null, enter = fadeIn(tween(200)), exit = fadeOut(tween(200))) {
        // Dims everything but the hold panel, which keeps saying which phone was touched.
        var origin by remember { mutableStateOf(Offset.Zero) }
        Box(Modifier.fillMaxSize().onGloballyPositioned { origin = it.positionInRoot() }.drawBehind {
            val hole = HoldPanelSpot.bounds
            if (hole == null) drawRect(Color.Black.copy(alpha = 0.42f))
            else {
                val corner = HoldPanelSpot.CORNER_DP.dp.toPx()
                val cut = Path().apply { addRoundRect(RoundRect(hole.translate(-origin), CornerRadius(corner))) }
                clipPath(cut, ClipOp.Difference) { drawRect(Color.Black.copy(alpha = 0.42f)) }
            }
        }.clickable(remember { MutableInteractionSource() }, null) { onAnswer(false) })
    }
    Box(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing), contentAlignment = Alignment.BottomCenter) {
        AnimatedVisibility(
            target != null,
            enter = slideInVertically(spring(dampingRatio = 0.86f, stiffness = Spring.StiffnessLow)) { it } + fadeIn(tween(120)),
            exit = slideOutVertically(tween(220)) { it } + fadeOut(tween(180)),
        ) {
            val receiver = shown ?: return@AnimatedVisibility
            val files = state.selectedFiles
            val layout = LocalScreenLayout.current
            // Same rules as the Accept sheet: at most 480 dp wide; in a short window or with large text the preview, the title and
            // the buttons are smaller and the words scroll above them; sideways the words and the buttons sit side by side.
            val tight = layout.short || layout.stackButtons
            val sideBySide = tight && layout.heroBeside
            val align = if (sideBySide) TextAlign.Start else TextAlign.Center
            // Design 27: a preview of what goes, who it goes to, what it is, and that nothing has gone yet.
            val words: @Composable (Modifier) -> Unit = { m ->
                Column(m.verticalScroll(rememberScrollState()), horizontalAlignment = if (sideBySide) Alignment.Start else Alignment.CenterHorizontally) {
                    if (!tight) Spacer(Modifier.height(22.dp))
                    files.firstOrNull()?.let { first ->
                        TapPreview(first, if (tight) 52.dp else 80.dp)
                        Spacer(Modifier.height(if (tight) 8.dp else 14.dp))
                    }
                    Text(TapConfirmText.title(receiver.displayName), fontWeight = FontWeight.SemiBold, fontSize = if (tight) 18.sp else 22.sp,
                        lineHeight = if (tight) 23.sp else 28.sp, textAlign = align)
                    Spacer(Modifier.height(6.dp))
                    Text(TapConfirmText.subtitle(files.map { it.mimeType }, files.sumOf { it.size }),
                        color = Color.White.copy(alpha = 0.82f), fontSize = 13.sp, textAlign = align)
                    Spacer(Modifier.height(2.dp))
                    Text(TapConfirmText.QUIET, color = Color.White.copy(alpha = 0.6f), fontSize = 12.sp, textAlign = align)
                }
            }
            val height = if (tight) 46.dp else 54.dp
            val cancel: @Composable (Modifier) -> Unit = { m ->
                TextButton(onClick = { onAnswer(false) }, modifier = m.heightIn(min = height).glass(FsShape.Round), shape = FsShape.Round) {
                    Text("Cancel", fontWeight = FontWeight.SemiBold, fontSize = 16.sp, color = Color.White, maxLines = 1, softWrap = false)
                }
            }
            val send: @Composable (Modifier) -> Unit = { m ->
                Button(onClick = { onAnswer(true) }, modifier = m.heightIn(min = height), shape = FsShape.Round,
                    colors = ButtonDefaults.buttonColors(containerColor = Color.White, contentColor = Color(0xFF101318))) {
                    Text("Send", fontWeight = FontWeight.SemiBold, fontSize = 16.sp, maxLines = 1, softWrap = false)
                }
            }
            val sheet = Modifier.widthIn(max = ScreenLayout.SHEET_MAX_DP.dp).fillMaxWidth().padding(if (tight) 8.dp else 12.dp)
                .glass(RoundedCornerShape(if (tight) 26.dp else 34.dp), strength = 1.6f).padding(horizontal = if (tight) 14.dp else 20.dp)
            if (sideBySide) Row(sheet.padding(vertical = 10.dp), horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
                words(Modifier.weight(1f))
                Column(Modifier.width(150.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    send(Modifier.fillMaxWidth())
                    cancel(Modifier.fillMaxWidth())
                }
            } else Column(sheet.padding(vertical = if (tight) 8.dp else 0.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                words(Modifier.weight(1f, fill = false))
                Spacer(Modifier.height(if (tight) 10.dp else 18.dp))
                // Stacked as designed, Send on top; sideways they sit beside the words instead (above).
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    send(Modifier.fillMaxWidth())
                    cancel(Modifier.fillMaxWidth())
                }
                Spacer(Modifier.height(if (tight) 0.dp else 18.dp))
            }
        }
    }
}

/**
 * The first chosen file's thumbnail; call off the main thread. A video chosen without location is pictured from its
 * original, never through its one-way pipe (which gives no picture).
 */
internal fun tapThumbnail(context: android.content.Context, file: SelectedFile): Bitmap? =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        runCatching { context.contentResolver.loadThumbnail(com.fastshare.android.transfer.NoLocationVideos.previewUri(file.uri), Size(240, 240), null) }.getOrNull()
    } else null

/** The first chosen file's real preview, or its type icon when it has none. */
@Composable
internal fun TapPreview(file: SelectedFile, side: Dp) {
    val context = LocalContext.current
    val bitmap by produceState<Bitmap?>(null, file.uri) {
        value = withContext(Dispatchers.IO) { tapThumbnail(context, file) }
    }
    val shape = RoundedCornerShape(side * 0.22f)
    val picture = bitmap
    if (picture != null) {
        val video = com.fastshare.android.receive.FileKind.of(file.name, file.mimeType) == com.fastshare.android.receive.FileKind.VIDEO
        com.fastshare.android.FilePicture(picture.asImageBitmap(), video = video,
            radius = side * 0.22f, modifier = Modifier.size(side), badge = com.fastshare.android.playBadgeSize(side), background = Color.White.copy(alpha = 0.10f))
    } else Box(Modifier.size(side).clip(shape).background(Color.White.copy(alpha = 0.10f)), contentAlignment = Alignment.Center) {
        FileIcon(file.name, folder = false, modifier = Modifier.size(side * 0.6f))
    }
}

/** Where the hold panel is on screen, so the dimming behind "Send to <name>?" leaves it bright (design 27). */
internal object HoldPanelSpot {
    const val CORNER_DP = 24
    var bounds by mutableStateOf<Rect?>(null)
}

/** Two phones touching: pulsing rings while the other phone is read, then its name over "Phones touched" while it is asked about. */
@Composable
internal fun HoldSteady(title: String = TapConfirmText.HOLD_STEADY, line: String? = null) {
    val context = LocalContext.current
    val still = remember { ReceiveFx.reduceMotion(context) }
    val pulse by rememberInfiniteTransition(label = "tap").animateFloat(
        0f, 1f, infiniteRepeatable(tween(1_200, easing = LinearEasing), RepeatMode.Restart), label = "rings",
    )
    // A short window keeps the panel low: smaller rings, with the words beside them when there is width for both.
    val layout = LocalScreenLayout.current
    val short = layout.short
    val beside = short && !layout.narrow
    DisposableEffect(Unit) { onDispose { HoldPanelSpot.bounds = null } }
    Box(
        Modifier.fillMaxWidth().onGloballyPositioned { HoldPanelSpot.bounds = it.boundsInRoot() }
            .glass(RoundedCornerShape(HoldPanelSpot.CORNER_DP.dp)).padding(vertical = if (short) 10.dp else 20.dp, horizontal = 16.dp),
        contentAlignment = Alignment.Center,
    ) {
        val rings: @Composable () -> Unit = {
            Canvas(Modifier.size(if (short) 56.dp else 96.dp)) {
                val maxRadius = size.minDimension / 2
                repeat(3) { ring ->
                    val phase = if (still) ring / 3f else (pulse + ring / 3f) % 1f
                    drawCircle(
                        Color.White.copy(alpha = (1f - phase) * 0.7f), radius = maxRadius * (0.3f + 0.7f * phase),
                        style = Stroke(width = 2.dp.toPx()),
                    )
                }
                drawCircle(Color.White, radius = maxRadius * 0.16f)
            }
        }
        // Beside the rings the words line up on their left edge; under them they are centred.
        val align = if (beside) TextAlign.Start else TextAlign.Center
        val words: @Composable (Modifier) -> Unit = { m ->
            Column(m, horizontalAlignment = if (beside) Alignment.Start else Alignment.CenterHorizontally) {
                Text(title, fontWeight = FontWeight.SemiBold, fontSize = 16.sp, color = Color.White, textAlign = align,
                    maxLines = 2, overflow = TextOverflow.Ellipsis)
                if (line != null) Text(line, fontSize = 13.sp, color = Color.White.copy(alpha = 0.72f), textAlign = align)
            }
        }
        if (beside) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            rings()
            words(Modifier.weight(1f, fill = false))
        } else Column(horizontalAlignment = Alignment.CenterHorizontally) {
            rings()
            Spacer(Modifier.height(if (short) 6.dp else 10.dp))
            words(Modifier)
        }
    }
}
