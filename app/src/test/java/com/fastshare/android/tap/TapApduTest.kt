package com.fastshare.android.tap

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The two commands a sending phone gives a receiving phone over NFC, and how the receiving phone reads them. */
class TapApduTest {
    private val fingerprint = "ab".repeat(32)

    @Test
    fun selectIsTheStandardSelectByNameOfFastSharesOwnId() {
        val select = TapApdu.select()
        assertArrayEquals(byteArrayOf(0x00, 0xA4.toByte(), 0x04, 0x00, TapApdu.AID.size.toByte()), select.copyOfRange(0, 5))
        assertArrayEquals(TapApdu.AID, select.copyOfRange(5, 5 + TapApdu.AID.size))
        assertEquals("ends with Le = 0 (any length back)", 0x00.toByte(), select.last())
        assertEquals(TapApdu.Command.Select, TapApdu.parse(select))
    }

    @Test
    fun theIdIsAProprietaryOneSoItCannotClashWithPaymentApps() {
        assertEquals("proprietary AIDs start with F", 0xF0, TapApdu.AID[0].toInt() and 0xF0)
        assertTrue(TapApdu.AID.size in 5..16)
    }

    @Test
    fun androidRoutesTheSameIdToTheService() {
        val xml = java.io.File("src/main/res/xml/tap_apdu_service.xml").readText()
        val routed = Regex("""aid-filter android:name="([0-9A-Fa-f]+)"""").find(xml)!!.groupValues[1]
        assertEquals(Hex.encode(TapApdu.AID), routed.lowercase())
        assertTrue("category other, never payment", xml.contains("android:category=\"other\""))
    }

    @Test
    fun aSelectWithoutLeIsReadToo() {
        val select = TapApdu.select().copyOfRange(0, 5 + TapApdu.AID.size)
        assertEquals(TapApdu.Command.Select, TapApdu.parse(select))
    }

    @Test
    fun aSelectOfAnotherAppIsNotOurs() {
        val other = byteArrayOf(0x00, 0xA4.toByte(), 0x04, 0x00, 0x07, 0xA0.toByte(), 0, 0, 0, 0x03, 0x10, 0x10, 0x00)
        assertEquals(TapApdu.Command.Rejected(TapApdu.SW_NOT_FOUND), TapApdu.parse(other))
    }

    @Test
    fun theHandoverRequestCarriesTheSendersFingerprint() {
        val request = TapApdu.handoverRequest(fingerprint)
        assertEquals(5 + 32 + 1, request.size)
        assertEquals(TapApdu.Command.Handover(fingerprint), TapApdu.parse(request))
    }

    @Test
    fun anUpperCaseOrColonFingerprintIsTheSameDevice() {
        val request = TapApdu.handoverRequest(fingerprint.uppercase().chunked(2).joinToString(":"))
        assertEquals(TapApdu.Command.Handover(fingerprint), TapApdu.parse(request))
    }

    @Test(expected = IllegalArgumentException::class)
    fun aMalformedOwnFingerprintIsNotSent() {
        TapApdu.handoverRequest("not hex")
    }

    @Test
    fun lengthsThatDoNotAddUpAreRefused() {
        val request = TapApdu.handoverRequest(fingerprint)
        assertEquals(TapApdu.Command.Rejected(TapApdu.SW_WRONG_LENGTH), TapApdu.parse(request.copyOfRange(0, 20)))
        assertEquals(TapApdu.Command.Rejected(TapApdu.SW_WRONG_LENGTH), TapApdu.parse(request + byteArrayOf(1, 2)))
        val select = TapApdu.select()
        select[4] = 0x7F
        assertEquals(TapApdu.Command.Rejected(TapApdu.SW_WRONG_LENGTH), TapApdu.parse(select))
    }

    @Test
    fun tooShortOrEmptyCommandsAreRefused() {
        assertEquals(TapApdu.Command.Rejected(TapApdu.SW_WRONG_LENGTH), TapApdu.parse(ByteArray(0)))
        assertEquals(TapApdu.Command.Rejected(TapApdu.SW_WRONG_LENGTH), TapApdu.parse(byteArrayOf(0x00, 0xA4.toByte(), 0x04)))
    }

    @Test
    fun unknownClassesAndInstructionsAreRefused() {
        assertEquals(TapApdu.Command.Rejected(TapApdu.SW_CLA_NOT_SUPPORTED), TapApdu.parse(byteArrayOf(0x90.toByte(), 0x10, 0, 0)))
        assertEquals(TapApdu.Command.Rejected(TapApdu.SW_INS_NOT_SUPPORTED), TapApdu.parse(byteArrayOf(0x80.toByte(), 0x55, 0, 0)))
        assertEquals(TapApdu.Command.Rejected(TapApdu.SW_INS_NOT_SUPPORTED), TapApdu.parse(byteArrayOf(0x00, 0xB0.toByte(), 0, 0)))
    }

    @Test
    fun aResponseIsTheDataThenTheTwoStatusBytes() {
        val response = TapApdu.response(byteArrayOf(1, 2, 3))
        assertArrayEquals(byteArrayOf(1, 2, 3, 0x90.toByte(), 0x00), response)
        assertEquals(TapApdu.SW_OK, TapApdu.status(response))
        assertArrayEquals(byteArrayOf(1, 2, 3), TapApdu.body(response))
        assertArrayEquals(byteArrayOf(0x69, 0x85.toByte()), TapApdu.response(status = TapApdu.SW_REFUSED))
    }

    @Test
    fun aResponseTooShortToHoldAStatusHasNone() {
        assertEquals(-1, TapApdu.status(byteArrayOf(0x90.toByte())))
        assertEquals(-1, TapApdu.status(null))
        assertArrayEquals(ByteArray(0), TapApdu.body(byteArrayOf(0x90.toByte())))
    }
}
