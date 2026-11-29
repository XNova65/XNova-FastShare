package com.fastshare.android.update

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ReleasesTest {
    private val latest = """
        {"tag_name":"v1.1.0","name":"FastShare 1.1.0","body":"- Faster phone to PC\n- Unpaired devices get the direct link",
         "draft":false,"prerelease":false,
         "assets":[
           {"name":"FastShare-Setup.exe","browser_download_url":"https://github.com/x/y/releases/download/v1.1.0/FastShare-Setup.exe","size":90000000},
           {"name":"FastShare.apk","browser_download_url":"https://github.com/x/y/releases/download/v1.1.0/FastShare.apk","size":7400000,
            "digest":"sha256:ab12cd34ab12cd34ab12cd34ab12cd34ab12cd34ab12cd34ab12cd34ab12cd34"}]}
    """.trimIndent()

    @Test fun readsTheVersionTheNotesAndTheAndroidFile() {
        val release = Releases.parse(latest)!!
        assertEquals("1.1.0", release.version)
        assertEquals("- Faster phone to PC\n- Unpaired devices get the direct link", release.notes)
        assertEquals("https://github.com/x/y/releases/download/v1.1.0/FastShare.apk", release.apk!!.url)
        assertEquals(7_400_000L, release.apk!!.size)
        assertEquals("ab12cd34ab12cd34ab12cd34ab12cd34ab12cd34ab12cd34ab12cd34ab12cd34", release.apk!!.sha256)
    }

    @Test fun aReleaseWithoutAnApkOrADraftOrPrereleaseOffersNothingToInstall() {
        assertNull(Releases.parse("""{"tag_name":"v2.0.0","assets":[]}""")!!.apk)
        assertNull(Releases.parse("""{"tag_name":"v2.0.0","draft":true,"assets":[]}"""))
        assertNull(Releases.parse("""{"tag_name":"v2.0.0","prerelease":true,"assets":[]}"""))
        assertNull(Releases.parse("not json"))
        assertNull(Releases.parse("""{"message":"Not Found"}"""))
    }

    @Test fun anApkOnlyFromGitHubOverHttpsIsTrusted() {
        val elsewhere = latest.replace("https://github.com/x/y/releases/download/v1.1.0/FastShare.apk", "http://example.com/FastShare.apk")
        assertNull(Releases.parse(elsewhere)!!.apk)
    }

    @Test fun comparesVersionsLikePeopleDo() {
        assertTrue(Releases.isNewer(current = "1.0.0", candidate = "1.1.0"))
        assertTrue(Releases.isNewer("1.9.0", "1.10.0"))
        assertTrue(Releases.isNewer("0.1.0", "v0.1.1"))
        assertTrue(Releases.isNewer("1.0", "1.0.1"))
        assertTrue(Releases.isNewer("1.1.0-beta", "1.1.0"))
        assertFalse(Releases.isNewer("1.1.0", "1.1.0"))
        assertFalse(Releases.isNewer("1.2.0", "1.1.9"))
        assertFalse(Releases.isNewer("1.1.0", "1.1.0-beta"))
        assertFalse(Releases.isNewer("1.0.0", "garbage"))
    }

    @Test fun checksAtMostOnceADayUnlessAskedToNow() {
        val day = 24L * 60 * 60 * 1000
        assertTrue(Releases.dueForCheck(lastCheckMillis = 0, nowMillis = day))
        assertFalse(Releases.dueForCheck(lastCheckMillis = day, nowMillis = day + day - 1))
        assertTrue(Releases.dueForCheck(lastCheckMillis = day, nowMillis = day + day))
        assertTrue("a clock set back is no reason to stop checking", Releases.dueForCheck(lastCheckMillis = 5 * day, nowMillis = day))
    }
}
