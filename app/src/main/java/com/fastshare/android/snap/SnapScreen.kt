package com.fastshare.android.snap

import com.fastshare.android.FsShape
import android.Manifest
import android.content.pm.PackageManager
import android.media.AudioManager
import android.media.ToneGenerator
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.camera.view.PreviewView
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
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
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.fastshare.android.AppLog
import kotlinx.coroutines.delay

enum class SnapMode { Send, Catch }

private enum class Phase { Asking, Starting, Watching, Verifying, Done, Unavailable, Refused }

private val Ink = Color(0xFFF4F5F8)
private val Mute = Color(0xFFB8BDC8)
private val Violet = Color(0xFFB79BFF)
private val Ok = Color(0xFF45D38A)

/**
 * The Double Snap screen, for sending ("Snap twice to send") or catching ("Your turn. Snap twice to catch.").
 * The camera and microphone run only while this screen is open and stop the instant the double snap is
 * recognised, the user leaves, or the app goes to the background. A button to do it without snapping is always there.
 */
@Composable
fun SnapScreen(
    mode: SnapMode,
    peer: String,
    fileLine: String,
    preview: @Composable () -> Unit,
    onSuccess: () -> Unit,
    onWithoutSnap: () -> Unit,
    onCancel: () -> Unit,
) {
    val context = LocalContext.current
    val owner = LocalLifecycleOwner.current
    val prefs = remember { SnapSettings.load(context) }
    var phase by remember { mutableStateOf(Phase.Asking) }
    var handVisible by remember { mutableStateOf(false) }
    var lowLight by remember { mutableStateOf(false) }
    var snaps by remember { mutableStateOf(0) }
    var hint by remember { mutableStateOf<String?>(null) }
    val previewView = remember { PreviewView(context).apply { scaleType = PreviewView.ScaleType.FILL_CENTER } }
    val detector = remember { DoubleSnapDetector(DoubleSnapDetector.Tuning.forSensitivity(prefs.sensitivity)) }
    val tones = remember { if (prefs.sounds) runCatching { ToneGenerator(AudioManager.STREAM_MUSIC, 45) }.getOrNull() else null }
    var watcher by remember { mutableStateOf<HandWatcher?>(null) }
    var listener by remember { mutableStateOf<ClickListener?>(null) }

    fun stopSensors() {
        if (listener != null || watcher != null) AppLog.i("Double Snap: camera and microphone off")
        listener?.stop(); listener = null
        watcher?.stop(); watcher = null
    }

    fun finish() {
        phase = Phase.Done
        tones?.startTone(ToneGenerator.TONE_PROP_ACK, 120)
        AppLog.i("Double Snap: ${if (mode == SnapMode.Send) "send" else "catch"} confirmed")
    }

    fun recognised() {
        // Camera and microphone off first, before anything else happens.
        stopSensors()
        if (!prefs.ownerCheck) { finish(); return }
        phase = Phase.Verifying
        val activity = context as? FragmentActivity
        val strength = BiometricManager.Authenticators.BIOMETRIC_WEAK or BiometricManager.Authenticators.DEVICE_CREDENTIAL
        if (activity == null || BiometricManager.from(context).canAuthenticate(strength) != BiometricManager.BIOMETRIC_SUCCESS) {
            hint = "This phone has no screen lock to confirm it's you. Use the button below."
            phase = Phase.Refused
            return
        }
        BiometricPrompt(activity, ContextCompat.getMainExecutor(context), object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) = finish()
            override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                hint = "Couldn't confirm it's you. Snap again or use the button below."
                phase = Phase.Refused
            }
        }).authenticate(BiometricPrompt.PromptInfo.Builder()
            .setTitle(if (mode == SnapMode.Send) "Confirm it's you to send" else "Confirm it's you to catch")
            .setAllowedAuthenticators(strength).build())
    }

    fun startSensors() {
        phase = Phase.Starting
        detector.reset()
        snaps = 0
        hint = null
        var frames = 0; var withHand = 0; var pinched = 0; var since = android.os.SystemClock.uptimeMillis()
        val hand = HandWatcher(context) { frame ->
            ContextCompat.getMainExecutor(context).execute {
                // Diagnostics for tuning: how many frames a second, and how many find the hand and the snap pose.
                frames++; if (frame.visible) withHand++; if ((frame.pinch ?: 9f) < detector.pinchRatio) pinched++
                val now = android.os.SystemClock.uptimeMillis()
                if (now - since >= 2_000) {
                    AppLog.i("Double Snap: ${frames * 1000 / (now - since)} frames/s, hand in ${withHand * 100 / frames.coerceAtLeast(1)}%, snap pose in $pinched frames, light ${"%.2f".format(frame.brightness)}")
                    frames = 0; withHand = 0; pinched = 0; since = now
                }
                handVisible = frame.visible
                lowLight = frame.brightness < 0.16f
                detector.onHand(frame.time, frame.visible, frame.pinch)
            }
        }
        watcher = hand
        hand.start(owner, previewView.surfaceProvider) { ok ->
            if (!ok) { stopSensors(); phase = Phase.Unavailable; return@start }
            val mic = ClickListener(prefs.sensitivity) { time ->
                ContextCompat.getMainExecutor(context).execute {
                    if (phase != Phase.Watching) return@execute
                    val event = detector.onClick(time)
                    AppLog.i("Double Snap: click heard -> ${event ?: "ignored"} (hand ${if (handVisible) "in view" else "not seen"})")
                    when (event) {
                        DoubleSnapDetector.Event.FirstSnap -> { snaps = 1; hint = null; tones?.startTone(ToneGenerator.TONE_PROP_BEEP, 40) }
                        DoubleSnapDetector.Event.DoubleSnap -> { snaps = 2; recognised() }
                        is DoubleSnapDetector.Event.NotASnap -> hint = if (event.reason == DoubleSnapDetector.Reason.NoHand)
                            "Heard a sound, but no hand. Keep your hand in view." else "That didn't look like a snap. Snap with your thumb and middle finger."
                        else -> Unit
                    }
                }
            }
            listener = mic
            if (!mic.start()) { stopSensors(); hint = "The microphone is busy or unavailable."; phase = Phase.Unavailable; return@start }
            phase = Phase.Watching
            AppLog.i("Double Snap: camera and microphone on (${mode.name.lowercase()})")
        }
    }

    val permissions = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { granted ->
        if (granted.values.all { it }) startSensors() else { hint = "Double Snap needs the camera and microphone while this screen is open."; phase = Phase.Refused }
    }

    LaunchedEffect(Unit) {
        val needed = listOf(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO)
            .filter { ContextCompat.checkSelfPermission(context, it) != PackageManager.PERMISSION_GRANTED }
        if (needed.isEmpty()) startSensors() else permissions.launch(needed.toTypedArray())
    }
    // A lone first snap expires; a long wait gets a gentle hint. The screen never waits forever with the camera on.
    LaunchedEffect(phase) {
        var waited = 0
        while (phase == Phase.Watching) {
            delay(200)
            waited += 200
            if (detector.tick(android.os.SystemClock.uptimeMillis()) == DoubleSnapDetector.Event.OnlyOneSnap) {
                snaps = 0; hint = "That was one snap. Snap twice, a little quicker."
            }
            if (waited == 20_000) hint = "Didn't catch two snaps. Try again, or use the button below."
            if (waited >= 60_000) { stopSensors(); hint = "The camera turned off after a minute. Tap Try again, or use the button."; phase = Phase.Refused }
        }
    }
    LaunchedEffect(phase) {
        if (phase == Phase.Done) { delay(800); onSuccess() }
    }
    // Leaving the screen, or the app going to the background, turns the camera and microphone off.
    DisposableEffect(owner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP && phase == Phase.Watching) { stopSensors(); phase = Phase.Refused; hint = "Paused. Tap Try again." }
        }
        owner.lifecycle.addObserver(observer)
        onDispose { owner.lifecycle.removeObserver(observer); stopSensors(); tones?.release() }
    }
    BackHandler { stopSensors(); onCancel() }

    Box(Modifier.fillMaxSize().background(Color(0xF20D0E13)).clickable(enabled = false) {}) {
        Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().padding(horizontal = 24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Spacer(Modifier.height(14.dp))
            // Always visible while the camera runs.
            val cameraOn = phase == Phase.Starting || phase == Phase.Watching
            Row(Modifier.clip(CircleShape).background(Color.White.copy(alpha = 0.08f)).border(1.dp, Color.White.copy(alpha = 0.12f), CircleShape).padding(horizontal = 14.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Canvas(Modifier.size(15.dp, 12.dp)) {
                    val c = if (cameraOn) Color(0xFFFF7A6B) else Mute
                    drawRoundRect(c, Offset(0f, size.height * 0.2f), androidx.compose.ui.geometry.Size(size.width * 0.72f, size.height * 0.8f),
                        androidx.compose.ui.geometry.CornerRadius(3.dp.toPx()), style = Stroke(1.6.dp.toPx()))
                    drawLine(c, Offset(size.width * 0.72f, size.height * 0.5f), Offset(size.width, size.height * 0.3f), 1.6.dp.toPx(), StrokeCap.Round)
                    drawLine(c, Offset(size.width * 0.72f, size.height * 0.6f), Offset(size.width, size.height * 0.85f), 1.6.dp.toPx(), StrokeCap.Round)
                }
                Text(if (cameraOn) "Camera on · nothing is recorded" else "Camera off", color = Ink, fontSize = 12.sp, fontWeight = FontWeight.Medium,
                    modifier = Modifier.padding(start = 8.dp))
            }
            Spacer(Modifier.height(18.dp))
            // The live view, so the user can see their hand is in frame.
            val ring by animateColorAsState(when { phase == Phase.Done -> Ok; handVisible && cameraOn -> Violet; else -> Color.White.copy(alpha = 0.15f) }, tween(250), label = "ring")
            Box(Modifier.size(240.dp, 300.dp).clip(RoundedCornerShape(28.dp)).background(Color(0xFF15161C)).border(2.dp, ring, RoundedCornerShape(28.dp)),
                contentAlignment = Alignment.Center) {
                if (cameraOn) AndroidView({ previewView }, Modifier.fillMaxSize())
                else Box(Modifier.size(150.dp), contentAlignment = Alignment.Center) { preview() }
            }
            Spacer(Modifier.height(22.dp))
            Text(
                when {
                    phase == Phase.Done && mode == SnapMode.Send -> "Snap. Snap. Sending..."
                    phase == Phase.Done -> "Catch successful!"
                    phase == Phase.Verifying -> "Confirm it's you"
                    mode == SnapMode.Catch -> "Your turn. Snap twice to catch."
                    else -> "Snap twice to send"
                },
                color = Ink, fontSize = 24.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center,
            )
            Text(fileLine, color = Mute, fontSize = 14.sp, textAlign = TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 6.dp))
            Spacer(Modifier.height(18.dp))
            // "Snap." "Snap." light up one by one as each snap is recognised.
            Row(horizontalArrangement = Arrangement.spacedBy(18.dp)) {
                repeat(2) { i ->
                    val lit = snaps > i || phase == Phase.Done
                    val pop by animateFloatAsState(if (lit) 1.12f else 1f, spring(dampingRatio = 0.45f), label = "pop$i")
                    Text("Snap.", color = if (lit) Ink else Color.White.copy(alpha = 0.28f), fontSize = 22.sp, fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.scale(if (prefs.visuals) pop else 1f))
                }
            }
            Spacer(Modifier.height(12.dp))
            Text(
                hint ?: when (phase) {
                    Phase.Asking, Phase.Starting -> "Starting the camera…"
                    Phase.Watching -> when {
                        lowLight -> "It's a bit dark. More light helps."
                        !handVisible -> "Show your hand to the camera."
                        snaps == 1 -> "One more."
                        else -> "Hand found. Snap twice."
                    }
                    Phase.Unavailable -> "The camera isn't available right now."
                    Phase.Verifying -> "Use your fingerprint, face or PIN."
                    else -> ""
                },
                color = Mute, fontSize = 13.sp, textAlign = TextAlign.Center,
            )
            Spacer(Modifier.weight(1f))
            if (phase != Phase.Done) {
                if (phase == Phase.Refused || phase == Phase.Unavailable) {
                    SnapButton("Try again", primary = false) { startSensors() }
                    Spacer(Modifier.height(10.dp))
                }
                SnapButton(if (mode == SnapMode.Send) "Send without snapping" else "Accept without snapping", primary = true) { stopSensors(); onWithoutSnap() }
                Spacer(Modifier.height(10.dp))
                SnapButton("Cancel", primary = false) { stopSensors(); onCancel() }
            }
            Spacer(Modifier.height(14.dp))
        }
    }
}

@Composable
private fun SnapButton(label: String, primary: Boolean, onClick: () -> Unit) {
    Box(Modifier.fillMaxWidth().height(52.dp).clip(FsShape.Round)
        .background(if (primary) Ink else Color.White.copy(alpha = 0.10f))
        .then(if (primary) Modifier else Modifier.border(1.dp, Color.White.copy(alpha = 0.14f), FsShape.Round))
        .clickable(onClick = onClick), contentAlignment = Alignment.Center) {
        Text(label, color = if (primary) Color(0xFF14151A) else Ink, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
    }
}
