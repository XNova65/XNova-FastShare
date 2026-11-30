package com.fastshare.android

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.fastshare.android.update.Updater

/** Where FastShare's code, releases and issues live. */
const val REPO_URL = "https://github.com/${Updater.REPO}"

/** The last card in Settings: the app and its version, and a link that opens the GitHub page in the browser. */
@Composable
fun AboutSection() {
    val context = LocalContext.current
    val version = remember {
        runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }.getOrNull() ?: "?"
    }
    Section("About", null) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            AppIcon(Modifier.size(40.dp))
            Column {
                Text("FastShare", fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
                Text("Version $version · MIT license", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 13.sp)
            }
        }
        Row(
            Modifier.fillMaxWidth().padding(top = 8.dp).clip(RoundedCornerShape(16.dp)).background(Color(0x1FFFFFFF), RoundedCornerShape(16.dp))
                .clickable(role = Role.Button, onClickLabel = "Open in browser") {
                    runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(REPO_URL)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                }
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text("FastShare on GitHub", fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
                Text(REPO_URL.removePrefix("https://"), color = Color(0xFFB9A6FF), fontSize = 13.sp)
            }
            Text("↗", fontSize = 18.sp, color = Color(0xD9FFFFFF))
        }
        Text(
            "Source code, releases, what's new, and a place to report problems.",
            color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp, modifier = Modifier.padding(top = 6.dp),
        )
    }
}

/** The launcher icon's art: the purple tile with the white arrows. */
@Composable
fun AppIcon(modifier: Modifier = Modifier) {
    Box(modifier.clip(RoundedCornerShape(23)), contentAlignment = Alignment.Center) {
        Image(painterResource(R.drawable.ic_launcher_background), null, Modifier.matchParentSize().scaleFull())
        Image(painterResource(R.drawable.ic_launcher_foreground), null, Modifier.matchParentSize().scaleFull())
    }
}

// The adaptive-icon art is drawn on a 108dp canvas whose visible tile is the middle 72dp: scale it up so the tile fills the box.
private fun Modifier.scaleFull(): Modifier = graphicsLayer { scaleX = 1.5f; scaleY = 1.5f }
