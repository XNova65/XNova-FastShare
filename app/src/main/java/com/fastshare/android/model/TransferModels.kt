package com.fastshare.android.model

import android.net.Uri

data class SelectedFile(
    val uri: Uri,
    val name: String,
    val size: Long,
    val mimeType: String,
    val sizeKnown: Boolean = true,
    /** Path inside a shared folder, such as "Holiday/2024", or null for a single file. */
    val folder: String? = null,
)

data class ReceiverSession(
    val address: String,
    val port: Int,
    val sessionId: String,
    val certificateFingerprint: String,
    val comparisonCode: String,
    val deviceId: String = "",
    val displayName: String = "Android device",
)

/** One share waiting for its device, as the Send tab lists it. */
data class WaitingShareInfo(val id: Long, val deviceName: String, val count: Int)

data class NearbyReceiver(
    val deviceId: String,
    val displayName: String,
    val address: String,
    val port: Int,
    val sessionId: String,
    val certificateFingerprint: String,
    /** "android" for phones and tablets running FastShare; null from older versions and PCs. */
    val platform: String? = null,
    /** A short tag of the profile photo this device shares with paired devices, or null if it has none. */
    val avatarTag: String? = null,
) {
    /** A phone, by what it says it is, or (older versions) by its name. */
    val isPhone: Boolean get() = platform == "android" ||
        displayName.contains("phone", true) || displayName.startsWith("SM-") || displayName.contains("Galaxy", true) || displayName.contains("Pixel", true)
}

data class OfferedFile(
    val fileId: String,
    val name: String,
    val size: Long,
    val mimeType: String = "application/octet-stream",
    val folder: String? = null,
)

data class IncomingOffer(
    val senderName: String,
    val files: List<OfferedFile>,
    /** The sender's certificate, which (unlike its name) it cannot fake. */
    val senderFingerprint: String? = null,
    /** Sent with a double snap: the receiver may catch it with one (Double Snap). */
    val sentWithSnap: Boolean = false,
    /** Small pictures of up to three offered photos or videos, already checked (OfferPreviews.accept). */
    val previews: List<com.fastshare.android.protocol.OfferPreview> = emptyList(),
    /** From a paired device (only asked when it was sent with a snap); otherwise a device that isn't paired. */
    val paired: Boolean = false,
)

data class TransferProgress(
    val completedBytes: Long = 0,
    val totalBytes: Long = 0,
    val bytesPerSecond: Long = 0,
    val currentFile: String = "",
    val receiving: Boolean = false,
) {
    val fraction: Float
        get() = if (totalBytes <= 0) 0f else (completedBytes.toDouble() / totalBytes)
            .coerceIn(0.0, 1.0).toFloat()
}

/** How files travel between this phone and a paired PC. */
enum class LinkMode(val key: String, val title: String, val detail: String) {
    AUTO("auto", "Auto", "Wi-Fi Direct for big files, your router for small ones. Your phone stays on its Wi-Fi either way."),
    DIRECT("direct", "Fastest", "Always Wi-Fi Direct: straight to the PC, skipping the router, at up to about 75 MB/s. Your phone stays on its Wi-Fi."),
    WIFI("wifi", "Wi-Fi only", "Always through your router, at about 15 MB/s. Nothing extra is switched on.");

    companion object {
        fun of(key: String?) = entries.firstOrNull { it.key == key } ?: AUTO
    }
}

data class UiState(
    /** The name other devices see for this phone (shown in Settings). */
    val deviceName: String = "",
    /** Whether everyone nearby (not just paired devices) may see this phone's photo. */
    val photoPublic: Boolean = false,
    /** Paired devices: files from these arrive without a prompt. */
    val trustedDevices: List<com.fastshare.android.network.TrustedDevice> = emptyList(),
    /** A pairing waiting for the user to compare the code. */
    val pairingPrompt: com.fastshare.android.network.Pairing.Request? = null,
    val pairingStatus: String? = null,
    val backgroundEnabled: Boolean = true,
    val onlyMyDevices: Boolean = false,
    /** When the "receive from anyone for a while" door closes (epoch ms); 0 or in the past means shut. */
    val receiveOpenUntil: Long = 0L,
    val useBluetooth: Boolean = true,
    val linkMode: LinkMode = LinkMode.AUTO,
    val status: String = "Ready",
    val selectedFiles: List<SelectedFile> = emptyList(),
    val receiverSession: ReceiverSession? = null,
    val nearbyReceivers: List<NearbyReceiver> = emptyList(),
    val scanningForReceivers: Boolean = false,
    val incomingOffer: IncomingOffer? = null,
    val pendingPairingCode: String? = null,
    val sending: Boolean = false,
    val transfer: TransferProgress? = null,
    val error: String? = null,
    /** Chosen files being downloaded from a cloud app before they can go, such as "Downloading 2 files from Jio Cloud… 40%". */
    val fetching: String? = null,
    /**
     * Photos and videos left out of the chosen files because their location could not be removed. Stays until closed,
     * new files are chosen or the choice is cleared; sends, errors and status changes leave it alone.
     */
    val leftOutNote: LeftOutNote? = null,
    val turboScanning: Boolean = false,
    val turboActive: Boolean = false,
    val turboNeedsFiles: Boolean = false,
    val turboStatus: String? = null,
    val turboSummary: String? = null,
    val doneTitle: String? = null,
    /** The nearby device this phone is sending to, so its circle can show progress. */
    val activeDeviceId: String? = null,
    val lastSender: String? = null,
    /** Files of the transfer this phone accepted, so the receiving screen can show each one. */
    val incomingFiles: List<OfferedFile> = emptyList(),
    /** Files from another device have been accepted and are about to arrive. */
    val receivingSoon: Boolean = false,
    /** Pairing is running, so the Pair button is disabled. */
    val pairingBusy: Boolean = false,
    /** How files are moving right now, from whichever link actually carries them. */
    val viaDirectLink: Boolean = false,
    /** A direct link with a paired PC is already up, so sends and receives start at full speed at once. */
    val linkReady: Boolean = false,
    /** Measured numbers of the transfer that just finished, for the Delivered screen. */
    val doneStats: DoneStats? = null,
    /** Finished transfers, newest first. */
    val history: List<HistoryEntry> = emptyList(),
    /** Sending to several devices at once; stays a moment after they all finish so each result can be read. */
    val multiSend: MultiSendState? = null,
    /** Files added to the send that is running, which go next; null when there is no send to add files to. */
    val addedCount: Int? = null,
    /** Added files that had to be left out of the last send; stays until the next choice of files or send. */
    val addedNotice: String? = null,
    /** Files shared to a paired device while the phone was busy, each share waiting in line for its own device. */
    val waitingShares: List<WaitingShareInfo> = emptyList(),
    /** Shares that were waiting when FastShare was last ended, said once on screen; kept until the screen has shown it. */
    val unsentNotice: String? = null,
    /** Tap to Share: another phone is touching this one and its details are being read ("Hold steady…"). */
    val tapHolding: Boolean = false,
    /** Tap to Share: the send that is running started with the phones touching. */
    val sendingByTap: Boolean = false,
    /** Tap to Share: a phone that isn't paired was touched; "Send to <name>?" waits for the person. */
    val tapConfirm: NearbyReceiver? = null,
    /**
     * "Send location with photos and videos" in Settings (saved, off by default). Off, chosen photos and videos go as
     * copies without location; on, they go untouched.
     */
    val sendLocation: Boolean = false,
    /** The chosen photos and videos are being swapped for copies without location (or back); a send waits for it. */
    val cleaningPhotos: Boolean = false,
    /** A contact picked to send, shown with its parts to tick before choosing a device. */
    val contactDraft: ContactCard? = null,
    /** False when only the picked contact's name could be read (Contacts access not given). */
    val contactDraftComplete: Boolean = true,
    /** The contact that just arrived, shown with "Save contact" on the Received screen. */
    val receivedContact: ContactCard? = null,
) {
    /** True while files are moving or a link is being set up. */
    val busy: Boolean get() = sending || turboActive || transfer != null || receivingSoon || multiSend?.running == true
}
