package com.fastshare.android.tap

/**
 * The receiving phone's side of a touch. [answer] is asked with the sender's certificate fingerprint and gives the record to hand
 * over, or null when this phone won't take files from that sender now (receiver off, or "Only my devices" and not one of them).
 * One responder per touch; [deactivated] when the phones move apart or another app is selected.
 */
class TapResponder(private val answer: (senderFingerprint: String) -> HandoverRecord?) {
    private var selected = false

    fun process(apdu: ByteArray): ByteArray = when (val command = TapApdu.parse(apdu)) {
        TapApdu.Command.Select -> {
            selected = true
            TapApdu.response(TapApdu.SELECT_ANSWER)
        }
        is TapApdu.Command.Handover -> {
            val record = if (selected) runCatching { answer(command.senderFingerprint)?.encode() }.getOrNull() else null
            if (record == null) TapApdu.response(status = TapApdu.SW_REFUSED) else TapApdu.response(record)
        }
        is TapApdu.Command.Rejected -> {
            if (command.status == TapApdu.SW_NOT_FOUND) selected = false
            TapApdu.response(status = command.status)
        }
    }

    fun deactivated() {
        selected = false
    }
}
