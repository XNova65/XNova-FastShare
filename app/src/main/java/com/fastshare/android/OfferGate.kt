package com.fastshare.android

/**
 * The answer to "someone wants to send", kept under one lock: the first Accept or Decline wins, an answer and the
 * timeout can't both count, and only an offer that really timed out unanswered says the sender stopped waiting.
 */
class OfferGate {
    enum class Answer {
        /** The offer was waiting and this is its answer. */
        COUNTED,
        /** A second tap, or a tap after the offer was answered or stopped: nothing happens. */
        IGNORED,
        /** The offer had expired unanswered: say the sender stopped waiting. */
        STOPPED_WAITING,
    }

    class End(val accepted: Boolean, val expired: Boolean)

    private val lock = Any()
    private var waiting = false
    private var decision: Boolean? = null
    private var lastExpired = false

    /** The sender of the last offer asked, for the "stopped waiting" message. */
    @Volatile var lastSender: String = ""
        private set

    fun open(sender: String) = synchronized(lock) {
        waiting = true
        decision = null
        lastExpired = false
        lastSender = sender
    }

    fun answer(yes: Boolean): Answer = synchronized(lock) {
        when {
            waiting && decision == null -> { decision = yes; Answer.COUNTED }
            !waiting && lastExpired -> Answer.STOPPED_WAITING
            else -> Answer.IGNORED
        }
    }

    /** The wait is over; [timedOut] only when it ran out of time (not when receiving stopped or the service shut down). */
    fun close(timedOut: Boolean): End = synchronized(lock) {
        waiting = false
        val answered = decision
        lastExpired = timedOut && answered == null
        End(accepted = answered == true, expired = lastExpired)
    }
}
