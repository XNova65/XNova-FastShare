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
import com.fastshare.android.glass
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
    AnimatedVisibility(listening && state.tapHolding, enter = fadeIn() + expandVertically(), exit = fadeOut() + shrinkVertically()) {
        HoldSteady()
    }
}

/** Two phones touching: pulsing rings while the other phone is read. */
@Composable
private fun HoldSteady() {
    val context = LocalContext.current
    val still = remember { ReceiveFx.reduceMotion(context) }
    val pulse by rememberInfiniteTransition(label = "tap").animateFloat(
        0f, 1f, infiniteRepeatable(tween(1_200, easing = LinearEasing), RepeatMode.Restart), label = "rings",
    )
    Box(Modifier.fillMaxWidth().glass(RoundedCornerShape(24.dp)).padding(vertical = 20.dp), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Canvas(Modifier.size(96.dp)) {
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
            Spacer(Modifier.height(10.dp))
            Text("Hold steady…", fontWeight = FontWeight.SemiBold, fontSize = 16.sp, color = Color.White)
        }
    }
}
