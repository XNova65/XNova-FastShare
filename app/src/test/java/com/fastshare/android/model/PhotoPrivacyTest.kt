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
    fun otherFilesAreSentAsTheyAre() {
        assertFalse(PhotoPrivacy.isCleanable("clip.mp4", "video/mp4"))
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
    fun cleanCopyNoticeCountsPhotos() {
        assertEquals("Couldn't remove location from 1 photo, so it was left out.", PhotoPrivacy.leftOutNotice(1))
        assertEquals("Couldn't remove location from 3 photos, so they were left out.", PhotoPrivacy.leftOutNotice(3))
    }
}
