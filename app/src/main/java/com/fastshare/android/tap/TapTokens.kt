package com.fastshare.android.tap

import java.security.SecureRandom

/**
 * One-time tokens for Tap to Share. The receiving phone puts a fresh one in every record it hands over; the sending phone acts on
 * each token once. Phones held together are read again and again, and a send that failed fast must not start over by itself.
 * A token is good for [VALID_MILLIS]; after that it is forgotten.
 */
class TapTokens(private val now: () -> Long = System::currentTimeMillis) {
    private val used = LinkedHashMap<String, Long>()

    /** How many used tokens are still remembered. */
    val remembered: Int @Synchronized get() = forgetExpired().let { used.size }

    /** True the first time a well-formed [token] is seen within its minute, false for a repeat or anything malformed. */
    @Synchronized
    fun use(token: String): Boolean {
        if (!token.matches(TOKEN)) return false
        forgetExpired()
        if (used.containsKey(token)) return false
        if (used.size >= MAX_REMEMBERED) used.remove(used.keys.first())
        used[token] = now()
        return true
    }

    private fun forgetExpired() {
        val time = now()
        used.values.removeAll { time - it >= VALID_MILLIS }
    }

    companion object {
        const val VALID_MILLIS = 60_000L
        const val MAX_REMEMBERED = 64
        private val TOKEN = Regex("[0-9a-f]{32}")
        private val random = SecureRandom()

        fun newToken(): String = Hex.encode(ByteArray(16).also(random::nextBytes))
    }
}
