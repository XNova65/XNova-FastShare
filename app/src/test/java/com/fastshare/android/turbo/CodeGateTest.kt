package com.fastshare.android.turbo

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The receiving phone lets in only the phone that brings the shown code's own token, once. */
class CodeGateTest {
    private val token = "00112233445566778899aabbccddeeff"
    private var now = 1_000_000L
    private val expiresAt = now + PhoneCode.LIFETIME_MILLIS
    private fun gate() = CodeGate(token, expiresAt) { now }

    @Test fun theRightTokenGetsInAndUsesTheCodeUp() {
        val gate = gate()
        assertFalse(gate.isUsed)
        assertTrue(gate.admit(token, "phone-a"))
        assertTrue(gate.isUsed)
        assertEquals("phone-a", gate.usedBy)
    }

    @Test fun aMissingOrWrongTokenIsRefusedAndLeavesTheCodeUnused() {
        val gate = gate()
        assertFalse(gate.admit(null, "phone-a"))                        // an older phone, or one that didn't scan
        assertFalse(gate.admit("", "phone-a"))
        assertFalse(gate.admit("ffeeddccbbaa99887766554433221100", "phone-a")) // an earlier code's token
        assertFalse(gate.admit(token.uppercase() + "0", "phone-a"))
        assertFalse(gate.isUsed)
        assertNull(gate.usedBy)
    }

    @Test fun aSenderWithoutAKeyIsRefused() {
        assertFalse(gate().admit(token, null))
    }

    @Test fun onceUsedOnlyThatSamePhoneMayComeBack() {
        val gate = gate()
        assertTrue(gate.admit(token, "phone-a"))
        // The same phone reconnecting (a resumed send) still gets in; anyone else with a photo of the code doesn't.
        assertTrue(gate.admit(token, "phone-a"))
        assertFalse(gate.admit(token, "phone-b"))
        assertEquals("phone-a", gate.usedBy)
    }

    @Test fun anExpiredUnusedCodeLetsNobodyIn() {
        val gate = gate()
        now = expiresAt
        assertFalse(gate.admit(token, "phone-a"))
        assertFalse(gate.isUsed)
    }

    @Test fun aCodeUsedBeforeItExpiredStillLetsItsPhoneReconnect() {
        val gate = gate()
        assertTrue(gate.admit(token, "phone-a"))
        now = expiresAt + 60_000
        assertTrue(gate.admit(token, "phone-a"))
        assertFalse(gate.admit(token, "phone-b"))
    }

    @Test fun twoPhonesAtTheSameInstantCannotBothGetIn() {
        val gate = gate()
        val results = java.util.concurrent.ConcurrentLinkedQueue<Boolean>()
        val threads = (1..16).map { i -> Thread { results.add(gate.admit(token, "phone-$i")) } }
        threads.forEach(Thread::start)
        threads.forEach(Thread::join)
        assertEquals(1, results.count { it })
    }
}
