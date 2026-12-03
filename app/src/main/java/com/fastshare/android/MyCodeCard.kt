package com.fastshare.android

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.fastshare.android.qr.BitMatrix
import kotlinx.coroutines.delay

private val QrInk = Color(0xFF101318)

/**
 * The Receive tab's "Show my code" card (mockups 26 · 8 and 27, code expired): a code another phone scans to send here,
 * with no pairing and no shared Wi-Fi. The QR is the only place the link's password appears. Back takes the code down,
 * as does leaving the tab or the app.
 */
@Composable
fun MyCodeCard(code: TransferController.MyCode, onScanInstead: () -> Unit, onClose: () -> Unit, onShowAgain: () -> Unit) {
    val layout = LocalScreenLayout.current
    if (code is TransferController.MyCode.Ready && code.secure) GuardWhileShown()
    if (code is TransferController.MyCode.Ready) KeepScreenOn()
    BackHandler(onBack = onClose)
    val qrSize = if (layout.short) 168.dp else 200.dp
    Column(
        Modifier.fillMaxWidth().fsPanel().padding(if (layout.short) 16.dp else 20.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(if (layout.short) 12.dp else 14.dp),
    ) {
        Text("Scan to send to me", fontWeight = FontWeight.Bold, fontSize = 18.sp, textAlign = TextAlign.Center)
        when (code) {
            is TransferController.MyCode.Unavailable ->
                Text(code.message, color = FsSoftText, fontSize = 14.sp, lineHeight = 20.sp, textAlign = TextAlign.Center)
            is TransferController.MyCode.Expired -> {
                // A faded QR-like picture with a pill on it, as in the mockup.
                Box(Modifier.size(qrSize), contentAlignment = Alignment.Center) {
                    // A made-up pattern, never the last real code: that one held the link's password.
                    val placeholder = remember { com.fastshare.android.turbo.PhoneCode.expiredPlaceholder() }
                    QrPlate(placeholder, Modifier.fillMaxSize().alpha(0.15f))
                    Text(
                        "Code expired", color = QrInk, fontWeight = FontWeight.SemiBold, fontSize = 14.sp,
                        modifier = Modifier.clip(FsShape.Round).background(Color.White).padding(horizontal = 22.dp, vertical = 8.dp),
                    )
                }
                Text(
                    "Nobody scanned it, so it was taken down.\nThe screen can sleep again.",
                    color = FsSoftText, fontSize = 14.sp, lineHeight = 20.sp, textAlign = TextAlign.Center,
                )
                CodeChip("Code expired · Show again", onShowAgain)
            }
            else -> {
                QrPlate((code as? TransferController.MyCode.Ready)?.modules, Modifier.size(qrSize))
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
                    CodeChip("New code in ${countdownText(left)}", null,
                        Modifier.semantics { contentDescription = "New code in ${left / 60_000} minutes ${left / 1_000 % 60} seconds" })
                } else CodeChip("Making your code…", null)
            }
        }
        TextButton(
            onClick = onScanInstead,
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).glass(FsShape.Round), shape = FsShape.Round,
        ) { Text("Scan a code instead", fontWeight = FontWeight.SemiBold, fontSize = 15.sp, color = Color.White, textAlign = TextAlign.Center) }
    }
}

/** The white plate the code sits on; a spinner while there is no code yet. */
@Composable
private fun QrPlate(modules: BitMatrix?, modifier: Modifier) {
    Box(modifier.clip(RoundedCornerShape(20.dp)).background(Color.White).padding(12.dp), contentAlignment = Alignment.Center) {
        if (modules != null) QrImage(modules, Modifier.fillMaxSize())
        else CircularProgressIndicator(color = QrInk, strokeWidth = 3.dp, modifier = Modifier.size(36.dp))
    }
}

/** The card's small status pill, text only as in the mockups; tappable when [onClick] is given. */
@Composable
private fun CodeChip(label: String, onClick: (() -> Unit)?, modifier: Modifier = Modifier) {
    val tap = if (onClick != null) Modifier.clickable(role = Role.Button, onClickLabel = label, onClick = onClick) else Modifier
    Text(
        label, fontSize = 12.5.sp, fontWeight = FontWeight.Medium, textAlign = TextAlign.Center,
        modifier = modifier.clip(FsShape.Round).background(Color(0x1AFFFFFF)).border(1.dp, Color(0x38FFFFFF), FsShape.Round)
            .then(tap).padding(horizontal = 16.dp, vertical = 7.dp),
    )
}

/** While a code is on screen the screen stays on, so the code lasts its five minutes and not the screen timeout. */
@Composable
private fun KeepScreenOn() {
    val view = LocalView.current
    DisposableEffect(view) {
        view.keepScreenOn = true
        onDispose { view.keepScreenOn = false }
    }
}

/** Keeps the window out of screenshots and the Recents picture while a real code shows: the QR carries the link's password. */
@Composable
private fun GuardWhileShown() {
    val view = LocalView.current
    DisposableEffect(view) {
        val window = (view.context as? android.app.Activity)?.window
        window?.addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE)
        onDispose { window?.clearFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE) }
    }
}

/** Black modules on the white plate behind it, snapped to whole pixels so the code stays sharp. */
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
