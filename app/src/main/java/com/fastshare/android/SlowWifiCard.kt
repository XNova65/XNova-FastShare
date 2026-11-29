package com.fastshare.android

import android.content.Context
import android.content.Intent
import android.net.wifi.WifiManager
import android.os.Build
import android.provider.Settings
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.fastshare.android.turbo.LinkChannels
import kotlinx.coroutines.delay

private val Amber = Color(0xFFFFB547)
private val AmberGlass = Color(0xD11A1710)

/** Whether this phone is on 2.4 GHz Wi-Fi although it could use 5 GHz. Looked at again every few seconds while shown. */
@Composable
fun rememberSlowWifi(): Boolean {
    val context = LocalContext.current.applicationContext
    val slow by produceState(false) {
        val wifi = context.getSystemService(WifiManager::class.java)
        while (true) {
            @Suppress("DEPRECATION")
            val channel = runCatching { wifi?.connectionInfo?.frequency }.getOrNull()
            value = LinkChannels.slowWifi(channel, runCatching { wifi?.is5GHzBandSupported == true }.getOrDefault(false))
            delay(4_000)
        }
    }
    return slow
}

/** Penpot board "23 · Send · 2.4 GHz Wi-Fi warning": why sends will crawl, and the one tap that fixes it. */
@Composable
fun SlowWifiCard() {
    val context = LocalContext.current
    Row(
        Modifier.fillMaxWidth().background(AmberGlass, FsShape.Pill).border(1.dp, Amber.copy(alpha = 0.7f), FsShape.Pill)
            .padding(16.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // The mark is decoration: the title beside it says what is wrong.
        Box(Modifier.size(28.dp).background(Amber, CircleShape).clearAndSetSemantics {}, contentAlignment = Alignment.Center) {
            Text("!", color = Color(0xFF1A1710), fontWeight = FontWeight.Bold, fontSize = 16.sp)
        }
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("This phone is on 2.4 GHz Wi-Fi", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 15.sp)
            Text("Sending will be much slower. Connect to your 5 GHz network for fast transfers.",
                color = Color.White.copy(alpha = 0.72f), fontSize = 13.sp)
            FsPillButton("Wi-Fi settings", { openWifiSettings(context) }, height = 40.dp)
        }
    }
}

private fun openWifiSettings(context: Context) {
    val panel = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) Settings.Panel.ACTION_WIFI else Settings.ACTION_WIFI_SETTINGS
    if (runCatching { context.startActivity(Intent(panel)) }.isFailure) {
        runCatching { context.startActivity(Intent(Settings.ACTION_WIFI_SETTINGS)) }
    }
}
