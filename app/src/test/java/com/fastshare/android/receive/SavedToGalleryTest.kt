package com.fastshare.android.receive

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SavedToGalleryTest {
    private fun file(name: String, mime: String = "application/octet-stream") = FxFile(name, 1, mime, FileKind.PHOTO)

    @Test
    fun photosAndVideosAreSavedToTheGallery() {
        assertTrue(FxState(files = listOf(file("a.jpg"), file("b.mp4"))).savedToGallery)
    }

    @Test
    fun theNameDecidesNotTheKind() {
        // A file the app calls a photo but whose extension sends it to Downloads is not in the gallery.
        assertFalse(FxState(files = listOf(file("a.svg", "image/svg+xml"))).savedToGallery)
    }

    @Test
    fun oneOtherFileOrAFolderMeansNotAllInTheGallery() {
        assertFalse(FxState(files = listOf(file("a.jpg"), file("b.pdf"))).savedToGallery)
        assertFalse(FxState(files = listOf(file("a.jpg")), fromFolder = true).savedToGallery)
        assertFalse(FxState().savedToGallery)
    }
}
