package com.fastshare.android

import android.annotation.SuppressLint
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.fastshare.android.model.UiState
import com.fastshare.android.receive.HomeDetector
import kotlinx.coroutines.delay

/** One setting that keeps FastShare working when it is not on screen. [fix] opens the Android screen where it is changed. */
class SetupNeed(val title: String, val why: String, val ok: Boolean, val fix: () -> Unit)

/**
 * What is still off for FastShare to receive with its app closed. Quick Share keeps working when its app is closed, and so should
 * FastShare; phones from different makers each add their own limits (battery savers, autostart lists, drawing over apps) and none of
 * them tells the person. Checked again every second, so it updates when they come back from Android's screen.
 */
class SetupStatus(val needs: List<SetupNeed>, val dismissed: Boolean, val dismiss: () -> Unit) {
    val missing: Int get() = needs.count { !it.ok }

    /** Worth showing a chip for. */
    val needsAttention: Boolean get() = missing > 0 && !dismissed
}

@Composable
fun rememberSetupStatus(state: UiState, controller: TransferController): SetupStatus {
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences("settings", Context.MODE_PRIVATE) }
    var tick by remember { mutableStateOf(0) }
    LaunchedEffect(Unit) { while (true) { delay(1_000); tick++ } }
    var dismissed by remember { mutableStateOf(prefs.getString(DISMISSED_KEY, null) == Build.VERSION.INCREMENTAL) }

    @Suppress("UNUSED_EXPRESSION") tick // read, so the checks below run again every second
    val power = context.getSystemService(PowerManager::class.java)
    val needs = buildList {
        add(SetupNeed("Receive when FastShare is closed", "Your devices can send even when the app is not open", state.backgroundEnabled) {
            controller.setBackgroundEnabled(true)
        })
        add(SetupNeed("Don't pause FastShare", "So Android doesn't stop it when the screen is off",
            power?.isIgnoringBatteryOptimizations(context.packageName) == true) { openBatteryExemption(context) })
        add(SetupNeed("Show files arriving", "The flowing bar over other apps", OverlayCard.allowed(context)) {
            runCatching { context.startActivity(OverlayCard.permissionIntent(context)) }
        })
        if (OverlayCard.allowed(context)) {
            add(SetupNeed("Know you're on the home screen", "So the full effect shows there (usage access)", HomeDetector.hasUsageAccess(context)) {
                runCatching { context.startActivity(HomeDetector.usageAccessIntent(context)) }
            })
        }
        autostartIntent()?.let { intent ->
            val seen = prefs.getBoolean(AUTOSTART_KEY, false)
            add(SetupNeed("Start after a restart", "${Build.MANUFACTURER.replaceFirstChar { it.uppercase() }} phones need autostart allowed", seen) {
                prefs.edit().putBoolean(AUTOSTART_KEY, true).apply()
                runCatching { context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                    .onFailure { runCatching { context.startActivity(appDetails(context)) } }
            })
        }
    }
    return SetupStatus(needs, dismissed) {
        prefs.edit().putString(DISMISSED_KEY, Build.VERSION.INCREMENTAL).apply()
        dismissed = true
    }
}

/** The list that opens under the hero card when the "settings left" chip is tapped. */
@Composable
fun SetupPanel(status: SetupStatus, onClose: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Column(
        Modifier.fillMaxWidth().fsPanel().padding(20.dp).animateContentSize(),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text("Work in the background", fontWeight = FontWeight.Bold, fontSize = 16.sp)
        Text(
            "Quick Share keeps working when its app is closed. A few settings let FastShare do the same on this phone.",
            color = FsSoftText, fontSize = 12.5.sp, lineHeight = 17.sp,
        )
        status.needs.forEachIndexed { index, need -> NeedRow(index + 1, need) }
        Text("Each Allow opens the right Android screen. Nothing is changed for you.", color = FsSoftText, fontSize = 12.sp)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            TextButton(onClick = { status.dismiss(); onClose() }, colors = ButtonDefaults.textButtonColors(contentColor = Color.White)) { Text("Not now") }
            TextButton(onClick = onClose, colors = ButtonDefaults.textButtonColors(contentColor = Color.White)) { Text("Close") }
        }
    }
}

@Composable
private fun NeedRow(number: Int, need: SetupNeed) {
    val colors = MaterialTheme.colorScheme
    Row(
        Modifier.fillMaxWidth().clip(FsShape.Row).background(Color(0x29000000))
            .border(1.dp, Color(0x1FFFFFFF), FsShape.Row).padding(horizontal = 12.dp, vertical = 10.dp)
            .heightIn(min = 56.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(
            Modifier.size(28.dp).clip(CircleShape).background(if (need.ok) successTone() else Color(0x33FFFFFF)),
            contentAlignment = Alignment.Center,
        ) {
            if (need.ok) CheckGlyph(size = 14.dp)
            else Text(number.toString(), color = Color.White, fontWeight = FontWeight.Bold, fontSize = 13.sp)
        }
        Column(Modifier.weight(1f)) {
            Text(need.title, fontWeight = FontWeight.SemiBold, fontSize = 13.5.sp)
            Text(need.why, color = FsSoftText, fontSize = 11.5.sp, lineHeight = 15.sp)
        }
        if (need.ok) Text("On", color = successTone(), fontWeight = FontWeight.Bold, fontSize = 13.sp)
        else FsPillButton("Allow", need.fix, height = 40.dp)
    }
}

private const val DISMISSED_KEY = "bgSetupDismissedAt"
private const val AUTOSTART_KEY = "bgSetupAutostartOpened"

@SuppressLint("BatteryLife")
private fun openBatteryExemption(context: Context) {
    // Xiaomi's own list for this app. The standard request there opens a "Complete action using" chooser.
    if (Build.MANUFACTURER.lowercase() in setOf("xiaomi", "redmi", "poco")) {
        val miui = Intent().setComponent(ComponentName("com.miui.powerkeeper", "com.miui.powerkeeper.ui.HiddenAppsConfigActivity"))
            .putExtra("package_name", context.packageName).putExtra("package_label", "FastShare")
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (runCatching { context.startActivity(miui) }.isSuccess) return
    }
    val ask = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:${context.packageName}"))
    runCatching { context.startActivity(ask) }.onFailure {
        runCatching { context.startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) }
    }
}

private fun appDetails(context: Context) =
    Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

/** The autostart list of the phone maker that has one (Android itself has none), or null on phones that don't need it. */
private fun autostartIntent(): Intent? {
    fun go(pkg: String, cls: String) = Intent().setComponent(ComponentName(pkg, cls))
    return when (Build.MANUFACTURER.lowercase()) {
        "xiaomi", "redmi", "poco" -> go("com.miui.securitycenter", "com.miui.permcenter.autostart.AutoStartManagementActivity")
        "oppo", "realme" -> go("com.coloros.safecenter", "com.coloros.safecenter.startupapp.StartupAppListActivity")
        "vivo", "iqoo" -> go("com.vivo.permissionmanager", "com.vivo.permissionmanager.activity.BgStartUpManagerActivity")
        "oneplus" -> go("com.oneplus.security", "com.oneplus.security.chainlaunch.view.ChainLaunchAppListActivity")
        "infinix", "tecno", "itel" -> go("com.transsion.phonemaster", "com.cyin.himgr.autostart.AutoStartActivity")
        else -> null
    }
}
