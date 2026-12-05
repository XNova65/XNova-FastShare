package com.fastshare.android

import android.net.Uri
import android.os.Process
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.fastshare.android.transfer.OtherAppFiles
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * A cloud app that stops while FastShare reads a file from it. Android ends every app that holds a stable link to it
 * ("depends on provider ... in dying", seen with Jio Cloud on a Galaxy M35); FastShare must get an error instead and keep
 * running. If FastShare were ended, this test process would end with it and the run would report a crash.
 */
@RunWith(AndroidJUnit4::class)
class CloudAppStopsTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val file = Uri.parse("content://fastshare.test.stoppingcloud/file/cloud.bin")

    @Test
    fun aCloudAppThatStopsMidDownloadIsAnErrorNotTheEndOfFastShare() {
        val me = Process.myPid()
        val copy = File(context.cacheDir, "cloud-test/cloud.bin")
        assertThrows(OtherAppFiles.AppStopped::class.java) {
            OtherAppFiles.download(context, file, copy, expected = StoppingCloudProvider.SIZE)
        }
        // Android ends linked apps when it cleans up after the stopped one: give it time to.
        Thread.sleep(3_000)
        assertEquals(me, Process.myPid())
        assertFalse("a copy cut short is never kept", copy.exists())
    }

    @Test
    fun aCloudAppThatStopsWhileItsDetailsAreOpenLeavesFastShareRunning() {
        val me = Process.myPid()
        val details = Uri.parse("content://fastshare.test.stoppingcloud/query")
        OtherAppFiles.query(context, details, null)?.use { cursor ->
            cursor.moveToFirst()
            Thread.sleep(3_000)
        }
        assertEquals(me, Process.myPid())
    }

    @Test
    fun aCloudAppThatStaysUpGivesTheWholeFile() {
        val copy = OtherAppFiles.downloadFile(context, "whole.bin")
        val whole = Uri.parse("content://fastshare.test.stoppingcloud/file/whole.bin")
        var last = 0L
        val size = OtherAppFiles.download(context, whole, copy, expected = StoppingCloudProvider.SIZE) { last = it }
        assertEquals(StoppingCloudProvider.SIZE, size)
        assertEquals(StoppingCloudProvider.SIZE, copy.length())
        assertEquals(StoppingCloudProvider.SIZE, last)
        OtherAppFiles.deleteUnusedDownloads(context, emptyList())
    }

    @Test
    fun onlyFilesOutsideThePhonesOwnStorageAreDownloadedFirst() {
        assertTrue(OtherAppFiles.isOnThisPhone(context, Uri.parse("content://media/external/images/media/12")))
        assertTrue(OtherAppFiles.isOnThisPhone(context, Uri.parse("content://com.android.externalstorage.documents/document/primary%3AA.jpg")))
        assertTrue(OtherAppFiles.isOnThisPhone(context, Uri.fromFile(File("/sdcard/a.jpg"))))
        assertFalse(OtherAppFiles.isOnThisPhone(context, Uri.parse("content://jio.cloud.drive/file/1")))
        assertFalse(OtherAppFiles.isOnThisPhone(context, Uri.parse("content://com.google.android.apps.docs.storage/document/x")))
        assertFalse(OtherAppFiles.isOnThisPhone(context, Uri.parse("content://com.google.android.apps.photos.contentprovider/-1/1/x")))
    }

    @Test
    fun downloadsStillChosenAreKeptTheRestDeleted() {
        val kept = OtherAppFiles.downloadFile(context, "kept.jpg").apply { parentFile!!.mkdirs(); writeText("a") }
        val old = OtherAppFiles.downloadFile(context, "old.jpg").apply { parentFile!!.mkdirs(); writeText("b") }
        OtherAppFiles.deleteUnusedDownloads(context, listOf(Uri.fromFile(kept)))
        assertTrue(kept.exists())
        assertFalse(old.parentFile!!.exists())
        OtherAppFiles.deleteUnusedDownloads(context, emptyList())
        assertFalse(kept.exists())
    }
}
