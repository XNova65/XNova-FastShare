package com.fastshare.android

import android.content.Context
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import android.util.Log
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The real send path (TransferController, the same code a tap runs) between two phones, driven from adb with no
 * screen. Run role=recv on one phone and role=send on the other. Results are logged under FsCtl; the app's own
 * "Phase:" lines (tag FastShare) show which route was used.
 */
@RunWith(AndroidJUnit4::class)
@SdkSuppress(minSdkVersion = 29)
class PhoneToPhoneControllerTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val args get() = InstrumentationRegistry.getArguments()
    private fun log(message: String) = Log.i("FsCtl", message)

    @Test
    fun receive() {
        assumeTrue(args.getString("role") == "recv")
        val controller = TransferController.shared
        controller.attach(context)
        controller.debugAutoAccept = true
        controller.setAppVisible(true)
        val name = requireNotNull(args.getString("fileName"))
        val until = System.currentTimeMillis() + (args.getString("waitSeconds")?.toLongOrNull() ?: 120L) * 1000
        var size = -1L
        while (System.currentTimeMillis() < until) {
            size = publishedSize(name)
            if (size > 0) break
            Thread.sleep(500)
        }
        log("recv: $name ${if (size > 0) "arrived, $size bytes" else "NOT received"}")
        if (size > 0) deletePublished(name)
        controller.setAppVisible(false)
    }

    @Test
    fun send() {
        assumeTrue(args.getString("role") == "send")
        val controller = TransferController.shared
        controller.attach(context)
        controller.setAppVisible(true)
        val name = requireNotNull(args.getString("fileName"))
        val sizeBytes = args.getString("sizeBytes")?.toLongOrNull() ?: (300L * 1024 * 1024)
        val file = File(context.cacheDir, name)
        java.io.RandomAccessFile(file, "rw").use { it.setLength(sizeBytes) }
        try {
            controller.debugTarget = args.getString("target")
            controller.debugAutoSend = true
            val t0 = System.nanoTime()
            controller.selectUris(listOf(Uri.fromFile(file)))
            // The app scans when its screen asks to; here the test asks, and the debug hook then taps the target.
            Thread.sleep(500)
            controller.findNearbyReceivers()
            val until = System.currentTimeMillis() + (args.getString("waitSeconds")?.toLongOrNull() ?: 120L) * 1000
            while (System.currentTimeMillis() < until) {
                val state = controller.state.value
                if (state.doneTitle != null || state.error != null) break
                Thread.sleep(250)
            }
            val state = controller.state.value
            val seconds = (System.nanoTime() - t0) / 1e9
            log("send: ${state.doneTitle ?: "NOT done"} error=${state.error} total ${"%.1f".format(java.util.Locale.US, seconds)} s " +
                "summary=${state.turboSummary} viaDirectLink=${state.viaDirectLink}")
        } finally {
            controller.debugAutoSend = false
            controller.setAppVisible(false)
            file.delete()
        }
    }

    private fun publishedSize(name: String): Long {
        context.contentResolver.query(
            MediaStore.Downloads.EXTERNAL_CONTENT_URI,
            arrayOf(MediaStore.Downloads.SIZE, MediaStore.Downloads.IS_PENDING),
            "${MediaStore.Downloads.DISPLAY_NAME}=? AND ${MediaStore.Downloads.RELATIVE_PATH}=?",
            arrayOf(name, "${Environment.DIRECTORY_DOWNLOADS}/FastShare/"), null,
        ).use { cursor ->
            if (cursor == null || !cursor.moveToFirst()) return -1
            return if (cursor.getInt(1) == 0) cursor.getLong(0) else -1
        }
    }

    private fun deletePublished(name: String) {
        context.contentResolver.delete(
            MediaStore.Downloads.EXTERNAL_CONTENT_URI,
            "${MediaStore.Downloads.DISPLAY_NAME}=? AND ${MediaStore.Downloads.RELATIVE_PATH}=?",
            arrayOf(name, "${Environment.DIRECTORY_DOWNLOADS}/FastShare/"),
        )
    }
}
