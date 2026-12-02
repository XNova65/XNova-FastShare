package com.fastshare.android.model

import com.fastshare.android.network.TrustedDevice
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ClipboardSendTest {
    private fun device(letter: Char, name: String, platform: String? = null) =
        TrustedDevice(letter.toString().repeat(64), name, 0L, "192.168.0.10", 39771, platform = platform)

    private fun sent(peer: String, time: Long, received: Boolean = false) =
        HistoryEntry(time, received, peer, "a.txt", "text/plain", 1, 10, null, null)

    private val desk = device('a', "Desk PC")
    private val laptop = device('b', "Laptop")
    private val phone = device('c', "Galaxy M35", platform = "android")

    @Test fun picksThePairedDeviceSentToMostRecently() {
        val history = listOf(sent("Laptop", 100), sent("Galaxy M35", 300), sent("Desk PC", 200))
        assertEquals(phone, LastTarget.pick(listOf(desk, laptop, phone), history))
    }

    @Test fun receivedTransfersAndUnpairedDevicesDoNotCount() {
        val history = listOf(sent("Galaxy M35", 500, received = true), sent("Someone else", 400), sent("laptop", 100))
        assertEquals(laptop, LastTarget.pick(listOf(desk, laptop, phone), history))
    }

    @Test fun withNoSendsItPicksTheFirstPairedPc() {
        assertEquals(desk, LastTarget.pick(listOf(phone, desk, laptop), emptyList()))
    }

    @Test fun withNothingPairedThereIsNoTarget() {
        assertNull(LastTarget.pick(emptyList(), listOf(sent("Desk PC", 1))))
    }

    @Test fun anEmptyClipboardSendsNothing() {
        listOf(null, "", "   \n").forEach { text ->
            val plan = ClipboardSend.plan(text, listOf(desk), emptyList())
            assertEquals(ClipboardPlan.NothingCopied, plan)
            assertEquals("Nothing copied", ClipboardSend.message(plan))
        }
    }

    @Test fun withNoPairedDeviceItAsksToPairFirst() {
        val plan = ClipboardSend.plan("hello", emptyList(), emptyList())
        assertEquals(ClipboardPlan.NoDevice, plan)
        assertEquals("Pair a device first", ClipboardSend.message(plan))
    }

    @Test fun textTooLongToPasteIsNotSent() {
        val plan = ClipboardSend.plan("x".repeat(TextShare.MAX_BYTES + 1), listOf(desk), emptyList())
        assertEquals(ClipboardPlan.TooLong, plan)
    }

    @Test fun copiedTextGoesToTheLastDevice() {
        val plan = ClipboardSend.plan("https://example.com", listOf(desk, laptop), listOf(sent("Laptop", 5)))
        assertEquals(ClipboardPlan.Send(laptop, "https://example.com"), plan)
        assertEquals("Copied text sent to Laptop", ClipboardSend.message(plan))
    }
}
