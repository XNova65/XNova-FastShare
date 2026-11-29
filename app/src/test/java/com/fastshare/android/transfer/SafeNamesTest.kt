package com.fastshare.android.transfer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SafeNamesTest {
    @Test
    fun keepsOrdinaryNestedFolders() {
        assertEquals("Holiday/2024", safeFolder("Holiday/2024"))
        assertEquals("Holiday/2024", safeFolder("Holiday\\2024"))
    }

    @Test
    fun dropsDotOnlyPartsEvenWhenCleaningWouldCreateThem() {
        // "..." used to lose one dot while being cleaned and come out as "..", which climbs out of the folder.
        assertEquals("shared-file", safeFolder("..."))
        assertEquals("shared-file/shared-file/shared-file", safeFolder(".../.../..."))
        assertEquals("a/shared-file/b", safeFolder("a/.../b"))
        assertNull(safeFolder("../.."))
        assertNull(safeFolder("."))
    }

    @Test
    fun noFolderResultCanClimbUp() {
        val hostile = listOf("..", "...", "....", "a/../../b", "a/.../.../b", "/../x", "..\\..\\x", "a/. ./b")
        for (input in hostile) {
            val parts = safeFolder(input)?.split('/').orEmpty()
            assertFalse("'$input' kept a dot-only part: $parts", parts.any { part -> part.all { it == '.' } })
        }
    }

    @Test
    fun fileNamesNeverBecomeDotOnlyOrKeepSeparators() {
        assertEquals("shared-file", safeFileName(".."))
        assertEquals("shared-file", safeFileName("..."))
        assertEquals("shared-file", safeFileName(""))
        assertEquals("hidden", safeFileName(".hidden"))
        assertTrue(!safeFileName("a/b\\c:d").contains('/') && !safeFileName("a/b\\c:d").contains('\\'))
    }
}
