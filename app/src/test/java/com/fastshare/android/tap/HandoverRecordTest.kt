package com.fastshare.android.tap

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** What a receiving phone hands over when another phone touches it. It comes from a phone we know nothing about, so every byte is checked. */
class HandoverRecordTest {
    private val record = HandoverRecord(
        deviceId = "0123456789abcdef0123456789abcdef",
        displayName = "Galaxy M35",
        sessionId = "fedcba9876543210fedcba9876543210",
        certificateFingerprint = "a1".repeat(32),
        token = "5f".repeat(16),
        address = "192.168.1.42",
        port = 41_234,
        canHostDirectLink = true,
    )

    @Test
    fun itRoundTrips() {
        assertEquals(record, HandoverRecord.decode(record.encode()))
    }

    @Test
    fun withoutWiFiThereIsNoAddress() {
        val offline = record.copy(address = null, port = 0, canHostDirectLink = false)
        assertEquals(offline, HandoverRecord.decode(offline.encode()))
        assertTrue("smaller without an address", offline.encode().size < record.encode().size)
    }

    @Test
    fun itFitsOneShortNfcResponse() {
        val longest = record.copy(displayName = "名".repeat(200))
        assertTrue(longest.encode().size + 2 <= 256)
    }

    @Test
    fun aLongNameIsCutOnACharacterBoundary() {
        val decoded = HandoverRecord.decode(record.copy(displayName = "é".repeat(100)).encode())
        assertNotNull(decoded)
        assertEquals("é".repeat(HandoverRecord.MAX_NAME_BYTES / 2), decoded!!.displayName)
    }

    @Test
    fun aBlankNameStillShowsSomething() {
        assertEquals("Android device", HandoverRecord.decode(record.copy(displayName = "  ").encode())!!.displayName)
    }

    @Test
    fun everyTruncationIsRefused() {
        val bytes = record.encode()
        for (length in 0 until bytes.size) assertNull("cut at $length", HandoverRecord.decode(bytes.copyOf(length)))
    }

    @Test
    fun extraBytesAfterTheRecordAreLeftForNewerVersions() {
        assertEquals(record, HandoverRecord.decode(record.encode() + byteArrayOf(9, 9, 9)))
    }

    @Test
    fun somethingHugeIsRefusedWithoutReadingIt() {
        assertNull(HandoverRecord.decode(record.encode() + ByteArray(HandoverRecord.MAX_SIZE)))
    }

    @Test
    fun anUnknownVersionIsRefused() {
        val bytes = record.encode()
        bytes[0] = 2
        assertNull(HandoverRecord.decode(bytes))
    }

    @Test
    fun aNameLongerThanAllowedIsRefused() {
        val bytes = record.copy(address = null, port = 0).encode()
        val nameAt = bytes.size - 1 - "Galaxy M35".length
        val forged = bytes.copyOf(nameAt) + byteArrayOf(200.toByte()) + ByteArray(200) { 'a'.code.toByte() }
        assertNull(HandoverRecord.decode(forged))
    }

    @Test
    fun aNameThatIsNotUtf8IsRefused() {
        val bytes = record.copy(address = null, port = 0, displayName = "ab").encode()
        bytes[bytes.size - 1] = 0xFF.toByte()
        assertNull(HandoverRecord.decode(bytes))
    }

    @Test
    fun controlCharactersInTheNameAreDropped() {
        assertEquals("Bobs phone", HandoverRecord.decode(record.copy(displayName = "Bob\u0000s\n phone").encode())!!.displayName.replace("  ", " "))
    }

    @Test
    fun addressesThatCannotBeAPhoneOnTheWiFiAreRefused() {
        for (bad in listOf("127.0.0.1", "0.0.0.0", "169.254.3.4", "255.255.255.255", "224.0.0.251")) {
            assertNull(bad, HandoverRecord.decode(record.copy(address = bad).encode()))
        }
    }

    @Test
    fun theReceiverChecksItsOwnAddressByTheSameRule() {
        assertTrue(HandoverRecord.isUsableAddress("192.168.1.42"))
        for (bad in listOf("999.1.1.1", "127.0.0.1", "169.254.3.4", "fe80::1", "1.2.3", "+1.2.3.4", "")) {
            assertFalse(bad, HandoverRecord.isUsableAddress(bad))
        }
    }

    @Test
    fun portZeroIsRefused() {
        assertNull(HandoverRecord.decode(record.copy(port = 0).encode()))
    }

    @Test(expected = IllegalArgumentException::class)
    fun aMalformedIdIsNeverEncoded() {
        record.copy(deviceId = "xyz").encode()
    }

    @Test(expected = IllegalArgumentException::class)
    fun anAddressThatIsNotIpv4IsNeverEncoded() {
        record.copy(address = "fe80::1").encode()
    }

    @Test
    fun idsComeBackLowerCase() {
        val upper = record.copy(deviceId = record.deviceId.uppercase(), certificateFingerprint = record.certificateFingerprint.uppercase())
        assertEquals(record, HandoverRecord.decode(upper.encode()))
    }
}
