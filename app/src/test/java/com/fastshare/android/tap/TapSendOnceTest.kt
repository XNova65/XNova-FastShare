package com.fastshare.android.tap

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** One touch sends once: phones held together, or touched again just after a send, don't send again to the same phone. */
class TapSendOnceTest {
    private var clock = 1_000_000L
    private val once = TapSendOnce { clock }
    private val phoneA = "a1".repeat(32)
    private val phoneB = "b2".repeat(32)

    @Test
    fun twoReadsOfTheSamePhoneSendOnce() {
        assertTrue(once.mayStart(phoneA))
        once.started(phoneA)
        clock += 300
        assertFalse("read again while sending", once.mayStart(phoneA))
        once.ended(phoneA)
        clock += 1_000
        assertFalse("read again just after", once.mayStart(phoneA))
    }

    @Test
    fun anotherPhoneStillSends() {
        once.started(phoneA)
        once.ended(phoneA)
        assertTrue(once.mayStart(phoneB))
    }

    @Test
    fun afterTheQuietTimeTheSamePhoneSendsAgain() {
        once.started(phoneA)
        once.ended(phoneA)
        clock += TapSendOnce.QUIET_MILLIS
        assertTrue(once.mayStart(phoneA))
    }

    @Test
    fun oneMillisecondShortIsStillQuiet() {
        once.started(phoneA)
        once.ended(phoneA)
        clock += TapSendOnce.QUIET_MILLIS - 1
        assertFalse(once.mayStart(phoneA))
    }

    @Test
    fun phonesStillTogetherKeepItQuiet() {
        once.started(phoneA)
        once.ended(phoneA)
        clock += TapSendOnce.QUIET_MILLIS - 1_000
        assertFalse("still touching: read again", once.mayStart(phoneA))
        clock += 2_000
        assertFalse("the read just now restarted the quiet time", once.mayStart(phoneA))
        clock += TapSendOnce.QUIET_MILLIS
        assertTrue("apart long enough", once.mayStart(phoneA))
    }

    @Test
    fun aSendThatNeverEndsStaysQuietUntilItDoes() {
        once.started(phoneA)
        clock += 10 * TapSendOnce.QUIET_MILLIS
        assertFalse(once.mayStart(phoneA))
    }

    @Test
    fun aDeclinedConfirmCountsAsEnded() {
        once.started(phoneA)
        once.ended(phoneA)
        clock += TapSendOnce.QUIET_MILLIS
        assertTrue(once.mayStart(phoneA))
    }
}
