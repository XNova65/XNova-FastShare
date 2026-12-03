package com.fastshare.android.tap

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

/** The receiving phone's side of a touch: answer FastShare's select, then hand over the record if this sender may have it. */
class TapResponderTest {
    private val sender = "cd".repeat(32)
    private val record = HandoverRecord(
        "0123456789abcdef0123456789abcdef", "Pixel 9", "fedcba9876543210fedcba9876543210", "a1".repeat(32),
        "5f".repeat(16), "10.0.0.7", 40_000, true,
    )
    private var asked: String? = null
    private var answer: HandoverRecord? = record
    private val responder = TapResponder { asked = it; answer }

    @Test
    fun selectThenHandoverGivesTheRecord() {
        assertEquals(TapApdu.SW_OK, TapApdu.status(responder.process(TapApdu.select())))
        val response = responder.process(TapApdu.handoverRequest(sender))
        assertEquals(TapApdu.SW_OK, TapApdu.status(response))
        assertEquals(record, HandoverRecord.decode(TapApdu.body(response)))
        assertEquals(sender, asked)
    }

    @Test
    fun theSelectAnswerSaysWhichVersionThisIs() {
        assertArrayEquals(TapApdu.SELECT_ANSWER, TapApdu.body(responder.process(TapApdu.select())))
    }

    @Test
    fun noRecordWithoutASelectFirst() {
        assertEquals(TapApdu.SW_REFUSED, TapApdu.status(responder.process(TapApdu.handoverRequest(sender))))
        assertEquals(null, asked)
    }

    @Test
    fun aRefusedSenderGetsNothing() {
        answer = null
        responder.process(TapApdu.select())
        val response = responder.process(TapApdu.handoverRequest(sender))
        assertArrayEquals(byteArrayOf(0x69, 0x85.toByte()), response)
    }

    @Test
    fun losingTheFieldForgetsTheSelect() {
        responder.process(TapApdu.select())
        responder.deactivated()
        assertEquals(TapApdu.SW_REFUSED, TapApdu.status(responder.process(TapApdu.handoverRequest(sender))))
    }

    @Test
    fun selectingAnotherAppForgetsTheSelectToo() {
        responder.process(TapApdu.select())
        responder.process(byteArrayOf(0x00, 0xA4.toByte(), 0x04, 0x00, 0x05, 1, 2, 3, 4, 5))
        assertEquals(TapApdu.SW_REFUSED, TapApdu.status(responder.process(TapApdu.handoverRequest(sender))))
    }

    @Test
    fun garbageGetsAnErrorStatusNotACrash() {
        assertEquals(TapApdu.SW_WRONG_LENGTH, TapApdu.status(responder.process(byteArrayOf(1))))
        assertEquals(TapApdu.SW_CLA_NOT_SUPPORTED, TapApdu.status(responder.process(byteArrayOf(0x12, 0x34, 0x56, 0x78))))
    }

    @Test
    fun aRecordThatCannotBeEncodedIsRefusedRatherThanCrashing() {
        answer = record.copy(deviceId = "broken")
        responder.process(TapApdu.select())
        assertEquals(TapApdu.SW_REFUSED, TapApdu.status(responder.process(TapApdu.handoverRequest(sender))))
    }
}
