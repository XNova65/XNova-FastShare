package com.fastshare.android.network

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** One stranger must not be able to raise prompt after prompt, or hold the receiver's single transfer slot with a prompt nobody answers. */
class OfferGateTest {
    private var clock = 1_000_000L
    private val gate = OfferGate { clock }

    @Test
    fun aFirstOfferFromAnyoneIsAskedAbout() {
        assertTrue(gate.tryOpen("10.0.0.5"))
    }

    @Test
    fun aSecondOfferWhileTheFirstPromptIsStillOpenIsTurnedAway() {
        assertTrue(gate.tryOpen("10.0.0.5"))
        assertFalse(gate.tryOpen("10.0.0.5"))
    }

    @Test
    fun aDeclinedSenderIsTurnedAwayForThirtySecondsThenAskedAgain() {
        assertTrue(gate.tryOpen("10.0.0.5")); gate.close("10.0.0.5", accepted = false)
        clock += 29_000
        assertFalse("still cooling down", gate.tryOpen("10.0.0.5"))
        clock += 2_000
        assertTrue("cool-down is over", gate.tryOpen("10.0.0.5"))
    }

    @Test
    fun theCoolDownGrowsWithEveryDecline() {
        // 1st decline: 30 s. 2nd: 5 min. 3rd and later: 30 min.
        listOf(30_000L to 31_000L, 300_000L to 301_000L, 1_800_000L to 1_801_000L).forEach { (wait, pastWait) ->
            assertTrue(gate.tryOpen("10.0.0.5")); gate.close("10.0.0.5", accepted = false)
            clock += wait - 1_000
            assertFalse("should still be waiting after ${wait - 1_000} ms", gate.tryOpen("10.0.0.5"))
            clock += pastWait - (wait - 1_000)
        }
        assertTrue(gate.tryOpen("10.0.0.5"))
    }

    @Test
    fun aSenderThatIsAcceptedStartsFromScratch() {
        assertTrue(gate.tryOpen("10.0.0.5")); gate.close("10.0.0.5", accepted = false)
        clock += 31_000
        assertTrue(gate.tryOpen("10.0.0.5")); gate.close("10.0.0.5", accepted = true)
        assertTrue("an accepted sender is not in a cool-down", gate.tryOpen("10.0.0.5"))
    }

    @Test
    fun oneSendersDeclinesDoNotAffectAnotherSender() {
        assertTrue(gate.tryOpen("10.0.0.5")); gate.close("10.0.0.5", accepted = false)
        assertTrue(gate.tryOpen("10.0.0.9"))
    }

    @Test
    fun noMoreThanThreeOffersAMinuteFromOneSender() {
        repeat(3) { assertTrue(gate.tryOpen("10.0.0.5")); gate.close("10.0.0.5", accepted = true); clock += 5_000 }
        assertFalse("the fourth in a minute", gate.tryOpen("10.0.0.5"))
        clock += 60_000
        assertTrue("a minute later it is fine", gate.tryOpen("10.0.0.5"))
    }

    @Test
    fun manyDifferentSendersDoNotGrowTheGateWithoutLimit() {
        repeat(5_000) { assertTrue(gate.tryOpen("10.1.${it / 250}.${it % 250}")); gate.close("10.1.${it / 250}.${it % 250}", accepted = false) }
        assertTrue("the gate still works after a flood of addresses", gate.tryOpen("192.168.1.1"))
    }

    private val blockedKey = "b".repeat(64)
    private val otherKey = "c".repeat(64)

    @Test
    fun aBlockedSenderIsRefusedWithoutAPrompt() {
        val list = BlockList.inMemory()
        gate.blocked = list::isBlocked
        list.block(blockedKey, "Stranger's phone")
        assertTrue(gate.isBlocked(blockedKey))
        assertFalse("never asked", gate.tryOpen("10.0.0.5", blockedKey))
        assertFalse(gate.isBlocked(otherKey))
        assertTrue("someone else on the same address is still asked", gate.tryOpen("10.0.0.5", otherKey))
    }

    @Test
    fun aRemovedBlockLetsTheSenderAskAgain() {
        val list = BlockList.inMemory()
        gate.blocked = list::isBlocked
        list.block(blockedKey, "Stranger's phone")
        list.unblock(blockedKey)
        assertFalse(gate.isBlocked(blockedKey))
        assertTrue(gate.tryOpen("10.0.0.5", blockedKey))
    }

    @Test
    fun aSenderWithNoKeyIsNeverTreatedAsBlocked() {
        gate.blocked = { true }
        assertFalse(gate.isBlocked(null))
    }

    @Test
    fun aSenderTurnedAwayBecauseThePhoneWasBusyIsNotCooledDown() {
        // Another request was waiting for an answer: that's not this sender's decline.
        assertTrue(gate.tryOpen("10.0.0.5")); gate.release("10.0.0.5")
        assertTrue(gate.tryOpen("10.0.0.5")); gate.release("10.0.0.5")
        assertTrue(gate.tryOpen("10.0.0.5"))
    }

    @Test
    fun busyTellsTheSenderToTryAgainAndCountsNoDecline() {
        assertTrue(Approval.ACCEPTED.accepted)
        assertFalse(Approval.DECLINED.accepted)
        assertFalse(Approval.BUSY.accepted)
        org.junit.Assert.assertEquals("Receiver declined", Approval.DECLINED.reason)
        org.junit.Assert.assertEquals("Receiver busy, try again", Approval.BUSY.reason)
        org.junit.Assert.assertEquals(null, Approval.ACCEPTED.reason)
        // The direct-link question: a busy phone answers neither yes nor no, so the sender offers over Wi-Fi as usual.
        org.junit.Assert.assertEquals("accepted", Approval.ACCEPTED.linkAnswer)
        org.junit.Assert.assertEquals("declined", Approval.DECLINED.linkAnswer)
        org.junit.Assert.assertEquals("busy", Approval.BUSY.linkAnswer)
    }

    @Test
    fun busyAttemptsDontUseUpTheSendersAllowance() {
        // Three offers a minute are allowed; ones turned away only because the phone was busy don't count.
        repeat(5) { assertTrue("attempt $it", gate.tryOpen("10.0.0.5")); gate.release("10.0.0.5") }
        assertTrue(gate.tryOpen("10.0.0.5"))
    }
}
