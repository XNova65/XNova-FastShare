package com.fastshare.android

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.util.concurrent.CountDownLatch

class OfferAnswerGateTest {
    private class Waiting(val id: Long, val latch: CountDownLatch)

    private fun open(gate: OfferAnswerGate, sender: String = "MS234"): Waiting {
        val latch = CountDownLatch(1)
        val id = gate.open(sender, latch) ?: error("busy")
        return Waiting(id, latch)
    }

    @Test
    fun theFirstAnswerWins() {
        val gate = OfferAnswerGate()
        val a = open(gate)
        assertEquals(OfferAnswerGate.Answer.COUNTED, gate.answer(a.id, yes = true))
        assertEquals(0L, a.latch.count)
        // Accept then a quick Decline (or a double tap) while the card slides away changes nothing.
        assertEquals(OfferAnswerGate.Answer.IGNORED, gate.answer(a.id, yes = false))
        assertEquals(OfferAnswerGate.Answer.IGNORED, gate.answer(a.id, yes = true))
        val end = gate.close(a.id, timedOut = false)
        assertEquals(true, end.accepted)
        assertEquals(false, end.expired)
    }

    @Test
    fun aTapAfterAnAnsweredOfferEndedSaysNothing() {
        val gate = OfferAnswerGate()
        val a = open(gate)
        gate.answer(a.id, yes = true)
        gate.close(a.id, timedOut = false)
        // Never a false "stopped waiting" while the transfer runs.
        assertEquals(OfferAnswerGate.Answer.IGNORED, gate.answer(a.id, yes = true))
        assertEquals(OfferAnswerGate.Answer.IGNORED, gate.answer(null, yes = false))
    }

    @Test
    fun onlyAnOfferThatTimedOutUnansweredExpired() {
        val gate = OfferAnswerGate()
        val a = open(gate)
        val end = gate.close(a.id, timedOut = true)
        assertEquals(false, end.accepted)
        assertEquals(true, end.expired)
        assertEquals(OfferAnswerGate.Answer.STOPPED_WAITING, gate.answer(a.id, yes = true))
        assertEquals(OfferAnswerGate.Answer.STOPPED_WAITING, gate.answer(null, yes = true))
        assertEquals("MS234", gate.lastSender)
    }

    @Test
    fun stoppingTheReceiverAfterAnOfferExpiredSaysNothing() {
        // Wi-Fi changes, the app goes to the background, the name changes: the receiver stops, which is not a tap.
        val gate = OfferAnswerGate()
        val a = open(gate)
        gate.close(a.id, timedOut = true)
        assertEquals(OfferAnswerGate.Answer.IGNORED, gate.cancel())
        assertEquals(OfferAnswerGate.Answer.IGNORED, gate.cancel())
    }

    @Test
    fun stoppingTheReceiverWhileAnOfferWaitsDeclinesIt() {
        val gate = OfferAnswerGate()
        val a = open(gate)
        assertEquals(OfferAnswerGate.Answer.COUNTED, gate.cancel())
        assertEquals(0L, a.latch.count)
        assertEquals(false, gate.close(a.id, timedOut = false).accepted)
    }

    @Test
    fun anOfferEndedByStoppingDidNotExpire() {
        val gate = OfferAnswerGate()
        val a = open(gate)
        val end = gate.close(a.id, timedOut = false, interrupted = true)
        assertEquals(false, end.accepted)
        assertEquals(false, end.expired)
        assertEquals(OfferAnswerGate.Answer.IGNORED, gate.answer(a.id, yes = true))
    }

    @Test
    fun anAcceptCutShortByStoppingIsNotAccepted() {
        val gate = OfferAnswerGate()
        val a = open(gate)
        gate.answer(a.id, yes = true)
        val end = gate.close(a.id, timedOut = false, interrupted = true)
        assertEquals(false, end.accepted)
        assertEquals(false, end.expired)
    }

    @Test
    fun anAnswerThatBeatsTheTimeoutCounts() {
        val gate = OfferAnswerGate()
        val a = open(gate)
        gate.answer(a.id, yes = true)
        val end = gate.close(a.id, timedOut = true)
        assertEquals(true, end.accepted)
        assertEquals(false, end.expired)
    }

    @Test
    fun aSecondSenderIsTurnedAwayWhileAnOfferWaits() {
        // The main receiver and the direct link's receiver can each be asked at once.
        val gate = OfferAnswerGate()
        val a = open(gate, "MS234")
        assertNull(gate.open("Office PC", CountDownLatch(1)))
        // A's own wait is untouched: its Accept still counts and releases it.
        assertEquals(OfferAnswerGate.Answer.COUNTED, gate.answer(a.id, yes = true))
        assertEquals(0L, a.latch.count)
        assertEquals(true, gate.close(a.id, timedOut = false).accepted)
    }

    @Test
    fun anOldOffersCloseNeverEndsANewerOne() {
        val gate = OfferAnswerGate()
        val a = open(gate, "MS234")
        gate.close(a.id, timedOut = true)
        val b = open(gate, "Office PC")
        // A late second close for A (or one racing B's open) leaves B waiting.
        gate.close(a.id, timedOut = true)
        assertEquals(OfferAnswerGate.Answer.COUNTED, gate.answer(b.id, yes = true))
        assertEquals(true, gate.close(b.id, timedOut = false).accepted)
    }

    @Test
    fun aLateTapFromAnOldCardNeverCountsForANewOffer() {
        val gate = OfferAnswerGate()
        val a = open(gate, "MS234")
        gate.answer(a.id, yes = false)
        gate.close(a.id, timedOut = false)
        val b = open(gate, "Office PC")
        assertEquals(OfferAnswerGate.Answer.IGNORED, gate.answer(a.id, yes = true))
        assertEquals(1L, b.latch.count)
        assertEquals(OfferAnswerGate.Answer.COUNTED, gate.answer(b.id, yes = true))
        assertEquals(0L, b.latch.count)
    }

    @Test
    fun aLateTapOnAnExpiredOfferWhileANewOneWaitsSaysNothingToTheNewOne() {
        val gate = OfferAnswerGate()
        val a = open(gate, "MS234")
        gate.close(a.id, timedOut = true)
        val b = open(gate, "Office PC")
        assertEquals(OfferAnswerGate.Answer.IGNORED, gate.answer(a.id, yes = true))
        assertEquals(1L, b.latch.count)
    }

    @Test
    fun withNoOfferEverAskedATapSaysNothing() {
        assertEquals(OfferAnswerGate.Answer.IGNORED, OfferAnswerGate().answer(null, yes = true))
        assertEquals(OfferAnswerGate.Answer.IGNORED, OfferAnswerGate().cancel())
    }

    @Test
    fun aNewProcessNeverReusesAnEarlierProcesssIds() {
        // A notification left from a killed process carries an id from 1 up; the new process's first offer isn't 1.
        val first = OfferAnswerGate().open("MS234", CountDownLatch(1)) ?: error("busy")
        org.junit.Assert.assertTrue("first id $first", first > 1_000_000L)
        val seeded = OfferAnswerGate(firstId = 42L).open("MS234", CountDownLatch(1))
        assertEquals(42L, seeded)
    }
}
