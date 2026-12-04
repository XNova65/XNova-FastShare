package com.fastshare.android

import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.concurrent.CountDownLatch

class OfferGateTest {
    private fun waiting(gate: OfferGate, sender: String = "MS234") = CountDownLatch(1).also { gate.open(sender, it) }

    @Test
    fun theFirstAnswerWins() {
        val gate = OfferGate()
        val latch = waiting(gate)
        assertEquals(OfferGate.Answer.COUNTED, gate.answer(yes = true))
        assertEquals(0L, latch.count)
        // Accept then a quick Decline (or a double tap) while the card slides away changes nothing.
        assertEquals(OfferGate.Answer.IGNORED, gate.answer(yes = false))
        assertEquals(OfferGate.Answer.IGNORED, gate.answer(yes = true))
        val end = gate.close(timedOut = false)
        assertEquals(true, end.accepted)
        assertEquals(false, end.expired)
    }

    @Test
    fun aTapAfterAnAnsweredOfferEndedSaysNothing() {
        val gate = OfferGate()
        waiting(gate)
        gate.answer(yes = true)
        gate.close(timedOut = false)
        // Never a false "stopped waiting" while the transfer runs.
        assertEquals(OfferGate.Answer.IGNORED, gate.answer(yes = true))
        assertEquals(OfferGate.Answer.IGNORED, gate.answer(yes = false))
    }

    @Test
    fun onlyAnOfferThatTimedOutUnansweredExpired() {
        val gate = OfferGate()
        waiting(gate)
        val end = gate.close(timedOut = true)
        assertEquals(false, end.accepted)
        assertEquals(true, end.expired)
        assertEquals(OfferGate.Answer.STOPPED_WAITING, gate.answer(yes = true))
        assertEquals("MS234", gate.lastSender)
    }

    @Test
    fun stoppingTheReceiverAfterAnOfferExpiredSaysNothing() {
        // Wi-Fi changes, the app goes to the background, the name changes: the receiver stops, which is not a tap.
        val gate = OfferGate()
        waiting(gate)
        gate.close(timedOut = true)
        assertEquals(OfferGate.Answer.IGNORED, gate.cancel())
        assertEquals(OfferGate.Answer.IGNORED, gate.cancel())
    }

    @Test
    fun stoppingTheReceiverWhileAnOfferWaitsDeclinesIt() {
        val gate = OfferGate()
        val latch = waiting(gate)
        assertEquals(OfferGate.Answer.COUNTED, gate.cancel())
        assertEquals(0L, latch.count)
        assertEquals(false, gate.close(timedOut = false).accepted)
    }

    @Test
    fun anOfferEndedByStoppingDidNotExpire() {
        // Receiving stopped, or the service shut down, while the offer waited: not a timeout.
        val gate = OfferGate()
        waiting(gate)
        val end = gate.close(timedOut = false, interrupted = true)
        assertEquals(false, end.accepted)
        assertEquals(false, end.expired)
        assertEquals(OfferGate.Answer.IGNORED, gate.answer(yes = true))
    }

    @Test
    fun anAcceptCutShortByStoppingIsNotAccepted() {
        val gate = OfferGate()
        waiting(gate)
        gate.answer(yes = true)
        val end = gate.close(timedOut = false, interrupted = true)
        assertEquals(false, end.accepted)
        assertEquals(false, end.expired)
    }

    @Test
    fun anAnswerThatBeatsTheTimeoutCounts() {
        val gate = OfferGate()
        waiting(gate)
        gate.answer(yes = true)
        val end = gate.close(timedOut = true)
        assertEquals(true, end.accepted)
        assertEquals(false, end.expired)
    }

    @Test
    fun anAnswerReleasesTheOfferItWasCountedFor() {
        // A tap counted for the second offer wakes the second offer's wait, never the first one's.
        val gate = OfferGate()
        val first = waiting(gate, "MS234")
        gate.close(timedOut = false, interrupted = true)
        val second = waiting(gate, "Office PC")
        assertEquals(OfferGate.Answer.COUNTED, gate.answer(yes = true))
        assertEquals(1L, first.count)
        assertEquals(0L, second.count)
        assertEquals(true, gate.close(timedOut = false).accepted)
    }

    @Test
    fun aNewOfferStartsClean() {
        val gate = OfferGate()
        waiting(gate)
        gate.close(timedOut = true)
        waiting(gate, "Office PC")
        assertEquals(OfferGate.Answer.COUNTED, gate.answer(yes = false))
        val end = gate.close(timedOut = false)
        assertEquals(false, end.accepted)
        assertEquals(false, end.expired)
        assertEquals(OfferGate.Answer.IGNORED, gate.answer(yes = true))
    }

    @Test
    fun withNoOfferEverAskedATapSaysNothing() {
        assertEquals(OfferGate.Answer.IGNORED, OfferGate().answer(yes = true))
        assertEquals(OfferGate.Answer.IGNORED, OfferGate().cancel())
    }
}
