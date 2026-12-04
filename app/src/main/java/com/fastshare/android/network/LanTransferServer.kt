package com.fastshare.android.network

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import android.os.PowerManager
import com.fastshare.android.AppLog
import com.fastshare.android.model.NearbyReceiver
import com.fastshare.android.model.IncomingOffer
import com.fastshare.android.model.OfferedFile
import com.fastshare.android.model.ReceiverSession
import com.fastshare.android.model.TransferProgress
import com.fastshare.android.protocol.FileChunkCodec
import com.fastshare.android.protocol.ProtocolFrameCodec
import com.fastshare.android.protocol.ProtocolMessageCodec
import com.fastshare.android.protocol.ProtocolMessages
import com.fastshare.android.protocol.ProtocolMessages.boolean
import com.fastshare.android.protocol.ProtocolMessages.long
import com.fastshare.android.protocol.ProtocolMessages.objects
import com.fastshare.android.protocol.ProtocolMessages.string
import com.fastshare.android.protocol.ProtocolMessages.put
import com.fastshare.android.transfer.safeFileName
import com.fastshare.android.transfer.safeFolder
import java.io.EOFException
import java.io.IOException
import java.io.Closeable
import java.io.DataInputStream
import java.net.Inet4Address
import java.net.InetAddress
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketException
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.contentOrNull
import javax.net.ssl.SSLException
import javax.net.ssl.SSLServerSocket
import javax.net.ssl.SSLSocket

/** Where a phone that joined another phone's direct link is listening, for the phone that hosts the link. */
data class PhoneInviteReady(val address: String, val port: Int, val sessionId: String, val fingerprint: String)

interface LanServerCallbacks {
    /** This phone's profile photo (a small JPEG) for a paired device that asks for it, or null if it has none. */
    fun ownAvatar(): ByteArray? = null
    /** Whether the photo may go to devices that are not paired (the person turned "everyone nearby" on). */
    fun photoIsPublic(): Boolean = false
    /**
     * A phone that can't join other phones' direct links (some drivers refuse) hosts one instead and invites this
     * phone to join it. Returns where this phone listens on that link, or null to decline.
     */
    fun onPhoneInvite(peerFingerprint: String?, fromMyDevice: Boolean, ssid: String, passphrase: String, frequency: Int?): PhoneInviteReady? = null
    fun onStatus(message: String)
    fun requestApproval(offer: IncomingOffer): Boolean
    /** Like [requestApproval], and says when the request wasn't asked at all because another one was waiting. */
    fun requestDecision(offer: IncomingOffer): Approval = if (requestApproval(offer)) Approval.ACCEPTED else Approval.DECLINED
    fun onProgress(progress: TransferProgress)
    /** A nearby PC offers a direct link. Returns true if this phone will try to join it. */
    fun onTurboOfferReceived(uri: String, fromMyDevice: Boolean, peerFingerprint: String?): Boolean = false
    /** Whether this phone could set up a direct link now for someone it has just said yes to. */
    fun canLinkForStranger(): Boolean = false
    /** A paired PC is about to send (files were picked there) and asks this phone to set up the direct link now. */
    fun onHoldRequested(peerFingerprint: String?, fromMyDevice: Boolean): Boolean = false
    /** This phone's Wi-Fi Direct name and address while it's waiting for a PC to link, else null. */
    fun p2pIdentity(): Pair<String?, String?>? = null
    /** Refuse anything that isn't paired, without a prompt. */
    fun onlyMyDevices(): Boolean = false
    /** Another phone asks for a direct phone-to-phone link. Returns the link's details (a Turbo URI) or null. */
    fun onPhoneLinkRequested(peerFingerprint: String?, fromMyDevice: Boolean): String? = null
    /** Double Snap: hold a snap-sent offer (even from a paired device) so the user can snap to catch it. */
    fun catchesSnaps(): Boolean = false
    /** New pairings are allowed: the user has the Add a device screen open, or accepts from everyone. */
    fun pairingAllowed(): Boolean = false
    fun confirmPairing(request: Pairing.Request): Boolean = false
    /** Files have started to arrive: drives the live "Receiving" card and haptics. */
    fun onReceiveStarted(senderName: String, files: List<OfferedFile>, fromMyDevice: Boolean) {}
    /** [firstSaved] is the first file's saved location, for the preview and Open button. */
    fun onReceived(senderName: String, fileCount: Int, totalBytes: Long, fromMyDevice: Boolean,
                   firstSaved: android.net.Uri? = null, firstName: String = "", firstMime: String = "") {}
    fun onPeerSeen(peer: NearbyReceiver) {}
    /** A paired device removed this phone from its own list. */
    fun onRemotelyUnpaired(name: String) {}
}

/** Pinned-TLS listener on local Wi-Fi. Both ends prove who they are; paired devices skip the prompt. */
class LanTransferServer(
    context: Context,
    private val callbacks: LanServerCallbacks,
    private val trust: TrustedDeviceStore = TrustedDeviceStore.get(context),
) {
    companion object {
        const val PORT = 39_771
        /** Files up to this size in a batch are received privately and published in the background. */
        const val SMALL_FILE_BYTES = 8L * 1024 * 1024
        const val BACKGROUND_BEACON_MILLIS = 30_000L
        const val OPEN_BEACON_MILLIS = 3_000L
        /** Shared by every receiver of this app: Accept is given on the Wi-Fi one and used on the direct link's one. */
        val linkGrants = LinkGrants()
        /** Test builds only (set over adb): behave as if no device were paired, to test the stranger path. */
        @Volatile var debugTreatAsStranger = false
    }

    private val appContext = context.applicationContext
    private val store = PartialFileStore(appContext)
    private val discovery = LanDiscoveryService()
    private val executor: ExecutorService = Executors.newSingleThreadExecutor()
    // Each connection gets its own thread, so a waiting prompt or a slow device never blocks the rest. One transfer
    // may hold its main connection and a few data connections, so there is room beside it for others.
    private val connections: ExecutorService = Executors.newFixedThreadPool(8 + StripeCodec.STREAMS)
    /** The data connections of the transfer being received now, if any may still join. */
    @Volatile private var stripeGroup: StripeGroup? = null
    // Files arrive one transfer at a time; a second sender waits its turn instead of colliding.
    private val transferSlot = java.util.concurrent.Semaphore(1)
    private val activeSockets = java.util.concurrent.ConcurrentHashMap.newKeySet<Socket>()
    @Volatile private var cancelRequested = false
    @Volatile private var advertising = false
    private val running = AtomicBoolean(false)
    @Volatile private var serverSocket: ServerSocket? = null
    @Volatile private var tlsSession: ServerTlsSession? = null
    @Volatile private var sessionId: String? = null
    @Volatile private var session: ReceiverSession? = null
    @Volatile private var presence: LanDiscoveryService.Presence? = null
    @Volatile private var beaconInterval = BACKGROUND_BEACON_MILLIS
    private val power = appContext.getSystemService(Context.POWER_SERVICE) as PowerManager

    init {
        val blocked = BlockList.get(appContext)
        sharedOfferGate.blocked = blocked::isBlocked
    }

    /** The address this receiver listens on, or null when stopped. */
    val boundAddress: String? get() = session?.address

    fun setBeaconInterval(millis: Long) {
        beaconInterval = millis
        presence?.intervalMillis = millis
    }

    fun announceNow() { presence?.announceNow() }

    fun start(): ReceiverSession {
        return startInternal(null)
    }

    internal fun startForInteropTest(bindAddress: InetAddress): ReceiverSession = startInternal(bindAddress)

    /** Turbo receiver: listens on the direct-link address only and is not advertised on the LAN. */
    fun startTurbo(linkAddress: InetAddress): ReceiverSession {
        // A link receiver shares this phone's session with the main one, so it must never clear the
        // partly received files when it closes: a send that falls back to Wi-Fi resumes from them.
        linkOnly = true
        return startInternal(linkAddress, advertise = false)
    }

    @Volatile private var linkOnly = false

    /**
     * Set on the receiver behind a code this phone shows: only a plain file send carrying that code's token gets in
     * (plus the extra data connections of the transfer it started). Every other request is refused on this link.
     */
    @Volatile var codeGate: com.fastshare.android.turbo.CodeGate? = null

    private fun startInternal(bindAddress: InetAddress?, advertise: Boolean = true): ReceiverSession {
        check(running.compareAndSet(false, true)) { "Receiver is already running" }
        // Stable, so a paired PC can reach this phone straight away, even before hearing a beacon.
        val id = try { TransferTls.identity().deviceId } catch (error: Throwable) {
            running.set(false)
            throw error
        }
        val tls = try { TransferTls.createServerSession(id) } catch (error: Throwable) {
            running.set(false)
            throw error
        }
        return try {
            val address = bindAddress ?: localWifiAddress()
            val listener = tls.context.serverSocketFactory
                .createServerSocket(PORT, 16, address) as SSLServerSocket
            listener.reuseAddress = true
            listener.wantClientAuth = true
            listener.enabledProtocols = listener.supportedProtocols
                .filter { it == "TLSv1.3" || it == "TLSv1.2" }.toTypedArray()
            serverSocket = listener
            tlsSession = tls
            sessionId = id
            val deviceId = id
            val name = deviceName()
            val receiver = ReceiverSession(address.hostAddress ?: address.toString(), PORT, id,
                tls.certificateFingerprint, tls.comparisonCode, deviceId, name)
            session = receiver
            advertising = advertise
            if (advertise) presence = discovery.presence(receiver, beaconInterval, callbacks::onPeerSeen)
            executor.execute { acceptLoop(listener, tls, id) }
            callbacks.onStatus("Receiving on ${receiver.address}:${receiver.port}")
            receiver
        } catch (error: Throwable) {
            running.set(false)
            throw error
        }
    }

    fun stop() {
        if (!running.compareAndSet(true, false)) return
        runCatching { serverSocket?.close() }
        serverSocket = null
        presence?.close()
        presence = null
        tlsSession = null
        if (!linkOnly) sessionId?.let(store::cancelSession)
        sessionId = null
        session = null
        if (!linkOnly) callbacks.onStatus("Receiver stopped")
    }

    fun close() {
        stop()
        executor.shutdownNow()
        connections.shutdownNow()
    }

    /** Whether a sender is connected to this receiver right now. */
    fun hasConnection(): Boolean = activeSockets.isNotEmpty()

    /** Stops the files arriving right now. The sender sees the cancel and incomplete files are removed. */
    fun cancelActive() {
        cancelRequested = true
        activeSockets.forEach { runCatching { it.close() } }
    }

    private fun acceptLoop(listener: ServerSocket, tls: ServerTlsSession, activeSessionId: String) {
        while (running.get() && !listener.isClosed) {
            val socket = try {
                listener.accept()
            } catch (error: Throwable) {
                // Only a closed listener ends the loop; one bad connection never stops receiving.
                if (!running.get() || listener.isClosed) break
                AppLog.w("Accept failed: ${safeMessage(error)}")
                continue
            }
            try {
                connections.execute { serve(socket, tls, activeSessionId) }
            } catch (error: java.util.concurrent.RejectedExecutionException) {
                runCatching { socket.close() }
            }
        }
    }

    private fun serve(socket: Socket, tls: ServerTlsSession, activeSessionId: String) {
        // The phone may be asleep: an incoming connection wakes it only briefly, so hold it awake while this one runs.
        val wake = power.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "FastShare:incoming").apply {
            setReferenceCounted(false)
            acquire(30 * 60 * 1000L)
        }
        val progress = TransferPhase()
        activeSockets.add(socket)
        try {
            socket.use { handleClient(it, tls, activeSessionId, progress) }
        } catch (error: Throwable) {
            // Probes, refused pairings and timeouts before any file was accepted aren't the user's business.
            // Reported even when this server is already shutting down: Stop on a direct link closes it at once, and the
            // screen must still hear that the transfer ended, or it stays on "Receiving" for good.
            if (progress.accepted) {
                if (cancelRequested) {
                    store.cancelSession(activeSessionId)
                    callbacks.onStatus("Transfer cancelled")
                } else {
                    callbacks.onStatus("Transfer stopped: ${friendly(error)}")
                }
            }
            AppLog.w("Connection ended: ${safeMessage(error)}")
        } finally {
            activeSockets.remove(socket)
            if (progress.holdsSlot) transferSlot.release()
            progress.grantFiles?.let { granted ->
                // Spent once the files are in, or someone stopped them; a broken link may be retried without asking again.
                if (progress.grantSpent || cancelRequested) linkGrants.end(progress.grantFingerprint)
                else linkGrants.retryLater(progress.grantFingerprint, granted)
            }
            if (progress.accepted) cancelRequested = false
            progress.stripes?.let { group ->
                if (stripeGroup === group) stripeGroup = null
                group.release()
            }
            runCatching { wake.release() }
        }
    }

    /** What a connection has reached, so its failure is reported only when it matters. */
    private class TransferPhase {
        @Volatile var accepted = false
        @Volatile var holdsSlot = false
        var stripes: StripeGroup? = null
        var grantFingerprint: String? = null
        var grantFiles: List<OfferedFile>? = null
        @Volatile var grantSpent = false
    }

    /**
     * The extra connections an accepted transfer may add to carry its big files. Joining takes the random [token], told
     * only to that transfer's sender over its pinned connection, and the same sender certificate.
     */
    private class StripeGroup(private val sender: String?) {
        val token: String = ByteArray(16).also(java.security.SecureRandom()::nextBytes)
            .joinToString("") { "%02x".format(it) }
        private val sockets = ArrayList<javax.net.ssl.SSLSocket>()
        private val over = java.util.concurrent.CountDownLatch(1)

        @Synchronized
        fun join(offeredToken: String, peer: String?, socket: javax.net.ssl.SSLSocket): Boolean {
            val allowed = over.count > 0 && sockets.size < StripeCodec.STREAMS && peer == sender &&
                java.security.MessageDigest.isEqual(offeredToken.toByteArray(), token.toByteArray())
            if (allowed) sockets.add(socket)
            return allowed
        }

        @Synchronized
        fun connections(count: Int): List<javax.net.ssl.SSLSocket> {
            require(count >= 2 && sockets.size == count) { "The sender's data connections don't match" }
            return sockets.toList()
        }

        @Synchronized
        fun closeSockets() = sockets.forEach { runCatching { it.close() } }

        /** Keeps a data connection's thread, and so the connection, alive until the transfer is over. */
        fun awaitEnd() = over.await()

        fun release() = over.countDown()
    }

    private fun friendly(error: Throwable): String = when (error) {
        is java.net.SocketTimeoutException -> "the sender stopped responding"
        // This server shutting down interrupts the thread that was receiving: to a person, the link simply went.
        is SocketException, is EOFException, is InterruptedException -> "the connection was lost"
        is javax.net.ssl.SSLException -> "the connection was lost"
        else -> safeMessage(error)
    }

    private fun handleClient(raw: Socket, tls: ServerTlsSession, activeSessionId: String, phase: TransferPhase) {
        raw.tcpNoDelay = true
        raw.keepAlive = true
        raw.sendBufferSize = 4 * 1024 * 1024
        raw.receiveBufferSize = 4 * 1024 * 1024
        val socket = TransferTls.configure(raw)
        socket.use { secure ->
            // A silent connection must not hold up the receiver.
            secure.soTimeout = 15_000
            secure.startHandshake()
            val peerFingerprint = TransferTls.peerFingerprint(secure)
            val peerAddress = raw.inetAddress?.hostAddress
            val trusted = !debugTreatAsStranger && trust.isTrusted(peerFingerprint)
            if (trusted && peerAddress != null && advertising) trust.updateAddress(peerFingerprint!!, peerAddress, PORT)
            val input = secure.inputStream
            val output = secure.outputStream
            val hello = readMessage(input)
            codeGate?.let { gate ->
                val type = hello.string("type")
                val token = (hello["codeToken"] as? kotlinx.serialization.json.JsonPrimitive)?.takeIf { it.isString }?.content
                require(type == "dataJoin" || (type == "hello" && gate.admit(token, peerFingerprint))) {
                    "Not this code's sender"
                }
            }
            secure.soTimeout = 130_000
            if (hello.string("type") == "dataJoin") {
                // Part of a transfer already accepted: no offer, prompt or turn of its own.
                val group = stripeGroup
                require(group != null && hello.string("sessionId") == activeSessionId &&
                    group.join(hello.string("token"), peerFingerprint, secure)) { "Not part of the current transfer" }
                writeMessage(output, ProtocolMessages.message("dataJoinAck"))
                output.flush()
                group.awaitEnd()
                return
            }
            if (hello.string("type") == "unpair") {
                // Only the paired device itself can remove the pairing: it proved its identity above.
                if (trusted) {
                    val name = trust.get(peerFingerprint)?.name ?: "A device"
                    trust.remove(peerFingerprint!!)
                    callbacks.onRemotelyUnpaired(name)
                }
                writeMessage(output, ProtocolMessages.message("unpaired"))
                output.flush()
                return
            }
            if (hello.string("type") == "pairCommit") {
                require(peerFingerprint != null && callbacks.pairingAllowed()) { "This device is not accepting new pairings" }
                Pairing.respond(input, output, hello, peerFingerprint, peerAddress, trust, deviceName(), callbacks::confirmPairing)
                return
            }
            if (hello.string("type") == "holdRequest") {
                val holding = callbacks.onHoldRequested(peerFingerprint, trusted)
                writeMessage(output, ProtocolMessages.message(if (holding) "holdAck" else "holdDeclined") {
                    put("sessionId", activeSessionId)
                })
                output.flush()
                return
            }
            if (hello.string("type") == "phoneInvite") {
                val ssid = hello.string("ssid")
                val passphrase = hello.string("psk")
                val frequency = (hello["freq"] as? kotlinx.serialization.json.JsonPrimitive)?.content?.toIntOrNull()
                val valid = ssid.startsWith("DIRECT-") && ssid.length <= 32 && passphrase.length in 8..63
                // Joining takes a couple of seconds; the sender waits on this connection for the answer.
                val ready = if (valid) callbacks.onPhoneInvite(peerFingerprint, trusted, ssid, passphrase, frequency) else null
                writeMessage(output, ProtocolMessages.message(if (ready != null) "phoneInviteReady" else "phoneInviteDeclined") {
                    put("sessionId", activeSessionId)
                    if (ready != null) {
                        put("address", ready.address)
                        put("port", ready.port)
                        put("receiverSessionId", ready.sessionId)
                        put("fingerprint", ready.fingerprint)
                    }
                })
                output.flush()
                return
            }
            if (hello.string("type") == "avatarRequest") {
                // Paired devices always get the photo; anyone else only if the person made it public.
                val photo = if (trusted || callbacks.photoIsPublic()) callbacks.ownAvatar() else null
                writeMessage(output, ProtocolMessages.message(if (photo != null) "avatarResponse" else "avatarDeclined") {
                    put("sessionId", activeSessionId)
                    // Only a paired device is told what this phone is called now, so it can keep its saved name current.
                    if (trusted) put("name", deviceName())
                    if (photo != null) {
                        put("tag", TransferTls.sha256(photo).take(12))
                        put("data", java.util.Base64.getEncoder().encodeToString(photo))
                    }
                })
                output.flush()
                return
            }
            if (hello.string("type") == "turboRequest") {
                // Phone to phone: open a Wi-Fi Direct group here and tell the sender how to join it. Not for a link "to hold" in
                // advance (older builds asked phones for those): owning a group stops this phone joining anyone else's.
                val onlyToHold = (hello["hold"] as? kotlinx.serialization.json.JsonPrimitive)?.content == "true"
                val uri = if (onlyToHold) null else callbacks.onPhoneLinkRequested(peerFingerprint, trusted)
                writeMessage(output, ProtocolMessages.message(if (uri != null) "turboOffer" else "turboDeclined") {
                    put("sessionId", activeSessionId)
                    uri?.let { put("uri", it) }
                })
                output.flush()
                return
            }
            if (hello.string("type") == "turboOffer") {
                val joining = callbacks.onTurboOfferReceived(hello.string("uri"), trusted, peerFingerprint)
                writeMessage(output, ProtocolMessages.message(if (joining) "turboOfferAck" else "turboOfferDeclined") {
                    put("sessionId", activeSessionId)
                    if (joining) callbacks.p2pIdentity()?.let { (name, address) ->
                        name?.let { put("p2pName", it) }
                        address?.let { put("p2pAddress", it) }
                    }
                })
                output.flush()
                return
            }
            if (hello.string("type") == "linkAsk") {
                require(hello.string("sessionId") == activeSessionId) { "Expired receiver session" }
                val answer = answerLinkAsk(hello, peerFingerprint, peerAddress, trusted)
                writeMessage(output, ProtocolMessages.message("linkAnswer") {
                    put("sessionId", activeSessionId)
                    put("answer", answer)
                })
                output.flush()
                return
            }
            require(hello.string("type") == "hello" && hello.long("protocolVersion") == ProtocolMessages.VERSION.toLong() &&
                hello.string("sessionId") == activeSessionId) { "Unsupported protocol or expired receiver session" }
            // A paired device is known by its key, so the name saved at pairing is shown, not the one it sent.
            val senderName = trust.get(peerFingerprint)?.name ?: hello.string("senderName").take(80).ifBlank { "Android device" }
            writeMessage(output, ProtocolMessages.message("helloAck") {
                put("protocolVersion", ProtocolMessages.VERSION)
                put("sessionId", activeSessionId)
                put("receiverDeviceId", session?.deviceId.orEmpty())
                put("receiverName", session?.displayName ?: deviceName())
            })

            // One transfer at a time. A second sender waits up to two minutes, then is told this phone is busy.
            // Someone who would be refused anyway never takes the slot, and gets only a short time to send the offer.
            // A device the person blocked is refused the same way, and silently: no prompt, no status, no file names.
            val blocked = !trusted && sharedOfferGate.isBlocked(peerFingerprint)
            if (blocked) AppLog.i("Refused an offer from a blocked device")
            val refusedUpFront = !trusted && (blocked || callbacks.onlyMyDevices())
            if (refusedUpFront) {
                secure.soTimeout = 15_000
            } else {
                if (!transferSlot.tryAcquire(120, java.util.concurrent.TimeUnit.SECONDS)) throw IOException("Receiver is busy")
                phase.holdsSlot = true
            }
            val offerMessage = readMessage(input)
            require(offerMessage.string("type") == "offer" && offerMessage.string("sessionId") == activeSessionId) {
                "Invalid file offer"
            }
            val files = parseOffer(offerMessage)
            val sentWithSnap = (offerMessage["snap"] as? kotlinx.serialization.json.JsonPrimitive)?.content == "true"
            // Never lets in a sender that would otherwise be refused: catching is just another way to accept.
            val catching = sentWithSnap && callbacks.catchesSnaps() && (trusted || !callbacks.onlyMyDevices())
            val freeBytes = freeSpaceBytes()
            val totalOffered = files.fold(0L) { sum, file -> sum + file.size }
            val roomForAll = totalOffered <= freeBytes
            // Accepted a moment ago, when the sender asked before setting up the direct link: these files, this device.
            val grantedEarlier = !trusted && linkGrants.accepts(peerFingerprint, files)
            val approval = when {
                refusedUpFront -> Approval.DECLINED
                // Said no before the user is even asked, so a transfer never starts that can't finish.
                !roomForAll -> {
                    callbacks.onStatus("Not enough space for ${files.size} file(s) from $senderName")
                    Approval.DECLINED
                }
                grantedEarlier -> Approval.ACCEPTED
                catching -> {
                    callbacks.onStatus("Your turn. Snap twice to catch.")
                    callbacks.requestDecision(IncomingOffer(senderName, files, peerFingerprint, sentWithSnap = true,
                        previews = acceptPreviews(offerMessage, files), paired = trusted))
                }
                trusted -> Approval.ACCEPTED
                callbacks.onlyMyDevices() -> Approval.DECLINED
                else -> {
                    // A stranger gets one prompt at a time, and a cool-down after being declined, so nobody can flood this phone
                    // with prompts or hold its single transfer slot with one nobody answers.
                    val sender = peerAddress ?: "unknown"
                    if (!sharedOfferGate.tryOpen(sender, peerFingerprint)) {
                        callbacks.onStatus("Turned away a request from $senderName: too many requests")
                        Approval.DECLINED
                    } else {
                        callbacks.onStatus("Reviewing ${files.size} file(s) from $senderName")
                        var answer = Approval.DECLINED
                        try {
                            // Previews are only checked for a prompt that is really shown.
                            answer = callbacks.requestDecision(IncomingOffer(senderName, files, peerFingerprint, previews = acceptPreviews(offerMessage, files)))
                        } finally {
                            // Busy (another request was waiting) is not this sender's decline: no cool-down.
                            if (answer == Approval.BUSY) sharedOfferGate.release(sender) else sharedOfferGate.close(sender, answer.accepted)
                        }
                        answer
                    }
                }
            }
            val accepted = approval.accepted
            writeMessage(output, ProtocolMessages.message("decision") {
                put("sessionId", activeSessionId)
                put("accepted", accepted)
                if (!accepted) put("reason", if (!refusedUpFront && !roomForAll) "Not enough space on the receiver" else approval.reason ?: "Receiver declined")
            })
            if (!accepted) return
            phase.accepted = true
            if (grantedEarlier) {
                phase.grantFingerprint = peerFingerprint
                phase.grantFiles = files
                linkGrants.retryLater(peerFingerprint, files)
            }
            callbacks.onReceiveStarted(senderName, files, trusted)
            var firstSaved: android.net.Uri? = null

            // Files of this same batch that already arrived whole (an earlier try got that far): not sent again.
            val alreadyReceived = HashMap<String, PartialFileStore.CompletedFile>()
            val offsets = files.map { file ->
                val done = store.completed(activeSessionId, file.fileId, file.size)
                if (done != null) alreadyReceived[file.fileId] = done
                val offset = if (done != null) file.size else store.partialLength(activeSessionId, file.fileId)
                require(offset in 0..file.size) { "Partial file is longer than the offered source" }
                file.fileId to offset
            }
            val group = StripeGroup(peerFingerprint)
            phase.stripes = group
            stripeGroup = group
            writeMessage(output, ProtocolMessages.message("resume") {
                put("sessionId", activeSessionId)
                // Optional; a sender that doesn't know these sends everything over this one connection.
                put("streams", StripeCodec.STREAMS)
                put("streamToken", group.token)
                put("files", ProtocolMessages.fileArray(offsets.map { (fileId, offset) ->
                    ProtocolMessages.message("offset") {
                        put("fileId", fileId)
                        put("offsetBytes", offset)
                    }
                }))
            })

            val total = files.fold(0L) { sum, file -> Math.addExact(sum, file.size) }
            var completed = offsets.sumOf { it.second }
            // Small files in a batch are received privately and published to the gallery or Downloads on background threads,
            // so the ~80 ms Android takes per media item no longer holds up the next file.
            // One thread on Android 9, where publishing goes through shared temporary names.
            val publisher = if (files.size > 1) java.util.concurrent.Executors.newFixedThreadPool(
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) 4 else 1) else null
            // Before clearing a cancelled session, let every acknowledged (verified) file finish publishing,
            // so what ends up saved is exactly the files that completed, not a race.
            fun settlePublishing() {
                publisher?.shutdown()
                runCatching { publisher?.awaitTermination(30, java.util.concurrent.TimeUnit.SECONDS) }
            }
            val published = ArrayList<java.util.concurrent.Future<android.net.Uri>>()
            try {
            files.forEach { file ->
                val start = readMessage(input)
                if (start.string("type") == "cancel") {
                    phase.grantSpent = true
                    handleCancel(start, activeSessionId, output)
                    return
                }
                val offset = offsets.first { it.first == file.fileId }.second
                require(start.string("type") == "fileStart" && start.string("fileId") == file.fileId &&
                    start.long("offsetBytes") == offset && start.long("lengthBytes") == file.size - offset) {
                    "File range does not match the accepted offer"
                }
                val receivedBefore = alreadyReceived[file.fileId]
                if (receivedBefore != null) {
                    // Nothing to receive: the sender reports the file's end and its hash, which must still match what was saved.
                    callbacks.onStatus("${file.name} was already received")
                    require(FileChunkCodec.readInto(DataInputStream(input), ByteArray(1)) == 0) {
                        "Expected no file body for a file that was already received"
                    }
                    val doneMessage = readMessage(input)
                    if (doneMessage.string("type") == "cancel") {
                        require(doneMessage.string("sessionId") == activeSessionId) { "Cancel is for another session" }
                        phase.grantSpent = true
                        settlePublishing(); store.cancelSession(activeSessionId)
                        acknowledgeCancel(output, activeSessionId)
                        return
                    }
                    require(doneMessage.string("type") == "fileComplete" && doneMessage.string("fileId") == file.fileId) {
                        "Missing file completion marker"
                    }
                    if (!doneMessage.string("sha256").equals(receivedBefore.sha256, ignoreCase = true)) {
                        // The file changed since it was received: forget the old copy so the next try sends it again.
                        store.forgetCompleted(activeSessionId, file.fileId)
                        throw IOException("${file.name} changed since it was received. Send it again.")
                    }
                    if (firstSaved == null) firstSaved = receivedBefore.uri
                    writeMessage(output, ProtocolMessages.message("ack") {
                        put("fileId", file.fileId)
                        put("verifiedBytes", file.size)
                    })
                    callbacks.onProgress(TransferProgress(completed, total, 0, file.name, receiving = true))
                    return@forEach
                }
                callbacks.onStatus("Receiving ${file.name}")
                var remaining = file.size - offset
                val digest = store.digestFor(activeSessionId, file.fileId, offset)
                val private = publisher != null && offset == 0L && file.size <= SMALL_FILE_BYTES
                val target = if (private) store.openPrivate(activeSessionId, file.fileId)
                    else store.openAppend(activeSessionId, file.fileId, offset, file.name, file.mimeType, file.folder)
                var cancelled = false
                var moved = false
                val chunkInput = DataInputStream(input)
                // A big file may arrive over several connections; the reader hands its chunks back in file order.
                val streams = (start["streams"] as? kotlinx.serialization.json.JsonPrimitive)?.content?.toIntOrNull()
                val stripes = streams?.let { count ->
                    // A sender that vanished must not leave this phone "receiving" for minutes. A long resume gets longer,
                    // because the sender first re-reads the part that is already here.
                    StripeReader(group.connections(count).map { it.inputStream }, offset, remaining,
                        stallMillis = 45_000 + offset / 100_000).also { it.start() }
                }
                target.use { destination -> stripes.use {
                    val chunkBuffer = ByteArray(FileChunkCodec.MAX_CHUNK_BYTES)
                    var tRead = 0L; var tWrite = 0L; var tHash = 0L; val tStart = System.nanoTime()
                    var lastTime = System.nanoTime()
                    val speed = com.fastshare.android.transfer.SpeedWindow(completed, System.nanoTime())
                    while (remaining > 0) {
                        val t0 = System.nanoTime()
                        val piece = stripes?.next()
                        val chunkLength = if (stripes == null) FileChunkCodec.readInto(chunkInput, chunkBuffer)
                            else piece?.count ?: 0
                        val data = piece?.data ?: chunkBuffer
                        tRead += System.nanoTime() - t0
                        if (chunkLength == 0) {
                            // After a data connection died the sender may be stuck writing to the others: drop them all.
                            if (stripes != null && !stripes.finish(5_000)) {
                                group.closeSockets()
                                // A cancel or hand-off that explains this is already on its way, or the sender is gone.
                                secure.soTimeout = 15_000
                            }
                            val cancel = readMessage(input)
                            // The sender moves the rest to the faster direct link: keep what arrived to resume there.
                            if (cancel.string("type") == "handoff") {
                                moved = true
                                break
                            }
                            require(cancel.string("type") == "cancel" && cancel.string("sessionId") == activeSessionId) {
                                "Sender ended a file before its offered length"
                            }
                            cancelled = true
                            break
                        }
                        require(chunkLength.toLong() <= remaining) { "File chunk exceeds the accepted length" }
                        val t1 = System.nanoTime()
                        destination.write(data, 0, chunkLength)
                        val t2 = System.nanoTime()
                        digest.update(data, 0, chunkLength)
                        tWrite += t2 - t1; tHash += System.nanoTime() - t2
                        if (piece != null) stripes.recycle(piece)
                        remaining -= chunkLength
                        completed += chunkLength
                        val now = System.nanoTime()
                        if (now - lastTime >= 200_000_000L) {
                            callbacks.onProgress(TransferProgress(completed, total,
                                speed.rate(completed, now), file.name, receiving = true))
                            lastTime = now
                        }
                    }
                    if (!cancelled && !moved) {
                        if (stripes == null) require(FileChunkCodec.readInto(chunkInput, chunkBuffer) == 0) { "Expected end of file body" }
                        else require(stripes.finish(30_000)) { "The file did not end properly on every connection" }
                    }
                    com.fastshare.android.AppLog.i("Receive timing ${file.name}: total ${(System.nanoTime() - tStart) / 1_000_000} ms, " +
                        "network ${tRead / 1_000_000} ms, write ${tWrite / 1_000_000} ms, hash ${tHash / 1_000_000} ms" +
                        (streams?.let { count -> ", $count connections, waited for room ${stripes?.waitedMillis} ms in total" } ?: ""))
                } }
                if (moved) {
                    com.fastshare.android.AppLog.i("Phase: sender moved to the direct link at ${completed / 1_000_000} MB")
                    callbacks.onStatus("Switching to the direct link…")
                    return
                }
                if (cancelled) {
                    phase.grantSpent = true
                    settlePublishing(); store.cancelSession(activeSessionId)
                    acknowledgeCancel(output, activeSessionId)
                    return
                }

                val fileComplete = readMessage(input)
                if (fileComplete.string("type") == "cancel") {
                    require(fileComplete.string("sessionId") == activeSessionId) { "Cancel is for another session" }
                    phase.grantSpent = true
                    settlePublishing(); store.cancelSession(activeSessionId)
                    acknowledgeCancel(output, activeSessionId)
                    return
                }
                require(fileComplete.string("type") == "fileComplete" && fileComplete.string("fileId") == file.fileId) {
                    "Missing file completion marker"
                }
                val actual = digest.digest().joinToString("") { byte -> "%02x".format(byte) }
                if (private) {
                    // Checked here, before the acknowledgement; a file that doesn't match fails the transfer.
                    val expected = fileComplete.string("sha256").lowercase()
                    if (store.partialFile(activeSessionId, file.fileId).length() != file.size ||
                        !java.security.MessageDigest.isEqual(actual.toByteArray(), expected.toByteArray())) {
                        store.partialFile(activeSessionId, file.fileId).delete()
                        throw java.io.IOException("Received file failed length or SHA-256 verification")
                    }
                    published += publisher!!.submit<android.net.Uri> {
                        store.publishPrivate(activeSessionId, file.fileId, file.name, file.mimeType, file.folder, file.size, expected)
                    }
                } else {
                    val saved = store.finalize(activeSessionId, file.fileId, file.size, fileComplete.string("sha256"),
                        actual, file.name, file.folder)
                    if (firstSaved == null) firstSaved = saved
                }
                writeMessage(output, ProtocolMessages.message("ack") {
                    put("fileId", file.fileId)
                    put("verifiedBytes", file.size)
                })
                callbacks.onProgress(TransferProgress(completed, total, 0, file.name, receiving = true))
            }

            val complete = readMessage(input)
            if (complete.string("type") == "cancel") {
                require(complete.string("sessionId") == activeSessionId) { "Cancel is for another session" }
                phase.grantSpent = true
                settlePublishing(); store.cancelSession(activeSessionId)
                acknowledgeCancel(output, activeSessionId)
                return
            }
            require(complete.string("type") == "complete" && complete.string("sessionId") == activeSessionId &&
                complete.long("completedFileCount") == files.size.toLong()) { "Transfer completion did not match the offer" }
            // Done only once every file is really saved.
            published.forEach { future ->
                val uri = try { future.get() } catch (error: java.util.concurrent.ExecutionException) { throw error.cause ?: error }
                if (firstSaved == null) firstSaved = uri
            }
            phase.grantSpent = true
            callbacks.onStatus("Received ${files.size} verified file(s) in your FastShare folders")
            callbacks.onReceived(senderName, files.size, total, trusted, firstSaved, files.first().name, files.first().mimeType)
            } finally {
                publisher?.shutdown()
            }
        }
    }

    /** The offer's previews that are safe to show, matched to the names files are saved under. Never fails the offer. */
    private fun acceptPreviews(message: kotlinx.serialization.json.JsonObject, files: List<OfferedFile>) = runCatching {
        val raw = com.fastshare.android.protocol.OfferPreviews.read(message).map { (name, jpeg) -> name?.let(::safeFileName) to jpeg }
        com.fastshare.android.protocol.OfferPreviews.accept(raw, files.map { it.name })
    }.getOrDefault(emptyList())

    private fun parseOffer(message: kotlinx.serialization.json.JsonObject): List<OfferedFile> {
        val raw = message.objects("files")
        require(raw.isNotEmpty() && raw.size <= 10_000) { "Invalid file count" }
        val ids = HashSet<String>()
        return raw.map { item ->
            val id = item.string("fileId")
            val name = item.string("displayName")
            val size = item.long("sizeBytes")
            val mime = item["mimeType"]?.jsonPrimitive?.contentOrNull ?: "application/octet-stream"
            require(id.matches(Regex("[0-9a-fA-F]{32}")) && ids.add(id) && size >= 0 && name.length <= 240 &&
                name.isNotBlank() && name.none(Char::isISOControl)) { "Invalid file metadata" }
            val folder = item["folder"]?.jsonPrimitive?.contentOrNull?.let(::safeFolder)
            OfferedFile(id.lowercase(), safeFileName(name), size, mime, folder)
        }
    }

    /**
     * A device that isn't paired asks first, so the direct link is only ever set up after a person said yes. Returns
     * "accepted", "declined", or "unavailable" (the sender then offers over Wi-Fi as before, with the usual prompt).
     */
    private fun answerLinkAsk(message: kotlinx.serialization.json.JsonObject, peerFingerprint: String?, peerAddress: String?,
                              trusted: Boolean): String {
        if (peerFingerprint == null || !callbacks.canLinkForStranger()) return "unavailable"
        if (!trusted && callbacks.onlyMyDevices()) return "unavailable"
        if (!trusted && sharedOfferGate.isBlocked(peerFingerprint)) {
            AppLog.i("Refused a link ask from a blocked device")
            return "declined"
        }
        val files = parseOffer(message)
        if (files.fold(0L) { sum, file -> sum + file.size } > freeSpaceBytes()) return "unavailable"
        if (trusted) {
            linkGrants.grant(peerFingerprint, files)
            return "accepted"
        }
        // The one transfer slot is held only while the question is up, so two prompts can't overwrite each other, and
        // given back before the link is set up: the files then arrive through the ordinary path.
        if (!transferSlot.tryAcquire()) return "unavailable"
        try {
            val sender = peerAddress ?: "unknown"
            val senderName = message.string("senderName").take(80).ifBlank { "Android device" }
            if (!sharedOfferGate.tryOpen(sender, peerFingerprint)) {
                callbacks.onStatus("Turned away a request from $senderName: too many requests")
                return "declined"
            }
            callbacks.onStatus("Reviewing ${files.size} file(s) from $senderName")
            var answer = Approval.DECLINED
            try {
                answer = callbacks.requestDecision(IncomingOffer(senderName, files, peerFingerprint, previews = acceptPreviews(message, files)))
            } finally {
                // Busy (another request was waiting) is not this sender's decline: no cool-down.
                if (answer == Approval.BUSY) sharedOfferGate.release(sender) else sharedOfferGate.close(sender, answer.accepted)
            }
            if (!answer.accepted) {
                linkGrants.end(peerFingerprint)
                return answer.linkAnswer
            }
            linkGrants.grant(peerFingerprint, files)
            return "accepted"
        } finally {
            transferSlot.release()
        }
    }

    private fun handleCancel(message: kotlinx.serialization.json.JsonObject, activeSessionId: String, output: java.io.OutputStream) {
        require(message.string("sessionId") == activeSessionId) { "Cancel is for another session" }
        store.cancelSession(activeSessionId)
        acknowledgeCancel(output, activeSessionId)
    }

    private fun acknowledgeCancel(output: java.io.OutputStream, activeSessionId: String) {
        // Answer first: the status below closes a direct link at once, and the sender is waiting to hear this.
        runCatching {
            writeMessage(output, ProtocolMessages.message("cancelled") { put("sessionId", activeSessionId) })
            output.flush()
        }
        callbacks.onStatus("Sender cancelled; incomplete files removed")
    }

    private fun localWifiAddress(): InetAddress = currentWifiAddress(appContext)
        ?: throw IOException("Connect this phone and PC to the same Wi-Fi network")

    private fun deviceName(): String = com.fastshare.android.DeviceName.value

    /** Room left for received files. Bytes already saved for a resume are counted by the caller's offer, so a small margin is kept. */
    private fun freeSpaceBytes(): Long = runCatching {
        val stat = android.os.StatFs(android.os.Environment.getExternalStoragePublicDirectory(android.os.Environment.DIRECTORY_DOWNLOADS).path)
        (stat.availableBytes - 64L * 1024 * 1024).coerceAtLeast(0)
    }.getOrDefault(Long.MAX_VALUE)

    private fun readMessage(input: java.io.InputStream) =
        ProtocolMessages.parse(ProtocolMessageCodec.decode(ProtocolFrameCodec.read(input)))

    private fun writeMessage(output: java.io.OutputStream, message: kotlinx.serialization.json.JsonObject) {
        ProtocolFrameCodec.write(output, ProtocolMessageCodec.encode(message.toString()))
    }

    private fun safeMessage(error: Throwable): String = error.message?.takeIf(String::isNotBlank) ?: error.javaClass.simpleName
}

/** This phone's Wi-Fi address, or null when it isn't on Wi-Fi. */
fun currentWifiAddress(appContext: Context): InetAddress? {
        val connectivity = appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val activeNetwork = connectivity.activeNetwork
        val wifiAddress = activeNetwork?.let { network ->
            val capabilities = connectivity.getNetworkCapabilities(network)
            if (capabilities?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) != true) return@let null
            connectivity.getLinkProperties(network)?.linkAddresses
                ?.map { it.address }
                ?.filterIsInstance<Inet4Address>()
                ?.firstOrNull { !it.isLoopbackAddress && !it.hostAddress.orEmpty().startsWith("169.254.") }
        }
        if (wifiAddress != null) return wifiAddress

        // Android emulators expose their virtual LAN interface as eth0 rather than wlan0.
        val interfaces = NetworkInterface.getNetworkInterfaces().toList().filter { it.isUp && !it.isLoopback }
        val wifiInterface = interfaces.firstOrNull { it.name.startsWith("wlan", ignoreCase = true) }
        val candidateInterfaces = listOfNotNull(wifiInterface) +
            if (Build.FINGERPRINT.contains("generic", ignoreCase = true) || Build.MODEL.contains("sdk_gphone", ignoreCase = true)) {
                interfaces.filter { it.name.equals("eth0", ignoreCase = true) }
            } else emptyList()
        val address = candidateInterfaces.asSequence()
            .flatMap { it.inetAddresses.toList().asSequence() }
            .filterIsInstance<Inet4Address>()
            .firstOrNull { !it.isLoopbackAddress && !it.hostAddress.orEmpty().startsWith("169.254.") }
        return address
}

