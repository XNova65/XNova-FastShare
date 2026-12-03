package com.fastshare.android.tap

import android.nfc.cardemulation.HostApduService
import android.os.Bundle
import com.fastshare.android.AppLog
import com.fastshare.android.TransferController

/**
 * Tap to Share, receiving side. When another phone running FastShare touches this one, Android hands its commands here, and this
 * phone answers with how to reach it (see [TapApdu]). It only answers while FastShare's receiver is running; Android itself only
 * calls it while the screen is on and the phone unlocked. A phone that isn't paired is still asked to accept, as always.
 */
class TapHceService : HostApduService() {
    private val responder = TapResponder { sender -> TransferController.shared.tapHandover(sender) }

    override fun processCommandApdu(commandApdu: ByteArray?, extras: Bundle?): ByteArray =
        runCatching { responder.process(commandApdu ?: ByteArray(0)) }
            .onFailure { AppLog.w("Tap to Share: couldn't answer", it) }
            .getOrElse { TapApdu.response(status = TapApdu.SW_REFUSED) }

    override fun onDeactivated(reason: Int) {
        responder.deactivated()
    }
}
