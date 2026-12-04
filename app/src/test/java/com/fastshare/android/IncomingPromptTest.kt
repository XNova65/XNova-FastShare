package com.fastshare.android

import com.fastshare.android.model.IncomingOffer
import com.fastshare.android.model.OfferedFile
import org.junit.Assert.assertEquals
import org.junit.Test

class IncomingPromptTest {
    private fun file(name: String, size: Long, folder: String? = null) = OfferedFile(name, name, size, folder = folder)

    @Test
    fun oneFileHasAShortTitleAndItsNameAndSize() {
        val offer = IncomingOffer("MS234", listOf(file("SENETRY V10.1 (1).zip", 120L * 1024 * 1024)))
        assertEquals("File from MS234", IncomingPrompt.title(offer))
        assertEquals("SENETRY V10.1 (1).zip · 125.8 MB", IncomingPrompt.line(offer))
    }

    @Test
    fun severalFilesNameTheFirstAndCountTheRest() {
        val offer = IncomingOffer("Office PC", listOf(file("a.pdf", 1L shl 30), file("b.pdf", 1L shl 29), file("c.pdf", 1L shl 29)))
        assertEquals("3 files from Office PC", IncomingPrompt.title(offer))
        assertEquals("a.pdf and 2 more · 2.15 GB", IncomingPrompt.line(offer))
    }

    @Test
    fun oneFolderIsCalledAFolder() {
        val offer = IncomingOffer("M35", listOf(file("1.jpg", 2048, "Trip"), file("2.jpg", 2048, "Trip")))
        assertEquals("Folder from M35", IncomingPrompt.title(offer))
        assertEquals("Trip · 2 files · 4.1 KB", IncomingPrompt.line(offer))
    }

    @Test
    fun theIconAndTheTitleAgreeAboutFolders() {
        val oneFileInAFolder = IncomingOffer("M35", listOf(file("a.jpg", 10, "Trip")))
        val mixed = IncomingOffer("M35", listOf(file("a.jpg", 10, "Trip"), file("b.pdf", 10)))
        assertEquals("Folder from M35", IncomingPrompt.title(oneFileInAFolder))
        assertEquals(true, IncomingPrompt.isFolder(oneFileInAFolder))
        assertEquals("2 files from M35", IncomingPrompt.title(mixed))
        assertEquals(false, IncomingPrompt.isFolder(mixed))
    }

    @Test
    fun anOfferThatExpiredSaysTheSenderStoppedWaiting() {
        assertEquals("MS234 stopped waiting", IncomingPrompt.stoppedTitle("MS234"))
        assertEquals("Ask them to send again.", IncomingPrompt.STOPPED_LINE)
        assertEquals("MS234 stopped waiting. Ask them to send again.", IncomingPrompt.stoppedMessage("MS234"))
        // No name known (the app was restarted since): still a clear message, never silence.
        assertEquals("The sender stopped waiting. Ask them to send again.", IncomingPrompt.stoppedMessage(""))
    }

    @Test
    fun anAnswerOnlyCountsWhileTheOfferIsStillWaiting() {
        assertEquals(true, IncomingPrompt.answerIsStale(offerWaiting = false))
        assertEquals(false, IncomingPrompt.answerIsStale(offerWaiting = true))
    }
}
