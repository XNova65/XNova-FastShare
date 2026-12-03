package com.fastshare.android.turbo

import com.fastshare.android.qr.QrDecoder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The phone's code is drawn with FastShare's own QR maker; FastShare's own reader must get the exact URI back. */
class PhoneCodeQrTest {
    private val uri = PhoneCode.offer(
        ssid = "DIRECT-FS-aB3dE9", passphrase = "Q7mZk2PxW9tRb4Hn", host = "192.168.49.1", port = 39_771,
        sessionId = "0123456789abcdef0123456789abcdef", fingerprint = "ab".repeat(32), name = "Galaxy M35",
        frequency = 5745, token = PhoneCode.newToken(), createdAtMillis = 1_800_000_000_000L,
    ).toUri()

    @Test fun aPhoneCodeReadsBackExactly() {
        assertEquals(uri, QrDecoder.decodeModules(PhoneCode.qr(uri)))
    }

    @Test fun theExpiredCardsPictureIsAFixedPatternThatIsNoCodeAtAll() {
        val first = PhoneCode.expiredPlaceholder()
        val again = PhoneCode.expiredPlaceholder()
        assertEquals(first.width, again.width)
        for (y in 0 until first.width) for (x in 0 until first.width) assertEquals(first[x, y], again[x, y])
        // It looks like a QR (three finder squares) but nothing can read it.
        assertTrue(first[0, 0])
        assertEquals(null, QrDecoder.decodeModules(first))
    }

    @Test fun theCodeStaysCoarseEnoughToScanOffAnotherPhoneAt200dp() {
        // At most 65 modules (version 12), about 3 dp each inside the 200 dp card.
        val modules = PhoneCode.qr(uri)
        assertTrue("${modules.width}", modules.width <= 65)
        // No quiet zone of its own: the card's white padding is the margin, and the top-left finder starts at 0,0.
        assertTrue(modules[0, 0])
    }
}
