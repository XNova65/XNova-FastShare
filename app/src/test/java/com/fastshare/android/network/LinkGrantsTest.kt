package com.fastshare.android.network

import com.fastshare.android.model.OfferedFile
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** What one tap on Accept allows a device that isn't paired, and nothing more. */
class LinkGrantsTest {
    private val sender = "a".repeat(64)
    private val other = "b".repeat(64)
    private val photo = OfferedFile("1".repeat(32), "photo.jpg", 1_000, "image/jpeg")
    private val video = OfferedFile("2".repeat(32), "video.mp4", 340_000_000, "video/mp4")
    private var now = 0L
    private val grants = LinkGrants(lifetimeMillis = 120_000) { now }

    @Test fun nothingIsAllowedBeforeAccept() {
        assertFalse(grants.allowsLink(sender))
        assertFalse(grants.accepts(sender, listOf(photo)))
    }

    @Test fun acceptAllowsThatDeviceItsLinkAndThoseFiles() {
        grants.grant(sender, listOf(photo, video))
        assertTrue(grants.allowsLink(sender))
        assertTrue(grants.accepts(sender, listOf(photo, video)))
    }

    @Test fun anotherDeviceGetsNothing() {
        grants.grant(sender, listOf(photo))
        assertFalse(grants.allowsLink(other))
        assertFalse(grants.accepts(other, listOf(photo)))
    }

    @Test fun aDeviceWithNoCertificateGetsNothing() {
        grants.grant(null, listOf(photo))
        assertFalse(grants.allowsLink(null))
        assertFalse(grants.accepts(null, listOf(photo)))
    }

    @Test fun theFilesCannotBeSwappedAfterAccept() {
        grants.grant(sender, listOf(photo))
        assertFalse("another file", grants.accepts(sender, listOf(video)))
        assertFalse("one more file", grants.accepts(sender, listOf(photo, video)))
        assertFalse("bigger", grants.accepts(sender, listOf(photo.copy(size = 2_000))))
        assertFalse("renamed", grants.accepts(sender, listOf(photo.copy(name = "setup.exe"))))
        assertFalse("another type", grants.accepts(sender, listOf(photo.copy(mimeType = "application/x-msdownload"))))
        assertFalse("into a folder", grants.accepts(sender, listOf(photo.copy(folder = "x"))))
        assertFalse("another id", grants.accepts(sender, listOf(photo.copy(fileId = "3".repeat(32)))))
    }

    @Test fun itRunsOutAfterTwoMinutes() {
        grants.grant(sender, listOf(photo))
        now = 119_999
        assertTrue(grants.allowsLink(sender))
        now = 120_000
        assertFalse(grants.allowsLink(sender))
        assertFalse(grants.accepts(sender, listOf(photo)))
    }

    @Test fun itIsSpentOnceTheFilesHaveArrived() {
        grants.grant(sender, listOf(photo))
        grants.end(sender)
        assertFalse(grants.allowsLink(sender))
        assertFalse(grants.accepts(sender, listOf(photo)))
    }

    @Test fun aTransferThatBreaksCanBeRetriedForAnotherTwoMinutes() {
        grants.grant(sender, listOf(photo))
        now = 300_000          // a long transfer that then lost its link
        grants.retryLater(sender, listOf(photo))
        assertTrue(grants.accepts(sender, listOf(photo)))
        now = 420_000
        assertFalse(grants.accepts(sender, listOf(photo)))
    }

    @Test fun aBrokenTransferOfOtherFilesOrWithoutAGrantRevivesNothing() {
        grants.retryLater(sender, listOf(photo))
        assertFalse(grants.allowsLink(sender))
        grants.grant(sender, listOf(photo))
        now = 300_000
        grants.retryLater(sender, listOf(video))
        assertFalse(grants.allowsLink(sender))
    }
}
