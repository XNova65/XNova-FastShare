package com.fastshare.android

import java.util.concurrent.CountDownLatch

/**
 * The answer to "someone wants to send", kept under one lock. One offer is asked at a time (the main receiver and the
 * direct link's receiver could otherwise ask together): each gets its own id and wait, the first Accept or Decline for
 * that id wins, an answer and the timeout can't both count, and only a person's tap on an offer that really timed out
 * unanswered says the sender stopped waiting. (Not the same as network.OfferGate, which limits how often a stranger
 * may ask at all.)
 */
class OfferAnswerGate(firstId: Long = System.currentTimeMillis()) {
    enum class Answer {
        /** The offer was waiting and this is its answer. */
        COUNTED,
        /** A second tap, a tap for another offer or one already answered or stopped, or the receiver stopping. */
        IGNORED,
        /** A tap on an offer that expired unanswered, with no other offer waiting: say the sender stopped waiting. */
        STOPPED_WAITING,
    }

    class End(val accepted: Boolean, val expired: Boolean)

    private val lock = Any()
    // Seeded from the clock, so an Accept left in a notification from a killed process can't match this one's offers.
    private var nextId = firstId
    private var currentId = 0L
    private var latch: CountDownLatch? = null
    private var decision: Boolean? = null
    /** The id of the last offer that expired unanswered, 0 for none. */
    private var expiredId = 0L

    /** The sender of the last offer asked, for the "stopped waiting" message. */
    @Volatile var lastSender: String = ""
        private set

    /** A new offer waits on [latch]; its id, or null while another offer is still waiting for its answer. */
    fun open(sender: String, latch: CountDownLatch): Long? = synchronized(lock) {
        if (this.latch != null) return null
        this.latch = latch
        currentId = nextId++
        decision = null
        expiredId = 0L
        lastSender = sender
        currentId
    }

    /** A person's Accept ([yes]) or Decline for offer [id] (null: whichever is being asked now, as in FastShare's sheet). */
    fun answer(id: Long?, yes: Boolean): Answer = synchronized(lock) {
        val waiting = latch
        when {
            waiting != null && decision == null && (id == null || id == currentId) -> { decision = yes; waiting.countDown(); Answer.COUNTED }
            waiting == null && expiredId != 0L && (id == null || id == expiredId) -> Answer.STOPPED_WAITING
            else -> Answer.IGNORED
        }
    }

    /** The receiver stopping: declines an offer still waiting, and is otherwise nothing (never "stopped waiting"). */
    fun cancel(): Answer = synchronized(lock) {
        val waiting = latch
        if (waiting != null && decision == null) { decision = false; waiting.countDown(); Answer.COUNTED } else Answer.IGNORED
    }

    /**
     * Offer [id]'s wait is over: [timedOut] only when it ran out of time, [interrupted] when receiving stopped or the
     * service shut down, which is neither an expiry nor, even after an Accept, a go-ahead. Never ends another offer.
     */
    fun close(id: Long, timedOut: Boolean, interrupted: Boolean = false): End = synchronized(lock) {
        if (id != currentId || latch == null) return End(accepted = false, expired = false)
        latch = null
        val answered = decision
        val expired = timedOut && !interrupted && answered == null
        expiredId = if (expired) id else 0L
        End(accepted = answered == true && !interrupted, expired = expired)
    }
}
