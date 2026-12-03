package com.fastshare.android.model

import org.junit.Assert.assertEquals
import org.junit.Test

class SaveFolderTest {
    @Test
    fun photosGoToPictures() {
        listOf("a.jpg", "a.jpeg", "a.png", "a.heic", "a.heif", "a.webp", "a.gif", "IMG_0001.JPG", "Holiday.HEIC").forEach {
            assertEquals(it, SaveFolder.Target.PICTURES, SaveFolder.forName(it, null))
        }
    }

    @Test
    fun videosGoToMovies() {
        listOf("a.mp4", "a.mov", "a.mkv", "a.webm", "a.3gp", "CLIP.MP4").forEach {
            assertEquals(it, SaveFolder.Target.MOVIES, SaveFolder.forName(it, null))
        }
    }

    @Test
    fun everythingElseGoesToDownloads() {
        listOf("a.pdf", "a.apk", "a.zip", "a.txt", "a.mp3", "a.svg", "noextension", "photo.jpg.exe", ".jpg").forEach {
            assertEquals(it, SaveFolder.Target.DOWNLOADS, SaveFolder.forName(it, null))
        }
    }

    @Test
    fun theNameDecidesWhenItHasAnExtension() {
        assertEquals(SaveFolder.Target.PICTURES, SaveFolder.forName("a.png", "application/octet-stream"))
        assertEquals(SaveFolder.Target.DOWNLOADS, SaveFolder.forName("a.pdf", "image/jpeg"))
    }

    @Test
    fun theTypeDecidesWhenThereIsNoExtension() {
        assertEquals(SaveFolder.Target.PICTURES, SaveFolder.forName("IMG", "image/jpeg"))
        assertEquals(SaveFolder.Target.MOVIES, SaveFolder.forName("CLIP", "video/mp4"))
        assertEquals(SaveFolder.Target.DOWNLOADS, SaveFolder.forName("IMG", "application/octet-stream"))
    }

    @Test
    fun filesFromAFolderKeepTheirStructureUnderDownload() {
        assertEquals(SaveFolder.Target.DOWNLOADS, SaveFolder.forFile("a.jpg", "image/jpeg", "Holiday"))
        assertEquals(SaveFolder.Target.DOWNLOADS, SaveFolder.forFile("a.mp4", "video/mp4", "Holiday/Day 1"))
        assertEquals(SaveFolder.Target.PICTURES, SaveFolder.forFile("a.jpg", "image/jpeg", null))
        assertEquals(SaveFolder.Target.PICTURES, SaveFolder.forFile("a.jpg", "image/jpeg", ""))
    }

    @Test
    fun relativePathsAreUnderFastShare() {
        assertEquals("Pictures/FastShare", SaveFolder.Target.PICTURES.relativePath)
        assertEquals("Movies/FastShare", SaveFolder.Target.MOVIES.relativePath)
        assertEquals("Download/FastShare", SaveFolder.Target.DOWNLOADS.relativePath)
    }

    @Test
    fun describesWhereABatchGoes() {
        fun file(name: String, folder: String? = null) = OfferedFile("0".repeat(32), name, 1, "application/octet-stream", folder)
        assertEquals("Gallery", SaveFolder.describe(listOf(file("a.jpg"), file("b.mp4"))))
        assertEquals("Downloads/FastShare", SaveFolder.describe(listOf(file("a.pdf"), file("b.jpg", "Trip"))))
        assertEquals("Gallery and Downloads/FastShare", SaveFolder.describe(listOf(file("a.jpg"), file("b.pdf"))))
    }

    @Test
    fun aBatchIsAllInTheGalleryOnlyWhenEveryFileIsAPhotoOrVideoOutsideAFolder() {
        fun file(name: String, folder: String? = null) = OfferedFile("0".repeat(32), name, 1, "application/octet-stream", folder)
        assertEquals(true, SaveFolder.allInGallery(listOf(file("a.jpg"), file("b.mp4"))))
        assertEquals(false, SaveFolder.allInGallery(listOf(file("a.jpg"), file("b.pdf"))))
        assertEquals(false, SaveFolder.allInGallery(listOf(file("a.jpg", "Trip"))))
        assertEquals(false, SaveFolder.allInGallery(emptyList<OfferedFile>()))
    }

    @Test
    fun theLibraryNeedsAMatchingType() {
        assertEquals("image/jpeg", SaveFolder.mimeFor("a.jpg", "application/octet-stream", SaveFolder.Target.PICTURES))
        assertEquals("image/heic", SaveFolder.mimeFor("a.HEIC", "", SaveFolder.Target.PICTURES))
        assertEquals("image/png", SaveFolder.mimeFor("a.png", "image/png", SaveFolder.Target.PICTURES))
        assertEquals("video/quicktime", SaveFolder.mimeFor("a.mov", "application/octet-stream", SaveFolder.Target.MOVIES))
        assertEquals("video/3gpp", SaveFolder.mimeFor("a.3gp", "", SaveFolder.Target.MOVIES))
        assertEquals("application/pdf", SaveFolder.mimeFor("a.pdf", "application/pdf", SaveFolder.Target.DOWNLOADS))
        assertEquals("application/octet-stream", SaveFolder.mimeFor("a.pdf", "", SaveFolder.Target.DOWNLOADS))
    }
}
