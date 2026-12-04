package com.fastshare.android

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.app.DownloadManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.fastshare.android.model.IncomingOffer
import com.fastshare.android.model.UiState
import com.fastshare.android.network.Pairing
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import java.util.Locale

/**
 * Keeps FastShare reachable and keeps transfers running when the app is closed.
 *
 * Idle, it holds no wake lock or Wi-Fi lock and runs no timers: the receiver waits on its socket and
 * the phone sleeps normally. An incoming connection wakes it. Only while files move does it hold
 * the locks that keep the transfer at full speed, and it drops them as soon as the transfer ends.
 */
class TransferService : Service() {
    // One failed update is logged and skipped; it never stops the service.
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default +
        kotlinx.coroutines.CoroutineExceptionHandler { _, error -> AppLog.e("Service update failed", error) })
    private var wakeLock: PowerManager.WakeLock? = null
    private val wifiLocks = mutableListOf<WifiManager.WifiLock>()

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        running = true
        createChannels(this)
        AppLog.init(this)
        val controller = TransferController.shared
        // Become a foreground service first; Android requires it within seconds of starting.
        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE else 0
        // Android 12 and older only let an app open or join a Wi-Fi Direct group if it may read the phone's location (read from
        // Android's own Wi-Fi code: WifiPermissionsUtil.checkCanAccessWifiDirect). "Allow only while using the app" counts
        // only while the app is on screen, unless a foreground service of type location is running. So on those versions the
        // service also declares the location type, and phones can then link up with the app in the background too.
        val needsLocationType = Build.VERSION.SDK_INT in Build.VERSION_CODES.Q..Build.VERSION_CODES.S_V2 &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        val notification = build(controller.state.value)
        if (needsLocationType) {
            // Android may refuse the location type when the service starts while the app is hidden: then run without it.
            runCatching { ServiceCompat.startForeground(this, NOTIFICATION_ID, notification, type or ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION) }
                .onFailure {
                    AppLog.w("Foreground service without the location type (Android refused it)", it)
                    if (!becomeForeground(notification, type)) return
                }
        } else if (!becomeForeground(notification, type)) return
        runCatching { controller.attach(this) }.onFailure { AppLog.e("Couldn't start receiving", it) }
        listenForTestStalls()
        scope.launch {
            var wasBusy = false
            var lastPost = 0L
            // The quiet "Ready to receive" note is posted once, not on every change (searching updates the state
            // every few seconds, and re-posting made the notification flicker and jump around).
            var readyShown = true
            controller.state.collectLatest { state ->
                if (state.busy) {
                    acquireLocks()
                    wasBusy = true
                    readyShown = false
                    // Progress arrives several times a second; the cards update at most once a second so the pop-up stays put.
                    val now = System.currentTimeMillis()
                    val transfer = state.transfer
                    val receivingUnseen = transfer != null && transfer.receiving && !controller.appVisible
                    // The floating card doesn't depend on notification permission.
                    if (canNotify(this@TransferService) && now - lastPost >= 1_000) {
                        lastPost = now
                        val manager = getSystemService(NotificationManager::class.java)
                        manager.notify(NOTIFICATION_ID, build(state))
                        // Receiving while the app is out of sight: the live card, like AirDrop and Quick Share.
                        if (receivingUnseen && !OverlayCard.allowed(this@TransferService)) manager.notify(LIVE_ID, buildLive(state))
                        else manager.cancel(LIVE_ID)
                    }
                    delay(750)
                } else {
                    // Brief grace period so one finished file doesn't drop the locks before the next starts.
                    delay(1_500)
                    releaseLocks()
                    if (wasBusy) {
                        wasBusy = false
                        getSystemService(NotificationManager::class.java).cancel(LIVE_ID)
                        controller.refreshReceiver()
                    }
                    if (!controller.backgroundEnabled) stopSelf()
                    else if (!readyShown && canNotify(this@TransferService)) {
                        readyShown = true
                        getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, build(state))
                    }
                }
            }
        }
    }

    /** False when Android refused (it can, for a start from the background such as the Quick Settings tile): then it stops. */
    private fun becomeForeground(notification: Notification, type: Int): Boolean =
        runCatching { ServiceCompat.startForeground(this, NOTIFICATION_ID, notification, type) }
            .onFailure { AppLog.e("Android refused the background service", it); stopSelf() }.isSuccess

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> { AppLog.i("Phase: Stop pressed in the notification"); TransferController.shared.stopTransfer() }
            // Each answer names the offer its notification was for, so a late tap can't count for a newer one.
            ACTION_ACCEPT -> TransferController.shared.acceptOffer(offerIdOf(intent))
            ACTION_DECLINE -> TransferController.shared.rejectOffer(offerIdOf(intent))
            ACTION_BLOCK -> TransferController.shared.declineAndBlock(offerIdOf(intent))
        }
        return if (TransferController.shared.backgroundEnabled) START_STICKY else START_NOT_STICKY
    }

    override fun onDestroy() {
        stallReceiver?.let { runCatching { unregisterReceiver(it) } }
        running = false
        scope.cancel()
        releaseLocks()
        super.onDestroy()
    }

    /**
     * Test builds only: lets a computer on adb keep the main thread busy for a moment, as a waking, rotating screen
     * does, to check that a transfer survives it. Only the adb shell holds the permission needed to ask.
     */
    private fun listenForTestStalls() {
        if (applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE == 0) return
        val receiver = object : android.content.BroadcastReceiver() {
            override fun onReceive(context: android.content.Context, intent: Intent) {
                if (intent.getStringExtra("do") == "drop_link") {
                    TransferController.shared.dropLinkForTest()
                    return
                }
                val millis = intent.getIntExtra("millis", 3_000).coerceIn(0, 10_000)
                AppLog.i("Debug: keeping the main thread busy for $millis ms")
                android.os.Handler(mainLooper).post { Thread.sleep(millis.toLong()) }
            }
        }
        ContextCompat.registerReceiver(this, receiver, android.content.IntentFilter("com.fastshare.android.debug.BUSY_SCREEN"),
            Manifest.permission.DUMP, null, ContextCompat.RECEIVER_EXPORTED)
        stallReceiver = receiver
    }

    private var stallReceiver: android.content.BroadcastReceiver? = null

    private fun acquireLocks() {
        if (wakeLock?.isHeld != true) {
            wakeLock = getSystemService(PowerManager::class.java)
                .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "FastShare:transfer").apply {
                    setReferenceCounted(false)
                    acquire(6 * 60 * 60 * 1000L)
                }
        }
        if (wifiLocks.isEmpty()) {
            val wifi = getSystemService(WifiManager::class.java)
            // Low latency only applies while the screen is on; high performance keeps Wi-Fi awake with the screen off.
            @Suppress("DEPRECATION")
            val modes = buildList {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) add(WifiManager.WIFI_MODE_FULL_LOW_LATENCY)
                add(WifiManager.WIFI_MODE_FULL_HIGH_PERF)
            }
            modes.forEach { mode ->
                runCatching { wifi.createWifiLock(mode, "FastShare:transfer").apply { setReferenceCounted(false); acquire() } }
                    .onSuccess(wifiLocks::add)
            }
        }
    }

    private fun releaseLocks() {
        runCatching { wakeLock?.release() }
        wakeLock = null
        wifiLocks.forEach { runCatching { it.release() } }
        wifiLocks.clear()
    }

    /** Heads-up card while files arrive: who from, what, and live progress. Alerts once, then updates quietly. */
    private fun buildLive(state: UiState): Notification {
        val transfer = requireNotNull(state.transfer)
        val sender = state.lastSender ?: "a nearby device"
        val count = state.incomingFiles.size.coerceAtLeast(1)
        return NotificationCompat.Builder(this, CHANNEL_LIVE)
            .setSmallIcon(com.fastshare.android.R.drawable.ic_stat_fastshare).setColor(0xFF7C5CFF.toInt())
            .setContentTitle("Receiving ${items(count)} from $sender")
            .setContentText(progressLine(transfer))
            .setSubText(transfer.currentFile)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .addAction(0, "Open", openAppIntent(this))
            .setProgress(1_000, (transfer.fraction * 1_000).toInt(), false)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)
            .setOnlyAlertOnce(true)
            // Its own group and not "ongoing": Android only pops up cards like this one on their own.
            .setGroup("fastshare.receiving")
            .setGroupAlertBehavior(NotificationCompat.GROUP_ALERT_ALL)
            .setContentIntent(openAppIntent(this))
            .addAction(0, "Stop", PendingIntent.getService(this, 1, Intent(this, TransferService::class.java).setAction(ACTION_STOP),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
            .build()
    }

    private fun build(state: UiState): Notification {
        val open = openAppIntent(this)
        val transfer = state.transfer
        if (!state.busy) {
            return NotificationCompat.Builder(this, CHANNEL_READY)
                .setSmallIcon(com.fastshare.android.R.drawable.ic_stat_fastshare).setColor(0xFF7C5CFF.toInt())
                .setContentTitle("Ready to receive")
                .setContentText("Your devices can send you files. Tap to open FastShare.")
                .setContentIntent(open)
                .addAction(0, "Send clipboard", sendClipboardIntent(this))
                .setOngoing(true)
                .setSilent(true)
                .setShowWhen(false)
                .setOnlyAlertOnce(true)
                .setLocalOnly(true)
                .setCategory(NotificationCompat.CATEGORY_SERVICE)
                .setPriority(NotificationCompat.PRIORITY_MIN)
                .build()
        }
        val stop = PendingIntent.getService(
            this, 1,
            Intent(this, TransferService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val several = state.multiSend?.takeIf { it.running }
        val title = when {
            several != null -> "Sending to ${several.deviceIds.size} devices"
            transfer == null -> "Connecting…"
            transfer.receiving -> "Receiving ${items(state.incomingFiles.size.coerceAtLeast(1))} from ${state.lastSender ?: "a nearby device"}"
            else -> "Sending ${items(state.selectedFiles.size.coerceAtLeast(1))}" +
                (state.nearbyReceivers.firstOrNull { it.deviceId == state.activeDeviceId }?.let { " to ${it.displayName}" } ?: "")
        }
        val builder = NotificationCompat.Builder(this, CHANNEL_TRANSFERS)
            .setSmallIcon(com.fastshare.android.R.drawable.ic_stat_fastshare).setColor(0xFF7C5CFF.toInt())
            .setContentTitle(title)
            .setContentIntent(open)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .addAction(0, "Open", open)
            .addAction(0, "Stop", stop)
        if (transfer != null && transfer.totalBytes > 0) {
            builder.setProgress(1_000, (transfer.fraction * 1_000).toInt(), false)
            builder.setContentText(progressLine(transfer))
            builder.setSubText(transfer.currentFile)
        } else {
            builder.setProgress(0, 0, true)
        }
        return builder.build()
    }

    private fun items(count: Int) = if (count == 1) "1 item" else "$count items"

    /** "64% · 72 MB/s · 0:18 left", as on the lock screen design. */
    private fun progressLine(t: com.fastshare.android.model.TransferProgress): String {
        val percent = (t.fraction * 100).toInt()
        val rate = t.bytesPerSecond / 1e6
        val left = if (t.bytesPerSecond > 0) ((t.totalBytes - t.completedBytes).coerceAtLeast(0) / t.bytesPerSecond) else -1
        val speed = String.format(Locale.US, if (rate < 10) "%.1f MB/s" else "%.0f MB/s", rate)
        return if (left >= 0) String.format(Locale.US, "%d%% · %s · %d:%02d left", percent, speed, left / 60, left % 60) else "$percent% · $speed"
    }

    companion object {
        private const val CHANNEL_READY = "ready"
        private const val CHANNEL_TRANSFERS = "transfers"
        private const val CHANNEL_INCOMING = "incoming"
        private const val CHANNEL_DONE = "received_v2"
        private const val CHANNEL_LIVE = "receiving_live"
        private const val NOTIFICATION_ID = 41
        private const val INCOMING_ID = 42
        private const val DONE_ID = 43
        private const val PAIRING_ID = 44
        private const val LIVE_ID = 45
        private const val ACTION_STOP = "com.fastshare.android.STOP_TRANSFER"
        private const val ACTION_ACCEPT = "com.fastshare.android.ACCEPT"
        private const val ACTION_DECLINE = "com.fastshare.android.DECLINE"
        private const val ACTION_BLOCK = "com.fastshare.android.DECLINE_AND_BLOCK"

        @Volatile var running = false
            private set

        /** False when Android refused it. */
        fun start(context: Context): Boolean {
            if (running) return true
            // Android can refuse this while the app is in the background; the transfer still runs.
            return runCatching { ContextCompat.startForegroundService(context, Intent(context, TransferService::class.java)) }
                .onFailure { AppLog.e("Background service could not start", it) }.isSuccess
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, TransferService::class.java))
        }

        /**
         * Someone who isn't paired wants to send, and the app isn't on screen. [quiet] while the accept card is over
         * the app in front: the notification is then only where the question waits, so it doesn't pop up a second time.
         */
        fun notifyIncoming(context: Context, offer: IncomingOffer, offerId: Long, quiet: Boolean = false) {
            if (!canNotify(context)) return
            createChannels(context)
            // Penpot "File type icons", board 29: a short title that fits the collapsed pop-up, what and how big under it,
            // and the file's own type icon.
            val line = IncomingPrompt.line(offer)
            val first = offer.files.firstOrNull()
            val icon = runCatching {
                FileIcons.bitmap(first?.name.orEmpty(), IncomingPrompt.isFolder(offer), 192)
            }.getOrNull()
            // Penpot 26 · 1: the sender's first preview as the big picture, and a warning when an app or program is included.
            val picture = offer.previews.firstNotNullOfOrNull(OfferPictures::decode)
            val warning = com.fastshare.android.model.RiskyFiles.note(offer.files.map { it.name })
            val details = listOfNotNull(line, warning?.let { "⚠ $it" }).joinToString("\n")
            val builder = NotificationCompat.Builder(context, if (quiet) CHANNEL_TRANSFERS else CHANNEL_INCOMING)
                .setSmallIcon(com.fastshare.android.R.drawable.ic_stat_fastshare).setColor(0xFF7C5CFF.toInt())
                .setSilent(quiet)
                .setContentTitle(IncomingPrompt.title(offer))
                .setContentText(warning?.let { "⚠ $it" } ?: line)
                .setLargeIcon(icon)
                .setStyle(if (picture != null) NotificationCompat.BigPictureStyle().bigPicture(picture).bigLargeIcon(null as android.graphics.Bitmap?)
                    .setSummaryText(details)
                    else NotificationCompat.BigTextStyle().bigText("$details\nTap Accept to receive it, or Decline."))
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setCategory(NotificationCompat.CATEGORY_MESSAGE)
                .setContentIntent(openAppIntent(context))
                .setAutoCancel(true)
                .setTimeoutAfter(TransferController.OFFER_TIMEOUT_MILLIS)
                .addAction(0, "Decline", serviceAction(context, ACTION_DECLINE, 2, offerId))
                .addAction(0, "Accept", serviceAction(context, ACTION_ACCEPT, 3, offerId))
            // Only for a device that isn't paired: a paired one is removed from My devices instead.
            if (!offer.paired && offer.senderFingerprint != null) builder.addAction(0, "Decline and block", serviceAction(context, ACTION_BLOCK, 4, offerId))
            // Locked, only that a request came: who sent it stays private.
            builder.setVisibility(NotificationCompat.VISIBILITY_PRIVATE).setPublicVersion(publicVersion(context, IncomingPrompt.PUBLIC_REQUEST))
            val notification = builder.build()
            context.getSystemService(NotificationManager::class.java).notify(INCOMING_ID, notification)
        }

        /** The code must be compared on screen, so this only opens the app. */
        fun notifyPairing(context: Context, request: Pairing.Request) {
            if (!canNotify(context)) return
            createChannels(context)
            val notification = NotificationCompat.Builder(context, CHANNEL_INCOMING)
                .setSmallIcon(com.fastshare.android.R.drawable.ic_stat_fastshare).setColor(0xFF7C5CFF.toInt())
                .setContentTitle("${request.peerName} wants to pair")
                .setContentText("Tap to check the code")
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setContentIntent(openAppIntent(context))
                .setAutoCancel(true)
                .setTimeoutAfter(120_000)
                .build()
            context.getSystemService(NotificationManager::class.java).notify(PAIRING_ID, notification)
        }

        /** "Received" card: a success buzz, a preview of the first file, and Open / Show in Downloads. */
        fun notifyReceived(context: Context, senderName: String, fileCount: Int, totalBytes: Long,
                           firstSaved: android.net.Uri?, firstName: String, firstMime: String) {
            if (!canNotify(context)) return
            createChannels(context)
            context.getSystemService(NotificationManager::class.java).cancel(LIVE_ID)
            val title = if (fileCount == 1) "Received $firstName" else "Received $fileCount files"
            val downloads = PendingIntent.getActivity(
                context, 5,
                Intent(DownloadManager.ACTION_VIEW_DOWNLOADS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
            // With the floating card on, this is only a record, so it goes on the quiet channel and never pops up.
            val builder = NotificationCompat.Builder(context, if (OverlayCard.allowed(context)) CHANNEL_TRANSFERS else CHANNEL_DONE)
                .setSmallIcon(com.fastshare.android.R.drawable.ic_stat_fastshare).setColor(0xFF7C5CFF.toInt())
                .setContentTitle(title)
                .setContentText("From $senderName · ${formatSize(totalBytes)} · checked and identical")
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setContentIntent(downloads)
                .setAutoCancel(true)
                // The floating card already announced it; this stays as a quiet record.
                .setSilent(OverlayCard.allowed(context))
            if (firstSaved != null) {
                val open = Intent(Intent.ACTION_VIEW).setDataAndType(firstSaved, firstMime.ifBlank { "*/*" })
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
                val chooser = Intent.createChooser(open, "Open with").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                builder.addAction(0, "Open", PendingIntent.getActivity(context, 6, chooser, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
                // A real preview of what arrived, when the file has one.
                val preview = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) runCatching {
                    context.contentResolver.loadThumbnail(firstSaved, android.util.Size(720, 720), null)
                }.getOrNull() else null
                if (preview != null) {
                    builder.setLargeIcon(preview)
                    builder.setStyle(NotificationCompat.BigPictureStyle().bigPicture(preview).bigLargeIcon(null as android.graphics.Bitmap?))
                }
            }
            builder.addAction(0, "Show in Downloads", downloads)
            context.getSystemService(NotificationManager::class.java).notify(DONE_ID, builder.build())
        }

        private fun formatSize(bytes: Long): String = com.fastshare.android.model.Sizes.format(bytes)

        /** A paired device removed this phone, so it now asks before accepting from it. */
        fun notifyUnpaired(context: Context, name: String) {
            if (!canNotify(context)) return
            createChannels(context)
            val notification = NotificationCompat.Builder(context, CHANNEL_INCOMING)
                .setSmallIcon(com.fastshare.android.R.drawable.ic_stat_fastshare).setColor(0xFF7C5CFF.toInt())
                .setContentTitle("$name removed this phone")
                .setContentText("Files from it will now ask first. Pair again in FastShare to undo this.")
                .setContentIntent(openAppIntent(context))
                .setAutoCancel(true)
                .build()
            context.getSystemService(NotificationManager::class.java).notify(46, notification)
        }

        /** "MS234 stopped waiting · Ask them to send again.", in the place of an offer that expired unanswered. */
        fun notifyStoppedWaiting(context: Context, sender: String) {
            if (!canNotify(context)) return
            createChannels(context)
            val notification = NotificationCompat.Builder(context, CHANNEL_TRANSFERS)
                .setSmallIcon(com.fastshare.android.R.drawable.ic_stat_fastshare).setColor(0xFF7C5CFF.toInt())
                .setContentTitle(IncomingPrompt.stoppedTitle(sender))
                .setContentText(IncomingPrompt.STOPPED_LINE)
                .setContentIntent(openAppIntent(context))
                .setAutoCancel(true)
                .setTimeoutAfter(10 * 60_000L)
                .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
                .setPublicVersion(publicVersion(context, IncomingPrompt.PUBLIC_EXPIRED))
                .build()
            context.getSystemService(NotificationManager::class.java).notify(INCOMING_ID, notification)
        }

        /** The lock-screen stand-in for a request notification: FastShare's icon and [title], nothing about the sender. */
        private fun publicVersion(context: Context, title: String) =
            NotificationCompat.Builder(context, CHANNEL_TRANSFERS)
                .setSmallIcon(com.fastshare.android.R.drawable.ic_stat_fastshare).setColor(0xFF7C5CFF.toInt())
                .setContentTitle(title)
                .build()

        fun clearPrompts(context: Context) {
            val manager = context.getSystemService(NotificationManager::class.java)
            manager.cancel(INCOMING_ID)
            manager.cancel(PAIRING_ID)
            com.fastshare.android.receive.AcceptDropCard.dismiss()
        }

        private const val EXTRA_OFFER_ID = "com.fastshare.android.OFFER_ID"

        /** The offer an Accept or Decline was for; null when the intent names none. */
        private fun offerIdOf(intent: Intent?): Long? = intent?.getLongExtra(EXTRA_OFFER_ID, -1L)?.takeIf { it >= 0 }

        private fun serviceAction(context: Context, action: String, code: Int, offerId: Long? = null) = PendingIntent.getService(
            context, code, Intent(context, TransferService::class.java).setAction(action).apply { offerId?.let { putExtra(EXTRA_OFFER_ID, it) } },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

        private fun openAppIntent(context: Context) = PendingIntent.getActivity(
            context, 0,
            Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

        /** Opens the invisible clipboard screen directly: Android 12+ blocks a service or receiver from starting one. */
        private fun sendClipboardIntent(context: Context) = PendingIntent.getActivity(
            context, 7,
            Intent(context, ClipboardSendActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

        private fun canNotify(context: Context): Boolean = Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

        private fun createChannels(context: Context) {
            val manager = context.getSystemService(NotificationManager::class.java)
            manager.createNotificationChannels(listOf(
                NotificationChannel(CHANNEL_READY, "Ready to receive", NotificationManager.IMPORTANCE_MIN).apply {
                    description = "Shown while FastShare can receive in the background. You can turn this off; FastShare keeps working."
                    setShowBadge(false)
                },
                NotificationChannel(CHANNEL_TRANSFERS, "File transfers", NotificationManager.IMPORTANCE_LOW),
                NotificationChannel(CHANNEL_INCOMING, "Incoming files", NotificationManager.IMPORTANCE_HIGH),
                NotificationChannel(CHANNEL_LIVE, "Receiving now", NotificationManager.IMPORTANCE_HIGH).apply {
                    description = "Pops up with live progress when files start arriving."
                    enableVibration(true)
                    vibrationPattern = longArrayOf(0, 35, 70, 35)
                    setSound(null, null)
                },
                NotificationChannel(CHANNEL_DONE, "Received files", NotificationManager.IMPORTANCE_HIGH).apply {
                    description = "Shows what arrived, with a preview."
                    enableVibration(true)
                    vibrationPattern = longArrayOf(0, 25, 90, 60)
                },
            ))
        }
    }
}

/** Starts receiving in the background after the phone restarts or the app updates. */
class StartReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED && intent.action != Intent.ACTION_MY_PACKAGE_REPLACED) return
        AppLog.init(context)
        AppLog.i("Starting after ${intent.action}")
        if (TransferController.backgroundEnabled(context)) TransferService.start(context)
    }
}
