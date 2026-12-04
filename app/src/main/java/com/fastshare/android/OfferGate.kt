package com.fastshare.android

import java.util.concurrent.CountDownLatch

/**
 * The answer to "someone wants to send", kept under one lock: the first Accept or Decline wins, an answer and the
 * timeout can't both count, and only a person's tap on an offer that really timed out unanswered says the sender
 * stopped waiting. Each offer has its own wait ([open]), and an answer only ever releases the offer it counted for.
 */
class OfferGate {
    enum class Answer {
        /** The offer was waiting and this is its answer. */
        COUNTED,
        /** A second tap, a tap after the offer was answered or stopped, or the receiver stopping: nothing happens. */
        IGNORED,
        /** A tap on an offer that expired unanswered: say the sender stopped waiting. */
        STOPPED_WAITING,
    }

    class End(val accepted: Boolean, val expired: Boolean)

    private val lock = Any()
    private var latch: CountDownLatch? = null
    private var decision: Boolean? = null
    private var lastExpired = false

    /** The sender of the last offer asked, for the "stopped waiting" message. */
    @Volatile var lastSender: String = ""
        private set

    /** A new offer waits on [latch], which the first answer releases. */
    fun open(sender: String, latch: CountDownLatch) = synchronized(lock) {
        this.latch = latch
        decision = null
        lastExpired = false
        lastSender = sender
    }

    /** A person's Accept ([yes]) or Decline. */
    fun answer(yes: Boolean): Answer = settle(yes, fromPerson = true)

    /** The receiver stopping: declines an offer still waiting, and is otherwise nothing (never "stopped waiting"). */
    fun cancel(): Answer = settle(false, fromPerson = false)

    private fun settle(yes: Boolean, fromPerson: Boolean): Answer = synchronized(lock) {
        val waiting = latch
        when {
            waiting != null && decision == null -> { decision = yes; waiting.countDown(); Answer.COUNTED }
            waiting == null && lastExpired && fromPerson -> Answer.STOPPED_WAITING
            else -> Answer.IGNORED
        }
    }

    /**
     * The wait is over: [timedOut] only when it ran out of time, [interrupted] when receiving stopped or the service
     * shut down, which is neither an expiry nor, even after an Accept, a go-ahead.
     */
    fun close(timedOut: Boolean, interrupted: Boolean = false): End = synchronized(lock) {
        latch = null
        val answered = decision
        lastExpired = timedOut && !interrupted && answered == null
        End(accepted = answered == true && !interrupted, expired = lastExpired)
    }
}
