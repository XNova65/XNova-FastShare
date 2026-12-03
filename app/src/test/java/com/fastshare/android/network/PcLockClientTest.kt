package com.fastshare.android.network

import com.fastshare.android.protocol.ProtocolMessages
import org.junit.Assert.assertEquals
import org.junit.Test

class PcLockClientTest {
    private fun reply(json: String) = ProtocolMessages.parse(json)

    @Test fun theRequestIsOnlyItsType() {
        assertEquals("""{"type":"lockPc"}""", PcLockClient.request().toString())
    }

    @Test fun aLockedAnswerMeansLocked() {
        assertEquals(PcLockOutcome.Locked, PcLockClient.parse(reply("""{"type":"lockPcResult","locked":true}""")))
        assertEquals(PcLockOutcome.Locked, PcLockClient.parse(reply("""{"type":"lockPcResult","locked":true,"reason":"alreadyLocked"}""")))
    }

    @Test fun aRefusalKeepsItsReason() {
        assertEquals(PcLockOutcome.Refused("notPaired"), PcLockClient.parse(reply("""{"type":"lockPcResult","locked":false,"reason":"notPaired"}""")))
        assertEquals(PcLockOutcome.Refused("off"), PcLockClient.parse(reply("""{"type":"lockPcResult","locked":false,"reason":"off"}""")))
        assertEquals(PcLockOutcome.Refused("somethingNew"), PcLockClient.parse(reply("""{"type":"lockPcResult","locked":false,"reason":"somethingNew"}""")))
        assertEquals(PcLockOutcome.Refused(null), PcLockClient.parse(reply("""{"type":"lockPcResult","locked":false}""")))
    }

    @Test fun anOlderPcThatClosesOrAnswersSomethingElseNeedsAnUpdate() {
        assertEquals(PcLockOutcome.Unsupported, PcLockClient.parse(null))
        assertEquals(PcLockOutcome.Unsupported, PcLockClient.parse(reply("""{"type":"error","code":"denied","message":"no"}""")))
        assertEquals(PcLockOutcome.Unsupported, PcLockClient.parse(reply("""{"type":"lockPcResult"}""")))
    }

    @Test fun whatThePhoneSays() {
        assertEquals("Studio PC is locked" to "Sign in on the PC to use it again.", PcLockClient.message(PcLockOutcome.Locked, "Studio PC"))
        assertEquals("Studio PC isn't on the network right now." to null, PcLockClient.message(PcLockOutcome.Unreachable, "Studio PC"))
        assertEquals("Update FastShare on the PC to use this." to null, PcLockClient.message(PcLockOutcome.Unsupported, "Studio PC"))
        assertEquals("Studio PC doesn't let phones lock it." to "Turn on \"Let my phones lock this PC\" in FastShare on the PC.",
            PcLockClient.message(PcLockOutcome.Refused("off"), "Studio PC"))
        assertEquals("Studio PC was locked a moment ago." to "Try again in a few seconds.",
            PcLockClient.message(PcLockOutcome.Refused("tooSoon"), "Studio PC"))
        assertEquals("Studio PC doesn't know this phone any more." to "Pair them again to lock it from here.",
            PcLockClient.message(PcLockOutcome.Refused("notPaired"), "Studio PC"))
        assertEquals("Studio PC couldn't lock." to "Try again.", PcLockClient.message(PcLockOutcome.Refused("failed"), "Studio PC"))
        assertEquals("Studio PC couldn't lock." to "Try again.", PcLockClient.message(PcLockOutcome.Refused(null), "Studio PC"))
    }
}
