package com.fastshare.android.tap

/**
 * Tap to Share sends once per touch. The receiving phone hands over a fresh token on every read, so the sender keys on the
 * receiving phone's certificate instead. A phone stays quiet while a send to it that started with a touch is running, and for
 * [QUIET_MILLIS] after it ends, whatever the outcome. Each read during the quiet time starts it over, so phones that stay
 * together never send again; the person moves them apart and touches again to resend.
 */
class TapSendOnce(private val now: () -> Long = System::currentTimeMillis) {
    private var running: String? = null
    private var quietFor: String? = null
    private var quietFrom = 0L

    /** Whether a touch of the phone with this certificate may start a send now. */
    @Synchronized
    fun mayStart(fingerprint: String): Boolean {
        if (running == fingerprint) return false
        if (quietFor == fingerprint && now() - quietFrom < QUIET_MILLIS) {
            quietFrom = now()
            return false
        }
        return true
    }

    @Synchronized
    fun started(fingerprint: String) {
        running = fingerprint
    }

    /** The send (or the question before it) is over: sent, declined, failed or cancelled. */
    @Synchronized
    fun ended(fingerprint: String) {
        if (running == fingerprint) running = null
        quietFor = fingerprint
        quietFrom = now()
    }

    companion object {
        const val QUIET_MILLIS = 8_000L
    }
}
