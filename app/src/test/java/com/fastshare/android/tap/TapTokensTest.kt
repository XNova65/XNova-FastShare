package com.fastshare.android.tap

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Each touch hands over a one-time token that is good for about a minute, so one touch never sends twice. */
class TapTokensTest {
    private var clock = 7_000_000L
    private val tokens = TapTokens { clock }

    @Test
    fun aNewTokenIsSixteenRandomBytesInHex() {
        val token = TapTokens.newToken()
        assertTrue(token.matches(Regex("[0-9a-f]{32}")))
        assertNotEquals(token, TapTokens.newToken())
    }

    @Test
    fun aTokenIsUsedOnlyOnce() {
        assertTrue(tokens.use("aa".repeat(16)))
        assertFalse("the same touch read again", tokens.use("aa".repeat(16)))
        assertTrue("another touch", tokens.use("bb".repeat(16)))
    }

    @Test
    fun aTokenStaysUsedForItsWholeMinute() {
        tokens.use("aa".repeat(16))
        clock += TapTokens.VALID_MILLIS - 1
        assertFalse(tokens.use("aa".repeat(16)))
    }

    @Test
    fun usedTokensAreForgottenOnceTheyHaveExpired() {
        tokens.use("aa".repeat(16))
        clock += TapTokens.VALID_MILLIS
        assertEquals(0, tokens.remembered)
    }

    @Test
    fun malformedTokensAreNeverUsable() {
        assertFalse(tokens.use(""))
        assertFalse(tokens.use("zz".repeat(16)))
        assertFalse(tokens.use("aa".repeat(17)))
    }

    @Test
    fun memoryStaysSmallEvenIfAPhoneIsTouchedAgainAndAgain() {
        repeat(1_000) { tokens.use(TapTokens.newToken()) }
        assertTrue(tokens.remembered <= TapTokens.MAX_REMEMBERED)
    }
}
