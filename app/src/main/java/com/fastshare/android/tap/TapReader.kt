package com.fastshare.android.tap

import android.app.Activity
import android.content.Context
import android.nfc.NfcAdapter
import android.nfc.Tag
import android.nfc.tech.IsoDep
import android.os.Bundle
import com.fastshare.android.AppLog
import com.fastshare.android.TransferController
import com.fastshare.android.network.TransferTls

/** Whether this phone can tap phones together: no NFC at all (the feature is hidden), NFC turned off, or ready. */
enum class TapAvailability { NONE, OFF, READY }

/**
 * Tap to Share, sending side. While the Send tab has files and is in front, the phone listens for another phone running FastShare
 * held against it, reads how to reach it, and sends there. Reader mode also stops this phone answering taps itself meanwhile.
 */
object TapReader {
    private const val TIMEOUT_MILLIS = 2_000
    private const val PRESENCE_CHECK_MILLIS = 250

    fun availability(context: Context): TapAvailability {
        val adapter = runCatching { NfcAdapter.getDefaultAdapter(context) }.getOrNull() ?: return TapAvailability.NONE
        return if (runCatching { adapter.isEnabled }.getOrDefault(false)) TapAvailability.READY else TapAvailability.OFF
    }

    fun start(activity: Activity) {
        val adapter = NfcAdapter.getDefaultAdapter(activity) ?: return
        val flags = NfcAdapter.FLAG_READER_NFC_A or NfcAdapter.FLAG_READER_NFC_B or NfcAdapter.FLAG_READER_SKIP_NDEF_CHECK
        val extras = Bundle().apply { putInt(NfcAdapter.EXTRA_READER_PRESENCE_CHECK_DELAY, PRESENCE_CHECK_MILLIS) }
        runCatching { adapter.enableReaderMode(activity, ::read, flags, extras) }.onFailure { AppLog.w("Tap to Share: reader mode unavailable", it) }
    }

    fun stop(activity: Activity) {
        val adapter = NfcAdapter.getDefaultAdapter(activity) ?: return
        runCatching { adapter.disableReaderMode(activity) }
    }

    /** Runs on an NFC thread, once for every card or phone that comes near. */
    private fun read(tag: Tag) {
        val controller = TransferController.shared
        val isoDep = IsoDep.get(tag) ?: return
        var holding = false
        try {
            isoDep.connect()
            isoDep.timeout = TIMEOUT_MILLIS
            val selected = isoDep.transceive(TapApdu.select())
            // A bank card, a transit card or a phone without FastShare: nothing to do.
            if (TapApdu.status(selected) != TapApdu.SW_OK || !isFastShare(TapApdu.body(selected))) return
            holding = true
            controller.tapHolding(true)
            val answer = isoDep.transceive(TapApdu.handoverRequest(TransferTls.identity().fingerprint))
            val newer = TapApdu.body(selected)[2] > HandoverRecord.VERSION
            when (TapApdu.status(answer)) {
                TapApdu.SW_OK -> HandoverRecord.decode(TapApdu.body(answer))?.let(controller::sendByTap)
                    ?: if (newer) controller.tapNeedsUpdate() else AppLog.w("Tap to Share: the other phone's answer could not be read")
                else -> controller.tapRefused()
            }
        } catch (error: Exception) {
            // Moved apart too soon: the next touch tries again.
            AppLog.w("Tap to Share: reading the other phone failed", error)
        } finally {
            if (holding) controller.tapHolding(false)
            runCatching { isoDep.close() }
        }
    }

    private fun isFastShare(answer: ByteArray): Boolean =
        answer.size >= 3 && answer[0] == 'F'.code.toByte() && answer[1] == 'S'.code.toByte() && answer[2] >= 1
}
