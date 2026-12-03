package com.fastshare.android

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.fastshare.android.qr.BitMatrix
import kotlinx.coroutines.delay

/**
 * The Receive tab's "Show my code" card (mockup 26 · 8): a code another phone scans to send here, with no pairing and no
 * shared Wi-Fi. The QR is the only place the link's password appears.
 */
@Composable
fun MyCodeCard(code: TransferController.MyCode, onScanInstead: () -> Unit, onClose: () -> Unit, onShowAgain: () -> Unit) {
    val layout = LocalScreenLayout.current
    if (code is TransferController.MyCode.Ready) GuardWhileShown()
    Column(
        Modifier.fillMaxWidth().fsPanel().padding(if (layout.short) 16.dp else 20.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Text("Scan to send to me", fontWeight = FontWeight.Bold, fontSize = 18.sp)
        if (code is TransferController.MyCode.Unavailable) {
            Text(code.message, color = FsSoftText, fontSize = 14.sp, lineHeight = 20.sp, textAlign = TextAlign.Center)
        } else if (code is TransferController.MyCode.Expired) {
            // Nobody scanned it for a while, so it was taken down (the screen may sleep again). One tap brings a new one.
            Text("Nobody scanned it, so it was taken down.", color = FsSoftText, fontSize = 14.sp, lineHeight = 20.sp, textAlign = TextAlign.Center)
            FsChip("Code expired · Show again", ChipIcon.Timer, onClick = onShowAgain)
        } else {
            Box(
                Modifier.size(if (layout.short) 168.dp else 200.dp).clip(RoundedCornerShape(20.dp)).background(Color.White).padding(12.dp),
                contentAlignment = Alignment.Center,
            ) {
                when (code) {
                    is TransferController.MyCode.Ready -> QrImage(code.modules, Modifier.fillMaxSize())
                    else -> CircularProgressIndicator(color = Color(0xFF101318), strokeWidth = 3.dp, modifier = Modifier.size(36.dp))
                }
            }
            Text(
                "Any phone with FastShare can scan this — no pairing, no shared Wi-Fi needed.",
                color = FsSoftText, fontSize = 14.sp, lineHeight = 20.sp, textAlign = TextAlign.Center,
            )
            if (code is TransferController.MyCode.Ready) {
                var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
                LaunchedEffect(code) {
                    while (true) { now = System.currentTimeMillis(); delay(1_000) }
                }
                val left = com.fastshare.android.turbo.PhoneCode.remainingMillis(code.expiresAtMillis, now)
                FsChip("New code in ${countdownText(left)}", ChipIcon.Timer,
                    Modifier.semantics { contentDescription = "New code in ${left / 60_000} minutes ${left / 1_000 % 60} seconds" })
            } else FsChip("Making your code…", ChipIcon.Timer)
        }
        // Paired buttons stack on narrow windows or with large text, like the app's other cards.
        if (layout.stackButtons) {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinePill("Scan a code instead", onScanInstead, Modifier.fillMaxWidth())
                OutlinePill("Close", onClose, Modifier.fillMaxWidth())
            }
        } else Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            OutlinePill("Scan a code instead", onScanInstead, Modifier.weight(1f))
            OutlinePill("Close", onClose, Modifier.weight(0.6f))
        }
    }
}

/**
 * While a code is on screen the screen stays on, so the code lasts its five minutes and not the screen timeout. The
 * window is also kept out of screenshots and the Recents picture, since the QR carries the link's password.
 */
@Composable
private fun GuardWhileShown() {
    val view = LocalView.current
    DisposableEffect(view) {
        val window = (view.context as? android.app.Activity)?.window
        view.keepScreenOn = true
        window?.addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE)
        onDispose {
            view.keepScreenOn = false
            window?.clearFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE)
        }
    }
}

@Composable
private fun OutlinePill(label: String, onClick: () -> Unit, modifier: Modifier) {
    TextButton(
        onClick = onClick, colors = ButtonDefaults.textButtonColors(contentColor = Color.White),
        modifier = modifier.border(1.dp, Color(0x66FFFFFF), FsShape.Pill),
    ) { Text(label, fontWeight = FontWeight.SemiBold, fontSize = 14.sp) }
}

/** Black modules on the white card behind it, snapped to whole pixels so the code stays sharp. */
@Composable
private fun QrImage(modules: BitMatrix, modifier: Modifier) {
    Canvas(modifier.semantics { contentDescription = "Code for sending to this phone" }) {
        val n = modules.width
        val cell = kotlin.math.floor(minOf(size.width, size.height) / n).coerceAtLeast(1f)
        val origin = Offset((size.width - cell * n) / 2f, (size.height - cell * n) / 2f)
        for (y in 0 until n) for (x in 0 until n) {
            if (modules[x, y]) drawRect(Color.Black, Offset(origin.x + x * cell, origin.y + y * cell), Size(cell, cell))
        }
    }
}
