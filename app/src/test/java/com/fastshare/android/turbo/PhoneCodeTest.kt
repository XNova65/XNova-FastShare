package com.fastshare.android.turbo

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.URI

/** The code a phone shows so another phone can send to it: its token, its five minutes, and its URI. */
class PhoneCodeTest {
    private val sid = "0123456789abcdef0123456789abcdef"
    private val fp = "ab".repeat(32)
    private val createdAt = 1_800_000_000_000L

    private fun code(token: String = "00112233445566778899aabbccddeeff", name: String = "Sam's Galaxy M35") = PhoneCode.offer(
        ssid = "DIRECT-FS-aB3dE9", passphrase = "p4ss word&=+/?#é", host = "192.168.49.1", port = 39_771,
        sessionId = sid, fingerprint = fp, name = name, frequency = 5745, token = token, createdAtMillis = createdAt,
    )

    /** What Android's Uri.getQueryParameter does: percent-decoding only ('+' stays '+'). JVM tests can't use android.net.Uri. */
    private fun parse(text: String): TurboOffer? {
        val uri = URI(text)
        val params = uri.rawQuery.orEmpty().split('&').filter { it.isNotEmpty() }.associate { pair ->
            val key = pair.substringBefore('=')
            key to java.net.URLDecoder.decode(pair.substringAfter('=', "").replace("+", "%2B"), "UTF-8")
        }
        return TurboOffer.from(uri.scheme, uri.host, params::get)
    }

    @Test fun tokensAreLongRandomAndHex() {
        val tokens = (1..200).map { PhoneCode.newToken() }.toSet()
        assertEquals(200, tokens.size)
        tokens.forEach { assertTrue(it, it.matches(Regex("^[0-9a-f]{32}$"))) }
    }

    @Test fun aCodeLastsFiveMinutes() {
        val offer = code()
        assertEquals(5 * 60_000L, PhoneCode.LIFETIME_MILLIS)
        assertEquals((createdAt + PhoneCode.LIFETIME_MILLIS) / 1_000, offer.expiresAtSeconds)
        assertEquals(PhoneCode.LIFETIME_MILLIS, PhoneCode.remainingMillis(offer, createdAt))
        assertEquals(1_000L, PhoneCode.remainingMillis(offer, createdAt + PhoneCode.LIFETIME_MILLIS - 1_000))
        assertEquals(0L, PhoneCode.remainingMillis(offer, createdAt + PhoneCode.LIFETIME_MILLIS + 5_000))
    }

    @Test fun theShowingPhoneRenewsAnExpiredCodeAndRetiresAUsedOne() {
        val offer = code()
        assertEquals(PhoneCode.Step.SHOW, PhoneCode.step(offer, createdAt + 60_000, connected = false))
        assertEquals(PhoneCode.Step.RENEW, PhoneCode.step(offer, createdAt + PhoneCode.LIFETIME_MILLIS, connected = false))
        // Once a phone has connected, the code is used up, even if the five minutes also ran out meanwhile.
        assertEquals(PhoneCode.Step.USED, PhoneCode.step(offer, createdAt + 60_000, connected = true))
        assertEquals(PhoneCode.Step.USED, PhoneCode.step(offer, createdAt + PhoneCode.LIFETIME_MILLIS, connected = true))
    }

    @Test fun aCodeNobodyScansIsRenewedTwiceThenTakenDown() {
        // The first code, then two new ones: about 15 minutes in all, then the screen may sleep and the link is let go.
        assertEquals(3, PhoneCode.MAX_CODES)
        assertTrue(PhoneCode.mayRenew(codesShown = 1))
        assertTrue(PhoneCode.mayRenew(codesShown = 2))
        assertFalse(PhoneCode.mayRenew(codesShown = 3))
        assertFalse(PhoneCode.mayRenew(codesShown = 10))
        assertEquals(15 * 60_000L, PhoneCode.MAX_CODES * PhoneCode.LIFETIME_MILLIS)
    }

    @Test fun theLimitHoldsWhateverEndedTheLastCode() {
        // Expired unscanned, or its group vanished: either way a new code is opened only while fewer than three were shown.
        for (groupGone in listOf(false, true)) {
            assertEquals(PhoneCode.Next.REOPEN, PhoneCode.next(PhoneCode.Step.RENEW.takeUnless { groupGone } ?: PhoneCode.Step.SHOW, groupGone, codesShown = 1))
            assertEquals(PhoneCode.Next.REOPEN, PhoneCode.next(PhoneCode.Step.RENEW.takeUnless { groupGone } ?: PhoneCode.Step.SHOW, groupGone, codesShown = 2))
            assertEquals(PhoneCode.Next.TAKE_DOWN, PhoneCode.next(PhoneCode.Step.RENEW.takeUnless { groupGone } ?: PhoneCode.Step.SHOW, groupGone, codesShown = 3))
            assertEquals(PhoneCode.Next.TAKE_DOWN, PhoneCode.next(PhoneCode.Step.RENEW.takeUnless { groupGone } ?: PhoneCode.Step.SHOW, groupGone, codesShown = 40))
        }
        // A used code keeps its link for that phone; one taken down (still SHOW, group fine) just stops.
        assertEquals(PhoneCode.Next.USED, PhoneCode.next(PhoneCode.Step.USED, groupGone = false, codesShown = 3))
        assertEquals(PhoneCode.Next.STOP, PhoneCode.next(PhoneCode.Step.SHOW, groupGone = false, codesShown = 1))
    }

    @Test fun theScanningPhoneRefusesAnOldCodeButAllowsForClockDifferences() {
        val offer = code()
        val expiry = createdAt + PhoneCode.LIFETIME_MILLIS
        assertFalse(PhoneCode.tooOld(offer, createdAt))
        assertFalse(PhoneCode.tooOld(offer, expiry + PhoneCode.CLOCK_GRACE_MILLIS - 1_000))
        assertTrue(PhoneCode.tooOld(offer, expiry + PhoneCode.CLOCK_GRACE_MILLIS + 1_000))
        // A PC code has no expiry in it: never too old by this rule.
        assertFalse(PhoneCode.tooOld(offer.copy(expiresAtSeconds = null), Long.MAX_VALUE))
    }

    @Test fun aPhoneCodeSurvivesTheRoundTripThroughItsUri() {
        val offer = code()
        val parsed = parse(offer.toUri())
        assertEquals(offer, parsed)
        assertTrue(parsed!!.isPhoneCode)
        assertTrue(parsed.pcReceives)
    }

    @Test fun theUriEscapesEverythingSoAndroidAndThisDecoderAgree() {
        val uri = code().toUri()
        assertTrue(uri, uri.startsWith("fastshare://turbo?v=2&mode=recv&"))
        // Only unreserved characters and %XX escapes inside values: no '+', spaces or stray delimiters.
        uri.substringAfter('?').split('&').forEach { pair ->
            assertTrue(pair, pair.substringAfter('=').matches(Regex("^([A-Za-z0-9._~-]|%[0-9A-F]{2})*$")))
        }
        assertTrue(uri, uri.contains("name=Sam%27s%20Galaxy%20M35"))
    }

    @Test fun eachCodeGetsItsOwnToken() {
        assertNotEquals(code(token = PhoneCode.newToken()).toUri(), code(token = PhoneCode.newToken()).toUri())
    }

    @Test fun aPcCodeWithoutTheNewFieldsStillParsesAndIsNotAPhoneCode() {
        val pc = "fastshare://turbo?v=2&mode=recv&ssid=DIRECT-PC&psk=12345678&host=192.168.137.1&port=39771&sid=$sid&fp=$fp&name=My%20PC"
        val offer = parse(pc)!!
        assertFalse(offer.isPhoneCode)
        assertNull(offer.token)
        assertNull(offer.expiresAtSeconds)
        assertNull(offer.frequency)
        assertEquals("My PC", offer.pcName)
        assertEquals(pc, offer.toUri())
    }

    @Test fun badOptionalFieldsAreIgnoredNotFatal() {
        val base = "fastshare://turbo?v=2&mode=recv&ssid=DIRECT-x&psk=12345678&host=192.168.49.1&port=39771&sid=$sid&fp=$fp"
        val offer = parse("$base&t=not-hex&exp=soon&freq=-3")!!
        assertNull(offer.token)
        assertNull(offer.expiresAtSeconds)
        assertNull(offer.frequency)
    }

    @Test fun requiredFieldsAreStillChecked() {
        val good = code().toUri()
        assertNull(parse(good.replace("v=2", "v=3")))
        assertNull(parse(good.replace("fastshare://turbo", "fastshare://other")))
        assertNull(parse(good.replace("host=192.168.49.1", "host=example.com")))
    }
}
