package com.fastshare.android.update

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.fastshare.android.Section
import java.text.DateFormat
import java.util.Date

private val Mint = Color(0xFF7BE3B0)
private val Violet = Brush.horizontalGradient(listOf(Color(0xFF9B7BFF), Color(0xFF5B6CFF)))

/** Settings → Updates, as designed in Penpot (Glass page, boards "25 · Updates"). */
@Composable
fun UpdatesSection() {
    val context = LocalContext.current
    val state by Updater.state.collectAsState()
    val version = remember { Updater.currentVersion(context) }
    var notesOpen by remember { mutableStateOf(false) }
    Section("Updates", null) {
        when (val s = state) {
            is UpdateState.Available, is UpdateState.NeedsPermission -> {
                val release = (s as? UpdateState.Available)?.release ?: (s as UpdateState.NeedsPermission).release
                Box(Modifier.clip(RoundedCornerShape(12.dp)).background(Violet).padding(horizontal = 10.dp, vertical = 3.dp)) {
                    Text("NEW", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = Color.White)
                }
                Text("FastShare ${release.version} is ready", fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
                Text("You have $version · ${mb(release.apk?.size ?: 0)} download", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 13.sp)
                if (notesOpen && release.notes.isNotBlank()) Text(release.notes, fontSize = 13.sp)
                if (s is UpdateState.NeedsPermission) {
                    Text("Allow FastShare to install its own updates (one time), then tap Update again.", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Row(Modifier.padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (s is UpdateState.NeedsPermission) {
                        Button(onClick = { Updater.openInstallPermission(context) }, colors = white()) { Text("Allow") }
                        FilledTonalButton(onClick = { Updater.install(context, release) }) { Text("Update") }
                    } else {
                        Button(onClick = { Updater.install(context, release) }, colors = white()) { Text("Update") }
                        if (release.notes.isNotBlank()) FilledTonalButton(onClick = { notesOpen = !notesOpen }) { Text(if (notesOpen) "Hide notes" else "What's new") }
                    }
                }
            }
            is UpdateState.Downloading -> {
                Text("Downloading FastShare ${s.release.version}", fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                Text("${mb(s.doneBytes)} of ${mb(s.totalBytes)} · checked for damage when done", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 13.sp)
                val fraction = if (s.totalBytes > 0) (s.doneBytes.toFloat() / s.totalBytes).coerceIn(0f, 1f) else 0f
                Box(Modifier.padding(vertical = 8.dp).fillMaxWidth().height(10.dp).clip(RoundedCornerShape(5.dp)).background(Color.White.copy(alpha = 0.15f))) {
                    Box(Modifier.fillMaxWidth(fraction).height(10.dp).clip(RoundedCornerShape(5.dp)).background(Violet))
                }
                FilledTonalButton(onClick = Updater::cancel) { Text("Cancel") }
                Text("Then Android asks you to tap Install. Your files and settings stay.", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            else -> {
                Text("FastShare $version", fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                when (s) {
                    is UpdateState.Checking -> Text("Checking…", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    is UpdateState.UpToDate -> Text("✓  Up to date · checked ${DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(s.checkedAtMillis))}", fontSize = 13.sp, color = Mint)
                    is UpdateState.Failed -> Text(s.message, fontSize = 13.sp, color = MaterialTheme.colorScheme.error)
                    else -> Text("Updates come from FastShare's GitHub releases.", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                FilledTonalButton(onClick = { Updater.check(context, manual = true) }, enabled = s !is UpdateState.Checking, modifier = Modifier.padding(top = 6.dp)) {
                    Text("Check now")
                }
            }
        }
    }
}

@Composable
private fun white() = ButtonDefaults.buttonColors(containerColor = Color.White, contentColor = Color(0xFF101830))

private fun mb(bytes: Long): String = if (bytes <= 0) "—" else String.format(java.util.Locale.US, "%.1f MB", bytes / 1e6)
