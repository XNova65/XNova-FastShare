package com.fastshare.android.turbo

import java.security.SecureRandom

/**
 * The code a phone shows on its Receive tab so another phone can send to it, with no pairing and no shared Wi-Fi: a
 * [TurboOffer] for a Wi-Fi Direct group this phone hosts. Each code has its own group, with a new name and password
 * (the real one-time secret: only the QR carries it) and a random token. A code lasts [LIFETIME_MILLIS]; then the
 * group closes and a new code replaces it. Once a phone has connected, the code is used up and not renewed.
 */
object PhoneCode {
    const val LIFETIME_MILLIS = 5 * 60_000L

    /** Phones' clocks differ a little: a code is refused as too old only this long after its own expiry. */
    const val CLOCK_GRACE_MILLIS = 2 * 60_000L

    private val random = SecureRandom()

    /** 128 random bits as 32 lowercase hex characters. */
    fun newToken(): String {
        val bytes = ByteArray(16).also(random::nextBytes)
        return bytes.joinToString("") { "%02x".format(it.toInt() and 0xFF) }
    }

    fun offer(ssid: String, passphrase: String, host: String, port: Int, sessionId: String, fingerprint: String, name: String,
              frequency: Int?, token: String, createdAtMillis: Long): TurboOffer =
        TurboOffer(TurboOffer.MODE_RECEIVE, ssid, passphrase, host, port, sessionId, fingerprint, name, frequency, token,
            (createdAtMillis + LIFETIME_MILLIS) / 1_000)

    fun expiresAtMillis(offer: TurboOffer): Long = (offer.expiresAtSeconds ?: 0L) * 1_000

    /** For the "New code in 4:58" chip. */
    fun remainingMillis(offer: TurboOffer, nowMillis: Long): Long = remainingMillis(expiresAtMillis(offer), nowMillis)

    fun remainingMillis(expiresAtMillis: Long, nowMillis: Long): Long = (expiresAtMillis - nowMillis).coerceAtLeast(0L)

    /**
     * How many codes one "Show my code" shows before giving up when nobody scans: the first and two renewals, about 15
     * minutes. Then the code comes down, so a phone left on the Receive tab can sleep, and its Wi-Fi Direct (and the
     * PC's fast link) is free again.
     */
    const val MAX_CODES = 3

    /** Whether a code that expired unscanned is replaced, after [codesShown] codes so far. */
    fun mayRenew(codesShown: Int): Boolean = codesShown < MAX_CODES

    /** What the showing phone does with its code now. */
    enum class Step { SHOW, RENEW, USED }

    fun step(offer: TurboOffer, nowMillis: Long, connected: Boolean): Step = when {
        connected -> Step.USED
        nowMillis >= expiresAtMillis(offer) -> Step.RENEW
        else -> Step.SHOW
    }

    /**
     * The code's modules, drawn with FastShare's own QR maker. Low error correction: it is read off a clean, lit screen,
     * and fewer, larger modules scan faster from another phone than a denser symbol would.
     */
    fun qr(uri: String): com.fastshare.android.qr.BitMatrix =
        com.fastshare.android.qr.QrEncoder.encode(uri, com.fastshare.android.qr.QrLevel.L).modules

    /** The scanning phone's check: a photo or screenshot of a code that has long been replaced. */
    fun tooOld(offer: TurboOffer, nowMillis: Long): Boolean {
        val exp = offer.expiresAtSeconds ?: return false
        return nowMillis > exp * 1_000 + CLOCK_GRACE_MILLIS
    }
}
