package com.fastshare.android

import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.foundation.background
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.fastshare.android.model.UiState
import com.fastshare.android.network.ReceiveChoice
import kotlinx.coroutines.delay

private val Ink = Color(0xFF0E1014)

/** Milliseconds left of the "receive from anyone for a while" door, counting down once a second; 0 while it is shut. */
@Composable
fun rememberWindowRemaining(state: UiState): Long {
    var now by remember { mutableStateOf(System.currentTimeMillis()) }
    LaunchedEffect(state.receiveOpenUntil) {
        while (true) { now = System.currentTimeMillis(); delay(1_000) }
    }
    return (state.receiveOpenUntil - now).coerceAtLeast(0L)
}

/** "9:42" for the chip and the countdown. */
fun countdownText(remainingMillis: Long): String {
    val seconds = (remainingMillis / 1_000).toInt()
    return "%d:%02d".format(seconds / 60, seconds % 60)
}

/** The pick panel's note about "Always", plain words. */
const val ALWAYS_ON_NOTE = "Always on: anyone nearby can ask to send until you switch it off. You still choose Accept or Decline."

/** Opens under the hero card from the receive chip: how long strangers may send, or "Always" until switched off. */
@Composable
fun WindowPickPanel(current: ReceiveChoice, controller: TransferController, onDone: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    // The chosen one is the white pill; with a timed or "only my devices" state the usual 10 minutes stays the suggestion.
    val highlighted = if (current == ReceiveChoice.Always) ReceiveChoice.Always else ReceiveChoice.TenMinutes
    val options = listOf(
        ReceiveChoice.TwoMinutes to "2 min", ReceiveChoice.TenMinutes to "10 min", ReceiveChoice.ThirtyMinutes to "30 min",
        ReceiveChoice.Always to "Always",
    )
    Column(Modifier.fillMaxWidth().fsPanel().padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("Receive from anyone", fontWeight = FontWeight.Bold, fontSize = 16.sp)
        Text("Pick how long. You still choose Accept or Decline.", color = FsSoftText, fontSize = 12.5.sp, lineHeight = 17.sp)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            options.forEach { (choice, label) ->
                val chosen = choice == highlighted
                Box(
                    Modifier.weight(1f).heightIn(min = 48.dp).clip(FsShape.Pill)
                        .background(if (chosen) Color.White else Color.Transparent)
                        .border(1.dp, if (chosen) Color.White else Color(0x66FFFFFF), FsShape.Pill)
                        .clickable(
                            role = Role.Button,
                            onClickLabel = if (choice == ReceiveChoice.Always) "Receive from anyone, always on" else "Receive from anyone for ${choice.minutes} minutes",
                        ) { controller.chooseReceive(choice); onDone() },
                    contentAlignment = Alignment.Center,
                ) { Text(label, fontWeight = FontWeight.Bold, fontSize = 14.sp, maxLines = 1, color = if (chosen) Ink else colors.onSurface) }
            }
        }
        Text(ALWAYS_ON_NOTE, color = FsSoftText, fontSize = 12.5.sp, lineHeight = 17.sp)
        if (current == ReceiveChoice.Always) TextButton(
            onClick = { controller.chooseReceive(ReceiveChoice.OnlyMyDevices); onDone() },
            colors = ButtonDefaults.textButtonColors(contentColor = Color.White),
            modifier = Modifier.fillMaxWidth().border(1.dp, Color(0x66FFFFFF), FsShape.Pill),
        ) { Text("Only my devices", fontWeight = FontWeight.SemiBold) }
        TextButton(
            onClick = onDone, colors = ButtonDefaults.textButtonColors(contentColor = Color.White),
            modifier = Modifier.fillMaxWidth().border(1.dp, Color(0x4DFFFFFF), FsShape.Pill),
        ) { Text("Cancel", fontWeight = FontWeight.SemiBold) }
    }
}

/** Opens under the hero card from the "Open to anyone" chip: the countdown and a way to close it now. */
@Composable
fun WindowOpenPanel(remainingMillis: Long, totalMillis: Long, controller: TransferController, onDone: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val tone = successTone()
    Column(Modifier.fillMaxWidth().fsPanel().padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("Anyone nearby can send", fontWeight = FontWeight.Bold, fontSize = 16.sp)
        Text("You still accept or decline every file.", color = FsSoftText, fontSize = 12.5.sp)
        val fraction = if (totalMillis <= 0) 0f else (remainingMillis.toFloat() / totalMillis).coerceIn(0f, 1f)
        Box(Modifier.fillMaxWidth().heightIn(min = 6.dp).clip(FsShape.Chip).background(Color(0x29FFFFFF))) {
            Box(Modifier.fillMaxWidth(fraction).heightIn(min = 6.dp).clip(FsShape.Chip).background(tone))
        }
        Text(
            "Closes in ${countdownText(remainingMillis)}", color = tone, fontWeight = FontWeight.Bold, fontSize = 13.sp,
            modifier = Modifier.semantics { contentDescription = "Closes in ${remainingMillis / 60_000} minutes ${remainingMillis / 1_000 % 60} seconds" },
        )
        TextButton(
            onClick = { controller.closeReceiveWindow(); onDone() },
            colors = ButtonDefaults.textButtonColors(contentColor = Color.White),
            modifier = Modifier.fillMaxWidth().border(1.dp, Color(0x66FFFFFF), FsShape.Pill),
        ) { Text("Close now", fontWeight = FontWeight.SemiBold) }
    }
}
