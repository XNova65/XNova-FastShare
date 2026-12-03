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

    /** What the showing phone does once a code's poll ends. */
    enum class Next { USED, REOPEN, TAKE_DOWN, STOP }

    /**
     * After a code ends: a used one keeps its link for that phone; one that expired or whose group vanished is replaced
     * only while [mayRenew] allows, whatever the reason, so a group that keeps dropping can't keep a code up for ever.
     * Anything else (taken down) just stops.
     */
    fun next(step: Step, groupGone: Boolean, codesShown: Int): Next = when {
        step == Step.USED -> Next.USED
        step == Step.RENEW || groupGone -> if (mayRenew(codesShown)) Next.REOPEN else Next.TAKE_DOWN
        else -> Next.STOP
    }

    /**
     * What the expired card draws, faded: a fixed QR-like pattern (three finder squares and made-up modules), never the
     * last real code, which held the link's password. It has no format information, so nothing can read it.
     */
    fun expiredPlaceholder(): com.fastshare.android.qr.BitMatrix {
        val n = 25
        val m = com.fastshare.android.qr.BitMatrix(n)
        var seed = 0x2F6B_1D3A
        for (y in 0 until n) for (x in 0 until n) {
            seed = seed * 1_103_515_245 + 12_345
            m[x, y] = (seed ushr 16) and 1 == 1
        }
        fun finder(left: Int, top: Int) {
            for (dy in -1..7) for (dx in -1..7) {
                val x = left + dx
                val y = top + dy
                if (x !in 0 until n || y !in 0 until n) continue
                val ring = maxOf(kotlin.math.abs(dx - 3), kotlin.math.abs(dy - 3))
                m[x, y] = ring != 2 && ring != 4
            }
        }
        finder(0, 0); finder(n - 7, 0); finder(0, n - 7)
        // Where a real code keeps its format information: left light, so no reader takes this for a code.
        for (i in 0..8) { m[8, i] = false; m[i, 8] = false }
        for (i in 0 until 8) { m[n - 1 - i, 8] = false; m[8, n - 1 - i] = false }
        return m
    }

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
