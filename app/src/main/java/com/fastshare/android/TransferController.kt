package com.fastshare.android

import com.fastshare.android.transfer.OtherAppFiles
import android.content.Context
import android.net.Uri
import android.os.Build
import androidx.annotation.RequiresApi
import com.fastshare.android.turbo.TurboConnection
import com.fastshare.android.turbo.TurboLink
import com.fastshare.android.turbo.TurboOffer
import com.fastshare.android.turbo.TurboRendezvousClient
import com.fastshare.android.turbo.TurboRequestClient
import com.fastshare.android.transfer.FolderReader
import com.fastshare.android.transfer.measuredSize
import java.util.Locale
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import com.fastshare.android.model.IncomingOffer
import com.fastshare.android.model.NearbyReceiver
import com.fastshare.android.model.SelectedFile
import com.fastshare.android.model.plus
import com.fastshare.android.model.TransferProgress
import com.fastshare.android.model.UiState
import com.fastshare.android.network.AvatarClient
import com.fastshare.android.network.LanClientCallbacks
import com.fastshare.android.network.PhoneInviteReady
import com.fastshare.android.network.LanServerCallbacks
import com.fastshare.android.network.LanTransferClient
import com.fastshare.android.network.SendOutcome
import com.fastshare.android.network.friendlySendError
import com.fastshare.android.network.LanTransferServer
import com.fastshare.android.network.LanDiscoveryService
import com.fastshare.android.network.Pairing
import com.fastshare.android.network.TrustedDevice
import com.fastshare.android.network.TrustedDeviceStore
import com.fastshare.android.network.currentWifiAddress
import com.fastshare.android.transfer.selectedFile
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Owns discovery and transfers for the whole app process, so a transfer outlives the screen.
 * [TransferService] keeps the process alive while files are moving.
 */
class TransferController private constructor() : LanServerCallbacks, LanClientCallbacks {
    companion object {
        /** Whether Android lets FastShare see where photos and videos were taken (always, before Android 10). */
        fun mediaLocationAllowed(context: Context): Boolean =
            android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.Q ||
                context.checkSelfPermission(android.Manifest.permission.ACCESS_MEDIA_LOCATION) == android.content.pm.PackageManager.PERMISSION_GRANTED

        /** How long a held direct link stays up after FastShare leaves the screen. */
        const val HELD_LINK_GRACE_MILLIS = 3 * 60_000L
        /** A device not heard from for this long is taken off the list. */
        const val PEER_GONE_MILLIS = 25_000L
        /** How long an offer waits for Accept or Decline before it is declined. */
        const val OFFER_TIMEOUT_MILLIS = 2 * 60_000L
        val shared = TransferController()
        private const val PREFS = "settings"
        /** Saved "Send location with photos and videos" (off by default: location is removed). */
        private const val SEND_LOCATION = com.fastshare.android.model.LocationSetting.KEY

        fun backgroundEnabled(context: Context): Boolean =
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean("background", true)

        /** The receive choice in force, also before anything has been started. */
        fun receiveChoice(context: Context): com.fastshare.android.network.ReceiveChoice = com.fastshare.android.network.ReceiveChoice.current(
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean("onlyMine", false), shared.receiveWindow)

        /** The open choice the person used last. */
        fun lastOpenChoice(context: Context): com.fastshare.android.network.ReceiveChoice = com.fastshare.android.network.ReceiveTile.lastOpen(
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("lastOpenChoice", null))
    }

    @Volatile var appVisible = false
        private set
    /** True while the Add a device screen is open, which allows new pairings even under Only my devices. */
    @Volatile var pairingOpen = false
    private var trust: TrustedDeviceStore? = null
    @Volatile private var pairingLatch: CountDownLatch? = null
    @Volatile private var pairingDecision = false
    @Volatile private var networkWatcher: android.net.ConnectivityManager.NetworkCallback? = null
    private var ble: com.fastshare.android.turbo.BleLinkService? = null
    @Volatile private var pendingJoin: java.util.concurrent.atomic.AtomicBoolean? = null
    /** The connection waiting for the other person to press Accept, so Stop can end the wait. */
    @Volatile private var askSocket: java.net.Socket? = null
    /** Visible over Wi-Fi Direct, waiting for the PC to link. */
    @Volatile private var p2pHost: com.fastshare.android.turbo.P2pHost? = null

    override fun p2pIdentity(): Pair<String?, String?>? = p2pHost?.let { it.name to it.address }
    /** Set by Stop: every join and wait in progress gives up. */
    @Volatile private var stopFlag = java.util.concurrent.atomic.AtomicBoolean(false)
    private val bluetoothCooldown = java.util.concurrent.ConcurrentHashMap<String, Long>()
    private val pairingInProgress = java.util.concurrent.atomic.AtomicBoolean(false)
    @Volatile private var turboServer: LanTransferServer? = null

    /** Sending has its own callbacks, so a send's status never clears a receive's, or the other way round. */
    private val sendCallbacks = object : LanClientCallbacks {
        override fun onStatus(message: String) {
            _state.update { it.copy(status = message, error = if (message.startsWith("Transfer stopped:")) message.substringAfter(':').trim() else it.error) }
            if (message.startsWith("Sent ")) {
                sentWell = true
                recordSummary(message)
            }
            if (message.startsWith("Transfer stopped:") || message.startsWith("Transfer cancelled")) {
                _state.update { it.copy(transfer = null, activeDeviceId = null, viaDirectLink = false) }
            }
        }
        override fun onProgress(progress: TransferProgress) = this@TransferController.onProgress(progress)
        override fun confirmPairingCode(code: String) = true
        override fun sentWithSnap() = sendingWithSnap
    }
    val backgroundEnabled: Boolean get() = _state.value.backgroundEnabled

    private val controllerScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var serviceWatcherStarted = false
    @Volatile private var pendingReceiver: NearbyReceiver? = null
    private val _state = MutableStateFlow(UiState())
    val state: StateFlow<UiState> = _state.asStateFlow()

    private var appContext: Context? = null
    private var server: LanTransferServer? = null
    @Volatile private var client: LanTransferClient? = null
    private val fileIds = mutableMapOf<String, String>()
    /** The answer to the offer being asked: first answer wins, and only a real timeout counts as expired. */
    private val offerGate = OfferAnswerGate()
    @Volatile private var pendingTurboOffer: TurboOffer? = null
    /** Debug builds only: lets an ADB test stand in for tapping the first nearby PC. */
    @Volatile var debugAutoSend = false
    /** Debug builds only: the auto-send goes to the nearby device whose name contains this. */
    @Volatile var debugTarget: String? = null
    /** Debug builds only: incoming offers are accepted without the prompt. */
    @Volatile var debugAutoAccept = false
    @Volatile private var turboDone: CountDownLatch? = null
    @Volatile private var firstProgressNanos = 0L
    @Volatile private var firstProgressBytes = 0L
    @Volatile private var lastProgressNanos = 0L
    @Volatile private var lastProgressBytes = 0L

    fun openTurboScanner() {
        if (_state.value.turboActive) return
        _state.update { it.copy(turboScanning = true, error = null, turboSummary = null) }
    }

    fun closeTurboScanner() {
        _state.update { it.copy(turboScanning = false) }
    }

    /** Handles a scanned PC code. If the PC is receiving, files are chosen first and the link starts after. */
    fun onTurboOffer(offer: TurboOffer) {
        _state.update { it.copy(turboScanning = false, error = null, turboSummary = null) }
        if (_state.value.turboActive) return
        if (!TurboLink.isSupported()) {
            _state.update { it.copy(error = "Turbo needs Android 10 or newer. Use the same Wi-Fi mode instead.") }
            return
        }
        if (com.fastshare.android.turbo.PhoneCode.tooOld(offer, System.currentTimeMillis())) {
            _state.update { it.copy(error = "That code has expired. Scan the new one on ${offer.pcName}.") }
            return
        }
        if (offer.pcReceives && _state.value.selectedFiles.isEmpty()) {
            pendingTurboOffer = offer
            _state.update { it.copy(turboNeedsFiles = true, turboStatus = "Choose the files to send to ${offer.pcName}") }
            return
        }
        runTurbo(offer)
    }

    fun turboFilePickerShown() {
        _state.update { it.copy(turboNeedsFiles = false) }
    }

    fun cancelTurbo() {
        AppLog.i("Phase: direct link cancel requested")
        stopFlag.set(true)
        pendingJoin?.set(true)
        runCatching { askSocket?.close() }
        client?.cancel()
        turboServer?.cancelActive()
        held?.server?.cancelActive()
        turboDone?.countDown()
    }

    @RequiresApi(Build.VERSION_CODES.Q)
    private fun joinAndTransfer(context: Context, offer: TurboOffer) {
        _state.update { it.copy(turboStatus = "Joining ${offer.pcName}…") }
        val cancel = stopFlag
        pendingJoin = cancel
        val p2p = p2pHost
        val joined = try {
            if (com.fastshare.android.turbo.P2pHost.isMarker(offer)) {
                requireNotNull(p2p) { "Wi-Fi Direct isn't ready" }.connection(45_000, cancel)
            } else if (offer.isPhoneCode) joinPhoneCode(context, offer, cancel)
            else TurboLink.join(context, offer, cancelled = cancel)
        } catch (error: Throwable) {
            p2p?.close()
            throw error
        } finally {
            pendingJoin = null
            if (p2pHost === p2p) p2pHost = null
        }
        joined.use { connection ->
            _state.update { it.copy(turboStatus = "Direct link up with ${offer.pcName}", viaDirectLink = true) }
            val reached = connection.gateway?.hostAddress?.let { offer.copy(host = it) } ?: offer
            if (reached.pcReceives) sendOverTurbo(context, reached, connection)
            else receiveOverTurbo(context, reached, connection, announce = !com.fastshare.android.turbo.P2pHost.isMarker(offer),
                linkAlive = { p2p?.stillLinked() ?: true })
        }
    }

    /**
     * A code scanned off another phone's screen: join its Wi-Fi Direct group the way phone-to-phone sends do, with no
     * prompt. Some phones refuse that kind of join; then join it as a plain Wi-Fi network (Android asks once on screen).
     */
    @RequiresApi(Build.VERSION_CODES.Q)
    private fun joinPhoneCode(context: Context, offer: TurboOffer, cancel: java.util.concurrent.atomic.AtomicBoolean): TurboConnection {
        // Wi-Fi Direct does one group at a time: a PC link held or forming here gives way (it comes back later).
        releaseHeld()
        runCatching { formingHost?.close() }
        val joined = runCatching {
            com.fastshare.android.turbo.P2pJoin.join(context, offer.ssid, offer.passphrase, com.fastshare.android.turbo.P2pJoin.JOIN_MILLIS,
                cancel, offer.frequency, stuckSearch(context))
        }.onFailure { AppLog.w("Couldn't join the code's link directly", it) }.getOrNull()
        if (joined != null) return joined
        if (cancel.get()) throw com.fastshare.android.turbo.JoinCancelled()
        AppLog.i("Phase: joining the code's link as a Wi-Fi network instead")
        return TurboLink.join(context, offer, cancelled = cancel)
    }

    private fun runTurbo(offer: TurboOffer) {
        val context = appContext ?: return
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return
        // Only when this phone sends: a PC calling or an accepted offer (receiving) never waits for photos.
        if (!locationReady(phoneSends = offer.pcReceives)) {
            _state.update { it.copy(error = LOCATION_WAIT) }
            return
        }
        firstProgressNanos = 0L
        stopFlag = java.util.concurrent.atomic.AtomicBoolean(false)
        sentWell = false
        lastSentFiles = null
        lastLeftOver = emptyList()
        _state.update { it.copy(turboActive = true, transfer = null, error = null) }
        Thread({
            try {
                joinAndTransfer(context, offer)
            } catch (_: com.fastshare.android.turbo.JoinCancelled) {
                // Stopped, or the files came over Wi-Fi instead: nothing went wrong.
            } catch (error: Throwable) {
                AppLog.w("Direct link failed", error)
                if (!stopFlag.get()) _state.update { it.copy(error = "Couldn't open the direct link to ${offer.pcName}. ${friendlySendError(error, offer.pcName)}") }
            } finally {
                _state.update { it.copy(turboActive = false, turboStatus = null, sending = false, viaDirectLink = false) }
                // Sending with a scanned code: shares that waited for it go on only if it went well.
                if (offer.pcReceives) sendEnded(sentWell && !stopFlag.get())
            }
        }, "FastShare-Turbo").start()
    }

    /** A direct link kept up with a paired PC while FastShare is on screen: its offer, the link, and this phone's receiver on it. */
    private class HeldLink(val fingerprint: String, val offer: TurboOffer, val connection: TurboConnection, val server: LanTransferServer,
                           val host: com.fastshare.android.turbo.P2pHost) {
        fun close() {
            runCatching { server.close() }
            runCatching { connection.close() }
        }
    }

    @Volatile private var held: HeldLink? = null
    @Volatile private var holdingFor: String? = null
    private val holding = java.util.concurrent.atomic.AtomicBoolean(false)
    /** The PC link still being formed (so a phone-to-phone link can cancel it: Wi-Fi Direct does one at a time). */
    @Volatile private var formingHost: com.fastshare.android.turbo.P2pHost? = null
    /** A phone-to-phone link is up: the PC link isn't re-formed meanwhile. */
    @Volatile private var phoneLinkActive = false
    @Volatile private var lastHoldAttempt = 0L
    @Volatile private var heldReleaseAt = 0L

    /**
     * Sets up the direct link before anyone taps Send. Forming one takes 5-40 seconds (Windows has to find
     * the phone over Wi-Fi Direct), while moving 200 MB over it takes about 3. So while FastShare is on
     * screen and a paired PC is on the same Wi-Fi, the link is formed quietly and kept, and transfers in
     * either direction start at full speed at once.
     */
    /** Starts holding a link with a paired PC. True if one is held or forming for that PC afterwards. */
    private fun maybeHoldLink(force: Boolean = false, target: NearbyReceiver? = null): Boolean {
        val context = appContext ?: return false
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q || !TurboLink.isSupported()) return false
        val state = _state.value
        if (state.linkMode == com.fastshare.android.model.LinkMode.WIFI) return false
        // Only ever a PC: asked for a link, a phone opens its own group and then cannot join anyone else's.
        val receiver = com.fastshare.android.model.AdvanceLink.target(
            state.nearbyReceivers, state.trustedDevices.mapTo(HashSet()) { it.fingerprint }, target) ?: return false
        held?.let { return it.fingerprint == receiver.certificateFingerprint }
        if (holding.get()) return holdingFor == receiver.certificateFingerprint
        // Forming a link before anyone knows what will be sent slows down every early send (the PC's Wi-Fi radio is
        // busy with it), so only "Fastest" does it up front. Auto forms one on demand, for big sends only.
        if (!force && (!appVisible || state.busy || state.linkMode != com.fastshare.android.model.LinkMode.DIRECT ||
                android.os.SystemClock.elapsedRealtime() - lastHoldAttempt < 45_000)) return false
        // Wi-Fi Direct has one link at a time: never start one while a per-transfer link is in use.
        if (p2pHost != null || turboServer != null || state.turboActive || phoneLinkActive || myCodeOwnsLink) return false
        if (!holding.compareAndSet(false, true)) return holdingFor == receiver.certificateFingerprint
        holdingFor = receiver.certificateFingerprint
        lastHoldAttempt = android.os.SystemClock.elapsedRealtime()
        Thread({
            var p2p: com.fastshare.android.turbo.P2pHost? = null
            try {
                val t0 = android.os.SystemClock.elapsedRealtime()
                p2p = com.fastshare.android.turbo.P2pHost.open(context) ?: return@Thread
                formingHost = p2p
                val offer = TurboRequestClient.request(receiver, p2p, hold = true)
                if (offer == null || !offer.pcReceives || !com.fastshare.android.turbo.P2pHost.isMarker(offer)) {
                    AppLog.i("Phase: PC didn't hold a direct link")
                    p2p.close()
                    return@Thread
                }
                val connection = p2p.connection(20_000, null)
                val linkServer = LanTransferServer(context, this)
                linkServer.startTurbo(connection.localAddress)
                held = HeldLink(receiver.certificateFingerprint, offer, connection, linkServer, p2p)
                formingHost = null
                _state.update { it.copy(linkReady = true) }
                AppLog.i("Phase: direct link held with ${offer.pcName} in ${android.os.SystemClock.elapsedRealtime() - t0} ms")
                val host = p2p
                while (held != null) {
                    Thread.sleep(2_000)
                    // In the background the link is kept for a few minutes after the last transfer.
                    if (!appVisible && (_state.value.busy || heldReleaseAt == 0L)) heldReleaseAt = android.os.SystemClock.elapsedRealtime() + HELD_LINK_GRACE_MILLIS
                    val idle = !appVisible && !_state.value.busy && heldReleaseAt != 0L &&
                        android.os.SystemClock.elapsedRealtime() > heldReleaseAt
                    // A PC that isn't paired keeps the link only as long as the permission to send what was accepted.
                    val notPaired = LanTransferServer.debugTreatAsStranger || trust?.isTrusted(receiver.certificateFingerprint) != true
                    val strangerDone = notPaired && _state.value.transfer == null && !_state.value.sending &&
                        !LanTransferServer.linkGrants.allowsLink(receiver.certificateFingerprint)
                    if (!host.stillLinked() || idle || strangerDone) {
                        AppLog.i("Phase: held link ends (${if (strangerDone) "not a paired PC, done" else if (idle) "app closed" else "link dropped"})")
                        releaseHeld()
                    }
                }
            } catch (error: Throwable) {
                AppLog.w("Couldn't hold a direct link", error)
                if (held == null) runCatching { p2p?.close() }
            } finally {
                formingHost = null
                if (held == null) holdingFor = null
                holding.set(false)
            }
        }, "FastShare-HoldLink").apply { isDaemon = true }.start()
        return true
    }

    private fun releaseHeld() {
        val link = held ?: return
        held = null
        holdingFor = null
        link.close()
        _state.update { it.copy(linkReady = false) }
    }

    private fun sendOverTurbo(context: Context, offer: TurboOffer, connection: TurboConnection): SendOutcome {
        val files = _state.value.selectedFiles
        val ids = idsFor(files)
        val transferClient = LanTransferClient(context, sendCallbacks)
        client = transferClient
        _state.update { it.copy(sending = true, viaDirectLink = true) }
        try {
            return transferClient.send(offer.host, offer.port, offer.sessionId, offer.fingerprint,
                DeviceName.value, files, ids, connection.network, offer.pcName, offer.token)
        } finally {
            client = null
        }
    }

    private fun idsFor(files: List<SelectedFile>): List<String> = synchronized(fileIds) {
        // Size and date are part of the key, so a changed file never resumes from an old partial copy.
        files.map { file -> fileIds.getOrPut("${file.uri}|${file.size}") { UUID.randomUUID().toString().replace("-", "") } }
    }

    private fun receiveOverTurbo(context: Context, offer: TurboOffer, connection: TurboConnection, announce: Boolean = true,
                                 linkAlive: () -> Boolean = { true }) {
        // The same-Wi-Fi receiver keeps running: both listen on their own address, so a fallback from
        // the PC never finds this phone deaf, and nothing arriving over Wi-Fi is cut off.
        val done = CountDownLatch(1)
        turboDone = done
        val linkServer = LanTransferServer(context, this)
        turboServer = linkServer
        try {
            val session = linkServer.startTurbo(connection.localAddress)
            // Over Wi-Fi Direct the PC already knows where to send: this phone's usual receiver, on the link.
            if (announce) TurboRendezvousClient.announce(connection, offer, session, DeviceName.value)
            _state.update { it.copy(turboStatus = "Waiting for files from ${offer.pcName}") }
            // The PC sends straight away; if nothing starts within 90 seconds, leave the link.
            val deadline = System.currentTimeMillis() + 90_000
            while (!done.await(500, TimeUnit.MILLISECONDS)) {
                if (stopFlag.get()) break
                val state = _state.value
                if (state.transfer == null && !state.receivingSoon && System.currentTimeMillis() > deadline) break
                // The PC finished over Wi-Fi and closed the link: nothing more will come this way.
                if (state.transfer == null && !linkAlive()) break
            }
        } finally {
            turboDone = null
            turboServer = null
            linkServer.close()
        }
    }

    private fun recordSummary(message: String) {
        val nanos = lastProgressNanos - firstProgressNanos
        val bytes = lastProgressBytes - firstProgressBytes
        val expected = _state.value.let { s -> (if (message.startsWith("Received ")) s.incomingFiles.sumOf { it.size } else s.selectedFiles.sumOf { it.size }) }
        // Average = size / time with the same units the screen shows (Sizes), so the three numbers always agree.
        val average = if (nanos > 0) com.fastshare.android.model.Sizes.averageMegabytesPerSecond(expected, bytes, nanos / 1e9) else 0.0
        val summary = if (firstProgressNanos != 0L && nanos > 0 && bytes > 0) {
            com.fastshare.android.model.DoneSummary.text(average, nanos / 1e9, bytes = maxOf(bytes, expected))
        } else null
        // Files were added to this send: it carries on with them instead of showing its result.
        val goesOn = !message.startsWith("Received ") && (addedFiles.waiting ?: 0) > 0 && !stopFlag.get()
        val title = com.fastshare.android.model.DoneTitle.from(message)
        val seconds = if (firstProgressNanos != 0L && nanos > 0) nanos / 1e9 else null
        firstProgressNanos = 0L
        val now = _state.value
        val received = message.startsWith("Received ")
        val files = if (received) now.incomingFiles.map { Triple(it.name, it.size, it.mimeType) to it.folder }
        else now.selectedFiles.map { Triple(it.name, it.size, it.mimeType) to it.folder }
        val peer = if (received) now.lastSender else now.nearbyReceivers.firstOrNull { it.deviceId == now.activeDeviceId }?.displayName
        val total = files.sumOf { it.first.second }
        val stats = com.fastshare.android.model.DoneStats(total, seconds, files.size, peer, received)
        val history = appContext?.takeIf { files.isNotEmpty() }?.let { context ->
            runCatching {
                com.fastshare.android.model.HistoryStore.add(context, com.fastshare.android.model.HistoryEntry(
                    time = System.currentTimeMillis(), received = received, peer = peer ?: "Nearby device",
                    firstName = files.first().first.first, firstMime = files.first().first.third, count = files.size, bytes = total,
                    speed = seconds?.let { (average * 1e6).toLong() }?.takeIf { bytes > 0 },
                    folder = files.first().second?.substringBefore('/'),
                    firstUri = if (received) null else now.selectedFiles.firstOrNull()?.uri?.let(locationCopies::originalUri)?.toString(),
                ))
            }.getOrNull()
        }
        _state.update { it.copy(doneTitle = title.takeUnless { goesOn }, turboSummary = summary.takeUnless { goesOn }, transfer = null, doneStats = stats, history = history ?: it.history) }
        if (!received && !goesOn) {
            // "Sent" stays a moment, then the screen starts fresh, so old files are never left chosen by accident.
            val shown = Any()
            sentShown = shown
            freshStart.postDelayed({
                val s = _state.value
                if (sentShown === shown && s.doneTitle == title && !s.busy && !s.sending) dismissDone()
            }, SENT_RESULT_MILLIS)
        }
    }

    private val SHARE_RETRY_MILLIS = 15 * 60_000L
    private val freshStart = android.os.Handler(android.os.Looper.getMainLooper())
    @Volatile private var sentShown: Any? = null

    /** Drops chosen files the phone no longer lets FastShare read, and says so. */
    private fun dropUnreadable(): Boolean {
        val context = appContext ?: return false
        val files = _state.value.selectedFiles
        if (files.isEmpty()) return false
        val (kept, lost) = com.fastshare.android.model.SelectionCheck.readableOnly(files) { canRead(context, it) }
        if (lost == 0) return false
        AppLog.i("Phase: $lost chosen file(s) can no longer be read; dropped")
        _state.update {
            if (it.selectedFiles != files || it.busy) it
            else it.copy(selectedFiles = kept, error = if (lost == 1 && files.size == 1)
                "FastShare can no longer open that file. Choose it again with Choose files."
                else "FastShare can no longer open $lost of the chosen files. Choose them again with Choose files.")
        }
        return true
    }

    private fun canRead(context: Context, file: SelectedFile): Boolean {
        // A video chosen without its location is readable while it is registered; opening it would start reading it.
        if (com.fastshare.android.transfer.NoLocationVideos.isOurs(file.uri)) return com.fastshare.android.transfer.NoLocationVideos.entry(file.uri) != null
        return context.contentResolver.openFileDescriptor(file.uri, "r")?.use { true } ?: false
    }

    fun attach(context: Context) {
        if (appContext != null) return
        LanDiscoveryService.onGoodbye = ::onPeerGone
        LanDiscoveryService.localAvatarTag = { appContext?.let(DeviceProfile::ownTag) }
        val app = context.applicationContext
        appContext = app
        DeviceName.init(app)
        _state.update { it.copy(deviceName = DeviceName.value, photoPublic = DeviceProfile.isPublic(app)) }
        com.fastshare.android.receive.ReceiveFx.onStop = { AppLog.i("Phase: Stop pressed on the floating card"); stopTransfer() }
        val prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val store = TrustedDeviceStore.get(app)
        trust = store
        store.onChanged = {
            _state.update { it.copy(trustedDevices = store.all) }
            applyBluetooth()
        }
        _state.update {
            it.copy(trustedDevices = store.all, backgroundEnabled = prefs.getBoolean("background", true),
                onlyMyDevices = prefs.getBoolean("onlyMine", false), useBluetooth = prefs.getBoolean("bluetooth", true),
                linkMode = com.fastshare.android.model.LinkMode.of(prefs.getString("linkMode", null)),
                sendLocation = com.fastshare.android.model.LocationSetting.load(prefs.all),
                history = com.fastshare.android.model.HistoryStore.load(app))
        }
        // The earlier "Remove location from photos" switch is gone; its saved value means nothing now.
        com.fastshare.android.model.LocationSetting.staleKeys(prefs.all).takeIf { it.isNotEmpty() }?.let { stale ->
            prefs.edit().apply { stale.forEach(::remove) }.apply()
        }
        // Shares that were waiting when FastShare was last ended: their files can't be opened any more. This often starts in the
        // background with no screen, so the note is kept (added to any not shown yet) until the screen has shown it.
        val unsent = com.fastshare.android.model.ShareTargets.mergeUnsent(prefs.getString(UNSENT_SHOW, null), prefs.getString(UNSENT_NOTE, null))
        prefs.edit().remove(UNSENT_NOTE).putString(UNSENT_SHOW, unsent).apply()
        _state.update { it.copy(unsentNotice = com.fastshare.android.model.ShareTargets.unsentMessage(unsent)) }
        // Photo copies and contact cards from an earlier run are never chosen any more.
        com.fastshare.android.transfer.LocationCopies.deleteAll(app)
        com.fastshare.android.transfer.SendSource.gate = ::openForSending
        com.fastshare.android.transfer.ContactFiles.deleteAll(app)
        ble = com.fastshare.android.turbo.BleLinkService(app)
        watchNetwork(app)
        watchBluetooth(app)
        applyBluetooth()
        if (_state.value.backgroundEnabled) TransferService.start(app)
        startReceiver(quiet = !appVisible)
        if (!serviceWatcherStarted) {
            serviceWatcherStarted = true
            controllerScope.launch {
                state.map { it.busy }.distinctUntilChanged().collect { busy ->
                    if (busy) appContext?.let(TransferService::start)
                    // The phone is free again: a share waiting for its device can go now.
                    else sendWaiting()
                }
            }
            // Sent, or no longer chosen: access to files shared from other apps is given back.
            controllerScope.launch {
                // Files of a share still waiting are needed too: their access is kept until they are sent or removed.
                state.map { Triple(it.busy, it.selectedFiles, it.waitingShares) }.distinctUntilChanged().collect { (busy, files, _) ->
                    if (!busy && sharedGrants.release(files.map { it.uri } + waitingShares.files.map { it.uri })) appContext?.let(SharedFilesService::letGo)
                }
            }
            // The Quick Settings tile follows a choice made anywhere else.
            controllerScope.launch {
                state.map { it.onlyMyDevices to it.receiveOpenUntil }.distinctUntilChanged().collect { appContext?.let(ReceiveTileService::refresh) }
            }
            // The paired devices in the share sheet follow pairing, renaming, sending and their photos.
            controllerScope.launch {
                kotlinx.coroutines.flow.combine(state.map { it.trustedDevices to it.history }.distinctUntilChanged(), DeviceProfile.version) { (paired, history), _ ->
                    appContext?.let { runCatching { ShareShortcuts.shown(it, paired, history) }.getOrNull() }
                }.distinctUntilChanged().collectLatest { shown ->
                    // Android limits how often this may happen while the app is closed: then it waits and tries again.
                    if (shown != null) appContext?.let { while (!ShareShortcuts.publish(it, shown)) kotlinx.coroutines.delay(SHARE_RETRY_MILLIS) }
                }
            }
        }
    }

    @Synchronized
    fun startReceiver(quiet: Boolean = false): Boolean {
        val context = appContext ?: return false
        if (server != null) return true
        val receiver = LanTransferServer(context, this)
        return try {
            val session = receiver.start()
            server = receiver
            _state.update { it.copy(receiverSession = session, status = "Ready to receive from your PC") }
            true
        } catch (error: Throwable) {
            AppLog.w("Receiver could not start", error)
            receiver.close()
            if (!quiet) _state.update { it.copy(error = "Can't connect on this Wi-Fi. Check both devices are on the same network and try again.", status = "Receiver is off") }
            false
        }
    }

    /**
     * After a Turbo transfer the phone takes a few seconds to rejoin its normal Wi-Fi, so becoming
     * visible again is retried quietly instead of showing an error that isn't real.
     */
    private fun restartReceiverAfterTurbo() {
        Thread({
            repeat(20) {
                if (startReceiver(quiet = true)) return@Thread
                Thread.sleep(1_500)
            }
            startReceiver()
        }, "FastShare-Rejoin").start()
    }

    private var leftScreenAt = 0L
    private val AWAY_BEFORE_FRESH_START_MILLIS = 8_000L
    /** How long "Sent" stays on screen before it starts fresh with Choose files. */
    private val SENT_RESULT_MILLIS = 6_000L

    /** The activity is on screen. Announces faster while it is, and goes quiet when it isn't. */
    fun setAppVisible(visible: Boolean) {
        if (appVisible != visible) AppLog.i("App ${if (visible) "on screen" else "left the screen"}")
        appVisible = visible
        val now = android.os.SystemClock.elapsedRealtime()
        if (!visible) leftScreenAt = now
        // A code is only ever up while someone can see it.
        if (!visible) hideMyCode()
        // Back from elsewhere after a send: start fresh, ready to share again (like Quick Share), not on "Sent".
        // Only after a real absence: rotating the phone or a quick lock and unlock restarts the screen too,
        // and must not wipe the summary or the chosen files.
        val s = _state.value
        if (visible && now - leftScreenAt >= AWAY_BEFORE_FRESH_START_MILLIS &&
            s.doneTitle != null && s.doneTitle?.startsWith("Received") != true && !s.busy) dismissDone()
        // Chosen files may have become unreadable while the app was away (the sharing app took its permission back).
        if (visible && s.selectedFiles.isNotEmpty() && !s.busy) Thread({ dropUnreadable() }, "FastShare-CheckSelection").start()
        // A held link is let go a few minutes after the app leaves the screen.
        heldReleaseAt = if (visible) 0L else android.os.SystemClock.elapsedRealtime() + HELD_LINK_GRACE_MILLIS
        if (visible) maybeHoldLink()
        server?.setBeaconInterval(if (visible) LanTransferServer.OPEN_BEACON_MILLIS else LanTransferServer.BACKGROUND_BEACON_MILLIS)
        applyBluetooth()
        if (visible) {
            appContext?.let(TransferService::clearPrompts)
            OverlayCard.dismiss()
            com.fastshare.android.receive.ReceiveFx.dismiss()
            Thread({ runCatching { refreshReceiver() }.onFailure { AppLog.w("Refresh failed", it) } }, "FastShare-Refresh").start()
        } else if (!_state.value.backgroundEnabled && !_state.value.busy) {
            // Background receiving is off: stop being visible once the app is out of sight.
            Thread({ runCatching { stopReceiver() } }, "FastShare-Hide").start()
        }
    }

    fun setBackgroundEnabled(enabled: Boolean) {
        val context = appContext ?: return
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean("background", enabled).apply()
        _state.update { it.copy(backgroundEnabled = enabled) }
        applyBluetooth()
        if (enabled) TransferService.start(context) else if (!_state.value.busy) TransferService.stop(context)
    }

    fun setUseBluetooth(enabled: Boolean) {
        val context = appContext ?: return
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean("bluetooth", enabled).apply()
        _state.update { it.copy(useBluetooth = enabled) }
        applyBluetooth()
    }

    /**
     * Listens over Bluetooth for a paired PC that has opened the direct link for this phone. Runs
     * while background receiving is on (or the app is open), and only when the user allows it.
     */
    fun applyBluetooth() {
        val service = ble ?: return
        val state = _state.value
        val wanted = state.useBluetooth && (state.backgroundEnabled || appVisible) && state.trustedDevices.any { it.linkSecret != null }
        if (wanted) service.startListening(::onBluetoothPayload) else service.stopListening()
    }

    private fun onBluetoothPayload(payload: ByteArray) {
        val pc = com.fastshare.android.turbo.LinkKeys.match(payload, com.fastshare.android.turbo.LinkKeys.OFFER_LINK,
            trust?.all.orEmpty(), System.currentTimeMillis()) ?: return
        val state = _state.value
        if (state.busy || !TurboLink.isSupported()) return
        // The PC repeats its call for a minute; answer once, not after every failed attempt.
        val now = System.currentTimeMillis()
        if (now - (bluetoothCooldown[pc.fingerprint] ?: 0L) < 90_000) return
        bluetoothCooldown[pc.fingerprint] = now
        AppLog.i("Bluetooth call from ${pc.name}")
        // A paired PC with no shared Wi-Fi has opened its direct link for this phone: join it and receive.
        runTurbo(com.fastshare.android.turbo.LinkKeys.offer(pc, pcSends = true))
    }

    /** Sends to a paired PC with no shared Wi-Fi: ask it over Bluetooth to open the link, then join and send. */
    private fun sendOverBluetooth(context: Context, pc: TrustedDevice): Boolean {
        val secret = pc.linkSecret ?: return false
        val service = ble ?: return false
        if (!_state.value.useBluetooth || !TurboLink.isSupported() || Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return false
        _state.update { it.copy(turboStatus = "No shared Wi-Fi. Reaching ${pc.name} over Bluetooth…") }
        if (!service.advertise(com.fastshare.android.turbo.LinkKeys.payload(secret, com.fastshare.android.turbo.LinkKeys.REQUEST_LINK, System.currentTimeMillis()), 60_000)) {
            _state.update { it.copy(error = "Turn on Bluetooth to send without a shared Wi-Fi network") }
            return true
        }
        try {
            val offer = com.fastshare.android.turbo.LinkKeys.offer(pc, pcSends = false)
            TurboLink.join(context, offer, timeoutMillis = 60_000, cancelled = stopFlag).use { connection ->
                service.stopAdvertising()
                _state.update { it.copy(turboStatus = "Direct link up with ${pc.name}", viaDirectLink = true) }
                val target = connection.gateway?.hostAddress?.let { offer.copy(host = it) } ?: offer
                // The PC starts its receiver as the link comes up; give it a moment if it isn't listening yet.
                var attempt = 0
                while (sendOverTurbo(context, target, connection) == SendOutcome.NOT_STARTED && !stopFlag.get()) {
                    if (++attempt >= 8) {
                        _state.update { it.copy(error = friendlySendError(client?.lastError ?: java.io.IOException(), pc.name)) }
                        break
                    }
                    Thread.sleep(750)
                }
            }
        } catch (_: com.fastshare.android.turbo.JoinCancelled) {
        } catch (error: Throwable) {
            AppLog.w("Bluetooth send failed", error)
            _state.update { it.copy(error = "Couldn't reach ${pc.name} over Bluetooth. Check its Bluetooth is on and FastShare is running.") }
        } finally {
            service.stopAdvertising()
        }
        return true
    }

    private fun reachable(receiver: NearbyReceiver): Boolean = runCatching {
        java.net.Socket().use { it.connect(java.net.InetSocketAddress(receiver.address, receiver.port), 2_000) }
    }.isSuccess

    fun setLinkMode(mode: com.fastshare.android.model.LinkMode) {
        val context = appContext ?: return
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString("linkMode", mode.key).apply()
        _state.update { it.copy(linkMode = mode) }
    }

    fun setOnlyMyDevices(enabled: Boolean) {
        appContext?.let { setOnlyMyDevices(it, enabled) }
    }

    private fun setOnlyMyDevices(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean("onlyMine", enabled).apply()
        if (!enabled) rememberOpenChoice(context, com.fastshare.android.network.ReceiveChoice.Always)
        _state.update { it.copy(onlyMyDevices = enabled) }
    }

    /** Starts pairing with a nearby device. Both screens show a code to compare. */
    fun pair(receiver: NearbyReceiver) {
        val store = trust ?: return
        // One pairing at a time, so a double tap can't leave a second prompt waiting.
        if (!pairingInProgress.compareAndSet(false, true)) return
        _state.update { it.copy(pairingStatus = "Connecting to ${receiver.displayName}…", pairingBusy = true) }
        Thread({
            val result = runCatching { Pairing.initiate(receiver, store, DeviceName.value, ::askPairing) }
            result.exceptionOrNull()?.let { AppLog.w("Pairing failed", it) }
            pairingInProgress.set(false)
            _state.update {
                it.copy(pairingBusy = false, pairingStatus = when {
                    result.getOrNull() == true -> "${receiver.displayName} is now one of your devices"
                    result.isSuccess -> "Pairing cancelled"
                    else -> "Couldn't pair with ${receiver.displayName}. Check FastShare is open on it, then try again."
                })
            }
        }, "FastShare-Pair").start()
    }

    fun unpair(device: TrustedDevice) {
        val store = trust ?: return
        Thread({
            val delivered = runCatching { Pairing.unpair(device, store) }.onFailure { AppLog.w("Unpair failed", it) }.getOrDefault(false)
            // Out of reach right now: tell it the next time it's seen, so it stops trusting this phone too.
            if (!delivered) appContext?.let { pendingUnpairs(it).edit().putString(device.fingerprint, device.name).apply() }
        }, "FastShare-Unpair").start()
    }

    fun answerPairing(accepted: Boolean) {
        pairingDecision = accepted
        pairingLatch?.countDown()
    }

    private fun askPairing(request: Pairing.Request): Boolean {
        pairingDecision = false
        val latch = CountDownLatch(1)
        pairingLatch = latch
        _state.update { it.copy(pairingPrompt = request) }
        if (!appVisible) appContext?.let { TransferService.notifyPairing(it, request) }
        return try {
            latch.await(2, TimeUnit.MINUTES) && pairingDecision
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
            false
        } finally {
            pairingLatch = null
            _state.update { it.copy(pairingPrompt = null) }
        }
    }

    override fun confirmPairing(request: Pairing.Request): Boolean {
        // A pairing started on this phone already owns the prompt.
        if (!pairingInProgress.compareAndSet(false, true)) return false
        try { return askPairing(request) } finally { pairingInProgress.set(false) }
    }

    override fun onRemotelyUnpaired(name: String) {
        AppLog.i("$name removed this phone")
        _state.update { it.copy(pairingStatus = "$name removed this phone from its devices") }
        appContext?.let { TransferService.notifyUnpaired(it, name) }
    }

    override fun pairingAllowed(): Boolean = pairingOpen || !_state.value.onlyMyDevices

    override fun onlyMyDevices(): Boolean = receiveWindow.refusesStrangers(_state.value.onlyMyDevices)

    /** "Receive from anyone for a while": lets strangers send, with "Only my devices" still on, until it closes by itself. */
    val receiveWindow = com.fastshare.android.network.ReceiveWindow()

    /** Applies one of the five receive choices: only my devices, anyone for 2, 10 or 30 minutes, or anyone until switched off. */
    fun chooseReceive(choice: com.fastshare.android.network.ReceiveChoice) {
        appContext?.let { chooseReceive(it, choice) }
    }

    /** The same from the Quick Settings tile, where nothing may have been started yet. */
    fun chooseReceive(context: Context, choice: com.fastshare.android.network.ReceiveChoice) {
        choice.apply(receiveWindow) { setOnlyMyDevices(context, it) }
        if (com.fastshare.android.network.ReceiveTile.isOpen(choice)) rememberOpenChoice(context, choice)
        _state.update { it.copy(receiveOpenUntil = receiveWindow.openUntil) }
    }

    /** What the Quick Settings tile opens with next time. */
    private fun rememberOpenChoice(context: Context, choice: com.fastshare.android.network.ReceiveChoice) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString("lastOpenChoice", choice.name).apply()
    }

    fun closeReceiveWindow() {
        receiveWindow.close()
        _state.update { it.copy(receiveOpenUntil = 0L) }
    }

    /** Double Snap: hold snap-sent offers for catching, only when the user turned Snap to Catch on. */
    override fun catchesSnaps(): Boolean = appContext?.let { com.fastshare.android.snap.SnapSettings.load(it).catchOn } == true

    override fun onReceiveStarted(senderName: String, files: List<com.fastshare.android.model.OfferedFile>, fromMyDevice: Boolean) {
        // Files arriving over Wi-Fi while still waiting to join the direct link: the PC fell back, so stop waiting.
        if (turboServer == null) pendingJoin?.set(true)
        // The Received screen's time and average speed count from this transfer's first byte, not from an earlier one that
        // never finished (that showed "0.8 MB/s · 1385 s" for a 1 GB file that took 15 s).
        firstProgressNanos = 0L
        _state.update { it.copy(lastSender = senderName, incomingFiles = files, turboStatus = null, receivingSoon = true,
            viaDirectLink = turboServer != null || held?.server?.hasConnection() == true) }
        val context = appContext ?: return
        // In the background the heads-up card vibrates itself; in the app, a light tap marks the start.
        AppLog.i("Receive started: appVisible=$appVisible")
        if (appVisible) Haptics.start(context)
        // Out of the app: the full "developing" effect on the home screen, or the liquid bar over other apps.
        else if (com.fastshare.android.receive.ReceiveFx.canShow(context)) {
            val state = _state.value
            val sender = state.nearbyReceivers.firstOrNull { it.displayName == senderName }
            com.fastshare.android.receive.ReceiveFx.begin(context, senderName, files, trusted = fromMyDevice,
                senderIsPhone = sender?.isPhone == true, direct = state.viaDirectLink)
        }
    }

    override fun onReceived(senderName: String, fileCount: Int, totalBytes: Long, fromMyDevice: Boolean,
                            firstSaved: android.net.Uri?, firstName: String, firstMime: String) {
        _state.update { it.copy(receivingSoon = false) }
        val context = appContext ?: return
        // Text or a link from another device goes straight onto the clipboard, ready to paste.
        if (fileCount == 1 && firstSaved != null && com.fastshare.android.model.TextShare.isTextFile(firstName, totalBytes)) {
            copyReceivedText(context, firstSaved, senderName)
        }
        // A contact card: shown with "Save contact" on the Received screen. A big file is not read as one.
        if (fileCount == 1 && firstSaved != null && com.fastshare.android.model.VCard.isContactFile(firstName, firstMime) &&
            totalBytes in 1..com.fastshare.android.model.VCard.MAX_BYTES) {
            Thread({
                val card = com.fastshare.android.transfer.ContactFiles.readSaved(context, firstSaved)
                if (card != null) _state.update { it.copy(receivedContact = card) }
            }, "FastShare-ReadContact").start()
        }
        if (appVisible) Haptics.done(context)
        else {
            TransferService.notifyReceived(context, senderName, fileCount, totalBytes, firstSaved, firstName, firstMime)
            // The files are passed too, so the received card can still drop in when no bar was showing.
            com.fastshare.android.receive.ReceiveFx.finish(context, firstSaved, firstMime, senderName, _state.value.incomingFiles)
        }
    }

    /** Reads a received text file and puts it on the clipboard. Writing the clipboard is allowed even in the background. */
    private fun copyReceivedText(context: Context, saved: android.net.Uri, sender: String) {
        Thread({
            runCatching {
                val bytes = context.contentResolver.openInputStream(saved)?.use { it.readBytes() } ?: return@runCatching
                val text = com.fastshare.android.model.TextShare.decode(bytes) ?: return@runCatching
                val clipboard = context.getSystemService(android.content.ClipboardManager::class.java)
                clipboard.setPrimaryClip(android.content.ClipData.newPlainText("FastShare text", text))
                AppLog.i("Copied text from $sender to the clipboard (${text.length} characters)")
                _state.update { it.copy(status = "Copied text from $sender") }
            }.onFailure { AppLog.w("Couldn't copy the received text", it) }
        }, "FastShare-CopyText").start()
    }

    override fun ownAvatar(): ByteArray? = appContext?.let(DeviceProfile::ownBytes)

    override fun photoIsPublic(): Boolean = appContext?.let(DeviceProfile::isPublic) == true

    /** Everyone nearby (true) or only paired devices (false) may see this phone's photo. Takes effect at once. */
    fun setPhotoPublic(public: Boolean) {
        val context = appContext ?: return
        DeviceProfile.setPublic(context, public)
        _state.update { it.copy(photoPublic = public) }
    }

    /** When a device last said no to a photo request (it keeps its photo private), by fingerprint. */
    private val avatarDeclinedAt = java.util.concurrent.ConcurrentHashMap<String, Long>()

    /** The beacon and the receiver's name are fixed when it starts, so a changed name or photo needs a quick restart. */
    private fun restartReceiverForProfile() {
        Thread({
            runCatching { stopReceiver() }
            runCatching { startReceiver(quiet = true) }
        }, "FastShare-ProfileRestart").start()
    }

    /** The name other devices see for this phone. Blank goes back to the phone's own name. */
    fun setDeviceName(name: String) {
        val context = appContext ?: return
        DeviceName.setCustom(context, name)
        _state.update { it.copy(deviceName = DeviceName.value) }
        restartReceiverForProfile()
    }

    /** Picks [uri] as the photo shown in this phone's circle on paired devices. False if it isn't a picture. */
    fun setProfilePhoto(uri: Uri): Boolean {
        val context = appContext ?: return false
        val ok = DeviceProfile.setOwn(context, uri)
        if (ok) restartReceiverForProfile()
        return ok
    }

    /** Uses a picture the person already cropped in the circle editor as this phone's photo. */
    fun setProfilePhotoBitmap(square: android.graphics.Bitmap): Boolean {
        val context = appContext ?: return false
        val ok = DeviceProfile.setOwnBitmap(context, square)
        if (ok) restartReceiverForProfile()
        return ok
    }

    fun clearProfilePhoto() {
        val context = appContext ?: return
        DeviceProfile.clearOwn(context)
        restartReceiverForProfile()
    }

    private val nameAskedAt = java.util.concurrent.ConcurrentHashMap<String, Long>()

    /**
     * A paired device that announces a different name than the one saved (the person renamed it) is asked, over the secure
     * link, what it is called now. The saved name changes only on its own answer, and at most one question per 5 minutes.
     */
    private fun refreshName(peer: NearbyReceiver) {
        val saved = trust?.get(peer.certificateFingerprint) ?: return
        if (saved.name == peer.displayName) return
        val now = android.os.SystemClock.elapsedRealtime()
        val before = nameAskedAt[peer.certificateFingerprint]
        if (before != null && now - before < 300_000) return
        nameAskedAt[peer.certificateFingerprint] = now
        Thread({
            runCatching { AvatarClient.fetchName(peer.address, peer.port, peer.certificateFingerprint) }
                .onSuccess { name -> if (name != null) trust?.rename(peer.certificateFingerprint, name) }
                .onFailure { AppLog.w("Couldn't ask ${peer.displayName} for its name", it) }
        }, "FastShare-Name").start()
    }

    /** Photos currently being fetched, so one device is not asked twice at once. */
    private val fetchingAvatars = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()

    /** Keeps a paired device's photo up to date: fetches a new one when its tag changes, forgets it when removed. */
    private fun syncAvatar(context: Context, peer: NearbyReceiver) {
        val cachedTag = DeviceProfile.peerTag(context, peer.certificateFingerprint)
        if (peer.avatarTag == null) {
            if (cachedTag != null) DeviceProfile.forgetPeer(context, peer.certificateFingerprint)
            return
        }
        if (cachedTag == peer.avatarTag) return
        // A device that keeps its photo private says no; ask again only now and then, in case it turns public.
        val declined = avatarDeclinedAt[peer.certificateFingerprint]
        if (declined != null && android.os.SystemClock.elapsedRealtime() - declined < 120_000) return
        if (!fetchingAvatars.add(peer.certificateFingerprint)) return
        Thread({
            try {
                val photo = AvatarClient.fetch(peer.address, peer.port, peer.certificateFingerprint)
                if (photo == null) avatarDeclinedAt[peer.certificateFingerprint] = android.os.SystemClock.elapsedRealtime()
                else if (photo.tag == peer.avatarTag) DeviceProfile.savePeer(context, peer.certificateFingerprint, photo.tag, photo.bytes)
            } catch (error: Exception) {
                AppLog.w("Couldn't get the photo of ${peer.displayName}", error)
            } finally {
                fetchingAvatars.remove(peer.certificateFingerprint)
            }
        }, "FastShare-Avatar").start()
    }

    private fun pendingUnpairs(context: Context) = context.getSharedPreferences("pending-unpair", Context.MODE_PRIVATE)

    /** When each device last answered (certificate fingerprint -> elapsed realtime). */
    private val lastHeard = java.util.concurrent.ConcurrentHashMap<String, Long>()

    /** Paired devices are listed only while they answer; one that quit drops off the list. */
    private fun heardRecently(fingerprint: String) =
        lastHeard[fingerprint]?.let { android.os.SystemClock.elapsedRealtime() - it < PEER_GONE_MILLIS } == true

    /** A device said goodbye (its app quit): take it off the list at once and let go of its link. */
    private fun onPeerGone(fingerprint: String) {
        lastHeard.remove(fingerprint)
        AppLog.i("Phase: a nearby device said goodbye")
        _state.update { s -> s.copy(nearbyReceivers = s.nearbyReceivers.filter { it.certificateFingerprint != fingerprint }) }
        if (held?.fingerprint == fingerprint) releaseHeld()
    }

    override fun onPeerSeen(peer: NearbyReceiver) {
        lastHeard[peer.certificateFingerprint] = android.os.SystemClock.elapsedRealtime()
        appContext?.let { context ->
            val pending = pendingUnpairs(context)
            if (pending.contains(peer.certificateFingerprint) && trust?.isTrusted(peer.certificateFingerprint) != true) {
                Thread({
                    if (Pairing.tellUnpaired(peer.address, peer.port, peer.certificateFingerprint)) {
                        pending.edit().remove(peer.certificateFingerprint).apply()
                        AppLog.i("Delivered a missed unpair to ${peer.displayName}")
                    }
                }, "FastShare-Unpair-Later").start()
            }
        }
        trust?.updateAddress(peer.certificateFingerprint, peer.address, peer.port)
        peer.platform?.let { trust?.updatePlatform(peer.certificateFingerprint, it) }
        appContext?.let { syncAvatar(it, peer) }
        refreshName(peer)
        if (appVisible) _state.update { state ->
            if (state.nearbyReceivers.any { it == peer }) state
            else state.copy(nearbyReceivers = (state.nearbyReceivers.filterNot { it.deviceId == peer.deviceId } + peer).sortedBy { it.displayName.lowercase() })
        }
    }

    /** Restarts listening whenever Bluetooth comes back on, for example after the phone starts up. */
    private fun watchBluetooth(context: Context) {
        val receiver = object : android.content.BroadcastReceiver() {
            override fun onReceive(context: Context, intent: android.content.Intent) {
                when (intent.getIntExtra(android.bluetooth.BluetoothAdapter.EXTRA_STATE, -1)) {
                    android.bluetooth.BluetoothAdapter.STATE_ON -> { ble?.reset(); applyBluetooth() }
                    android.bluetooth.BluetoothAdapter.STATE_OFF -> ble?.reset()
                }
            }
        }
        androidx.core.content.ContextCompat.registerReceiver(context, receiver,
            android.content.IntentFilter(android.bluetooth.BluetoothAdapter.ACTION_STATE_CHANGED),
            androidx.core.content.ContextCompat.RECEIVER_EXPORTED)
    }

    /** Wi-Fi changed. Moves the receiver to the new address, without polling. */
    private fun watchNetwork(context: Context) {
        val connectivity = context.getSystemService(android.net.ConnectivityManager::class.java) ?: return
        val callback = object : android.net.ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: android.net.Network) = refreshReceiver()
            override fun onLost(network: android.net.Network) = refreshReceiver()
            override fun onLinkPropertiesChanged(network: android.net.Network, linkProperties: android.net.LinkProperties) = refreshReceiver()
        }
        val request = android.net.NetworkRequest.Builder().addTransportType(android.net.NetworkCapabilities.TRANSPORT_WIFI).build()
        runCatching { connectivity.registerNetworkCallback(request, callback) }.onSuccess { networkWatcher = callback }
    }

    @Synchronized
    fun refreshReceiver() {
        val context = appContext ?: return
        if (_state.value.busy) return
        if (!appVisible && !_state.value.backgroundEnabled) return
        val current = currentWifiAddress(context)?.hostAddress
        val bound = server?.boundAddress
        if (current == bound && (server != null || current == null)) return
        if (server != null) stopReceiver()
        if (current != null) startReceiver(quiet = true)
    }

    @Synchronized
    fun stopReceiver() {
        // Declines an offer still waiting; never a tap, so never "stopped waiting".
        offerGate.cancel()
        server?.close()
        server = null
        _state.update { it.copy(receiverSession = null, incomingOffer = null, status = "Receiver stopped") }
    }

    /** [target] is the paired device these were shared to in Android's share sheet: they go straight to it when it is found. */
    fun selectUris(uris: List<Uri>, target: TrustedDevice? = null) {
        val context = appContext ?: return
        val share = Any()
        // Anything newly chosen ends a share that is still looking for its device, and a device tapped while the files
        // chosen before were cleaned: these are not what it was tapped for.
        latestShare = if (target != null) share else null
        waitingForCleaning = null
        if (target != null) {
            // The device chosen now is the one these go to, not one tapped earlier that still waited for files.
            pendingReceiver = null
            pendingTurboOffer = null
        }
        selectionWorker.execute {
            // Access to a file shared from another app ends with the screen it came to; waiting in a send, it has to last longer.
            val fleeting = uris.filter { uri ->
                runCatching {
                    context.contentResolver.takePersistableUriPermission(uri, android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }.isFailure && uri.scheme == "content"
            }
            // Files that may have to wait (a send runs, or the phone is busy) keep their access while they do.
            if (addedFiles.waiting != null || _state.value.busy) sharedGrants.hold(fleeting).forEach { SharedFilesService.hold(context, it) }
            var stoppedApp: String? = null
            val found = uris.mapNotNull { uri ->
                runCatching {
                    resolveSize(context, selectedFile(context, uri))
                }.onFailure {
                    AppLog.w("Couldn't read a chosen file", it)
                    if (it is com.fastshare.android.transfer.OtherAppFiles.AppStopped) stoppedApp = it.app
                }.getOrNull()
            }
            val fetched = downloadFromClouds(context, found)
            val readable = fetched.files
            val cleaned = withoutLocation(context, readable)
            val selected = cleaned.files
            val unreadable = uris.size - readable.size
            val notice = fetched.problem ?: stoppedApp?.let { stoppedMessage(it, unreadable) }
                ?: if (unreadable > 0) "FastShare couldn't read $unreadable of the chosen files." else null
            // Read once: asking clears the "no space" reason.
            val leftOut = locationNote(cleaned)
            if (selected.isEmpty()) {
                pickerCancelled()
                if (addedFiles.waiting != null) noteLeftOut(com.fastshare.android.model.LeftOutNote.unreadable(uris.size, leftOut), leftOut)
                else {
                    // Every chosen file was left out: the note shows on its own (this choice's, in place of any older one).
                    if (leftOut != null) setLeftOutNote(com.fastshare.android.model.LeftOutNote.Event.Chosen(leftOut))
                    // Said even with no note: nothing chosen and no word why looked like choosing didn't work at all.
                    if (notice != null) _state.update { it.copy(error = notice) }
                }
            }
            else {
                val chosen = applySelection(selected, notice = notice, target = target, leftOut = leftOut, unreadable = unreadable)
                if (chosen && target != null) sendWhenFound(context, target, selected, share)
            }
        }
    }

    /**
     * The share still looking for its device. Anything the person does meanwhile (another share or selection, a send, Stop,
     * clearing the files) sets it aside, so the files never go a second time or somewhere else.
     */
    @Volatile private var latestShare: Any? = null

    /**
     * Files shared to a paired device while the phone was busy (a send to another device, a receive), in line. Each goes to
     * its own device when the phone is free, never into another send, and is listed until it is sent or removed.
     */
    private val waitingShares = com.fastshare.android.transfer.WaitingShares<SelectedFile, TrustedDevice>()
    /** Waiting shares whose send ended with a Stop or a failure: they go only when the person taps Send now. */
    private val heldBack = java.util.concurrent.ConcurrentHashMap.newKeySet<Long>()
    /**
     * The files of the last send, only when every one of them reached every device it was meant for (the very list shown on
     * its result): a waiting share may take their place. Null otherwise, and from the moment another send starts.
     */
    @Volatile private var lastSentFiles: List<SelectedFile>? = null
    /** What the running send could not deliver to every device, as it ended. */
    @Volatile private var lastLeftOver: List<SelectedFile> = emptyList()
    /** The waiting share whose own send is running now. */
    @Volatile private var queuedSendRunning: Long? = null
    private val UNSENT_NOTE = "unsentShares"
    /** Shares lost to an earlier end of FastShare that the screen has not shown yet. */
    private val UNSENT_SHOW = "unsentSharesToShow"

    /** The screen shows the note about shares lost to an earlier end: it need not be kept any more. */
    fun unsentShown() {
        appContext?.getSharedPreferences(PREFS, Context.MODE_PRIVATE)?.edit()?.remove(UNSENT_SHOW)?.apply()
    }

    /** The person closed that note. */
    fun dismissUnsent() {
        unsentShown()
        _state.update { it.copy(unsentNotice = null) }
    }

    /** Certificate fingerprints of the devices the running send goes to, by the id each announced. */
    private val sendingFingerprints = java.util.concurrent.ConcurrentHashMap<String, String>()
    /** Names of the devices the running send goes to, by id. */
    private val sendingNames = java.util.concurrent.ConcurrentHashMap<String, String>()

    /** A send begins: its files and devices, and who those devices are, for files shared meanwhile. */
    private fun beginSend(files: List<SelectedFile>, receivers: List<NearbyReceiver>) {
        sendingFingerprints.clear()
        sendingNames.clear()
        receivers.forEach { sendingFingerprints[it.deviceId] = it.certificateFingerprint; sendingNames[it.deviceId] = it.displayName }
        lastSentFiles = null
        lastLeftOver = emptyList()
        addedFiles.begin(files, receivers.map { it.deviceId })
    }

    /**
     * The send ended. Well: the shares that waited go next, each to its own device. With a Stop or a failure, what was not
     * sent stays chosen as before, and the waiting shares stay listed until the person sends or removes them.
     */
    private fun sendEnded(endedWell: Boolean) {
        val delivered = com.fastshare.android.transfer.WaitingShares.deliveredToAll(_state.value.selectedFiles, endedWell, lastLeftOver)
        lastSentFiles = delivered
        val queued = queuedSendRunning
        queuedSendRunning = null
        if (queued != null) {
            // A waiting share's own send: it leaves the line only now, and only if all of its own files got through (files
            // added to that send and left over stay chosen, as for any send).
            val share = waitingShares.sending?.takeIf { it.id == queued }
            if (share != null && com.fastshare.android.transfer.WaitingShares.shareDelivered(share.files, lastLeftOver)) {
                waitingShares.finished(queued, sent = true)
            } else backInLine(queued, afterItsSend = true)
        }
        if (delivered == null) waitingShares.all.forEach { heldBack.add(it.id) }
        showWaiting()
        sendWaiting()
    }

    /**
     * A waiting share's send did not get through (cancelled, not found, failed): it goes back to its place in the line. Its
     * files are listed again, so they are not also left chosen. [afterItsSend]: what is chosen is what its own send left,
     * so its files are taken out of that. Otherwise only its own list is, if it is still the one chosen: files chosen since
     * belong to someone else's choice, even when some are the same.
     */
    private fun backInLine(id: Long, afterItsSend: Boolean = false) {
        val share = waitingShares.sending?.takeIf { it.id == id } ?: return
        waitingShares.finished(id, sent = false)
        heldBack.add(id)
        _state.update { s ->
            when {
                afterItsSend -> s.copy(selectedFiles = s.selectedFiles.filterNot { it in share.files })
                s.selectedFiles === share.files -> s.copy(selectedFiles = emptyList())
                else -> s
            }
        }
        showWaiting()
    }

    private fun showWaiting() {
        val list = waitingShares.waiting.map { com.fastshare.android.model.WaitingShareInfo(it.id, it.target.name, it.files.size) }
        _state.update { it.copy(waitingShares = list) }
        // Only names and counts are kept: if FastShare is ended, these files can't be opened again anyway.
        appContext?.getSharedPreferences(PREFS, Context.MODE_PRIVATE)?.edit()
            ?.putString(UNSENT_NOTE, com.fastshare.android.model.ShareTargets.unsentNote(waitingShares.all.map { it.target.name to it.files.size }))?.apply()
    }

    /** Whether a waiting share may become the chosen files now, without pushing aside files that were not sent. */
    private fun freeForWaiting(): Boolean {
        val s = _state.value
        return !s.busy && multiSend == null && addedFiles.sendingTo.isEmpty() && latestShare == null &&
            com.fastshare.android.transfer.WaitingShares.mayReplaceChosen(s.selectedFiles, lastSentFiles)
    }

    /** Sends the first waiting share that may go by itself, when the phone is free. */
    @Synchronized
    private fun sendWaiting() {
        if (!freeForWaiting()) return
        val share = waitingShares.startFirst { it.id !in heldBack } ?: return
        startWaiting(share)
    }

    /** "Send now" on a waiting share. */
    @Synchronized
    fun sendWaitingNow(id: Long) {
        val s = _state.value
        when {
            s.busy -> _state.update { it.copy(error = "Wait for the current transfer to finish.") }
            latestShare != null -> _state.update { it.copy(error = "Wait until FastShare has found the device it is looking for.") }
            !freeForWaiting() -> _state.update { it.copy(error = "Send or clear the chosen files first.") }
            else -> waitingShares.start(id)?.let { heldBack.remove(it.id); startWaiting(it) }
        }
    }

    /** "Remove" on a waiting share: it is not sent, and its files are let go. */
    fun removeWaiting(id: Long) {
        if (waitingShares.remove(id)) heldBack.remove(id)
        showWaiting()
        dropUnusedCopies()
    }

    private fun startWaiting(share: com.fastshare.android.transfer.WaitingShares.Share<SelectedFile, TrustedDevice>) {
        val context = appContext ?: return waitingShares.finished(share.id, sent = false)
        val token = Any()
        latestShare = token
        pendingReceiver = null
        pendingTurboOffer = null
        // A device tapped while photos were being cleaned was for the files chosen then, never for this share's.
        waitingForCleaning = null
        AppLog.i("Phase: a waiting share goes to ${share.target.name}")
        _state.update {
            it.copy(selectedFiles = share.files, addedNotice = null, error = null, transfer = null, doneTitle = null,
                turboSummary = null, activeDeviceId = null)
        }
        showWaiting()
        Thread({
            // Whatever happens, a share whose send did not start is never left half out of the line.
            var started = false
            try {
                val files = cleanedShareFiles(context, share, token) ?: return@Thread
                started = sendWhenFound(context, share.target, files, token, queued = share.id)
            } finally {
                if (!started) backInLine(share.id)
            }
        }, "FastShare-WaitingShare").start()
    }

    /**
     * A waiting share's own files, ready to go. With "Send location with photos and videos" off, photos and videos that still have their location
     * (shared while the switch was off) are swapped for copies first, on the selection thread like any choice; the share keeps
     * the copies, in its place in line. Null when it must not go now: something else was chosen meanwhile (it goes back in
     * line), or every photo had to be left out (the share ends, and says so).
     */
    private fun cleanedShareFiles(context: Context, share: com.fastshare.android.transfer.WaitingShares.Share<SelectedFile, TrustedDevice>, token: Any): List<SelectedFile>? {
        if (_state.value.sendLocation || !locationCopies.needsCleaning(share.files)) return share.files
        AppLog.i("Phase: removing location from the photos of a waiting share")
        val result = runCatching {
            // The share takes its copies on the selection thread itself, so no clean-up queued meanwhile can delete them first.
            selectionWorker.submit<com.fastshare.android.transfer.LocationCopies.Cleaned> {
                withoutLocation(context, share.files).also { waitingShares.replace(share.id, it.files) }
            }.get()
        }.getOrElse {
            AppLog.w("Couldn't remove location from a waiting share", it)
            return null
        }
        val cleaned = result.files
        val leftOut = locationNote(result)
        if (cleaned.isEmpty()) {
            // Nothing left that may go: the share is over, rather than tried again and again.
            waitingShares.finished(share.id, sent = true)
            heldBack.remove(share.id)
            if (latestShare === token) latestShare = null
            _state.update { s ->
                val chosen = s.selectedFiles === share.files
                val said = com.fastshare.android.model.LeftOutNote.forWaitingShare(s.leftOutNote, leftOut, chosen, nothingSentTo = share.target.name)
                s.copy(selectedFiles = if (chosen) emptyList() else s.selectedFiles, error = said.message, leftOutNote = said.note)
            }
            showWaiting()
            dropUnusedCopies()
            sendWaiting()
            return null
        }
        // The copies take the originals' place on screen, unless something else was chosen meanwhile.
        var chosen = false
        _state.update { s ->
            chosen = latestShare === token && s.selectedFiles === share.files
            val said = com.fastshare.android.model.LeftOutNote.forWaitingShare(s.leftOutNote, leftOut, chosen, nothingSentTo = null)
            (if (chosen) s.copy(selectedFiles = cleaned) else s).copy(leftOutNote = said.note, error = said.message ?: s.error)
        }
        showWaiting()
        return if (chosen) cleaned else null
    }

    /** The paired device a share sheet id stands for, or null when it is not (or no longer) paired. */
    fun shareTarget(id: String?): TrustedDevice? = appContext?.let {
        com.fastshare.android.model.ShareTargets.match(ShareShortcuts.key(it), id, trust?.all.orEmpty())
    }

    /**
     * Sends [files] to [device] if it can be reached; otherwise they stay chosen (or, for the waiting share [queued], go
     * back in line) and a message says so. True when the send started.
     */
    private fun sendWhenFound(context: Context, device: TrustedDevice, files: List<SelectedFile>, share: Any, queued: Long? = null): Boolean {
        val receiver = locate(context, device)
        // Something else was chosen, cleared or started meanwhile, or the device was removed: that stands.
        val now = _state.value
        if (latestShare !== share) return false
        // This share is dealt with now, whatever comes next, so it never holds up the shares waiting behind it.
        latestShare = null
        if (now.selectedFiles != files) return false
        // Removed meanwhile, or something else started moving (files arriving): these stay, and say so.
        if (now.busy || trust?.isTrusted(device.fingerprint) != true) {
            _state.update { it.copy(error = if (queued != null) com.fastshare.android.model.ShareTargets.stillWaiting(device.name)
                else com.fastshare.android.model.ShareTargets.notSentYet(device.name)) }
            return false
        }
        if (receiver == null) {
            _state.update { it.copy(error = if (queued != null) com.fastshare.android.model.ShareTargets.stillWaiting(device.name)
                else com.fastshare.android.model.ShareTargets.notFound(device.name)) }
            return false
        }
        AppLog.i("Phase: shared to ${device.name}")
        // Listed, so the finished send is recorded in History under this device's name even when no search has run.
        _state.update { s ->
            if (s.nearbyReceivers.any { it.certificateFingerprint == device.fingerprint }) s
            else s.copy(nearbyReceivers = (s.nearbyReceivers + receiver).sortedBy { it.displayName.lowercase() })
        }
        queuedSendRunning = queued
        val started = sendTo(receiver)
        if (!started) queuedSendRunning = null
        return started
    }

    /** Where a paired device is now: where it was last seen if it answers there, else what a short search finds. */
    private fun locate(context: Context, device: TrustedDevice): NearbyReceiver? {
        val known = device.address?.let { NearbyReceiver(device.deviceId, device.name, it, device.port, device.deviceId, device.fingerprint, platform = device.platform) }
        val listed = _state.value.nearbyReceivers.firstOrNull { it.certificateFingerprint == device.fingerprint }
        listOfNotNull(listed, known).distinctBy { it.address to it.port }.firstOrNull(::reachable)?.let { return it }
        // No Wi-Fi at all: a paired PC is still reached over Bluetooth, as when it is tapped in the list.
        val noWifi = runCatching { com.fastshare.android.network.currentWifiAddress(context) == null }.getOrDefault(false)
        if (noWifi) return (listed ?: known)?.takeIf { !it.isPhone && device.linkSecret != null && _state.value.useBluetooth }
        return runCatching { LanDiscoveryService().discover(_state.value.receiverSession?.deviceId.orEmpty(), 2_500) { } }.getOrElse { emptyList() }
            .firstOrNull { it.certificateFingerprint == device.fingerprint }
            // Or the screen's own search, running at the same time, heard it.
            ?: _state.value.nearbyReceivers.firstOrNull { it.certificateFingerprint == device.fingerprint }?.takeIf(::reachable)
    }

    /**
     * Send clipboard: sends copied text to the paired device you last sent to, the same way shared text goes (a small
     * text file the other side copies to its clipboard). Returns the short message to show.
     */
    fun sendClipboard(text: String?): String {
        val context = appContext ?: return "FastShare is still starting. Try again."
        val state = _state.value
        val plan = com.fastshare.android.model.ClipboardSend.plan(text, trust?.all.orEmpty(), state.history)
        if (plan !is com.fastshare.android.model.ClipboardPlan.Send) return com.fastshare.android.model.ClipboardSend.message(plan)
        // Choosing files while a transfer runs is refused without a word, so say it here instead of claiming it was sent.
        if (state.busy) return "Wait for the current transfer to finish"
        val device = plan.device
        val receiver = state.nearbyReceivers.firstOrNull { it.certificateFingerprint == device.fingerprint }
            ?: device.address?.let { NearbyReceiver(device.deviceId, device.name, it, device.port, device.deviceId, device.fingerprint, platform = device.platform) }
            ?: return "${device.name} isn't reachable right now"
        val file = com.fastshare.android.model.TextShare.createFile(context, plan.text)
            ?: return com.fastshare.android.model.ClipboardSend.message(com.fastshare.android.model.ClipboardPlan.NothingCopied)
        AppLog.i("Phase: send clipboard to ${device.name} (${plan.text.length} characters)")
        // Listed, so the finished send is recorded in History under this device's name even when no search has run.
        _state.update { s ->
            if (s.nearbyReceivers.any { it.certificateFingerprint == device.fingerprint }) s
            else s.copy(nearbyReceivers = (s.nearbyReceivers + receiver).sortedBy { it.displayName.lowercase() })
        }
        pendingReceiver = receiver
        selectUris(listOf(Uri.fromFile(file)))
        return com.fastshare.android.model.ClipboardSend.message(plan)
    }

    /** Sends a whole folder. Each file keeps its place inside the folder on the receiver. */
    fun selectFolder(tree: Uri) {
        val context = appContext ?: return
        runCatching {
            context.contentResolver.takePersistableUriPermission(tree, android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        _state.update { it.copy(status = "Reading folder…") }
        Thread({
            val files = runCatching { FolderReader.read(context, tree) }.getOrElse { emptyList() }
            if (files.isEmpty()) {
                _state.update { it.copy(error = "That folder has no files to send") }
            } else if (files.size > 10_000) {
                _state.update { it.copy(error = "Choose a folder with up to 10,000 files") }
            } else {
                // A file that can't be read is left out (and said so) rather than stopping the whole folder.
                val fetched = downloadFromClouds(context, files.mapNotNull { file -> runCatching { resolveSize(context, file) }.getOrNull() })
                val readable = fetched.files
                if (readable.isEmpty()) _state.update { it.copy(error = fetched.problem ?: "FastShare couldn't read the files in that folder") }
                else {
                    // Folder photos are not cleaned (a folder can hold thousands): said plainly while the switch is on.
                    val keepsLocation = !_state.value.sendLocation && readable.any { com.fastshare.android.model.PhotoPrivacy.isCleanable(it.name, it.mimeType) }
                    val aside = if (keepsLocation) com.fastshare.android.model.PhotoPrivacy.FOLDER_NOTICE else null
                    applySelection(readable, notice = listOfNotNull(
                        fetched.problem ?: if (readable.size < files.size) "Left out ${files.size - readable.size} files FastShare couldn't read." else null,
                        aside,
                    ).joinToString(" ").ifEmpty { null }, unreadable = files.size - readable.size, aside = aside)
                }
            }
        }, "FastShare-Folder").start()
    }

    /**
     * Some apps share files without a size. The size is read from the file itself, or, as a last
     * resort, the file is copied into private storage first so it can still be sent and verified.
     */
    private fun resolveSize(context: Context, file: SelectedFile): SelectedFile {
        // A file in a cloud is downloaded whole before it goes (downloadFromClouds), which measures it.
        if (file.sizeKnown || !com.fastshare.android.transfer.OtherAppFiles.isOnThisPhone(context, file.uri)) return file
        measuredSize(context, file.uri)?.let { return file.copy(size = it, sizeKnown = true) }
        return runCatching {
            val directory = java.io.File(context.cacheDir, "shared/${UUID.randomUUID()}").apply { mkdirs() }
            val copy = java.io.File(directory, file.name)
            requireNotNull(com.fastshare.android.transfer.OtherAppFiles.openInput(context, file.uri)).use { input ->
                copy.outputStream().use { output -> input.copyTo(output, 1024 * 1024) }
            }
            file.copy(uri = Uri.fromFile(copy), size = copy.length(), sizeKnown = true)
        }.getOrElse { error ->
            // Nothing could be read at all: say so now instead of showing "0 B" and failing at send.
            throw java.io.IOException("Couldn't read ${file.name}", error)
        }
    }

    /** The chosen files after [downloadFromClouds]; [problem] says why some are missing, or null. */
    private class Fetched(val files: List<SelectedFile>, val problem: String?)

    private fun stoppedMessage(app: String, count: Int): String =
        "$app stopped while FastShare was getting ${if (count == 1) "a file" else "$count files"} from it. Choose ${if (count == 1) "it" else "them"} again."

    /**
     * Files in a cloud (Jio Cloud, Google Drive, Google Photos...) are downloaded into FastShare's own storage first, then
     * sent from there, so a send never depends on the cloud app staying up. Files already on this phone are kept as they
     * are. "Downloading 2 files from Jio Cloud… 40%" shows meanwhile. A file that can't be downloaded is left out.
     */
    private fun downloadFromClouds(context: Context, files: List<SelectedFile>): Fetched {
        val cloud = files.filterNot { OtherAppFiles.isOnThisPhone(context, it.uri) }
        if (cloud.isEmpty()) return Fetched(files, null)
        val app = OtherAppFiles.appName(context, cloud.first().uri)
        val sized = cloud.all { it.sizeKnown && it.size > 0 }
        val total = if (sized) cloud.sumOf { it.size } else 0L
        val count = if (cloud.size == 1) "a file" else "${cloud.size} files"
        if (sized && total > context.cacheDir.usableSpace - 200L * 1024 * 1024) {
            return Fetched(files - cloud.toSet(), "There isn't enough space on this phone to download $count from $app first.")
        }
        val title = "Downloading $count from $app…"
        _state.update { it.copy(fetching = title) }
        AppLog.i("Phase: downloading ${cloud.size} file(s) from a cloud app first")
        val done = HashMap<Uri, SelectedFile>()
        var stopped = 0
        var failed = 0
        var before = 0L
        var shown = -1L
        try {
            for (file in cloud) {
                // A Google Docs, Sheets or Slides file is downloaded as a real file (an Office file or a PDF); the size
                // its app gave is the document's, not the export's, so it isn't held to it.
                val export = runCatching { OtherAppFiles.exportFor(context, file.uri) }
                val into = OtherAppFiles.downloadFile(context,
                    export.getOrNull()?.let { com.fastshare.android.transfer.CloudExport.nameFor(file.name, it.extension) } ?: file.name)
                runCatching {
                    val asked = export.getOrThrow()
                    OtherAppFiles.download(context, file.uri, into,
                        expected = file.size.takeIf { asked == null && file.sizeKnown && it > 0 },
                        type = asked?.mimeType ?: "*/*") { copied ->
                        // Whole percents when every size is known, otherwise megabytes so far.
                        val now = if (sized) minOf(99L, (before + copied) * 100 / total) else (before + copied) / 1_000_000
                        if (now != shown) {
                            shown = now
                            _state.update { it.copy(fetching = if (sized) "$title $now%" else "$title $now MB") }
                        }
                    }
                }.onSuccess { size ->
                    val asked = export.getOrNull()
                    done[file.uri] = file.copy(uri = Uri.fromFile(into), name = into.name, size = size, sizeKnown = true,
                        mimeType = asked?.mimeType ?: file.mimeType)
                    before += size
                }.onFailure { error ->
                    AppLog.w("Couldn't download a chosen file from a cloud app", error)
                    if (error is OtherAppFiles.AppStopped) stopped++ else failed++
                    before += file.size
                }
            }
        } finally {
            _state.update { it.copy(fetching = null) }
        }
        val problem = when {
            stopped > 0 -> stoppedMessage(app, stopped + failed)
            failed > 0 -> "FastShare couldn't download ${if (failed == 1) "a file" else "$failed files"} from $app."
            else -> null
        }
        return Fetched(files.mapNotNull { if (OtherAppFiles.isOnThisPhone(context, it.uri)) it else done[it.uri] }, problem)
    }

    /** [files] wait in line for [target]; [notice] says what for. */
    private fun hold(files: List<SelectedFile>, target: TrustedDevice, notice: String) {
        waitingShares.hold(files, target)
        AppLog.i("Phase: shared to ${target.name}; waiting until the phone is free")
        _state.update { it.copy(addedNotice = notice) }
        showWaiting()
        // The phone may have become free in the meantime.
        sendWaiting()
    }

    /** True when [selected] became the chosen files; false when they joined the running send or have to wait. */
    private fun applySelection(selected: List<SelectedFile>, notice: String? = null, target: TrustedDevice? = null,
                               leftOut: com.fastshare.android.model.LeftOutNote? = null, unreadable: Int = 0, aside: String? = null): Boolean {
        // A send is running: these go next, to the same devices, and what is being sent stays as it is.
        // (Not copied text meant for its own device: that one is told to wait, below.)
        // Shared to one device while files go to another: never to that other one. They wait for it to end instead.
        val join = if (pendingReceiver != null) com.fastshare.android.transfer.AddedFiles.Join.NoSend
        else addedFiles.addIf(selected) { ids -> com.fastshare.android.model.ShareTargets.joins(target?.fingerprint, ids.map(sendingFingerprints::get)) }
        when (join) {
            com.fastshare.android.transfer.AddedFiles.Join.Joined -> {
                // What was left out goes into the send's tally (unreadable files too), so a later part's count keeps it.
                val added = com.fastshare.android.model.LeftOutNote.route(com.fastshare.android.model.LeftOutNote.SelectionPath.JoinedRunningSend, null, leftOut).added
                tallyAdded(unreadable, added, aside, addedCount = { addedFiles.waiting })
                return false
            }
            com.fastshare.android.transfer.AddedFiles.Join.Refused -> {
                routeLeftOut(com.fastshare.android.model.LeftOutNote.SelectionPath.HeldForDevice, leftOut)
                val names = addedFiles.sendingTo.map { sendingNames[it] ?: "" }
                hold(selected, requireNotNull(target), com.fastshare.android.model.ShareTargets.waitingFor(names))
                return false
            }
            com.fastshare.android.transfer.AddedFiles.Join.NoSend -> Unit
        }
        // Shared to a device while something else moves (a receive, a send with a scanned code): it waits for the phone.
        if (target != null && _state.value.busy) {
            routeLeftOut(com.fastshare.android.model.LeftOutNote.SelectionPath.HeldForDevice, leftOut)
            hold(selected, target, com.fastshare.android.model.ShareTargets.waitingFor(emptyList()))
            return false
        }
        // Files shared in while a transfer is running must not disturb it (its receiver, progress and summary).
        if (_state.value.busy) {
            routeLeftOut(com.fastshare.android.model.LeftOutNote.SelectionPath.Busy, leftOut)
            pendingReceiver = null
            _state.update { it.copy(error = "Wait for the current transfer to finish, then share those files again.") }
            return false
        }
        // New files go straight in, even from the "Sent" screen: no need to tap Done or reopen the app first.
        // The new choice's own note (or none) replaces the old one.
        _state.update { it.copy(selectedFiles = selected, error = notice, addedNotice = null, transfer = null, doneTitle = null, turboSummary = null, activeDeviceId = null,
            leftOutNote = com.fastshare.android.model.LeftOutNote.route(com.fastshare.android.model.LeftOutNote.SelectionPath.Chosen, it.leftOutNote, leftOut).note) }
        dropUnusedCopies()
        val tapped = pendingReceiver
        if (tapped != null && selected.isNotEmpty()) {
            pendingReceiver = null
            sendTo(tapped)
            return true
        }
        val pending = pendingTurboOffer
        if (pending != null && selected.isNotEmpty()) {
            pendingTurboOffer = null
            runTurbo(pending)
        }
        return true
    }

    /** The file picker closed without a choice: forget the device or code that was waiting for files. */
    fun pickerCancelled() {
        pendingReceiver = null
        pendingTurboOffer = null
        // Closing the picker opened with Add leaves the running send's own status alone.
        _state.update { if (it.addedCount != null) it else it.copy(turboStatus = null) }
    }

    fun clearSelection() {
        latestShare = null
        waitingForCleaning = null
        _state.update { it.copy(selectedFiles = emptyList(), transfer = null, addedNotice = null,
            leftOutNote = com.fastshare.android.model.LeftOutNote.after(it.leftOutNote, com.fastshare.android.model.LeftOutNote.Event.SelectionCleared)) }
        dropUnusedCopies()
        // Nothing chosen any more: a share waiting for its device can go.
        sendWaiting()
    }

    /** The × on the "left out" note: it goes, and nothing else changes. */
    fun closeLeftOutNote() = setLeftOutNote(com.fastshare.android.model.LeftOutNote.Event.Closed)

    /** A choice that did not become the chosen files still says what of it was left out. */
    private fun routeLeftOut(path: com.fastshare.android.model.LeftOutNote.SelectionPath, leftOut: com.fastshare.android.model.LeftOutNote?) {
        if (leftOut == null) return
        _state.update { it.copy(leftOutNote = com.fastshare.android.model.LeftOutNote.route(path, it.leftOutNote, leftOut).note) }
    }

    private fun setLeftOutNote(event: com.fastshare.android.model.LeftOutNote.Event) {
        _state.update { it.copy(leftOutNote = com.fastshare.android.model.LeftOutNote.after(it.leftOutNote, event)) }
    }

    /** Takes one wrongly chosen file out of the selection. */
    fun removeSelected(uri: android.net.Uri) {
        _state.update { s -> s.copy(selectedFiles = s.selectedFiles.filterNot { it.uri == uri }) }
        dropUnusedCopies()
        sendWaiting()
    }

    /** Takes a whole chosen folder (by its top-level name) out of the selection. */
    fun removeSelectedFolder(name: String) {
        _state.update { s -> s.copy(selectedFiles = s.selectedFiles.filterNot { it.folder?.substringBefore('/') == name }) }
        sendWaiting()
    }

    fun findNearbyReceivers() {
        val context = appContext ?: return
        if (_state.value.scanningForReceivers) return
        val localId = _state.value.receiverSession?.deviceId.orEmpty()
        // Keep the current list on screen while searching, so devices don't flicker away.
        // Your own PCs show up at once, before the search finishes, so you can tap straight away.
        val mine = trust?.all.orEmpty().filter { it.address != null && heardRecently(it.fingerprint) }
            .map { NearbyReceiver(it.deviceId, it.name, it.address!!, it.port, it.deviceId, it.fingerprint, platform = it.platform) }
        _state.update {
            it.copy(scanningForReceivers = true,
                nearbyReceivers = if (it.nearbyReceivers.isEmpty()) mine.sortedBy { peer -> peer.displayName.lowercase() } else it.nearbyReceivers)
        }
        // Your PC is known already: start forming the link now, not after the search.
        maybeHoldLink()
        Thread({
            val scanStart = android.os.SystemClock.elapsedRealtime()
            // Each device shows up the moment it answers, not when the whole search ends.
            val heard = runCatching {
                LanDiscoveryService().discover(localId, 2_500) { peer ->
                    lastHeard[peer.certificateFingerprint] = android.os.SystemClock.elapsedRealtime()
                    _state.update { s ->
                        val others = s.nearbyReceivers.filter { it.deviceId != peer.deviceId && it.certificateFingerprint != peer.certificateFingerprint }
                        s.copy(nearbyReceivers = (others + peer).sortedBy { it.displayName.lowercase() })
                    }
                }
            }.getOrElse { emptyList() }
            AppLog.i("Phase: LAN scan found ${heard.size} in ${android.os.SystemClock.elapsedRealtime() - scanStart} ms")
            // Paired devices stay listed while they sleep. Connecting to one wakes it.
            heard.forEach { lastHeard[it.certificateFingerprint] = android.os.SystemClock.elapsedRealtime() }
            // A paired device that didn't answer this time stays a little while (one scan can miss it), then
            // drops off. With no Wi-Fi at all, paired PCs stay so they can still be reached over Bluetooth.
            val noWifi = runCatching { com.fastshare.android.network.currentWifiAddress(context) == null }.getOrDefault(false)
            val remembered = trust?.all.orEmpty().filter { device ->
                device.address != null && heard.none { it.certificateFingerprint == device.fingerprint } &&
                    (heardRecently(device.fingerprint) || (noWifi && device.linkSecret != null && _state.value.useBluetooth))
            }.map { NearbyReceiver(it.deviceId, it.name, it.address!!, it.port, it.deviceId, it.fingerprint, platform = it.platform) }
            val peers = heard + remembered
            _state.update {
                it.copy(scanningForReceivers = false, nearbyReceivers = peers.sortedBy { peer -> peer.displayName.lowercase() },
                    status = if (peers.isEmpty()) "No PCs found. Open FastShare on your PC." else "Tap your PC to send.")
            }
            maybeHoldLink()
            // Test hook: sends once, not again on every later scan.
            val target = peers.firstOrNull { peer -> debugTarget?.let { peer.displayName.contains(it, ignoreCase = true) } ?: true }
            if (debugAutoSend && target != null) { debugAutoSend = false; sendTo(target) }
        }, "FastShare-LAN-Discovery").start()
    }

    /** The user tapped a nearby device. Files are chosen first if none are selected yet. */
    /** Double Snap: the device waiting for a double snap before its files are sent (the snap screen is open). */
    private val _snapTarget = kotlinx.coroutines.flow.MutableStateFlow<NearbyReceiver?>(null)
    val snapTarget: kotlinx.coroutines.flow.StateFlow<NearbyReceiver?> = _snapTarget

    fun tapDevice(receiver: NearbyReceiver) {
        latestShare = null
        if (_state.value.selectedFiles.isEmpty()) {
            pendingReceiver = receiver
            _state.update { it.copy(turboNeedsFiles = true) }
        } else if (appContext?.let { com.fastshare.android.snap.SnapSettings.load(it).sendOn } == true && !_state.value.sending) {
            _snapTarget.value = receiver
        } else {
            sendTo(receiver)
        }
    }

    /** The snap screen closed: send with or without the snap mark, or not at all. */
    fun finishSnapSend(send: Boolean, withSnap: Boolean) {
        val target = _snapTarget.value ?: return
        _snapTarget.value = null
        if (send) sendTo(target, withSnap)
    }

    fun stopTransfer() {
        AppLog.i("Phase: stop requested")
        latestShare = null
        waitingForCleaning = null
        cancelSend()
        cancelTurbo()
        // Incoming files over Wi-Fi stop too, and the floating card goes away.
        server?.cancelActive()
        OverlayCard.dismiss()
        com.fastshare.android.receive.ReceiveFx.dismiss()
        _state.update { it.copy(receivingSoon = false) }
    }

    fun dismissDone() {
        latestShare = null
        waitingForCleaning = null
        _state.update { it.copy(doneTitle = null, turboSummary = null, transfer = null, selectedFiles = emptyList(), error = null, activeDeviceId = null,
            receivedContact = null) }
        dropUnusedCopies()
        sendWaiting()
    }

    /** Copies of photos and videos without their location, made while "Send location with photos and videos" is off. */
    private val locationCopies = com.fastshare.android.transfer.LocationCopies()

    /** The address of the photo the user chose, for a file that is a copy without its location. */
    fun originalUri(uri: Uri): Uri = locationCopies.originalUri(uri)

    /** [files] with each photo swapped for a copy without its location when the switch is on, and how many had to be left out. */
    private fun withoutLocation(context: Context, files: List<SelectedFile>): com.fastshare.android.transfer.LocationCopies.Cleaned {
        if (_state.value.sendLocation) return com.fastshare.android.transfer.LocationCopies.Cleaned(files, 0)
        return locationCopies.clean(context, files)
    }

    /**
     * Chosen files change on this one thread, in order: photo copies are made and deleted here, so a copy is never deleted
     * before it reaches the selection, and quick taps on the recent photos are never lost.
     */
    private val selectionWorker = java.util.concurrent.Executors.newSingleThreadExecutor { Thread(it, "FastShare-Selection") }

    private val LOCATION_WAIT = "Removing location from photos and videos. Try again in a moment."

    /** Copies whose photo is no longer chosen (sent and cleared, removed or replaced) are deleted. Never during a send. */
    private fun dropUnusedCopies() {
        selectionWorker.execute {
            val s = _state.value
            if (!s.busy && !s.cleaningPhotos) {
                locationCopies.deleteUnused(inUse(s.selectedFiles))
                appContext?.let { com.fastshare.android.transfer.OtherAppFiles.deleteUnusedDownloads(it, inUse(s.selectedFiles)) }
            }
        }
    }

    /** The files still to go: those chosen, and those of the shares waiting in line (their copies are kept for them). */
    private fun inUse(selected: List<SelectedFile>): List<Uri> =
        (selected + waitingShares.files).map { it.uri }

    /**
     * Whether the chosen files may go now. With the switch on, a photo not yet cleaned (the switch was just turned on)
     * never goes with its location: cleaning starts, or is already running, and this says no.
     */
    private fun locationReady(phoneSends: Boolean = true): Boolean {
        if (!phoneSends) return true
        val s = _state.value
        val uncleaned = !s.sendLocation && locationCopies.needsCleaning(s.selectedFiles)
        if (!com.fastshare.android.model.PhotoPrivacy.sendMustWait(phoneSends, s.cleaningPhotos, !s.sendLocation, uncleaned)) return true
        if (!s.cleaningPhotos) remapSelection(enabled = true)
        return false
    }

    /** A send asked for while photos were being cleaned: how it was started, so it goes the same way when cleaning ends. */
    private class CleaningWait(val receiver: NearbyReceiver, val withSnap: Boolean, val viaTap: Boolean)

    /** The device tapped (or touched) while photos were being cleaned; sent to when cleaning ends, or forgotten. */
    @Volatile private var waitingForCleaning: CleaningWait? = null

    /**
     * "Send location with photos and videos" in Settings, off by default and saved. Photos and videos already chosen follow
     * it at once: on, they go back to the originals; off, they are swapped for copies without location. During a send
     * they are left as they are; every send checks the setting again before it starts.
     */
    /**
     * The note for the photos and videos [cleaned] left out, saying when it was for lack of storage space; null when none
     * were. Read once per cleaning: asking clears the "no space" reason.
     */
    private fun locationNote(cleaned: com.fastshare.android.transfer.LocationCopies.Cleaned): com.fastshare.android.model.LeftOutNote? =
        locationNote(cleaned.leftOutPhotos, cleaned.leftOutVideos)

    private fun locationNote(photos: Int, videos: Int): com.fastshare.android.model.LeftOutNote? {
        if (photos + videos <= 0) return null
        return com.fastshare.android.model.PhotoPrivacy.leftOutNotice(photos, videos, noSpace = locationCopies.takeNoSpace())
    }

    /**
     * Opens [file] to be sent (every send path comes through here, see SendSource). The switch is read now, not when the
     * send began: turned off during a send, the files still to go are cleaned at the size already announced, or not sent;
     * turned on, a photo or video from the phone's gallery is opened with its location when Android allows it.
     */
    private fun openForSending(context: Context, file: SelectedFile): java.io.InputStream {
        val ours = com.fastshare.android.transfer.NoLocationVideos.isOurs(file.uri)
        val sendLocation = _state.value.sendLocation
        val stillOriginal = !ours && locationCopies.needsCleaning(listOf(file))
        when (com.fastshare.android.model.ReadFrom.send(file.uri.toString(), sendLocation, stillOriginal)) {
            com.fastshare.android.model.LocationSetting.Open.WithoutLocation -> return com.fastshare.android.transfer.NoLocationVideos.open(context, file.uri)
            com.fastshare.android.model.LocationSetting.Open.CleanNow -> {
                AppLog.i("Phase: location switched off during the send; cleaning ${file.name} now")
                return locationCopies.openCleanedNow(context, file)
            }
            com.fastshare.android.model.LocationSetting.Open.WithLocation -> withLocation(context, file)?.let { return it }
            com.fastshare.android.model.LocationSetting.Open.AsItIs -> Unit
        }
        return com.fastshare.android.transfer.OtherAppFiles.openInput(context, file.uri) ?: throw java.io.FileNotFoundException("Could not open ${file.name}")
    }

    /**
     * The gallery's original bytes, location included: Android 10+ hides where a photo or video was taken from apps that
     * aren't allowed to see it (ACCESS_MEDIA_LOCATION) or don't ask for the original. Null when that isn't possible, or
     * when the original isn't the size already announced; then the file goes as Android gives it.
     */
    private fun withLocation(context: Context, file: SelectedFile): java.io.InputStream? {
        if (android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.Q) return null
        if (file.uri.authority != android.provider.MediaStore.AUTHORITY || !mediaLocationAllowed(context)) return null
        return runCatching {
            val descriptor = context.contentResolver.openFileDescriptor(android.provider.MediaStore.setRequireOriginal(file.uri), "r") ?: return null
            if (file.sizeKnown && descriptor.statSize >= 0 && descriptor.statSize != file.size) {
                descriptor.close()
                return null
            }
            android.os.ParcelFileDescriptor.AutoCloseInputStream(descriptor)
        }.onFailure { AppLog.w("Couldn't open ${file.name} with its location", it) }.getOrNull()
    }

    fun setSendLocation(enabled: Boolean) {
        appContext?.getSharedPreferences(PREFS, Context.MODE_PRIVATE)?.edit()?.putBoolean(SEND_LOCATION, enabled)?.apply()
        _state.update { it.copy(sendLocation = enabled) }
        if (_state.value.busy || _state.value.selectedFiles.isEmpty()) return
        remapSelection(enabled = !enabled)
    }

    /**
     * Swaps the chosen photos for copies without location (or back to the originals). Sends wait while this runs
     * (the device tapped meanwhile is sent to after it); the copies of photos switched back are deleted only once the
     * selection holds the originals again.
     */
    private fun remapSelection(enabled: Boolean) {
        val context = appContext ?: return
        _state.update { it.copy(cleaningPhotos = true) }
        selectionWorker.execute {
            try {
                val files = _state.value.selectedFiles
                var leftOutPhotos = 0
                var leftOutVideos = 0
                val replaced: Map<Uri, SelectedFile?> = files.associate { file ->
                    file.uri to if (!enabled) locationCopies.restore(listOf(file)).single()
                    else if (_state.value.sendLocation) file
                    else locationCopies.clean(context, listOf(file)).let {
                        leftOutPhotos += it.leftOutPhotos
                        leftOutVideos += it.leftOutVideos
                        it.files.firstOrNull()
                    }
                }
                val note = locationNote(leftOutPhotos, leftOutVideos)?.copy(notSent = true)
                _state.update { s ->
                    // A receive that started meanwhile doesn't stop the swap (the note and the chosen files agree);
                    // only a send moving these very files leaves them alone.
                    val r = com.fastshare.android.model.LeftOutNote.remapped(busy = s.busy, sending = s.sending || s.multiSend?.running == true,
                        files = s.selectedFiles, key = { it.uri }, replaced = replaced, current = s.leftOutNote, leftOut = note)
                    s.copy(selectedFiles = r.files, leftOutNote = r.note)
                }
            } catch (error: Throwable) {
                AppLog.w("Couldn't update the chosen photos for the location switch", error)
            } finally {
                _state.update { it.copy(cleaningPhotos = false) }
            }
            val s = _state.value
            if (!s.busy) locationCopies.deleteUnused(inUse(s.selectedFiles))
            // A device tapped while this ran gets the files now, through the usual tap on the main thread.
            // Nothing to send (all left out) or something else started: it is forgotten, never sent to later by itself.
            val waiting = waitingForCleaning
            waitingForCleaning = null
            _state.update { if (it.status == LOCATION_WAIT) it.copy(status = "Ready") else it }
            if (waiting != null && s.selectedFiles.isNotEmpty() && !s.busy) freshStart.post {
                sendTo(waiting.receiver, waiting.withSnap, waiting.viaTap)
                // A touch whose send could not start after all is over.
                if (waiting.viaTap && !_state.value.sendingByTap) tapSendOnce.ended(waiting.receiver.certificateFingerprint)
            }
        }
    }

    /** A tap on a photo in the recent photos strip: chooses it, or takes it out again. Taps are handled in order. */
    fun toggleRecentPhoto(uri: Uri) {
        val context = appContext ?: return
        if (_state.value.busy) return
        selectionWorker.execute {
            val s = _state.value
            if (s.busy) return@execute
            val chosen = s.selectedFiles.takeIf { s.doneTitle == null }.orEmpty().firstOrNull { originalUri(it.uri) == uri }
            if (chosen != null) {
                _state.update { st -> st.copy(selectedFiles = st.selectedFiles.filterNot { it.uri == chosen.uri }) }
                locationCopies.deleteUnused(inUse(_state.value.selectedFiles))
                return@execute
            }
            val file = runCatching { resolveSize(context, selectedFile(context, uri)) }
                .onFailure { AppLog.w("Couldn't read a recent photo", it) }.getOrNull()
            if (file == null) {
                _state.update { it.copy(error = "FastShare couldn't read that photo.") }
                return@execute
            }
            val result = withoutLocation(context, listOf(file))
            locationNote(result)?.let {
                setLeftOutNote(com.fastshare.android.model.LeftOutNote.Event.LeftOut(it))
                return@execute
            }
            // Added to what is chosen already (a finished send's files are not kept).
            val current = _state.value.let { if (it.doneTitle != null) emptyList() else it.selectedFiles }
            applySelection(current + result.files)
        }
    }

    /** The contact picked last, read again once Contacts access is given. */
    @Volatile private var lastContactUri: Uri? = null

    /** Reads the contact picked in Contacts and shows it, ready to choose what to send. */
    fun pickedContact(uri: Uri) {
        val context = appContext ?: return
        lastContactUri = uri
        Thread({
            val picked = runCatching { com.fastshare.android.transfer.ContactFiles.read(context, uri) }
                .onFailure { AppLog.w("Couldn't read the picked contact", it) }.getOrNull()
            if (picked == null) _state.update { it.copy(error = "FastShare couldn't read that contact.") }
            else _state.update { it.copy(contactDraft = picked.card, contactDraftComplete = picked.complete, error = null) }
        }, "FastShare-Contact").start()
    }

    fun rereadContact() {
        lastContactUri?.let(::pickedContact)
    }

    fun dismissContact() {
        _state.update { it.copy(contactDraft = null, contactDraftComplete = true) }
    }

    /** Writes the picked contact's ticked parts as a .vcf and chooses it, so a device can be tapped next. */
    fun chooseContact(fields: com.fastshare.android.model.ContactFields) {
        val context = appContext ?: return
        val card = _state.value.contactDraft ?: return
        selectionWorker.execute {
            val file = runCatching { com.fastshare.android.transfer.ContactFiles.write(context, card, fields) }
                .onFailure { AppLog.w("Couldn't write the contact card", it) }.getOrNull()
            if (file == null) {
                _state.update { it.copy(error = "FastShare couldn't make the contact card.") }
                return@execute
            }
            _state.update { it.copy(contactDraft = null, contactDraftComplete = true) }
            selectUris(listOf(Uri.fromFile(file)))
        }
    }

    fun dismissReceivedContact() {
        _state.update { it.copy(receivedContact = null) }
    }

    /** Tap to send: uses the direct link when the PC can open one, otherwise the shared Wi-Fi. */
    /** Double Snap: whether the send in progress was started with a double snap (marks the offer for catching). */
    @Volatile private var sendingWithSnap = false

    /** Tap to Share, sending side: another phone is touching this one and is being read. */
    fun tapHolding(holding: Boolean) {
        _state.update { if (it.tapHolding == holding) it else it.copy(tapHolding = holding) }
    }

    /** Tap to Share: the touched phone won't take files from this one now (it's busy, or takes files only from its own devices). */
    fun tapRefused() {
        AppLog.i("Phase: the touched phone isn't taking files from this one now")
        tapProblem("The other phone can't take files from this one right now.")
    }

    /** Tap to Share: the touched phone has a newer FastShare whose answer this one can't read. */
    fun tapNeedsUpdate() = tapProblem("The other phone has a newer FastShare. Update FastShare here to tap it.")

    private fun tapProblem(message: String) {
        _state.update { if (it.busy || it.selectedFiles.isEmpty()) it else it.copy(error = message) }
    }

    /** Tap to Share: tokens already acted on, so phones held together send once, not every time they are read. */
    private val tapTokens = com.fastshare.android.tap.TapTokens()

    /**
     * Tap to Share, sending side: the touched phone handed over how to reach it. Sends the chosen files there the usual way: to a
     * paired phone as always, to any other phone only after it accepts, over the direct link when that is worth it.
     */
    fun sendByTap(record: com.fastshare.android.tap.HandoverRecord) {
        val state = _state.value
        if (state.selectedFiles.isEmpty() || state.busy || state.doneTitle != null || state.tapConfirm != null) return
        // A device id is the first half of the certificate fingerprint; anything else did not come from FastShare.
        if (record.deviceId != record.certificateFingerprint.take(32)) return
        val fingerprint = record.certificateFingerprint
        // Phones held together are read again and again: one touch, one send (or one question).
        if (!tapSendOnce.mayStart(fingerprint) || !tapTokens.use(record.token)) return
        AppLog.i("Phase: phones touched (receiver on Wi-Fi = ${record.address != null}, can host a link = ${record.canHostDirectLink})")
        val address = record.address
        if (address == null) {
            tapSendOnce.ended(fingerprint)
            _state.update { it.copy(error = "${record.displayName} isn't on Wi-Fi. Connect both phones to the same Wi-Fi and try again.") }
            return
        }
        val known = state.nearbyReceivers.firstOrNull { it.certificateFingerprint == fingerprint }
        // What the touch just said is the freshest way to reach it; the name and photo already shown stay.
        val receiver = NearbyReceiver(record.deviceId, known?.displayName ?: record.displayName, address, record.port, record.sessionId,
            fingerprint, "android", known?.avatarTag)
        tapSendOnce.started(fingerprint)
        // Your own phone: at once. Any other phone: the person sees who it is first, since anything can answer a touch.
        if (trust?.get(fingerprint) != null) startTapSend(receiver)
        else openTapConfirm(receiver)
    }

    /** Shows "Send to <name>?" and closes it by itself (as Cancel) once it no longer fits; see [com.fastshare.android.tap.TapConfirmRule]. */
    private fun openTapConfirm(receiver: NearbyReceiver) {
        val files = _state.value.selectedFiles
        val openedAt = android.os.SystemClock.elapsedRealtime()
        _state.update { it.copy(tapConfirm = receiver) }
        controllerScope.launch {
            kotlinx.coroutines.withTimeoutOrNull(com.fastshare.android.tap.TapConfirmRule.TIMEOUT_MILLIS) {
                state.first { s ->
                    s.tapConfirm !== receiver || com.fastshare.android.tap.TapConfirmRule.shouldClose(
                        // The chosen photos swapped for copies without location are still the same choice.
                        openedAt, android.os.SystemClock.elapsedRealtime(), files.map { originalUri(it.uri) }, s.selectedFiles.map { originalUri(it.uri) },
                        receiving = s.transfer?.receiving == true || s.receivingSoon, incomingOffer = s.incomingOffer != null)
                }
            }
            if (takeTapConfirm(receiver)) {
                AppLog.i("Phase: Send to ${receiver.displayName}? closed by itself")
                tapSendOnce.ended(receiver.certificateFingerprint)
            }
        }
    }

    /** Clears "Send to <name>?" if it is still this one; true when it was. Safe against an answer arriving at the same moment. */
    private fun takeTapConfirm(receiver: NearbyReceiver? = null): Boolean {
        var taken = false
        _state.update {
            taken = it.tapConfirm != null && (receiver == null || it.tapConfirm === receiver)
            if (taken) it.copy(tapConfirm = null) else it
        }
        return taken
    }

    /** Tap to Share: the answer to "Send to <name>?" for a phone that isn't paired. */
    fun answerTapConfirm(send: Boolean) {
        val receiver = _state.value.tapConfirm ?: return
        if (!takeTapConfirm(receiver)) return
        if (send) startTapSend(receiver) else tapSendOnce.ended(receiver.certificateFingerprint)
    }

    private fun startTapSend(receiver: NearbyReceiver) {
        // Listed while it is sent to, so the sending screen can name it; the next scan keeps it only if it is really nearby.
        _state.update { s ->
            s.copy(nearbyReceivers = (s.nearbyReceivers.filterNot { it.deviceId == receiver.deviceId } + receiver).sortedBy { it.displayName.lowercase() })
        }
        sendTo(receiver, viaTap = true)
        // It didn't start (nothing chosen any more, or a file can't be read): the touch is over.
        if (!_state.value.sendingByTap) tapSendOnce.ended(receiver.certificateFingerprint)
    }

    /** Tap to Share: one send per touch, by the touched phone's certificate. */
    private val tapSendOnce = com.fastshare.android.tap.TapSendOnce()

    /**
     * Tap to Share, receiving side: what to hand over to a phone touching this one, or null to stay silent. Only while the receiver
     * is running and nothing else is moving, and never to a sender this phone would turn away ("Only my devices", or blocked).
     */
    fun tapHandover(senderFingerprint: String): com.fastshare.android.tap.HandoverRecord? {
        val context = appContext ?: return null
        val state = _state.value
        val session = state.receiverSession?.takeIf { server != null } ?: return null
        val paired = trust?.get(senderFingerprint) != null
        if (!paired && (onlyMyDevices() || com.fastshare.android.network.BlockList.get(context).isBlocked(senderFingerprint))) {
            AppLog.i("Phase: touched by a phone that isn't one of mine: not answering")
            return null
        }
        if (state.busy) return null
        AppLog.i("Phase: touched by another phone: handing over how to reach this one")
        val wifiDirect = context.packageManager.hasSystemFeature(android.content.pm.PackageManager.FEATURE_WIFI_DIRECT)
        return com.fastshare.android.tap.HandoverRecord(
            deviceId = session.deviceId, displayName = session.displayName, sessionId = session.sessionId,
            certificateFingerprint = session.certificateFingerprint, token = com.fastshare.android.tap.TapTokens.newToken(),
            address = session.address.takeIf(com.fastshare.android.tap.HandoverRecord::isUsableAddress), port = session.port,
            canHostDirectLink = wifiDirect && TurboLink.isSupported(),
        )
    }

    /** False when the send could not start. */
    fun sendTo(receiver: NearbyReceiver, withSnap: Boolean = false, viaTap: Boolean = false): Boolean {
        // A send started here, by hand or for a share, ends any other share still looking for its device.
        latestShare = null
        val context = appContext ?: return false
        val state = _state.value
        if (state.sending || state.turboActive || state.selectedFiles.isEmpty()) return false
        // Photos still being cleaned never go with their location: this device is sent to when cleaning ends (a touch
        // stays a touch). A waiting share's own send is not: it goes back in line, is never also sent from here, and
        // leaves a device tapped earlier for the same cleaning as it was.
        if (!locationReady()) {
            if (queuedSendRunning == null) waitingForCleaning = CleaningWait(receiver, withSnap, viaTap)
            _state.update { it.copy(status = LOCATION_WAIT) }
            return false
        }
        sendingWithSnap = withSnap
        if (state.selectedFiles.any { !it.sizeKnown }) {
            _state.update { it.copy(error = "FastShare can't read one of these files. Choose it again with Choose files.") }
            return false
        }
        sentShown = null
        firstProgressNanos = 0L
        stopFlag = java.util.concurrent.atomic.AtomicBoolean(false)
        // The tally and the notice built from it start over together.
        synchronized(addedTallyLock) {
            addedTally = com.fastshare.android.model.AddedLeftOut()
            beginSend(state.selectedFiles, listOf(receiver))
            // The results of an earlier send to several give way, so this device's own progress shows.
            _state.update { it.copy(addedCount = addedFiles.waiting, addedNotice = null, turboActive = true, turboSummary = null, doneTitle = null, transfer = null, error = null, activeDeviceId = receiver.deviceId, turboStatus = "Connecting to ${receiver.displayName}…", multiSend = null, sendingByTap = viaTap, tapHolding = false) }
        }
        Thread({
            var endedWell = false
            try {
                // A file that can't be opened any more would fail mid-send (and leave the other side waiting).
                if (dropUnreadable() && _state.value.selectedFiles.isEmpty()) return@Thread
                deliverWithAdded(context, receiver)
                endedWell = sentWell && !stopFlag.get()
            } catch (error: Throwable) {
                // A failed send shows a message; it must never take down background receiving with it.
                AppLog.w("Send failed", error)
                _state.update { it.copy(error = friendlySendError(error, receiver.displayName)) }
            } finally {
                // Nothing more goes by itself: files added meanwhile stay chosen.
                keepAdded(addedFiles.finish(emptyList(), stopped = true))
                // Whatever happened, the screen is usable again: no device left stuck on "Connecting".
                _state.update {
                    it.copy(addedCount = null, turboActive = false, turboStatus = null, sending = false, viaDirectLink = false, sendingByTap = false,
                        activeDeviceId = if (it.doneTitle != null) it.activeDeviceId else null)
                }
                // Done, declined, failed or stopped: the touched phone stays quiet a moment, so a touch still held doesn't send again.
                if (viaTap) tapSendOnce.ended(receiver.certificateFingerprint)
                sendEnded(endedWell)
            }
        }, "FastShare-TapToSend").start()
        return true
    }

    /** Files added to the send that is running, to one device or to several (by device id). */
    private val addedFiles = com.fastshare.android.transfer.AddedFiles<SelectedFile, String> { it.uri }
    /** Files shared from other apps whose access is kept until they are sent. */
    private val sharedGrants = com.fastshare.android.transfer.SharedGrants<Uri>()
    /** What this send had to leave out of the files added to it: unreadable ones, those left out for location, a folder's notice. */
    @Volatile private var addedTally = com.fastshare.android.model.AddedLeftOut()
    private val addedTallyLock = Any()

    /**
     * Adds to the tally and shows the notice built from all of it, in one locked step so an older notice never
     * overwrites a newer one (the send thread and the selection thread both add). [addedCount] goes with it when given.
     */
    private fun tallyAdded(unreadable: Int, noLocation: com.fastshare.android.model.LeftOutNote?, aside: String? = null,
                           addedCount: (() -> Int?)? = null) {
        synchronized(addedTallyLock) {
            if (unreadable > 0 || noLocation != null || aside != null) addedTally = addedTally.add(unreadable, noLocation, aside)
            val notice = addedTally.notice
            _state.update { s ->
                val withNotice = if (notice != null) s.copy(addedNotice = notice) else s
                if (addedCount != null) withNotice.copy(addedCount = addedCount()) else withNotice
            }
        }
    }

    private fun noteLeftOut(count: Int, noLocation: com.fastshare.android.model.LeftOutNote? = null) {
        if (count <= 0 && noLocation == null) return
        tallyAdded(count, noLocation)
    }

    /**
     * Files added to a running send follow the switch as it is when their part starts: with it on, their photos are cleaned
     * first, on the selection thread like any choice. Photos that can't be cleaned are left out (and counted).
     */
    private fun addedWithoutLocation(context: Context, files: List<SelectedFile>): Pair<List<SelectedFile>, com.fastshare.android.model.LeftOutNote?> {
        val (kept, leftOut) = com.fastshare.android.model.PhotoPrivacy.beforeSending(files, !_state.value.sendLocation, { locationCopies.needsCleaning(listOf(it)) }) { batch ->
            selectionWorker.submit<Pair<List<SelectedFile>, Int>> { withoutLocation(context, batch).let { it.files to it.leftOut } }.get()
        }
        if (leftOut <= 0) return kept to null
        // Copies keep their names and types, so the videos left out are the videos that did not come back.
        fun videos(list: List<SelectedFile>) = list.count { com.fastshare.android.model.VideoLocation.isVideo(it.name, it.mimeType) }
        val videos = (videos(files) - videos(kept)).coerceIn(0, leftOut)
        return kept to locationNote(leftOut - videos, videos)
    }

    /** Whether the files being sent to one device all arrived. */
    @Volatile private var sentWell = false
    /** After a direct link, how long the other side gets to close it before the added files ask for a new one. */
    private val ADDED_SETTLE_MILLIS = 1_000L

    /** Sends to the device, then whatever was added meanwhile, until nothing more is waiting. */
    private fun deliverWithAdded(context: Context, receiver: NearbyReceiver) {
        while (true) {
            sentWell = false
            deliver(context, receiver)
            if (sentWell && (addedFiles.waiting ?: 0) > 0 && _state.value.viaDirectLink && held == null) Thread.sleep(ADDED_SETTLE_MILLIS)
            val next = nextAdded(context, if (sentWell) listOf(receiver.deviceId) else emptyList(), stopFlag.get()) ?: return
            AppLog.i("Phase: sending ${next.files.size} added file(s) next")
            sendingWithSnap = false
            sentShown = null
            firstProgressNanos = 0L
            _state.update {
                it.copy(selectedFiles = next.files, addedCount = addedFiles.waiting, sending = false, transfer = null, doneTitle = null,
                    turboSummary = null, viaDirectLink = false, activeDeviceId = receiver.deviceId, turboStatus = "Connecting to ${receiver.displayName}…")
            }
        }
    }

    /** The files to send next (those that can still be read) and to which devices, or null when this send is over. */
    private fun nextAdded(context: Context, done: Collection<String>, stopped: Boolean): com.fastshare.android.transfer.AddedFiles.Next.FollowUp<SelectedFile, String>? {
        var next = addedFiles.finish(done, stopped)
        while (next is com.fastshare.android.transfer.AddedFiles.Next.FollowUp) {
            val (readable, lost) = com.fastshare.android.model.SelectionCheck.readableOnly(next.files) { canRead(context, it) }
            val (files, noLocation) = addedWithoutLocation(context, readable)
            noteLeftOut(lost, noLocation)
            if (files.isNotEmpty()) {
                // What stays chosen if this part does not get through is what it sent: the copies, not the originals.
                if (files != next.files) addedFiles.replaceRunning(files)
                return next.copy(files = files)
            }
            _state.update { it.copy(selectedFiles = emptyList()) }
            next = addedFiles.finish(next.devices, stopped = false)
        }
        keepAdded(next)
        return null
    }

    /** The send is over: what did not reach every device stays chosen. */
    private fun keepAdded(next: com.fastshare.android.transfer.AddedFiles.Next<SelectedFile, String>?) {
        val left = (next as? com.fastshare.android.transfer.AddedFiles.Next.Ended)?.stillChosen ?: return
        lastLeftOver = left
        _state.update {
            if (left.isEmpty() || it.selectedFiles == left) it
            else it.copy(selectedFiles = left, doneTitle = null, turboSummary = null)
        }
    }

    /**
     * Sends over the shared Wi-Fi immediately while a Wi-Fi Direct link forms in the background. Once the
     * link is up, the Wi-Fi send hands over between two chunks and the rest goes over the link, resuming
     * where Wi-Fi stopped. If Wi-Fi finishes first, the link is simply dropped.
     */
    private fun sendWhileLinking(context: Context, receiver: NearbyReceiver, p2p: com.fastshare.android.turbo.P2pHost,
                                 phase: (String) -> Unit) {
        val wifi = LanTransferClient(context, sendCallbacks)
        val link = java.util.concurrent.atomic.AtomicReference<Pair<TurboOffer, com.fastshare.android.turbo.TurboConnection>?>(null)
        val wifiDone = java.util.concurrent.atomic.AtomicBoolean(false)
        val linkSettled = CountDownLatch(1)
        Thread({
            runCatching {
                val offer = TurboRequestClient.request(receiver, p2p)
                phase("PC replied: ${offer?.ssid}")
                if (offer == null || !offer.pcReceives || !com.fastshare.android.turbo.P2pHost.isMarker(offer)) return@runCatching
                if (stopFlag.get() || wifiDone.get()) return@runCatching
                val connection = p2p.connection(20_000, stopFlag)
                link.set(offer to connection)
                linkSettled.countDown()
                val progress = _state.value.transfer
                val left = if (progress == null) Long.MAX_VALUE else progress.totalBytes - progress.completedBytes
                phase("link ready, ${left / 1_000_000} MB left")
                // A small remainder finishes faster over Wi-Fi than a switch would take.
                // Ready just as the head start ran out: let the Wi-Fi send get going, then move it.
                val waitUntil = android.os.SystemClock.elapsedRealtime() + 5_000
                while (!wifiDone.get() && !wifi.isSending() && android.os.SystemClock.elapsedRealtime() < waitUntil) Thread.sleep(100)
                if (!wifiDone.get() && wifi.isSending() && left > 64L * 1024 * 1024) wifi.handOff()
            }.onFailure { AppLog.w("Wi-Fi Direct link didn't form", it) }
            linkSettled.countDown()
        }, "FastShare-Linking").apply { isDaemon = true }.start()
        // A warm link forms in about 2 seconds, so it gets a short head start. Otherwise files start over
        // Wi-Fi at once, so nothing waits, and move onto the link once it's up.
        linkSettled.await(14, TimeUnit.SECONDS)
        link.get()?.let { (offer, connection) ->
            if (stopFlag.get()) { connection.close(); return }
            connection.use {
                _state.update { it.copy(turboStatus = "Direct link up with ${offer.pcName}", viaDirectLink = true) }
                phase("sent over Wi-Fi Direct: ${sendOverTurbo(context, offer, connection)}")
            }
            return
        }
        // While the phone is visible for Wi-Fi Direct its radio keeps hopping channels, which slows Wi-Fi.
        // If the PC hasn't linked within 12 seconds, stop that and let Wi-Fi have the radio to itself.
        Thread({
            val deadline = android.os.SystemClock.elapsedRealtime() + 12_000 // after the 14-second head start: 26 s in all
            while (link.get() == null && !wifiDone.get() && android.os.SystemClock.elapsedRealtime() < deadline) Thread.sleep(200)
            if (link.get() == null && !wifiDone.get()) {
                phase("link too slow; carrying on over Wi-Fi")
                p2p.close()
            }
        }, "FastShare-LinkWatch").apply { isDaemon = true }.start()

        val outcome = sendNow(receiver.address, receiver.port, receiver.sessionId, receiver.certificateFingerprint,
            receiver.displayName, wifi)
        wifiDone.set(true)
        phase("Wi-Fi part ended: $outcome")
        val linked = link.get()
        if (outcome == SendOutcome.MOVED && linked != null && !stopFlag.get()) {
            val (offer, connection) = linked
            // Give the PC a moment to close the Wi-Fi side before the same file resumes over the link.
            Thread.sleep(300)
            connection.use {
                _state.update { it.copy(turboStatus = "Direct link up with ${offer.pcName}", viaDirectLink = true) }
                phase("sent over Wi-Fi Direct: ${sendOverTurbo(context, offer, connection)}")
            }
            return
        }
        p2p.close()
        if (outcome == SendOutcome.NOT_STARTED || outcome == SendOutcome.MOVED) {
            _state.update { it.copy(error = friendlySendError(client?.lastError ?: lastSendError ?: java.io.IOException(), receiver.displayName)) }
        }
    }

    /** Tries the best route first and quietly falls back: Bluetooth, then the direct link, then Wi-Fi. */
    private fun deliver(context: Context, receiver: NearbyReceiver) {
        val t0 = android.os.SystemClock.elapsedRealtime()
        fun phase(name: String) = AppLog.i("Phase: $name at ${android.os.SystemClock.elapsedRealtime() - t0} ms")
        val paired = if (LanTransferServer.debugTreatAsStranger) null else trust?.get(receiver.certificateFingerprint)
        phase("send tapped")
        // The link is being formed right now (the app was only just opened): wait for it rather than
        // start a second one that would fight it. It's usually up within seconds.
        // Not started yet (tapped right away): start it now, so this send and every later one use it.
        // A link held with a different PC would be torn down later and take this send's link with it.
        // (Only when this send may use a direct link: sends to other phones go over Wi-Fi and leave it be.)
        held?.takeIf { it.fingerprint != receiver.certificateFingerprint && !receiver.isPhone }?.let { releaseHeld() }
        val bytes = _state.value.selectedFiles.sumOf { it.size }
        // Waiting for a link only pays off for big sends (or when Fastest is chosen); small files go now.
        val worthWaiting = com.fastshare.android.model.LinkChoice.worthDirectLink(_state.value.linkMode, bytes, receiver.isPhone)
        // A link still forming for a send that isn't worth one only slows that send down (both share the radio).
        if (!worthWaiting && held == null && holding.get()) {
            phase("not worth a direct link: stopping the one being formed")
            runCatching { formingHost?.close() }
        }
        if (held == null && paired != null && worthWaiting && !receiver.isPhone) maybeHoldLink(force = true, target = receiver)
        // The first link after the PC starts can take Windows up to ~30 s to form; later ones take 2-4.
        var linkTried = false
        if (held == null && worthWaiting && holding.get() && holdingFor == receiver.certificateFingerprint) {
            linkTried = true
            _state.update { it.copy(turboStatus = "Linking to ${receiver.displayName}…") }
            // Waiting only pays off while the wait is shorter than the time the faster link would save: about
            // 0.037 s per MB (Wi-Fi ~20 MB/s vs a direct link ~75 MB/s). A 40 MB file saves ~1.5 s, so it never
            // waits 40 s for the link (that made small sends take a minute); a multi-GB file still waits long.
            val patience = (bytes / (1024 * 1024) * 40L).coerceIn(2_000L, 40_000L)
            val until = android.os.SystemClock.elapsedRealtime() + patience
            while (held == null && holding.get() && !stopFlag.get() && android.os.SystemClock.elapsedRealtime() < until) Thread.sleep(100)
            phase("waited for the link being formed: ${held != null}")
        }
        held?.takeIf { it.fingerprint == receiver.certificateFingerprint && _state.value.linkMode != com.fastshare.android.model.LinkMode.WIFI }?.let { link ->
            phase("using the held direct link")
            _state.update { it.copy(turboStatus = "Direct link up with ${link.offer.pcName}") }
            val outcome = sendOverTurbo(context, link.offer, link.connection)
            phase("held link send: $outcome")
            // The link itself broke mid-send: let it go and finish over Wi-Fi, where the PC keeps what arrived.
            val broken = outcome == SendOutcome.FAILED && !stopFlag.get() && !link.host.stillLinked()
            if (outcome != SendOutcome.NOT_STARTED && !broken) return
            releaseHeld()
            if (broken) {
                phase("held link broke; finishing over Wi-Fi")
                _state.update { it.copy(turboStatus = null, viaDirectLink = false, error = null) }
                val resumed = sendNow(receiver.address, receiver.port, receiver.sessionId, receiver.certificateFingerprint, receiver.displayName)
                if (resumed == SendOutcome.NOT_STARTED) {
                    _state.update { it.copy(error = friendlySendError(client?.lastError ?: lastSendError ?: java.io.IOException(), receiver.displayName)) }
                }
                return
            }
        }
        // The Bluetooth route asks a PC to open a Wi-Fi network for this phone to join. A phone never does that, so for a phone
        // that is not on this Wi-Fi the Android "searching for devices" dialog would just hang for a minute and find nothing.
        if (paired?.linkSecret != null && !receiver.isPhone && !reachable(receiver).also { phase("reachable check = $it") }) {
            if (sendOverBluetooth(context, paired)) return
        }
        val files = _state.value.selectedFiles
        val total = files.sumOf { it.size }
        // The user's choice decides; small files go over Wi-Fi because setting up the link takes longer than they do.
        val worthLink = com.fastshare.android.model.LinkChoice.worthDirectLink(_state.value.linkMode, total, receiver.isPhone)
        // A link was just tried and couldn't form: a second attempt would only fight it, so Wi-Fi it is.
        if (worthLink && !linkTried && TurboLink.isSupported() && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && !stopFlag.get()) {
            // Not paired: they say yes first, and only then is the same direct link set up as for your own devices.
            var acceptedFirst = false
            if (paired == null) {
                when (askFirst(receiver, ::phase)) {
                    com.fastshare.android.network.LinkAnswer.ACCEPTED -> acceptedFirst = true
                    com.fastshare.android.network.LinkAnswer.DECLINED -> {
                        if (!stopFlag.get()) _state.update { it.copy(turboStatus = null, error = "${receiver.displayName} didn't accept the files.") }
                        else _state.update { it.copy(turboStatus = null) }
                        return
                    }
                    com.fastshare.android.network.LinkAnswer.UNAVAILABLE -> Unit
                }
                if (stopFlag.get()) { _state.update { it.copy(turboStatus = null) }; return }
            }
            // Your own PC: files start moving over Wi-Fi straight away while Wi-Fi Direct forms alongside,
            // and the rest moves onto the direct link once it's up. Nobody waits for the link.
            // Another phone: it opens a direct Wi-Fi link and this phone joins it (no router, no prompt).
            if (receiver.isPhone) {
                if (sendOverPhoneLink(context, receiver, ::phase)) return
            }
            val p2p = if ((paired != null || acceptedFirst) && !receiver.isPhone) com.fastshare.android.turbo.P2pHost.open(context) else null
            phase("Wi-Fi Direct visible = ${p2p != null}")
            if (p2p != null) {
                sendWhileLinking(context, receiver, p2p, ::phase)
                return
            }
            // Only PCs offer a direct link; asking another phone just fails.
            val offer = if (receiver.isPhone) null else runCatching { TurboRequestClient.request(receiver) }
                .onFailure { AppLog.w("Direct link request failed", it) }.getOrNull()
            if (offer != null && offer.pcReceives && !com.fastshare.android.turbo.P2pHost.isMarker(offer) && !stopFlag.get()) {
                val connection = runCatching { TurboLink.join(context, offer, timeoutMillis = 25_000, cancelled = stopFlag) }.getOrNull()
                if (connection != null) {
                    val outcome = connection.use {
                        _state.update { it.copy(turboStatus = "Direct link up with ${offer.pcName}") }
                        val target = connection.gateway?.hostAddress?.let { offer.copy(host = it) } ?: offer
                        sendOverTurbo(context, target, connection)
                    }
                    // Only a link that never got going falls back; a real failure or a cancel stays reported.
                    if (outcome != SendOutcome.NOT_STARTED) return
                }
            }
        }
        if (stopFlag.get()) return
        _state.update { it.copy(turboStatus = null, viaDirectLink = false) }
        val outcome = sendNow(receiver.address, receiver.port, receiver.sessionId, receiver.certificateFingerprint, receiver.displayName)
        if (outcome == SendOutcome.NOT_STARTED) {
            _state.update { it.copy(error = friendlySendError(client?.lastError ?: lastSendError ?: java.io.IOException(), receiver.displayName)) }
        }
    }

    /** A nearby PC tapped this phone. The phone's own prompts still guard the link and the files. */
    /**
     * Your PC has files picked and asks for the direct link before anyone taps Send. Allowed even with the
     * app closed (that's what makes sends from the PC fast then too), only for your own devices.
     */
    override fun onHoldRequested(peerFingerprint: String?, fromMyDevice: Boolean): Boolean {
        if (peerFingerprint == null || (!fromMyDevice &&
                (_state.value.onlyMyDevices || !LanTransferServer.linkGrants.allowsLink(peerFingerprint)))) return false
        if (!(appVisible || TransferService.running) || _state.value.linkMode == com.fastshare.android.model.LinkMode.WIFI) return false
        if (held?.fingerprint == peerFingerprint) return true
        val pc = _state.value.nearbyReceivers.firstOrNull { it.certificateFingerprint == peerFingerprint }
            ?: trust?.get(peerFingerprint)?.takeIf { it.address != null }
                ?.let { NearbyReceiver(it.deviceId, it.name, it.address!!, it.port, it.deviceId, it.fingerprint, platform = it.platform) }
            ?: return false
        if (!appVisible) heldReleaseAt = android.os.SystemClock.elapsedRealtime() + HELD_LINK_GRACE_MILLIS
        // Only say yes when a link really is held or forming for this PC, or the PC waits for nothing.
        val holding = maybeHoldLink(force = true, target = pc)
        AppLog.i("Phase: ${pc.displayName} asked for the direct link: $holding")
        return holding
    }

    /**
     * Phone to phone, receiving side: open a private Wi-Fi Direct group (5 GHz when possible) and a receiver on it,
     * and give the sending phone the one-time name and password to join. Your own devices any time FastShare can
     * receive; anyone else only while FastShare is on screen (they still need your Accept). Never under Wi-Fi only.
     */
    private fun strangerMayLink(peerFingerprint: String?): Boolean =
        !_state.value.onlyMyDevices && (appVisible || LanTransferServer.linkGrants.allowsLink(peerFingerprint))

    override fun canLinkForStranger(): Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q &&
        _state.value.linkMode != com.fastshare.android.model.LinkMode.WIFI &&
        !_state.value.sending && _state.value.transfer == null && !phoneLinkActive && !myCodeOwnsLink

    override fun onPhoneLinkRequested(peerFingerprint: String?, fromMyDevice: Boolean): String? {
        val context = appContext ?: return null
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q || _state.value.linkMode == com.fastshare.android.model.LinkMode.WIFI) return null
        if (!fromMyDevice && !strangerMayLink(peerFingerprint)) return null
        // A code on screen holds this phone's Wi-Fi Direct: the other phone sends over the shared Wi-Fi instead.
        if (myCodeOwnsLink) { AppLog.i("Phase: phone link declined: a code is on screen"); return null }
        // A real transfer in progress wins; a background PC link (held, or still forming) gives way to this send.
        if (_state.value.sending || _state.value.transfer != null) return null
        val started = android.os.SystemClock.elapsedRealtime()
        phoneLinkActive = true
        // Wi-Fi Direct does one group at a time: a PC link (held or still forming) gives way; it comes back later.
        if (held != null || holding.get()) AppLog.i("Phase: letting the PC link go for a phone link")
        releaseHeld()
        runCatching { formingHost?.close() }
        while (holding.get() && android.os.SystemClock.elapsedRealtime() - started < 4_000) Thread.sleep(100)
        if (turboServer != null) { phoneLinkActive = false; return null }
        val link = com.fastshare.android.turbo.PhoneLinkHost.open(context) ?: run { phoneLinkActive = false; return null }
        phoneLinkHost = link
        val server = LanTransferServer(context, this)
        val session = runCatching { server.startTurbo(link.localAddress) }.getOrElse { error ->
            AppLog.w("Phone link receiver couldn't start", error)
            link.close(); phoneLinkActive = false; return null
        }
        AppLog.i("Phase: phone link ready in ${android.os.SystemClock.elapsedRealtime() - started} ms")
        val done = CountDownLatch(1)
        turboDone = done
        turboServer = server
        // Keeps the link while files come; ends it when they're done, or if nothing starts within 30 seconds.
        Thread({
            try {
                watchPhoneLink(link, server, done, 30_000)
            } finally {
                endPhoneLink(link, server)
            }
        }, "FastShare-PhoneLink").apply { isDaemon = true }.start()
        return TurboOffer(TurboOffer.MODE_RECEIVE, link.ssid, link.passphrase, link.localAddress.hostAddress.orEmpty(), session.port,
            session.sessionId, session.certificateFingerprint, DeviceName.value, link.frequency).toUri()
    }

    /**
     * Keeps a hosted phone link while files come over it. Returns when they're done (or stopped), the group is gone, or
     * nothing has started within [waitMillis].
     */
    private fun watchPhoneLink(link: com.fastshare.android.turbo.PhoneLinkHost, server: LanTransferServer, done: CountDownLatch, waitMillis: Long) {
        val deadline = System.currentTimeMillis() + waitMillis
        var overWifiSince = 0L
        val watch = com.fastshare.android.turbo.LinkWatch()
        while (!done.await(500, TimeUnit.MILLISECONDS)) {
            val group = link.groupState()
            val state = _state.value
            val reason = watch.closeReason(group, server.hasConnection(), state.transfer != null || state.receivingSoon,
                System.currentTimeMillis() > deadline, System.nanoTime())
            if (reason != null) { AppLog.i("Phase: closing the phone link: $reason"); break }
            // Files are arriving over the shared Wi-Fi (the sender couldn't use this link): an open group would
            // only compete with them for the radio, so let it go.
            if (state.transfer != null && !server.hasConnection()) {
                if (overWifiSince == 0L) overWifiSince = System.currentTimeMillis()
                if (System.currentTimeMillis() - overWifiSince > 2_000) { AppLog.i("Phase: files came over Wi-Fi; closing the phone link"); break }
            } else overWifiSince = 0L
        }
    }

    /** Lets go of a hosted phone link and its receiver, and of the shared fields only where they still point at them. */
    private fun endPhoneLink(link: com.fastshare.android.turbo.PhoneLinkHost, server: LanTransferServer, releaseActive: Boolean = true) {
        if (turboServer === server) { turboDone = null; turboServer = null }
        if (phoneLinkHost === link) phoneLinkHost = null
        server.close()
        link.close()
        if (releaseActive) phoneLinkActive = false
    }

    /** What the Receive tab's "Show my code" card shows. */
    sealed interface MyCode {
        /** Opening the link, or making a new code after the last one expired. */
        data object Preparing : MyCode
        /**
         * Only the drawn modules, never the URI: it holds the link's password, which must stay inside the QR. [secure]
         * keeps the window out of screenshots; only the debug preview (a made-up code) turns it off.
         */
        class Ready(val modules: com.fastshare.android.qr.BitMatrix, val expiresAtMillis: Long, val secure: Boolean = true) : MyCode
        class Unavailable(val message: String) : MyCode
        /**
         * Nobody scanned it through [com.fastshare.android.turbo.PhoneCode.MAX_CODES] codes: taken down until asked again.
         */
        data object Expired : MyCode
    }

    private val _myCode = MutableStateFlow<MyCode?>(null)
    val myCode: StateFlow<MyCode?> = _myCode.asStateFlow()
    private val myCodeLock = Any()
    /** The running code's stop flag (null when none runs); true once it is taken down or used up. */
    @Volatile private var myCodeStop: java.util.concurrent.atomic.AtomicBoolean? = null
    /** "Show my code" was tapped while the last code was still closing: start again once it has. */
    @Volatile private var myCodeRestart = false
    /**
     * A code is up, being made or renewed, or its phone is sending: this phone's Wi-Fi Direct belongs to it. Other phone
     * links, invites, PC links and held links back off meanwhile (their senders use the shared Wi-Fi).
     */
    @Volatile private var myCodeOwnsLink = false
    /** When the receive window this code opened closes, or 0 if the code didn't open it. */
    @Volatile private var codeWindowUntil = 0L

    /**
     * Shows a code another phone can scan to send here, with no pairing and no shared Wi-Fi: this phone hosts a
     * Wi-Fi Direct group and listens on it (see [com.fastshare.android.turbo.PhoneCode]). The sender still gets the
     * normal Accept unless paired.
     */
    fun showMyCode() {
        val context = appContext ?: return
        synchronized(myCodeLock) {
            val running = myCodeStop
            if (running != null) {
                // The last code is still closing (taken down a moment ago): show the spinner and start once it has.
                if (running.get()) { myCodeRestart = true; _myCode.value = MyCode.Preparing }
                return
            }
            val state = _state.value
            val problem = when {
                Build.VERSION.SDK_INT < Build.VERSION_CODES.Q -> "Showing a code needs Android 10 or newer."
                state.linkMode == com.fastshare.android.model.LinkMode.WIFI -> "Showing a code needs the direct link. In Settings, choose a link other than Wi-Fi only."
                state.busy -> "Wait for the current transfer to finish, then try again."
                else -> null
            }
            if (problem != null) { _myCode.value = MyCode.Unavailable(problem); return }
            val stop = java.util.concurrent.atomic.AtomicBoolean(false)
            myCodeStop = stop
            myCodeOwnsLink = true
            _myCode.value = MyCode.Preparing
            Thread({
                try {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) hostMyCode(context, stop)
                } catch (error: Throwable) {
                    AppLog.w("Showing the code failed", error)
                    publishCode(stop, MyCode.Unavailable("Couldn't make a code right now. Try again in a moment."))
                } finally {
                    closeWindowForCode()
                    val again = synchronized(myCodeLock) {
                        myCodeOwnsLink = false
                        if (myCodeStop === stop) myCodeStop = null
                        // Nothing behind it any more: never leave a spinner or a code on screen.
                        if (stop.get() && !myCodeRestart && _myCode.value !is MyCode.Unavailable && _myCode.value !is MyCode.Expired) _myCode.value = null
                        myCodeRestart.also { myCodeRestart = false }
                    }
                    if (again) showMyCode()
                }
            }, "FastShare-MyCode").apply { isDaemon = true }.start()
        }
    }

    /** Takes the code down (closed, or the app left the screen). Files already coming from a phone that scanned it keep coming. */
    fun hideMyCode() {
        synchronized(myCodeLock) {
            myCodeRestart = false
            myCodeStop?.set(true)
            _myCode.value = null
        }
    }

    /**
     * Debug builds only (see MainActivity's test hook): shows the card as "live" or "expired" with a made-up code that
     * no link stands behind, for screenshots on an emulator, which has no Wi-Fi Direct.
     */
    fun debugPreviewCode(which: String) {
        val context = appContext ?: return
        if (context.applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE == 0) return
        hideMyCode()
        val sample = com.fastshare.android.turbo.PhoneCode.offer("DIRECT-FS-preview", "preview-only-0000", "192.168.49.1", LanTransferServer.PORT,
            "0".repeat(32), "0".repeat(64), DeviceName.value, null, com.fastshare.android.turbo.PhoneCode.newToken(), System.currentTimeMillis())
        val modules = com.fastshare.android.turbo.PhoneCode.qr(sample.toUri())
        _myCode.value = when (which) {
            "expired" -> MyCode.Expired
            "live" -> MyCode.Ready(modules, com.fastshare.android.turbo.PhoneCode.expiresAtMillis(sample) - 2_000, secure = false)
            else -> null
        }
    }

    /** Shows [value] on the card unless the code was taken down meanwhile. */
    private fun publishCode(stop: java.util.concurrent.atomic.AtomicBoolean, value: MyCode?) {
        synchronized(myCodeLock) { if (!stop.get()) _myCode.value = value }
    }

    /**
     * With "Only my devices" on, a stranger who scans would be turned away without a word. So while a code is up the
     * app's own receive window opens, the same one the Receive tab and the tile show, and it closes with the code. A
     * window the person opened themselves is left alone.
     */
    private fun openWindowForCode() {
        if (!_state.value.onlyMyDevices) return
        if (receiveWindow.isOpen && receiveWindow.openUntil != codeWindowUntil) return
        receiveWindow.open(com.fastshare.android.network.ReceiveWindow.DEFAULT_MINUTES)
        codeWindowUntil = receiveWindow.openUntil
        _state.update { it.copy(receiveOpenUntil = receiveWindow.openUntil) }
    }

    private fun closeWindowForCode() {
        val until = codeWindowUntil
        codeWindowUntil = 0L
        if (until != 0L && receiveWindow.openUntil == until) closeReceiveWindow()
    }

    @RequiresApi(Build.VERSION_CODES.Q)
    private fun hostMyCode(context: Context, stop: java.util.concurrent.atomic.AtomicBoolean) {
        val started = android.os.SystemClock.elapsedRealtime()
        // Wi-Fi Direct does one group at a time: a PC link (held or still forming) gives way; it comes back later. A phone
        // link already running is let finish; new ones back off now that the code owns the link.
        releaseHeld()
        runCatching { formingHost?.close() }
        // A PC receive that is still joining (turboActive, pendingJoin) has none of the link fields set yet: count it too.
        val linkBusy = { holding.get() || turboServer != null || phoneLinkHost != null || phoneLinkActive || p2pHost != null ||
            _state.value.turboActive || pendingJoin != null }
        while (linkBusy() && android.os.SystemClock.elapsedRealtime() - started < 4_000) Thread.sleep(100)
        if (linkBusy()) {
            publishCode(stop, MyCode.Unavailable("Another direct link is still closing. Try again in a moment."))
            return
        }
        phoneLinkActive = true
        var codesShown = 0
        try {
            while (!stop.get()) {
                val link = com.fastshare.android.turbo.PhoneLinkHost.open(context)
                if (link == null) {
                    publishCode(stop, MyCode.Unavailable("Couldn't start Wi-Fi Direct. Check Wi-Fi is on, then try again."))
                    return
                }
                val server = LanTransferServer(context, this)
                val createdAt = System.currentTimeMillis()
                val token = com.fastshare.android.turbo.PhoneCode.newToken()
                val gate = com.fastshare.android.turbo.CodeGate(token, createdAt + com.fastshare.android.turbo.PhoneCode.LIFETIME_MILLIS)
                server.codeGate = gate
                val session = runCatching { server.startTurbo(link.localAddress) }.getOrElse { error ->
                    AppLog.w("The code's receiver couldn't start", error)
                    server.close(); link.close()
                    publishCode(stop, MyCode.Unavailable("Couldn't make a code right now. Try again in a moment."))
                    return
                }
                val code = com.fastshare.android.turbo.PhoneCode.offer(link.ssid, link.passphrase, link.localAddress.hostAddress.orEmpty(),
                    session.port, session.sessionId, session.certificateFingerprint, DeviceName.value, link.frequency, token, createdAt)
                phoneLinkHost = link
                turboServer = server
                codesShown++
                openWindowForCode()
                publishCode(stop, MyCode.Ready(com.fastshare.android.turbo.PhoneCode.qr(code.toUri()),
                    com.fastshare.android.turbo.PhoneCode.expiresAtMillis(code)))
                // The network name only (never the password), to check on each phone that every code gets a new one.
                AppLog.i("Phase: showing a code on ${link.ssid} (${link.frequency} MHz, ready in ${android.os.SystemClock.elapsedRealtime() - started} ms)")
                try {
                    var step = com.fastshare.android.turbo.PhoneCode.Step.SHOW
                    var groupGone = false
                    // Only the code's own reasons end this: taken down, used up, expired, or its group gone. Transfers
                    // elsewhere ending (they count down the shared latch) don't renew it.
                    while (!stop.get()) {
                        Thread.sleep(500)
                        step = com.fastshare.android.turbo.PhoneCode.step(code, System.currentTimeMillis(), gate.isUsed)
                        if (step != com.fastshare.android.turbo.PhoneCode.Step.SHOW) break
                        if (link.groupState() == com.fastshare.android.turbo.GroupState.GONE) { AppLog.i("Phase: the code's link went away"); groupGone = true; break }
                    }
                    val next = com.fastshare.android.turbo.PhoneCode.next(step, groupGone, codesShown)
                    if (next == com.fastshare.android.turbo.PhoneCode.Next.USED) {
                        // A phone brought this code's token: the code is used up. Take it off the screen (the Accept prompt
                        // follows for a stranger) and keep the link only for that phone's files.
                        AppLog.i("Phase: a phone sent with the code")
                        synchronized(myCodeLock) { stop.set(true); if (!myCodeRestart) _myCode.value = null }
                        val done = CountDownLatch(1)
                        turboDone = done
                        // Short: a sender refused at once (blocked, no room) leaves nothing to wait for. One being asked
                        // about, or sending, stays connected and keeps the link.
                        watchPhoneLink(link, server, done, 15_000)
                        return
                    }
                    if (next == com.fastshare.android.turbo.PhoneCode.Next.TAKE_DOWN) {
                        // Nobody scanned it in about 15 minutes (or its group kept vanishing): take it down, so the screen
                        // may sleep and the link (and the receive window it opened) is let go. The card offers to show it again.
                        AppLog.i("Phase: nobody scanned the code: taking it down")
                        synchronized(myCodeLock) { if (!stop.get()) { stop.set(true); _myCode.value = MyCode.Expired } }
                        return
                    }
                    if (next == com.fastshare.android.turbo.PhoneCode.Next.REOPEN) AppLog.i("Phase: making a new code")
                } finally {
                    endPhoneLink(link, server, releaseActive = false)
                }
                publishCode(stop, MyCode.Preparing)
            }
        } finally {
            phoneLinkActive = false
        }
    }

    /** Test builds only (see TransferService): removes the hosted group mid-transfer, so the link dies without a word. */
    fun dropLinkForTest() {
        AppLog.i("Debug: removing the Wi-Fi Direct group on purpose")
        phoneLinkHost?.close()
    }

    /** The direct link group this phone is hosting for another phone to send to it (receiving side of a phone link). */
    @Volatile private var phoneLinkHost: com.fastshare.android.turbo.PhoneLinkHost? = null

    /**
     * Phone to phone, the other way round: the sending phone couldn't join a group hosted here (some drivers refuse),
     * so it hosts one and invites this phone to join. Same rules as hosting one here. No prompt: the app supplies the
     * password. Returns where this phone listens on that group, or null to decline.
     */
    override fun onPhoneInvite(peerFingerprint: String?, fromMyDevice: Boolean, ssid: String, passphrase: String, frequency: Int?): PhoneInviteReady? {
        val context = appContext ?: return null
        AppLog.i("Phase: invited to join a phone link (mine=$fromMyDevice, visible=$appVisible, freq=$frequency)")
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q || _state.value.linkMode == com.fastshare.android.model.LinkMode.WIFI) { AppLog.i("Phase: invite declined: Wi-Fi only mode or old Android"); return null }
        if (!fromMyDevice && !strangerMayLink(peerFingerprint)) { AppLog.i("Phase: invite declined: not my device, and nothing accepted from it"); return null }
        if (_state.value.sending || _state.value.transfer != null) { AppLog.i("Phase: invite declined: busy (sending=${_state.value.sending})"); return null }
        if (myCodeOwnsLink) { AppLog.i("Phase: invite declined: a code is on screen"); return null }
        val started = android.os.SystemClock.elapsedRealtime()
        phoneLinkActive = true
        // Wi-Fi Direct does one group at a time: a PC link, or the group this phone opened for this same send, gives way.
        releaseHeld()
        runCatching { formingHost?.close() }
        phoneLinkHost?.let { runCatching { it.close() }; turboDone?.countDown() }
        while ((holding.get() || turboServer != null) && android.os.SystemClock.elapsedRealtime() - started < 4_000) Thread.sleep(100)
        if (turboServer != null) { AppLog.i("Phase: invite declined: the earlier phone link is still closing"); phoneLinkActive = false; return null }
        AppLog.i("Phase: joining the invited link after ${android.os.SystemClock.elapsedRealtime() - started} ms")
        val connection = runCatching { com.fastshare.android.turbo.P2pJoin.join(context, ssid, passphrase, com.fastshare.android.turbo.P2pJoin.INVITED_JOIN_MILLIS, null, frequency, stuckSearch(context)) }
            .onFailure { AppLog.w("Couldn't join the invited phone link", it) }.getOrNull()
        if (connection == null) { AppLog.i("Phase: couldn't join the invited link in ${android.os.SystemClock.elapsedRealtime() - started} ms"); phoneLinkActive = false; return null }
        val server = LanTransferServer(context, this)
        val session = runCatching { server.startTurbo(connection.localAddress) }.getOrElse { error ->
            AppLog.w("Invited phone link receiver couldn't start", error)
            connection.close(); phoneLinkActive = false; return null
        }
        val address = connection.localAddress.hostAddress ?: run { server.close(); connection.close(); phoneLinkActive = false; return null }
        AppLog.i("Phase: joined an invited phone link in ${android.os.SystemClock.elapsedRealtime() - started} ms")
        val done = CountDownLatch(1)
        turboDone = done
        turboServer = server
        Thread({
            try {
                val deadline = System.currentTimeMillis() + 30_000
                var overWifiSince = 0L
                val watch = com.fastshare.android.turbo.LinkWatch()
                while (!done.await(500, TimeUnit.MILLISECONDS)) {
                    val state = _state.value
                    val reason = watch.closeReason(com.fastshare.android.turbo.GroupState.UNKNOWN, server.hasConnection(),
                        state.transfer != null || state.receivingSoon, System.currentTimeMillis() > deadline, System.nanoTime())
                    if (reason != null) { AppLog.i("Phase: closing the invited link: $reason"); break }
                    if (state.transfer != null && !server.hasConnection()) {
                        if (overWifiSince == 0L) overWifiSince = System.currentTimeMillis()
                        if (System.currentTimeMillis() - overWifiSince > 2_000) { AppLog.i("Phase: closing the invited link: files came over Wi-Fi"); break }
                    } else overWifiSince = 0L
                }
            } finally {
                turboDone = null
                turboServer = null
                server.close()
                connection.close()
                phoneLinkActive = false
            }
        }, "FastShare-InvitedLink").apply { isDaemon = true }.start()
        return PhoneInviteReady(address, session.port, session.sessionId, session.certificateFingerprint)
    }

    override fun onTurboOfferReceived(uri: String, fromMyDevice: Boolean, peerFingerprint: String?): Boolean {
        // Your own PC may use the direct link any time, even with the app closed; that's what keeps
        // background transfers fast. Anyone else needs the app on screen, and never under Only my devices.
        // Wi-Fi only: never leave the home network; the PC then sends over Wi-Fi straight away.
        val accepted = !fromMyDevice && !_state.value.onlyMyDevices && LanTransferServer.linkGrants.allowsLink(peerFingerprint)
        val allowed = (fromMyDevice || accepted) && (appVisible || TransferService.running) &&
            _state.value.linkMode != com.fastshare.android.model.LinkMode.WIFI
        if (!allowed) return false
        val offer = TurboOffer.parse(uri) ?: return false
        // Joining a stranger's own network makes Android ask on screen; Wi-Fi Direct doesn't, so only that works unseen.
        if (accepted && !appVisible && !com.fastshare.android.turbo.P2pHost.isMarker(offer)) return false
        if (offer.pcReceives || !TurboLink.isSupported() || _state.value.turboActive || _state.value.sending || myCodeOwnsLink) return false
        if (com.fastshare.android.turbo.P2pHost.isMarker(offer)) {
            val context = appContext ?: return false
            p2pHost?.close()
            p2pHost = com.fastshare.android.turbo.P2pHost.open(context) ?: return false
        }
        runTurbo(offer)
        return true
    }

    /** How a join to another phone handles this phone's Wi-Fi search getting stuck; the stall is remembered across restarts. */
    private fun stuckSearch(context: Context): com.fastshare.android.turbo.StuckSearch {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val memory = com.fastshare.android.turbo.StuckSearchMemory(
            read = { prefs.getString("wifiDirectStalledOn", null) },
            write = { prefs.edit().putString("wifiDirectStalledOn", it).apply() },
            systemBuild = Build.VERSION.INCREMENTAL.orEmpty(),
        )
        return com.fastshare.android.turbo.StuckSearch(memory.resetFirst(), memory::noteStall)
    }

    /**
     * Phone to phone, sending side: ask the other phone for its direct link, join it, and send over it.
     * Returns false (so the caller sends over the shared Wi-Fi) if the link couldn't be set up or nothing was sent.
     */
    private fun sendOverPhoneLink(context: Context, receiver: NearbyReceiver, phase: (String) -> Unit): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return false
        // Wi-Fi Direct does one group at a time. The receiving side already clears everything else before it joins; the sending
        // side did not, so a background link attempt could still be running and the join was refused (seen: a Redmi sending
        // to a Samsung joined only now and then, but joined every time when it was the one receiving).
        phoneLinkActive = true
        try {
            releaseHeld()
            runCatching { formingHost?.close() }
            val waitStarted = android.os.SystemClock.elapsedRealtime()
            while ((holding.get() || turboServer != null) && android.os.SystemClock.elapsedRealtime() - waitStarted < 3_000) Thread.sleep(100)
            return sendOverPhoneLinkNow(context, receiver, phase)
        } finally {
            phoneLinkActive = false
        }
    }

    private fun sendOverPhoneLinkNow(context: Context, receiver: NearbyReceiver, phase: (String) -> Unit): Boolean {
        // Some phones accept a join request but never actually join (seen on a Redmi, Android 12). After one such
        // failure, don't spend every later send waiting for it: use the shared Wi-Fi for a while.
        // After one such failure, this phone hosts the link itself and invites the other one: no wasted join attempt.
        // Remembered for this phone itself, across app restarts: the refusal comes from its Wi-Fi Direct driver.
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val cannotJoinAt = prefs.getLong("cannotJoinPhoneLinksAt", 0L)
        val noteIsFresh = prefs.getBoolean("cannotJoinPhoneLinks", false) &&
            (cannotJoinAt == 0L || System.currentTimeMillis() - cannotJoinAt < CANNOT_JOIN_NOTE_MILLIS)
        if (prefs.getBoolean("cannotJoinPhoneLinks", false) && !noteIsFresh) prefs.edit().remove("cannotJoinPhoneLinks").remove("cannotJoinPhoneLinksAt").apply()
        val cannotJoin = noteIsFresh || phoneJoinFailures[receiver.certificateFingerprint]?.let { failedAt ->
            android.os.SystemClock.elapsedRealtime() - failedAt < PHONE_JOIN_RETRY_MILLIS
        } == true
        if (directLinkBroken.isBroken(receiver.certificateFingerprint)) {
            phase("a direct link to ${receiver.displayName} did not work a moment ago: using the shared Wi-Fi")
            return false
        }
        _state.update { it.copy(turboStatus = "Linking to ${receiver.displayName}…") }
        var hostedAlready = false
        if (cannotJoin) {
            hostedAlready = true
            phase("this phone can't join other phones' links: hosting one instead")
            if (sendOverHostedLink(context, receiver, phase)) return true
            if (stopFlag.get()) return false
            // Hosting didn't work out this time (no group could open, or the other phone didn't join). The note may be out
            // of date, so try joining theirs once before giving up on the direct link.
            phase("hosting failed: trying to join their link once")
            directLinkBroken.clear(receiver.certificateFingerprint)
        }
        var frequency: Int? = null
        val offer = runCatching { TurboRequestClient.request(receiver) { uri -> frequency = android.net.Uri.parse(uri).getQueryParameter("freq")?.toIntOrNull() } }
            .onFailure { AppLog.w("Phone link request failed", it) }.getOrNull()
        phase("phone link offered = ${offer != null} (channel ${frequency ?: "unknown"})")
        if (offer == null || !offer.pcReceives || !offer.ssid.startsWith("DIRECT-") || stopFlag.get()) return false
        @Suppress("DEPRECATION")
        val ownMhz = runCatching { context.getSystemService(android.net.wifi.WifiManager::class.java)?.connectionInfo?.frequency }.getOrNull()
        if (!hostedAlready && com.fastshare.android.turbo.LinkChannels.hostRatherThanJoin(ownMhz, frequency)) {
            phase("this phone is on 2.4 GHz and their link is on 5 GHz: hosting instead of joining")
            hostedAlready = true
            if (sendOverHostedLink(context, receiver, phase, frequency)) return true
            if (stopFlag.get()) return false
            phase("hosting failed: trying to join their link once")
            directLinkBroken.clear(receiver.certificateFingerprint)
        }
        // A group that has only just come up may not be beaconing yet: a join sent in the same instant stalls on some phones
        // (a Redmi joined in 0.65 s when invited a second after the group opened, and stalled when it joined at once).
        // The join clears up and resets this phone first, and only then sleeps whatever is left of that moment.
        val joinNotBefore = android.os.SystemClock.elapsedRealtime() + PHONE_JOIN_SETTLE_MILLIS
        // A join usually takes 1.6-2.4 s, but a Redmi was seen to find the group only about 4 s after asking (see JOIN_MILLIS).
        val joinStartedAt = android.os.SystemClock.elapsedRealtime()
        val connection = runCatching { com.fastshare.android.turbo.P2pJoin.join(context, offer.ssid, offer.passphrase, com.fastshare.android.turbo.P2pJoin.JOIN_MILLIS, stopFlag, frequency, stuckSearch(context), joinNotBefore) }
            .onFailure { AppLog.w("Couldn't join the phone link", it) }.getOrNull()
        phase("phone link joined = ${connection != null}")
        if (connection == null) {
            if (stopFlag.get()) return false
            // This phone can't join other phones' links, so host one for them instead (and remember that for next time).
            phoneJoinFailures[receiver.certificateFingerprint] = android.os.SystemClock.elapsedRealtime()
            // Hosting already failed this send and now joining failed too: nothing more to try, use the shared Wi-Fi.
            if (hostedAlready) return false
            // Only a refusal (not a timeout or a cancel) means this phone's driver can't join groups by password.
            if (android.os.SystemClock.elapsedRealtime() - joinStartedAt < 2_500) {
                prefs.edit().putBoolean("cannotJoinPhoneLinks", true).putLong("cannotJoinPhoneLinksAt", System.currentTimeMillis()).apply()
                phase("this phone's Wi-Fi Direct refuses to join other phones' links: it will host from now on")
            }
            phase("couldn't join their link: hosting one instead")
            // Their channel is known by now: a phone stuck on 2.4 GHz can host on it.
            return sendOverHostedLink(context, receiver, phase, frequency)
        }
        // A join that works proves this phone can: forget any earlier failure.
        prefs.edit().remove("cannotJoinPhoneLinks").remove("cannotJoinPhoneLinksAt").apply()
        phoneJoinFailures.remove(receiver.certificateFingerprint)
        directLinkBroken.clear(receiver.certificateFingerprint)
        val outcome = connection.use {
            _state.update { it.copy(turboStatus = "Direct link up with ${receiver.displayName}") }
            sendOverTurbo(context, offer.copy(host = connection.gateway?.hostAddress ?: offer.host, pcName = receiver.displayName), connection)
        }
        phase("phone link send: $outcome")
        return outcome != SendOutcome.NOT_STARTED
    }

    /**
     * Phone to phone when this phone can't join the other phone's link: host the group here, invite the other phone
     * to join it, and send over it. False (so the caller sends over the shared Wi-Fi) if that didn't work out.
     */
    private fun sendOverHostedLink(context: Context, receiver: NearbyReceiver, phase: (String) -> Unit, peerMhz: Int? = null): Boolean {
        if (stopFlag.get()) return false
        val started = android.os.SystemClock.elapsedRealtime()
        // Wi-Fi Direct does one group at a time: a PC link held or forming here gives way (it comes back later).
        releaseHeld()
        runCatching { formingHost?.close() }
        // Right after a refused join this phone's Wi-Fi Direct needs a moment before it can open a group (measured:
        // every try fails for the first second), so try again a few times.
        var link: com.fastshare.android.turbo.PhoneLinkHost? = null
        for (attempt in 1..5) {
            link = com.fastshare.android.turbo.PhoneLinkHost.open(context, peerMhz = peerMhz)
            if (link != null || stopFlag.get()) break
            phase("hosted phone link: group not ready (try $attempt)")
            Thread.sleep(1_000)
        }
        if (link == null) {
            phase("hosted phone link: couldn't open a group")
            // Neither joining nor hosting works right now (seen on a Redmi whose Wi-Fi Direct got stuck). Don't spend every
            // send on attempts that can't work: use the shared Wi-Fi at once for a while, then try again.
            if (!stopFlag.get()) directLinkBroken.mark(receiver.certificateFingerprint)
            return false
        }
        directLinkBroken.clear(receiver.certificateFingerprint)
        var handedOver = false
        try {
            phase("hosted phone link up on ${link.frequency} MHz at ${android.os.SystemClock.elapsedRealtime() - started} ms")
            val ready = runCatching { com.fastshare.android.turbo.PhoneInviteClient.invite(receiver, link) }
                .onFailure { AppLog.w("Phone link invite failed", it) }.getOrNull()
            phase("invite answered = ${ready != null} at ${android.os.SystemClock.elapsedRealtime() - started} ms")
            if (ready == null && !stopFlag.get()) {
                // Neither of the two ways worked with this phone: don't spend the next sends on them, use the shared Wi-Fi.
                directLinkBroken.mark(receiver.certificateFingerprint)
            }
            if (ready == null || stopFlag.get()) return false
            val offer = TurboOffer(TurboOffer.MODE_RECEIVE, link.ssid, link.passphrase, ready.address, ready.port,
                ready.sessionId, ready.fingerprint, receiver.displayName)
            val connection = TurboConnection(null, link.localAddress, "Wi-Fi Direct", { link.close() }, null)
            handedOver = true
            val outcome = connection.use {
                _state.update { it.copy(turboStatus = "Direct link up with ${receiver.displayName}") }
                sendOverTurbo(context, offer, connection)
            }
            phase("hosted phone link send: $outcome")
            return outcome != SendOutcome.NOT_STARTED
        } finally {
            if (!handedOver) link.close()
        }
    }

    @Volatile private var lastSendError: Throwable? = null

    /**
     * Until when a phone-to-phone direct link to one particular phone (by its certificate fingerprint) is not tried, because
     * the last attempt could neither join its group nor get it to join ours. Per phone, because a pair can work one way
     * and not the other (seen: Samsung to Redmi always links, Redmi to Samsung never does).
     */
    private val directLinkBroken = BrokenLinks()

    /** The same note, kept across app restarts (wall-clock), so a restart doesn't make the next send pay for the failed attempt again. */
    private inner class BrokenLinks {
        private fun prefs() = appContext?.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        fun isBroken(fingerprint: String) = (prefs()?.getLong("directBroken_$fingerprint", 0L) ?: 0L) > System.currentTimeMillis()
        fun mark(fingerprint: String) { prefs()?.edit()?.putLong("directBroken_$fingerprint", System.currentTimeMillis() + PHONE_LINK_BROKEN_MILLIS)?.apply() }
        fun clear(fingerprint: String) { prefs()?.edit()?.remove("directBroken_$fingerprint")?.apply() }
    }

    /** When a phone last failed to join another phone's direct link, by the other phone's certificate fingerprint. */
    private val phoneJoinFailures = java.util.concurrent.ConcurrentHashMap<String, Long>()
    private val PHONE_JOIN_RETRY_MILLIS = 20 * 60_000L
    private val PHONE_LINK_BROKEN_MILLIS = 30 * 60_000L
    private val PHONE_JOIN_SETTLE_MILLIS = 1_000L
    private val CANNOT_JOIN_NOTE_MILLIS = 6 * 60 * 60_000L

    /** Sends over the shared Wi-Fi on the calling thread and says how it went. */
    private fun sendNow(host: String, port: Int, sessionId: String, fingerprint: String, name: String,
                        transferClient: LanTransferClient = LanTransferClient(requireNotNull(appContext), sendCallbacks)): SendOutcome {
        val files = _state.value.selectedFiles
        if (files.isEmpty() || files.any { !it.sizeKnown }) {
            _state.update { it.copy(error = "Choose the files again with Choose files.") }
            return SendOutcome.FAILED
        }
        if (host.isBlank() || port !in 1..65_535 || sessionId.isBlank() || fingerprint.isBlank()) {
            _state.update { it.copy(error = "$name isn't available right now. Check it's on the same Wi-Fi.") }
            return SendOutcome.FAILED
        }
        client = transferClient
        _state.update { it.copy(sending = true, error = null, transfer = null, status = "Connecting over Wi-Fi") }
        try {
            return transferClient.send(host.trim(), port, sessionId, fingerprint, DeviceName.value,
                files, idsFor(files), null, name).also { lastSendError = transferClient.lastError }
        } finally {
            client = null
            _state.update { it.copy(sending = false, pendingPairingCode = null) }
        }
    }

    fun cancelSend() {
        client?.cancel()
        multiSend?.stop()
    }

    /** Sending to several devices at once, so Stop reaches every one of them. */
    @Volatile private var multiSend: com.fastshare.android.transfer.MultiSend<String>? = null

    /**
     * Sends the chosen files to several devices at the same time, up to three at once. Each goes over the shared Wi-Fi,
     * through the same send as a single device (Accept, checks): the phone has one Wi-Fi radio, so it can't hold a
     * direct link with each of them, and a direct link held for single sends is left as it is.
     */
    fun sendToSeveral(receivers: List<NearbyReceiver>) {
        val context = appContext ?: return
        val targets = receivers.distinctBy { it.deviceId }
        if (targets.size == 1) return tapDevice(targets.single())
        val state = _state.value
        if (targets.isEmpty() || state.busy || multiSend != null) return
        latestShare = null
        if (state.selectedFiles.isNotEmpty() && !locationReady()) {
            _state.update { it.copy(error = LOCATION_WAIT) }
            return
        }
        if (state.selectedFiles.isEmpty()) {
            _state.update { it.copy(error = "Choose files first, then pick the devices.") }
            return
        }
        if (state.selectedFiles.any { !it.sizeKnown }) {
            _state.update { it.copy(error = "FastShare can't read one of these files. Choose it again with Choose files.") }
            return
        }
        val run = com.fastshare.android.transfer.MultiSend<String>()
        multiSend = run
        sentShown = null
        // The tally and the notice built from it start over together.
        synchronized(addedTallyLock) {
            addedTally = com.fastshare.android.model.AddedLeftOut()
            beginSend(state.selectedFiles, targets)
            _state.update {
                it.copy(addedCount = addedFiles.waiting, addedNotice = null, multiSend = com.fastshare.android.model.MultiSendState(targets.map { t -> t.deviceId }, eachBytes = it.selectedFiles.sumOf { f -> f.size }),
                    doneTitle = null, turboSummary = null, transfer = null, error = null, activeDeviceId = null)
            }
        }
        Thread({
            var allDone = false
            var files = emptyList<SelectedFile>()
            try {
                // A file that can't be opened any more would fail every send part way through.
                if (dropUnreadable() && _state.value.selectedFiles.isEmpty()) {
                    _state.update { it.copy(multiSend = null) }
                    return@Thread
                }
                files = _state.value.selectedFiles
                val byId = targets.associateBy { it.deviceId }
                var batch = targets.map { it.deviceId }
                while (true) {
                    allDone = false
                    val sending = files
                    val ids = idsFor(sending)
                    _state.update { it.copy(multiSend = it.multiSend?.copy(eachBytes = sending.sumOf { f -> f.size }, sendingTo = batch.size)) }
                    val shownPercent = java.util.concurrent.ConcurrentHashMap<String, Int>()
                    AppLog.i("Phase: sending to ${batch.size} devices at once")
                    val results = run.run(batch, onChange = { id, progress ->
                        // Only whole-percent changes reach the screen, so three sends don't redraw it hundreds of times a second.
                        val percent = (progress as? com.fastshare.android.transfer.DeviceProgress.Sending)?.let { (it.fraction * 100).toInt() }
                        if (percent == null || shownPercent.put(id, percent) != percent) {
                            _state.update { s -> s.copy(multiSend = s.multiSend?.let { m -> m.copy(progress = m.progress + (id to progress)) }) }
                        }
                    }) { id, job -> sendOneOfSeveral(context, byId.getValue(id), sending, ids, job) }
                    results.forEach { (id, result) -> AppLog.i("Phase: send to ${byId[id]?.displayName}: $result") }
                    val done = results.filterValues { it == com.fastshare.android.transfer.DeviceResult.Done }.keys
                    allDone = done.size == results.size
                    // Files added meanwhile go next, to the devices that have the others.
                    val next = nextAdded(context, done, run.stopped) ?: break
                    batch = next.devices
                    files = next.files
                    _state.update { it.copy(selectedFiles = next.files, addedCount = addedFiles.waiting) }
                }
            } catch (error: Throwable) {
                // A failed send shows a message; it must never take down background receiving with it.
                AppLog.w("Sending to several devices failed", error)
            } finally {
                multiSend = null
                // Nothing more goes by itself: files added meanwhile stay chosen.
                keepAdded(addedFiles.finish(emptyList(), stopped = true))
                _state.update { it.copy(addedCount = null, multiSend = it.multiSend?.copy(running = false)) }
                sendEnded(allDone && !run.stopped)
                val sent = files
                // Each device's result stays a moment. When every one has the files, the screen starts fresh;
                // otherwise the files stay chosen, to try the others again.
                val shown = Any()
                sentShown = shown
                freshStart.postDelayed({
                    if (sentShown !== shown || _state.value.multiSend?.running != false) return@postDelayed
                    // Files chosen again since (the list is usable while the results show) are left alone.
                    _state.update { it.copy(multiSend = null, selectedFiles = if (allDone && it.selectedFiles == sent) emptyList() else it.selectedFiles) }
                }, SENT_RESULT_MILLIS)
            }
        }, "FastShare-SendToSeveral").start()
    }

    /** One device of several: the shared Wi-Fi send, with its own progress, its own Stop and its own History entry. */
    private fun sendOneOfSeveral(context: Context, receiver: NearbyReceiver, files: List<SelectedFile>, ids: List<String>,
                                 job: com.fastshare.android.transfer.MultiSend.Job) {
        if (receiver.address.isBlank() || receiver.port !in 1..65_535 || receiver.sessionId.isBlank() || receiver.certificateFingerprint.isBlank()) {
            throw java.io.IOException("${receiver.displayName} isn't available right now")
        }
        var firstNanos = 0L
        var firstBytes = 0L
        var lastNanos = 0L
        var lastBytes = 0L
        lateinit var transferClient: LanTransferClient
        transferClient = LanTransferClient(context, object : LanClientCallbacks {
            // A send resets its own stop at the start: a Stop pressed just before that still reaches it here.
            override fun onStatus(message: String) { if (job.stopped) transferClient.cancel() }
            override fun onProgress(progress: TransferProgress) {
                if (job.stopped) transferClient.cancel()
                if (progress.receiving) return
                val now = System.nanoTime()
                if (firstNanos == 0L) { firstNanos = now; firstBytes = progress.completedBytes }
                lastNanos = now
                lastBytes = progress.completedBytes
                job.report(progress.fraction)
            }
            override fun confirmPairingCode(code: String) = true
        })
        job.onStop { transferClient.cancel() }
        if (job.stopped) throw java.io.IOException("Stopped")
        val outcome = transferClient.send(receiver.address.trim(), receiver.port, receiver.sessionId, receiver.certificateFingerprint,
            DeviceName.value, files, ids, null, receiver.displayName)
        if (outcome != SendOutcome.SENT) {
            throw java.io.IOException(friendlySendError(transferClient.lastError ?: java.io.IOException(), receiver.displayName))
        }
        val total = files.sumOf { it.size }
        val seconds = (lastNanos - firstNanos) / 1e9
        val speed = if (seconds > 0 && lastBytes > firstBytes) {
            (com.fastshare.android.model.Sizes.averageMegabytesPerSecond(total, lastBytes - firstBytes, seconds) * 1e6).toLong()
        } else null
        val history = runCatching {
            com.fastshare.android.model.HistoryStore.add(context, com.fastshare.android.model.HistoryEntry(
                time = System.currentTimeMillis(), received = false, peer = receiver.displayName,
                firstName = files.first().name, firstMime = files.first().mimeType, count = files.size, bytes = total,
                speed = speed, folder = files.first().folder?.substringBefore('/'), firstUri = locationCopies.originalUri(files.first().uri).toString(),
            ))
        }.getOrNull()
        if (history != null) _state.update { it.copy(history = history) }
    }

    private fun askFirst(receiver: NearbyReceiver, phase: (String) -> Unit): com.fastshare.android.network.LinkAnswer {
        val files = _state.value.selectedFiles
        _state.update { it.copy(turboStatus = "Waiting for ${receiver.displayName} to accept…") }
        val answer = com.fastshare.android.network.LinkAskClient.ask(appContext, receiver, DeviceName.value, files, idsFor(files)) { askSocket = it }
        askSocket = null
        phase("asked them first: $answer")
        if (answer == com.fastshare.android.network.LinkAnswer.ACCEPTED) {
            _state.update { it.copy(turboStatus = "Linking to ${receiver.displayName}…") }
        }
        return answer
    }

    /** [offerId]: the offer the tapped card or notification was for; null for FastShare's own sheet (the offer shown now). */
    fun acceptOffer(offerId: Long? = null) { answerOffer(offerId, yes = true) }

    fun rejectOffer(offerId: Long? = null) { answerOffer(offerId, yes = false) }

    /** The first answer to a waiting offer counts; a tap on one that expired says so; any other late tap is ignored. */
    private fun answerOffer(offerId: Long?, yes: Boolean): Boolean {
        // The gate releases the very offer it counted the answer for, and only the one the tap was for.
        return when (offerGate.answer(offerId, yes)) {
            OfferAnswerGate.Answer.COUNTED -> true
            OfferAnswerGate.Answer.STOPPED_WAITING -> { answeredTooLate(); false }
            OfferAnswerGate.Answer.IGNORED -> false
        }
    }

    /** Accept or Decline on an offer that already expired: say so, rather than nothing happening. */
    private fun answeredTooLate() {
        val context = appContext ?: return
        AppLog.i("An answer came after the offer expired")
        val sender = offerGate.lastSender
        TransferService.notifyStoppedWaiting(context, sender)
        // Never over the lock screen: the sender's name stays private there (the notification has a public version).
        val locked = context.getSystemService(android.app.KeyguardManager::class.java)?.isKeyguardLocked == true
        if (!locked) android.os.Handler(android.os.Looper.getMainLooper()).post {
            android.widget.Toast.makeText(context, com.fastshare.android.IncomingPrompt.stoppedMessage(sender), android.widget.Toast.LENGTH_LONG).show()
        }
    }

    /** "Decline and block": this sender's offers are refused without a prompt from now on, until removed in Settings. */
    fun declineAndBlock(offerId: Long? = null) {
        val offer = _state.value.incomingOffer
        // Only blocks the sender of the offer this was for, and only if it was still waiting.
        if (!answerOffer(offerId, yes = false)) return
        val context = appContext
        val fingerprint = offer?.senderFingerprint
        // A paired device is never blocked this way: it is removed from My devices first.
        if (offer != null && context != null && fingerprint != null && !offer.paired &&
            !com.fastshare.android.network.TrustedDeviceStore.get(context).isTrusted(fingerprint)) {
            com.fastshare.android.network.BlockList.get(context).block(fingerprint, offer.senderName)
            AppLog.i("Blocked a device that isn't paired")
        }
    }

    /** Status from receiving only; sending reports through [sendCallbacks]. */
    override fun onStatus(message: String) {
        _state.update { it.copy(status = message, error = if (message.startsWith("Transfer stopped:")) "Receiving stopped: " + message.substringAfter(':').trim() else it.error) }
        if (message.startsWith("Received ")) {
            recordSummary(message)
            // Everything came over Wi-Fi before the direct link was needed: stop waiting for it, quietly.
            p2pHost?.close()
        }
        if (message.startsWith("Transfer stopped:") || message.startsWith("Transfer cancelled") || message.startsWith("Sender cancelled")) {
            _state.update { it.copy(transfer = it.transfer?.takeIf { t -> !t.receiving }, receivingSoon = false, viaDirectLink = false) }
            OverlayCard.dismiss()
            if (message.startsWith("Transfer stopped:")) appContext?.let { com.fastshare.android.receive.ReceiveFx.fail(it) } else com.fastshare.android.receive.ReceiveFx.dismiss()
        }
        if (message.startsWith("Received ") || message.startsWith("Transfer stopped:") ||
            message.startsWith("Sender cancelled")) {
            if (turboDone != null) AppLog.i("Phase: ending the direct link after: ${message.substringBefore(':').take(24)}")
            turboDone?.countDown()
        }
    }

    override fun requestApproval(offer: IncomingOffer): Boolean = requestDecision(offer).accepted

    override fun requestDecision(offer: IncomingOffer): com.fastshare.android.network.Approval {
        // Debug builds only (set by a test intent): accept without the prompt, for testing on devices
        // that don't allow taps from a computer.
        if (debugAutoAccept) {
            AppLog.i("Debug: auto-accepted ${offer.files.size} file(s) from ${offer.senderName}")
            _state.update { it.copy(lastSender = offer.senderName, incomingFiles = offer.files, error = null, doneTitle = null, turboSummary = null) }
            return com.fastshare.android.network.Approval.ACCEPTED
        }
        val latch = CountDownLatch(1)
        // One question at a time: the main receiver and the direct link's can each be asked; a second is turned away as
        // busy (the sender is asked to try again, and no decline is counted against it).
        val offerId = offerGate.open(offer.senderName, latch) ?: run {
            AppLog.i("Turned away a second request while another waits for an answer")
            return com.fastshare.android.network.Approval.BUSY
        }
        // Only running out of time counts as expired: an interrupt (receiving stopped, the service shut down) doesn't.
        // Cut short by an interrupt, even an Accept doesn't go ahead.
        var timedOut = false
        var interrupted = false
        var end = OfferAnswerGate.End(accepted = false, expired = false)
        try {
            // Inside the try: whatever goes wrong putting the question up, the offer is always closed again below.
            _state.update { it.copy(incomingOffer = offer, lastSender = offer.senderName, incomingFiles = offer.files, error = null, doneTitle = null, turboSummary = null, status = "Review incoming files") }
            val deadline = android.os.SystemClock.elapsedRealtime() + OFFER_TIMEOUT_MILLIS
            appContext?.let { context ->
                runCatching { ask(context, offer, deadline, offerId) }.onFailure { error ->
                    AppLog.w("Couldn't put the accept card up; asking in the notification", error)
                    runCatching { TransferService.notifyIncoming(context, offer, offerId) }
                        .onFailure { AppLog.w("Couldn't ask in the notification either; FastShare's own sheet still can", it) }
                }
            }
            timedOut = !latch.await(OFFER_TIMEOUT_MILLIS, TimeUnit.MILLISECONDS)
        } catch (_: InterruptedException) {
            interrupted = true
            Thread.currentThread().interrupt()
        } finally {
            // The answer and the timeout settle under one lock: whichever came first counts.
            end = offerGate.close(offerId, timedOut, interrupted)
            // Cleared first, so a notification still being put up for the accept card sees the offer is gone.
            _state.update { it.copy(incomingOffer = null) }
            appContext?.let(TransferService::clearPrompts)
            // Nobody answered in time: the request doesn't just vanish, it says the sender stopped waiting.
            if (end.expired) appContext?.let { context ->
                AppLog.i("Offer expired without an answer")
                TransferService.notifyStoppedWaiting(context, offer.senderName)
            }
        }
        // A declined Turbo offer ends the session, so the phone leaves the link straight away.
        if (!end.accepted) turboDone?.countDown()
        return if (end.accepted) com.fastshare.android.network.Approval.ACCEPTED else com.fastshare.android.network.Approval.DECLINED
    }

    /**
     * Asks wherever the person is looking (Penpot board 30): over another app or the home screen the card drops from
     * the top and the notification stays quiet; locked, or without "Display over other apps", the notification asks as
     * before; with FastShare on screen its own sheet does.
     */
    private fun ask(context: Context, offer: IncomingOffer, deadline: Long, offerId: Long) {
        val surface = com.fastshare.android.receive.AcceptSurface.choose(
            overlayAllowed = android.provider.Settings.canDrawOverlays(context),
            locked = !com.fastshare.android.receive.HomeDetector.inUse(context),
            onHome = !appVisible && com.fastshare.android.receive.HomeDetector.onHomeScreen(context),
            appInFront = appVisible,
        )
        AppLog.i("Asking to accept: $surface")
        when (surface) {
            com.fastshare.android.receive.AcceptSurface.IN_APP_SHEET -> Unit
            com.fastshare.android.receive.AcceptSurface.DROP_CARD -> {
                com.fastshare.android.receive.ReceiveFx.makeWayForAccept()
                val answers = com.fastshare.android.receive.AcceptDropCard.Answers(
                    { acceptOffer(offerId) }, { rejectOffer(offerId) }, { declineAndBlock(offerId) })
                com.fastshare.android.receive.AcceptDropCard.show(context, offer, deadline, OFFER_TIMEOUT_MILLIS, answers) { up ->
                    // Only quiet once the card is really up; if it couldn't be shown the notification pops up as before.
                    // Not when the offer was already answered or timed out while the card was being put up.
                    if (_state.value.incomingOffer === offer) TransferService.notifyIncoming(context, offer, offerId, quiet = up)
                    else if (up) com.fastshare.android.receive.AcceptDropCard.dismiss()
                }
            }
            else -> TransferService.notifyIncoming(context, offer, offerId)
        }
    }

    override fun onProgress(progress: TransferProgress) {
        val now = System.nanoTime()
        if (firstProgressNanos == 0L) {
            firstProgressNanos = now
            firstProgressBytes = progress.completedBytes
        }
        lastProgressNanos = now
        lastProgressBytes = progress.completedBytes
        if (progress.receiving && !appVisible) com.fastshare.android.receive.ReceiveFx.progress(progress)
        _state.update {
            it.copy(transfer = progress,
                status = if (progress.receiving) "Receiving ${progress.currentFile}" else "Sending ${progress.currentFile}")
        }
    }

    override fun confirmPairingCode(code: String): Boolean {
        // Windows shows the sender and file list and asks the user to approve there.
        return true
    }
}
