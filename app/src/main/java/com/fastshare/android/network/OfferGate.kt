package com.fastshare.android.network

/**
 * Decides whether a sender this phone does not know may raise another "accept these files?" prompt.
 *
 * Without it one stranger on the same Wi-Fi can raise a prompt every second, or leave one unanswered and hold this phone's
 * single transfer slot so nobody else can send. Keyed by the sender's network address. A sender gets one open prompt at a time,
 * at most three offers a minute, and a cool-down that grows with every decline: 30 seconds, then 5 minutes, then 30 minutes.
 * Being accepted once clears all of it. A blocked certificate is refused outright. Paired devices never pass through here.
 */
class OfferGate(private val now: () -> Long = System::currentTimeMillis) {
    private class Entry {
        var declines = 0
        var coolUntil = 0L
        var open = false
        val offers = ArrayDeque<Long>()
    }

    // Least recently used out first, so a flood of different addresses cannot grow this without limit.
    private val entries = object : LinkedHashMap<String, Entry>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Entry>?): Boolean = size > MAX_SENDERS
    }

    /** Whether a certificate is on the person's block list. Set once the app has its [BlockList]. */
    @Volatile var blocked: (String) -> Boolean = { false }

    /**
     * A sender the person chose "Decline and block" for: refused at once, without a prompt and before it can take the
     * transfer slot. Checked before anything else about a sender that isn't paired.
     */
    fun isBlocked(fingerprint: String?): Boolean = fingerprint != null && blocked(fingerprint)

    /** True: ask the person. False: turn this sender away without a prompt. Call [close] when the person has answered. */
    @Synchronized
    fun tryOpen(sender: String, fingerprint: String? = null): Boolean {
        if (isBlocked(fingerprint)) return false
        val time = now()
        val entry = entries.getOrPut(sender) { Entry() }
        if (entry.open || time < entry.coolUntil) return false
        while (entry.offers.isNotEmpty() && time - entry.offers.first() >= WINDOW_MILLIS) entry.offers.removeFirst()
        if (entry.offers.size >= MAX_OFFERS_PER_WINDOW) return false
        entry.offers.addLast(time)
        entry.open = true
        return true
    }

    @Synchronized
    fun close(sender: String, accepted: Boolean) {
        val entry = entries[sender] ?: return
        entry.open = false
        if (accepted) {
            entry.declines = 0
            entry.coolUntil = 0L
        } else {
            entry.declines++
            entry.coolUntil = now() + COOL_DOWNS_MILLIS[minOf(entry.declines, COOL_DOWNS_MILLIS.size) - 1]
        }
    }

    /**
     * The prompt never came up because another request was waiting: no decline is counted, no cool-down starts, and
     * the attempt doesn't use up the sender's offers for the minute.
     */
    @Synchronized
    fun release(sender: String) {
        val entry = entries[sender] ?: return
        entry.open = false
        entry.offers.removeLastOrNull()
    }

    private companion object {
        const val MAX_SENDERS = 512
        const val MAX_OFFERS_PER_WINDOW = 3
        const val WINDOW_MILLIS = 60_000L
        val COOL_DOWNS_MILLIS = longArrayOf(30_000L, 5 * 60_000L, 30 * 60_000L)
    }
}

/** One gate for the whole app: a new receiver is created for every transfer, and must not forget who just got turned away. */
internal val sharedOfferGate = OfferGate()

/**
 * The answer to a request: [reason] is what the sender is told when it isn't accepted (a PC shows it as the error),
 * and [linkAnswer] what a direct-link question is answered. BUSY: another request was waiting for an answer, so this
 * one was never shown; the sender is asked to try again, a direct-link question gets neither yes nor no (so the sender
 * offers over Wi-Fi as usual), and no decline is counted against it.
 */
enum class Approval(val accepted: Boolean, val reason: String?, val linkAnswer: String) {
    ACCEPTED(true, null, "accepted"),
    DECLINED(false, "Receiver declined", "declined"),
    BUSY(false, "Receiver busy, try again", "busy"),
}
