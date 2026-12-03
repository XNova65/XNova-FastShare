package com.fastshare.android.update

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.app.NotificationCompat
import com.fastshare.android.AppLog
import com.fastshare.android.MainActivity
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicBoolean

/** What the Updates section in Settings shows. */
sealed class UpdateState {
    data object Idle : UpdateState()
    data object Checking : UpdateState()
    data class UpToDate(val checkedAtMillis: Long) : UpdateState()
    data class Available(val release: Release) : UpdateState()
    data class Downloading(val release: Release, val doneBytes: Long, val totalBytes: Long) : UpdateState()
    /** Android needs the person's OK to let FastShare install updates (once). */
    data class NeedsPermission(val release: Release) : UpdateState()
    data class Failed(val message: String, val release: Release?) : UpdateState()
}

/**
 * Keeps FastShare up to date from the project's GitHub Releases: checks when the app opens (at most once a day, or on
 * "Check now"), tells the person once per new version, downloads the APK, checks it against GitHub's SHA-256, and hands
 * it to Android's installer, which always asks the person to confirm. Android itself refuses an APK signed by anyone else.
 */
object Updater {
    const val REPO = "XNova65/XNova-FastShare"
    private const val LATEST = "https://api.github.com/repos/$REPO/releases/latest"
    private const val PREFS = "updates"
    private const val CHANNEL = "updates"
    private const val NOTIFICATION_ID = 7301

    private val _state = MutableStateFlow<UpdateState>(UpdateState.Idle)
    val state: StateFlow<UpdateState> = _state
    private val working = AtomicBoolean(false)
    @Volatile private var cancelDownload = false

    fun currentVersion(context: Context): String = runCatching {
        context.packageManager.getPackageInfo(context.packageName, 0).versionName
    }.getOrNull() ?: "0"

    /** Called when the app opens: checks if a day has passed since the last check. */
    fun checkIfDue(context: Context) {
        val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (Releases.dueForCheck(prefs.getLong("lastCheck", 0L), System.currentTimeMillis())) check(context, manual = false)
    }

    fun check(context: Context, manual: Boolean) {
        val app = context.applicationContext
        if (!working.compareAndSet(false, true)) return
        if (manual) _state.value = UpdateState.Checking
        Thread({
            try {
                val release = fetchLatest()
                val prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                prefs.edit().putLong("lastCheck", System.currentTimeMillis()).apply()
                if (release?.apk != null && Releases.isNewer(currentVersion(app), release.version)) {
                    _state.value = UpdateState.Available(release)
                    if (prefs.getString("notified", null) != release.version) {
                        notifyAvailable(app, release)
                        prefs.edit().putString("notified", release.version).apply()
                    }
                } else {
                    _state.value = UpdateState.UpToDate(System.currentTimeMillis())
                }
            } catch (error: IOException) {
                AppLog.w("Update check failed", error)
                _state.value = if (manual) UpdateState.Failed("Couldn't reach GitHub. Check your internet and try again.", null)
                else UpdateState.Idle
            } finally {
                working.set(false)
            }
        }, "FastShare-UpdateCheck").apply { isDaemon = true }.start()
    }

    /** The newest published release, or null while there is none (or the project page isn't public). */
    private fun fetchLatest(): Release? {
        val connection = (URL(LATEST).openConnection() as HttpURLConnection).apply {
            connectTimeout = 10_000; readTimeout = 15_000
            setRequestProperty("Accept", "application/vnd.github+json")
            setRequestProperty("User-Agent", "FastShare-Android")
        }
        try {
            return when (connection.responseCode) {
                200 -> Releases.parse(connection.inputStream.bufferedReader().use { it.readText() })
                404 -> null
                else -> throw IOException("GitHub answered ${connection.responseCode}")
            }
        } finally {
            connection.disconnect()
        }
    }

    /** Downloads, verifies and installs [release]. Android asks the person to confirm the install. */
    fun install(context: Context, release: Release) {
        val app = context.applicationContext
        val apk = release.apk ?: return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !app.packageManager.canRequestPackageInstalls()) {
            _state.value = UpdateState.NeedsPermission(release)
            return
        }
        if (!working.compareAndSet(false, true)) return
        cancelDownload = false
        Thread({
            val file = File(File(app.cacheDir, "updates").apply { mkdirs() }, "FastShare-${release.version}.apk")
            try {
                _state.value = UpdateState.Downloading(release, 0, apk.size)
                download(apk, file) { done -> _state.value = UpdateState.Downloading(release, done, apk.size) }
                if (cancelDownload) { file.delete(); _state.value = UpdateState.Available(release); return@Thread }
                apk.sha256?.let { expected ->
                    if (sha256(file) != expected) { file.delete(); throw IOException("The download was damaged. Try again.") }
                }
                // The compile profile is optional: without it the update installs exactly as before. A version whose install
                // with the profile failed here goes without it.
                val failedWithProfile = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(PROFILE_FAILED, null)
                val profile = Releases.profileFor(release, Build.VERSION.SDK_INT)
                    ?.takeIf { ProfileFallback.sendProfile(release.version, failedWithProfile) }?.let { asset ->
                    val dm = File(file.parentFile, "FastShare-${release.version}.dm")
                    runCatching {
                        download(asset, dm) {}
                        asset.sha256?.let { if (sha256(dm) != it) throw IOException("damaged profile") }
                        dm
                    }.onFailure { AppLog.w("Update compile profile skipped", it); dm.delete() }.getOrNull()
                }
                startInstall(app, file, release.version, profile)
                _state.value = UpdateState.Available(release)
            } catch (error: IOException) {
                AppLog.w("Update download failed", error)
                file.delete()
                _state.value = UpdateState.Failed(error.message ?: "The update couldn't be downloaded.", release)
            } finally {
                working.set(false)
            }
        }, "FastShare-UpdateDownload").apply { isDaemon = true }.start()
    }

    fun cancel() { cancelDownload = true }

    /** Opens the one-time Android setting that lets FastShare install its own updates. */
    fun openInstallPermission(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        context.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}"))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    private fun download(apk: ApkAsset, target: File, progress: (Long) -> Unit) {
        val connection = (URL(apk.url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 15_000; readTimeout = 30_000; instanceFollowRedirects = true
            setRequestProperty("User-Agent", "FastShare-Android")
        }
        try {
            if (connection.responseCode != 200) throw IOException("The download didn't start (${connection.responseCode}).")
            connection.inputStream.use { input ->
                target.outputStream().use { output ->
                    val buffer = ByteArray(256 * 1024)
                    var done = 0L; var shown = 0L
                    while (!cancelDownload) {
                        val read = input.read(buffer)
                        if (read < 0) break
                        output.write(buffer, 0, read)
                        done += read
                        if (done - shown >= 256 * 1024) { shown = done; progress(done) }
                    }
                }
            }
        } finally {
            connection.disconnect()
        }
        if (!cancelDownload && apk.size > 0 && target.length() != apk.size) throw IOException("The download was incomplete. Try again.")
    }

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(1024 * 1024)
            while (true) { val read = input.read(buffer); if (read < 0) break; digest.update(buffer, 0, read) }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private const val PROFILE_FAILED = "profileFailedFor"
    private const val EXTRA_APK = "apk"
    private const val EXTRA_PROFILE = "profile"
    private const val EXTRA_VERSION = "version"

    /**
     * The installer's answer to an install that failed. If it carried the compile profile, Android (or the phone maker's
     * build) may have rejected the pair: the APK goes again on its own, once, and this version never sends the profile again.
     * Otherwise the failure is shown in Settings. True when it was tried again.
     */
    internal fun installFailed(context: Context, intent: Intent, status: Int): Boolean {
        val app = context.applicationContext
        val apk = intent.getStringExtra(EXTRA_APK)?.let(::File)
        val profile = intent.getStringExtra(EXTRA_PROFILE)?.let(::File)
        val version = intent.getStringExtra(EXTRA_VERSION)
        val retry = ProfileFallback.retryWithoutProfile(status, hadProfile = profile != null) && apk != null && apk.exists() && version != null
        profile?.delete()
        if (!retry) {
            if (status != ProfileFallback.STATUS_FAILURE_ABORTED) _state.value = UpdateState.Failed("Android couldn't install the update.", null)
            return false
        }
        AppLog.w("Update with its compile profile was refused; installing the APK alone")
        app.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(PROFILE_FAILED, version).apply()
        Thread({
            runCatching { startInstall(app, apk!!, version!!, profile = null) }
                .onFailure {
                    AppLog.w("Update without its profile couldn't start", it)
                    _state.value = UpdateState.Failed("Android couldn't install the update.", null)
                }
        }, "FastShare-UpdateRetry").apply { isDaemon = true }.start()
        return true
    }

    private fun startInstall(context: Context, apk: File, version: String, profile: File? = null) {
        val installer = context.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setAppPackageName(context.packageName)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_REQUIRED)
        }
        val id = installer.createSession(params)
        installer.openSession(id).use { session ->
            session.openWrite("FastShare.apk", 0, apk.length()).use { out -> apk.inputStream().use { it.copyTo(out, 1024 * 1024) }; session.fsync(out) }
            // Named like the APK, the profile makes Android compile the app at install (it shows as "install-dm").
            profile?.let { dm -> session.openWrite("FastShare.dm", 0, dm.length()).use { out -> dm.inputStream().use { it.copyTo(out) }; session.fsync(out) } }
            val flags = PendingIntent.FLAG_UPDATE_CURRENT or (if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0)
            // What was installed, so a refused profile can be dropped and the APK tried again on its own.
            val answer = Intent(context, InstallResultReceiver::class.java).putExtra(EXTRA_APK, apk.path).putExtra(EXTRA_VERSION, version)
            profile?.let { answer.putExtra(EXTRA_PROFILE, it.path) }
            val result = PendingIntent.getBroadcast(context, id, answer, flags)
            session.commit(result.intentSender)
        }
        AppLog.i("Update handed to the installer")
    }

    private fun notifyAvailable(context: Context, release: Release) {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            manager.createNotificationChannel(NotificationChannel(CHANNEL, "App updates", NotificationManager.IMPORTANCE_DEFAULT))
        }
        val open = PendingIntent.getActivity(context, NOTIFICATION_ID,
            Intent(context, MainActivity::class.java).putExtra("open_updates", true).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val notification = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(com.fastshare.android.R.drawable.ic_stat_fastshare).setColor(0xFF7C5CFF.toInt())
            .setContentTitle("FastShare ${release.version} is ready")
            .setContentText("Tap to update. Takes a few seconds.")
            .setContentIntent(open)
            .setAutoCancel(true)
            .build()
        runCatching { manager.notify(NOTIFICATION_ID, notification) }
    }
}

/** Android's answer from the installer: shows its confirmation screen, and reports failures. */
class InstallResultReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                @Suppress("DEPRECATION")
                val confirm = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) intent.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)
                else intent.getParcelableExtra(Intent.EXTRA_INTENT)
                confirm?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)?.let(context::startActivity)
            }
            PackageInstaller.STATUS_SUCCESS -> AppLog.i("Update installed")
            else -> {
                AppLog.w("Update install ended ($status): ${intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)}")
                Updater.installFailed(context, intent, status)
            }
        }
    }
}
