package com.fastshare.android.transfer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

/**
 * A received file's name is shown to the person and decides what the file looks like. Characters that change how a name is
 * drawn (right-to-left overrides) or that cannot be seen at all (zero-width) let "invoice[RLO]fdp.exe" read as "invoiceexe.pdf".
 */
class HiddenCharactersInNamesTest {
    private val rightToLeftOverride = '‮'

    @Test
    fun aRightToLeftOverrideCannotMakeAnExecutableLookLikeAPdf() {
        val name = safeFileName("invoice${rightToLeftOverride}fdp.exe")
        assertFalse("direction override left in: $name", name.contains(rightToLeftOverride))
        assertEquals("the real extension must stay at the end", "exe", name.substringAfterLast('.'))
    }

    @Test
    fun everyDirectionControlIsRemoved() {
        val controls = listOf('‪', '‫', '‬', '‭', '‮', '⁦', '⁧', '⁨', '⁩', '‎', '‏', '؜')
        controls.forEach { control ->
            val name = safeFileName("a${control}b.txt")
            assertFalse("U+%04X left in the name".format(control.code), name.contains(control))
        }
    }

    @Test
    fun zeroWidthCharactersThatHideAnExtensionAreRemoved() {
        // "report.pdf" + zero-width space + ".exe" must not look like "report.pdf".
        val name = safeFileName("report.pdf​.exe")
        assertEquals("report.pdf.exe", name)
        assertEquals("report.txt", safeFileName("rep⁠ort﻿.t­xt"))
    }

    @Test
    fun emojiAndOtherLanguagesKeepTheirJoinersAndLetters() {
        // The zero-width joiner makes family and flag emoji, and is needed to spell some scripts. It stays.
        val family = "👨‍👩‍👧.jpg"
        assertEquals(family, safeFileName(family))
        assertEquals("résumé 简历.pdf", safeFileName("résumé 简历.pdf"))
    }

    @Test
    fun aLoneSurrogateIsReplacedSoTheNameCanBeWrittenAndShown() {
        val name = safeFileName("broken\uD800name.txt")
        assertFalse(name.any { Character.isSurrogate(it) })
    }
}
