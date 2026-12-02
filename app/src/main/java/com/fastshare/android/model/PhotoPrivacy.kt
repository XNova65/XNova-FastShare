package com.fastshare.android.model

/** "Remove location from photos" and the recent photos strip: the rules, kept pure so they are easy to test. */
object PhotoPrivacy {
    private val extensions = setOf("jpg", "jpeg", "heic", "heif", "png")
    private val types = setOf("image/jpeg", "image/jpg", "image/heic", "image/heif", "image/png")

    /** Photos whose location is taken out of the copy that is sent: JPEG, HEIC and PNG. Videos and the rest go as they are. */
    fun isCleanable(name: String, mime: String): Boolean =
        mime.lowercase() in types || name.substringAfterLast('.', "").lowercase() in extensions

    /** What to ask for to show the newest photos; on Android 14+ "Allow limited access" is enough. */
    fun recentPhotosPermissions(sdk: Int): List<String> = when {
        sdk >= 34 -> listOf("android.permission.READ_MEDIA_IMAGES", "android.permission.READ_MEDIA_VISUAL_USER_SELECTED")
        sdk >= 33 -> listOf("android.permission.READ_MEDIA_IMAGES")
        else -> listOf("android.permission.READ_EXTERNAL_STORAGE")
    }

    /** A photo that still had its location after cleaning is never sent: this says so. */
    fun leftOutNotice(count: Int): String =
        if (count == 1) "Couldn't remove location from 1 photo, so it was left out."
        else "Couldn't remove location from $count photos, so they were left out."
}
