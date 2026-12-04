package com.fastshare.android.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PhotoPrivacyTest {
    @Test
    fun jpegHeicAndPngPhotosAreCleaned() {
        assertTrue(PhotoPrivacy.isCleanable("IMG_1.jpg", "image/jpeg"))
        assertTrue(PhotoPrivacy.isCleanable("IMG_1.JPEG", ""))
        assertTrue(PhotoPrivacy.isCleanable("IMG_2.heic", "application/octet-stream"))
        assertTrue(PhotoPrivacy.isCleanable("photo", "image/heif"))
        assertTrue(PhotoPrivacy.isCleanable("shot.png", "image/png"))
    }

    @Test
    fun webpAndDngAreCleanedToo() {
        assertTrue(PhotoPrivacy.isCleanable("a.webp", "image/webp"))
        assertTrue(PhotoPrivacy.isCleanable("RAW_1.dng", "image/x-adobe-dng"))
        assertTrue(PhotoPrivacy.isCleanable("raw", "image/x-adobe-dng"))
    }

    @Test
    fun heicAndDngAreBlankedInPlaceAndOnlyFromAndroid9ForHeic() {
        assertTrue(PhotoPrivacy.blanksInPlace("a.heic", "image/heic"))
        assertTrue(PhotoPrivacy.blanksInPlace("a.dng", ""))
        assertFalse(PhotoPrivacy.blanksInPlace("a.jpg", "image/jpeg"))
        assertFalse(PhotoPrivacy.blanksInPlace("a.webp", "image/webp"))
        assertFalse(PhotoPrivacy.canRead("a.heic", "image/heic", sdk = 27))
        assertTrue(PhotoPrivacy.canRead("a.heic", "image/heic", sdk = 28))
        assertTrue(PhotoPrivacy.canRead("a.jpg", "image/jpeg", sdk = 26))
    }

    @Test
    fun scanFindsExifAndXmpLocationAcrossChunkEdges() {
        val pad = ByteArray(70_000) { 7 }
        val xmp = "<x:xmpmeta><rdf:Description exif:GPSLatitude=\"51,30.5N\"/></x:xmpmeta>".toByteArray()
        val withXmp = PhotoPrivacy.scan((pad + xmp + pad).inputStream())
        assertTrue(withXmp.xmpLocation)
        assertFalse(withXmp.exifMarker)
        val exif = PhotoPrivacy.scan((pad.copyOf(65_534) + "Exif".toByteArray() + byteArrayOf(0, 0) + pad).inputStream())
        assertTrue(exif.exifMarker)
        assertFalse(exif.xmpLocation)
        val element = PhotoPrivacy.scan("<exif:GPSLongitude>0,7.5W</exif:GPSLongitude>".toByteArray().inputStream())
        assertTrue(element.xmpLocation)
        val nothing = PhotoPrivacy.scan(pad.inputStream())
        assertFalse(nothing.exifMarker || nothing.xmpLocation)
    }

    @Test
    fun folderNoticeSaysPhotosAndVideosKeepTheirLocation() {
        assertEquals("Photos and videos in a folder keep their location.", PhotoPrivacy.FOLDER_NOTICE)
    }

    @Test
    fun videosLoseTheirLocationToo() {
        assertTrue(PhotoPrivacy.isCleanable("clip.mp4", "video/mp4"))
        assertTrue(PhotoPrivacy.isCleanable("clip.mov", ""))
        assertTrue(PhotoPrivacy.isCleanable("clip", "video/3gpp"))
        assertFalse("videos are not blanked like HEIC", PhotoPrivacy.blanksInPlace("clip.mp4", "video/mp4"))
    }

    @Test
    fun otherFilesAreSentAsTheyAre() {
        assertFalse(PhotoPrivacy.isCleanable("clip.mkv", "video/x-matroska"))
        assertFalse(PhotoPrivacy.isCleanable("anim.gif", "image/gif"))
        assertFalse(PhotoPrivacy.isCleanable("report.pdf", "application/pdf"))
        assertFalse(PhotoPrivacy.isCleanable("Ada.vcf", "text/x-vcard"))
    }

    @Test
    fun recentPhotosPermissionByAndroidVersion() {
        assertEquals(listOf("android.permission.READ_EXTERNAL_STORAGE"), PhotoPrivacy.recentPhotosPermissions(26))
        assertEquals(listOf("android.permission.READ_EXTERNAL_STORAGE"), PhotoPrivacy.recentPhotosPermissions(32))
        assertEquals(listOf("android.permission.READ_MEDIA_IMAGES"), PhotoPrivacy.recentPhotosPermissions(33))
        assertEquals(
            listOf("android.permission.READ_MEDIA_IMAGES", "android.permission.READ_MEDIA_VISUAL_USER_SELECTED"),
            PhotoPrivacy.recentPhotosPermissions(34),
        )
    }

    @Test
    fun cleanCopyNoticeCountsPhotosAndVideos() {
        assertEquals("1 video left out", PhotoPrivacy.leftOutNotice(photos = 0, videos = 1).title)
        assertEquals("Couldn't remove its location, so it wasn't added. It stays on your phone.", PhotoPrivacy.leftOutNotice(0, 1).body)
        assertEquals("3 photos and videos left out", PhotoPrivacy.leftOutNotice(photos = 2, videos = 1).title)
        assertEquals("Couldn't remove their location, so they weren't added. They stay on your phone.", PhotoPrivacy.leftOutNotice(2, 1).body)
        assertEquals("There wasn't enough free space to remove its location, so it wasn't added. It stays on your phone.",
            PhotoPrivacy.leftOutNotice(1, 0, noSpace = true).body)
    }

    // The rule for every send, files added to a running one included: uncleaned photos go only with the switch off then.
    private val photos = listOf("a.jpg", "notes.txt", "b.jpg")
    private fun needs(name: String) = name.endsWith(".jpg")

    @Test
    fun withTheSwitchOffWhenSentPhotosGoAsTheyAre() {
        var cleaned = false
        assertEquals(photos to 0, PhotoPrivacy.beforeSending(photos, removing = false, needsCleaning = ::needs) { cleaned = true; it to 0 })
        assertFalse(cleaned)
    }

    @Test
    fun withTheSwitchOnWhenSentPhotosAreCleanedFirstAndThoseThatCantBeAreLeftOut() {
        val result = PhotoPrivacy.beforeSending(photos, removing = true, needsCleaning = ::needs) { files ->
            files.filter { it != "b.jpg" }.map { if (needs(it)) "$it (copy)" else it } to 1
        }
        assertEquals(listOf("a.jpg (copy)", "notes.txt") to 1, result)
    }

    @Test
    fun nothingToCleanMeansNoCleaning() {
        var cleaned = false
        val plain = listOf("notes.txt")
        assertEquals(plain to 0, PhotoPrivacy.beforeSending(plain, removing = true, needsCleaning = ::needs) { cleaned = true; it to 0 })
        assertFalse(cleaned)
    }

    @Test
    fun whenCleaningFailsOutrightEveryPhotoThatNeedsItIsLeftOutNeverSentUnchecked() {
        val result = PhotoPrivacy.beforeSending(photos, removing = true, needsCleaning = ::needs) { throw java.io.IOException("worker gone") }
        assertEquals(listOf("notes.txt") to 2, result)
    }
}
