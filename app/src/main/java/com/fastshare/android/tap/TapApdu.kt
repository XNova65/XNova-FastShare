package com.fastshare.android.tap

/**
 * Tap to Share over NFC: the two short ISO 7816-4 commands the sending phone gives the receiving phone, and the status words
 * that come back. The receiving phone plays a card (Android host card emulation), the sending phone reads it.
 *
 * 1. SELECT by name of FastShare's own application id: `00 A4 04 00 07 F0 46 53 48 41 52 45 00`, answered with
 *    [SELECT_ANSWER] and 90 00.
 * 2. HANDOVER `80 10 00 00 20 <the sender's 32-byte certificate fingerprint> 00`, answered with a [HandoverRecord] and 90 00,
 *    or 69 85 when this receiver won't take files from that sender now.
 */
object TapApdu {
    /** A proprietary application id (it starts with F), "FSHARE" after the F0. Must match res/xml/tap_apdu_service.xml. */
    val AID: ByteArray = byteArrayOf(0xF0.toByte(), 0x46, 0x53, 0x48, 0x41, 0x52, 0x45)

    /** "FS" and the version of the handover the receiving phone speaks. */
    val SELECT_ANSWER: ByteArray = byteArrayOf(0x46, 0x53, HandoverRecord.VERSION.toByte())

    const val SW_OK = 0x9000
    const val SW_WRONG_LENGTH = 0x6700
    const val SW_REFUSED = 0x6985
    const val SW_NOT_FOUND = 0x6A82
    const val SW_INS_NOT_SUPPORTED = 0x6D00
    const val SW_CLA_NOT_SUPPORTED = 0x6E00

    private const val CLA_ISO = 0x00
    private const val CLA_PROPRIETARY = 0x80
    private const val INS_SELECT = 0xA4
    private const val INS_HANDOVER = 0x10
    private const val FINGERPRINT_BYTES = 32

    sealed interface Command {
        data object Select : Command
        data class Handover(val senderFingerprint: String) : Command
        data class Rejected(val status: Int) : Command
    }

    fun select(): ByteArray = byteArrayOf(CLA_ISO.toByte(), INS_SELECT.toByte(), 0x04, 0x00, AID.size.toByte()) + AID + byteArrayOf(0x00)

    /** [senderFingerprint]: this phone's certificate fingerprint, so the receiving phone can tell whether it is one of its own devices. */
    fun handoverRequest(senderFingerprint: String): ByteArray {
        val hex = senderFingerprint.replace(":", "").trim().lowercase()
        require(hex.matches(Regex("[0-9a-f]{64}"))) { "Not a certificate fingerprint" }
        return byteArrayOf(CLA_PROPRIETARY.toByte(), INS_HANDOVER.toByte(), 0x00, 0x00, FINGERPRINT_BYTES.toByte()) + Hex.decode(hex) + byteArrayOf(0x00)
    }

    /** Reads a command from a phone this one knows nothing about. Anything malformed becomes [Command.Rejected], never an exception. */
    fun parse(apdu: ByteArray): Command {
        if (apdu.size < 4) return Command.Rejected(SW_WRONG_LENGTH)
        val cla = apdu[0].toInt() and 0xFF
        val ins = apdu[1].toInt() and 0xFF
        return when {
            cla == CLA_ISO && ins == INS_SELECT -> {
                val data = commandData(apdu) ?: return Command.Rejected(SW_WRONG_LENGTH)
                val byName = apdu[2].toInt() == 0x04
                if (byName && data.contentEquals(AID)) Command.Select else Command.Rejected(SW_NOT_FOUND)
            }
            cla == CLA_ISO -> Command.Rejected(SW_INS_NOT_SUPPORTED)
            cla != CLA_PROPRIETARY -> Command.Rejected(SW_CLA_NOT_SUPPORTED)
            ins != INS_HANDOVER -> Command.Rejected(SW_INS_NOT_SUPPORTED)
            else -> {
                val data = commandData(apdu)
                if (data == null || data.size != FINGERPRINT_BYTES) Command.Rejected(SW_WRONG_LENGTH)
                else Command.Handover(Hex.encode(data))
            }
        }
    }

    /** The data of a short command with data (Lc, data, then an optional Le), or null if the lengths don't add up. */
    private fun commandData(apdu: ByteArray): ByteArray? {
        if (apdu.size < 5) return null
        val lc = apdu[4].toInt() and 0xFF
        if (lc == 0 || (apdu.size != 5 + lc && apdu.size != 6 + lc)) return null
        return apdu.copyOfRange(5, 5 + lc)
    }

    fun response(data: ByteArray = ByteArray(0), status: Int = SW_OK): ByteArray =
        data + byteArrayOf((status shr 8).toByte(), status.toByte())

    /** The status word at the end of a response, or -1 when there is none. */
    fun status(response: ByteArray?): Int {
        if (response == null || response.size < 2) return -1
        return ((response[response.size - 2].toInt() and 0xFF) shl 8) or (response[response.size - 1].toInt() and 0xFF)
    }

    /** A response without its status word. */
    fun body(response: ByteArray): ByteArray = if (response.size < 2) ByteArray(0) else response.copyOfRange(0, response.size - 2)
}

internal object Hex {
    fun encode(bytes: ByteArray): String = bytes.joinToString("") { "%02x".format(it.toInt() and 0xFF) }

    /** Lower or upper case, even length; callers check the format first. */
    fun decode(hex: String): ByteArray = ByteArray(hex.length / 2) { hex.substring(it * 2, it * 2 + 2).toInt(16).toByte() }
}
