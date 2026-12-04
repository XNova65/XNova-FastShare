package com.fastshare.android.receive

import android.app.AppOpsManager
import android.app.KeyguardManager
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.os.Process
import android.provider.Settings

/**
 * Knows whether the phone is sitting on its home screen (so the full receive effect may take over) or
 * someone is using an app (so only the liquid bar appears). Android only tells an app which app is in
 * front with "Usage access", which the user grants once in Settings; without it the bar is always used.
 */
object HomeDetector {
    fun hasUsageAccess(context: Context): Boolean = runCatching {
        val ops = context.getSystemService(AppOpsManager::class.java)
        val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ops.unsafeCheckOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), context.packageName)
        } else {
            @Suppress("DEPRECATION")
            ops.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), context.packageName)
        }
        mode == AppOpsManager.MODE_ALLOWED
    }.getOrDefault(false)

    /**
     * Android 13+ blocks Usage access ("restricted settings") only for apps installed from a file: an APK opened from Files or
     * a browser download. A store install, or Android 12 and older, never needs the extra App info step.
     */
    fun restrictedSettingsApply(sdk: Int, packageSource: Int?): Boolean =
        sdk >= Build.VERSION_CODES.TIRAMISU && packageSource != null && packageSource in SIDELOADED_SOURCES

    private val SIDELOADED_SOURCES = setOf(android.content.pm.PackageInstaller.PACKAGE_SOURCE_LOCAL_FILE,
        android.content.pm.PackageInstaller.PACKAGE_SOURCE_DOWNLOADED_FILE)

    fun restrictedSettingsApply(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return false
        val source = runCatching { context.packageManager.getInstallSourceInfo(context.packageName).packageSource }.getOrNull()
        return restrictedSettingsApply(Build.VERSION.SDK_INT, source)
    }

    fun usageAccessIntent(context: Context): Intent =
        Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS).apply {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) data = Uri.parse("package:${context.packageName}")
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }

    /** The screen is on and unlocked; nothing should pop over a locked phone. */
    fun inUse(context: Context): Boolean {
        val power = context.getSystemService(PowerManager::class.java)
        val keyguard = context.getSystemService(KeyguardManager::class.java)
        return power?.isInteractive == true && keyguard?.isKeyguardLocked != true
    }

    /**
     * Apps that came to the front since the last look, oldest first: home was left if the last of them isn't the
     * launcher. Without Usage access the home screen can't be known any more, which counts as having left it.
     */
    fun leftHome(resumed: List<String>, launcher: String, hasAccess: Boolean = true): Boolean =
        !hasAccess || (resumed.isNotEmpty() && resumed.last() != launcher)

    /** The home-screen app's package; looked up once per receive by the caller. */
    fun launcher(context: Context): String? = context.packageManager.resolveActivity(
        Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), 0,
    )?.activityInfo?.packageName

    /**
     * Whether another app came to the front since [sinceMillis] (or Usage access was taken away). Reads only the
     * usage events since then, so it is cheap enough to ask a couple of times a second while Pixel Assemble is up.
     */
    fun leftHomeSince(context: Context, sinceMillis: Long, launcher: String?): Boolean {
        if (launcher == null) return true
        if (!hasUsageAccess(context)) return leftHome(emptyList(), launcher, hasAccess = false)
        return runCatching {
            val usage = context.getSystemService(UsageStatsManager::class.java)
            val events = usage.queryEvents(sinceMillis, System.currentTimeMillis())
            val event = UsageEvents.Event()
            val resumed = ArrayList<String>()
            val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) UsageEvents.Event.ACTIVITY_RESUMED
                else @Suppress("DEPRECATION") UsageEvents.Event.MOVE_TO_FOREGROUND
            while (events.hasNextEvent()) {
                events.getNextEvent(event)
                if (event.eventType == type) resumed += event.packageName
            }
            leftHome(resumed, launcher)
        }.getOrDefault(false)
    }

    fun onHomeScreen(context: Context): Boolean {
        if (!hasUsageAccess(context)) return false
        val launcher = context.packageManager.resolveActivity(
            Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), 0,
        )?.activityInfo?.packageName ?: return false
        return runCatching {
            val usage = context.getSystemService(UsageStatsManager::class.java)
            val now = System.currentTimeMillis()
            val events = usage.queryEvents(now - 60 * 60_000L, now)
            val event = UsageEvents.Event()
            var front: String? = null
            while (events.hasNextEvent()) {
                events.getNextEvent(event)
                val resumed = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) UsageEvents.Event.ACTIVITY_RESUMED
                    else @Suppress("DEPRECATION") UsageEvents.Event.MOVE_TO_FOREGROUND
                if (event.eventType == resumed) front = event.packageName
            }
            front == launcher
        }.getOrDefault(false)
    }
}
