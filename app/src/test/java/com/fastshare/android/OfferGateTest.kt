package com.fastshare.android

import org.junit.Assert.assertEquals
import org.junit.Test

class OfferGateTest {
    @Test
    fun theFirstAnswerWins() {
        val gate = OfferGate()
        gate.open("MS234")
        assertEquals(OfferGate.Answer.COUNTED, gate.answer(yes = true))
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
        gate.open("MS234")
        gate.answer(yes = true)
        gate.close(timedOut = false)
        // Never a false "stopped waiting" while the transfer runs.
        assertEquals(OfferGate.Answer.IGNORED, gate.answer(yes = true))
        assertEquals(OfferGate.Answer.IGNORED, gate.answer(yes = false))
    }

    @Test
    fun onlyAnOfferThatTimedOutUnansweredExpired() {
        val gate = OfferGate()
        gate.open("MS234")
        val end = gate.close(timedOut = true)
        assertEquals(false, end.accepted)
        assertEquals(true, end.expired)
        assertEquals(OfferGate.Answer.STOPPED_WAITING, gate.answer(yes = true))
        assertEquals("MS234", gate.lastSender)
    }

    @Test
    fun anOfferEndedByStoppingDidNotExpire() {
        // Receiving stopped, or the service shut down, while the offer waited: not a timeout.
        val gate = OfferGate()
        gate.open("MS234")
        val end = gate.close(timedOut = false)
        assertEquals(false, end.accepted)
        assertEquals(false, end.expired)
        assertEquals(OfferGate.Answer.IGNORED, gate.answer(yes = true))
    }

    @Test
    fun anAnswerThatBeatsTheTimeoutCounts() {
        val gate = OfferGate()
        gate.open("MS234")
        gate.answer(yes = true)
        val end = gate.close(timedOut = true)
        assertEquals(true, end.accepted)
        assertEquals(false, end.expired)
    }

    @Test
    fun aNewOfferStartsClean() {
        val gate = OfferGate()
        gate.open("MS234")
        gate.close(timedOut = true)
        gate.open("Office PC")
        assertEquals(OfferGate.Answer.COUNTED, gate.answer(yes = false))
        val end = gate.close(timedOut = false)
        assertEquals(false, end.accepted)
        assertEquals(false, end.expired)
        assertEquals(OfferGate.Answer.IGNORED, gate.answer(yes = true))
    }

    @Test
    fun withNoOfferEverAskedATapSaysNothing() {
        assertEquals(OfferGate.Answer.IGNORED, OfferGate().answer(yes = true))
    }
}
