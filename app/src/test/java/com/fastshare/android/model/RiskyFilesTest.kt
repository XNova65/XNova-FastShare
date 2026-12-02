package com.fastshare.android.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RiskyFilesTest {
    @Test
    fun appsProgramsAndScriptsAreRisky() {
        listOf("FastPlayer.apk", "setup.exe", "a.msi", "b.bat", "c.cmd", "d.ps1", "e.js", "f.vbs", "g.scr", "h.jar")
            .forEach { assertTrue(it, RiskyFiles.isRisky(it)) }
    }

    @Test
    fun caseDoesNotMatter() {
        assertTrue(RiskyFiles.isRisky("SETUP.EXE"))
        assertTrue(RiskyFiles.isRisky("Game.Apk"))
    }

    @Test
    fun onlyTheLastExtensionCounts() {
        assertTrue(RiskyFiles.isRisky("x.tar.exe"))
        assertTrue(RiskyFiles.isRisky("photo.jpg.exe"))
        assertFalse(RiskyFiles.isRisky("setup.exe.txt"))
    }

    @Test
    fun trailingDotsAndSpacesDoNotHideIt() {
        // Windows drops these when it saves the file, so "setup.exe." becomes setup.exe.
        assertTrue(RiskyFiles.isRisky("setup.exe."))
        assertTrue(RiskyFiles.isRisky("setup.exe . "))
    }

    @Test
    fun everydayFilesAreNotRisky() {
        listOf("IMG_1.jpg", "clip.mp4", "notes.txt", "report.pdf", "exe", "apk", "", "archive.zip", "page.json")
            .forEach { assertFalse(it, RiskyFiles.isRisky(it)) }
    }

    @Test
    fun anAppIsCalledAnAppAndAnythingElseAProgram() {
        assertEquals("App", RiskyFiles.label("FastPlayer.apk"))
        assertEquals("Program", RiskyFiles.label("setup.exe"))
        assertEquals("Program", RiskyFiles.label("run.ps1"))
    }

    @Test
    fun theNoteNamesTheFirstRiskyFile() {
        assertEquals("Includes an app (FastPlayer.apk). Only install apps from people you trust.",
            RiskyFiles.note(listOf("IMG_1.jpg", "FastPlayer.apk", "setup.exe")))
        assertEquals("Includes a program (setup.exe). Only run programs from people you trust.",
            RiskyFiles.note(listOf("IMG_1.jpg", "setup.exe")))
        assertNull(RiskyFiles.note(listOf("IMG_1.jpg", "clip.mp4")))
    }
}
