package com.fastshare.android.model

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Which sends are worth forming a direct link for, and which are quicker through the router. */
class LinkChoiceTest {
    private val mb = 1024L * 1024

    @Test fun aPhotoSizedVideoToAnotherPhoneTakesTheDirectLinkInAuto() {
        // Measured phone to phone: 100 MB took 18-34 s through the router; a direct link forms in about 4 s.
        assertTrue(LinkChoice.worthDirectLink(LinkMode.AUTO, 100 * mb, toPhone = true))
        assertTrue(LinkChoice.worthDirectLink(LinkMode.AUTO, 64 * mb, toPhone = true))
    }

    @Test fun aSmallSendToAPhoneStillGoesThroughTheRouter() {
        assertFalse(LinkChoice.worthDirectLink(LinkMode.AUTO, 64 * mb - 1, toPhone = true))
        assertFalse(LinkChoice.worthDirectLink(LinkMode.DIRECT, 20 * mb, toPhone = true))
    }

    @Test fun fastestIsNeverLessEagerThanAuto() {
        for (toPhone in listOf(true, false)) for (size in listOf(1L, 40, 63, 64, 100, 249, 250, 900)) {
            val auto = LinkChoice.worthDirectLink(LinkMode.AUTO, size * mb, toPhone)
            val fastest = LinkChoice.worthDirectLink(LinkMode.DIRECT, size * mb, toPhone)
            assertTrue("$size MB, phone=$toPhone", !auto || fastest)
        }
    }

    @Test fun theRulesForAPcAreUnchanged() {
        assertFalse(LinkChoice.worthDirectLink(LinkMode.AUTO, 249 * mb, toPhone = false))
        assertTrue(LinkChoice.worthDirectLink(LinkMode.AUTO, 250 * mb, toPhone = false))
        assertFalse(LinkChoice.worthDirectLink(LinkMode.DIRECT, 63 * mb, toPhone = false))
        assertTrue(LinkChoice.worthDirectLink(LinkMode.DIRECT, 64 * mb, toPhone = false))
    }

    @Test fun wifiOnlyNeverFormsALink() {
        assertFalse(LinkChoice.worthDirectLink(LinkMode.WIFI, 5000 * mb, toPhone = true))
        assertFalse(LinkChoice.worthDirectLink(LinkMode.WIFI, 5000 * mb, toPhone = false))
    }
}
