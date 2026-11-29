package com.fastshare.android

import android.content.Context
import android.os.Environment
import android.provider.MediaStore
import android.util.Log
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import com.fastshare.android.network.PcFolderClient
import com.fastshare.android.network.TrustedDeviceStore
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Pull from PC end to end, from adb with no screen: browse the PC's shared folder, pull a file, wait for it to land. */
@RunWith(AndroidJUnit4::class)
@SdkSuppress(minSdkVersion = 29)
class PullFromPcTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val args get() = InstrumentationRegistry.getArguments()
    private fun log(message: String) = Log.i("FsPull", message)

    @Test
    fun browseAndPull() {
        assumeTrue(args.getString("role") == "pull")
        val controller = TransferController.shared
        controller.attach(context)
        controller.debugAutoAccept = true
        controller.setAppVisible(true) // starts the receiver, like the app being open
        val pc = TrustedDeviceStore.get(context).all.firstOrNull { args.getString("pcName")?.let { n -> it.name.contains(n, ignoreCase = true) } ?: true }
            ?: throw AssertionError("no paired PC")
        val address = args.getString("address") ?: requireNotNull(pc.address) { "PC address unknown" }
        log("pc=${pc.name} at $address:${pc.port}")

        val top = PcFolderClient.browse(address, pc.port, pc.fingerprint, "")
        log("top: ${top.entries.map { it.name }}")
        val share = top.entries.first { it.isFolder }.name
        val inside = PcFolderClient.browse(address, pc.port, pc.fingerprint, share)
        log("inside $share: ${inside.entries.map { (if (it.isFolder) "[" else "") + it.name + (if (it.isFolder) "]" else " ${it.size}B") }}")
        val sub = PcFolderClient.browse(address, pc.port, pc.fingerprint, "$share/Reports")
        log("Reports: ${sub.entries.map { it.name }}")

        // Things that must be refused.
        for (bad in listOf("../x", "$share/../..", "C:/Windows")) {
            val refused = runCatching { PcFolderClient.browse(address, pc.port, pc.fingerprint, bad) }.exceptionOrNull()
            log("refused '$bad': ${refused != null} (${refused?.message})")
        }

        val file = args.getString("file") ?: "pulltest_4mb.bin"
        val t0 = System.nanoTime()
        val accepted = PcFolderClient.pull(address, pc.port, pc.fingerprint, "$share/$file")
        log("pull accepted: ${accepted.fileCount} file(s), ${accepted.totalBytes} bytes")
        val until = System.currentTimeMillis() + 60_000
        var size = -1L
        while (System.currentTimeMillis() < until) {
            size = publishedSize(file)
            if (size > 0) break
            Thread.sleep(300)
        }
        log("landed: size=$size after ${"%.1f".format(java.util.Locale.US, (System.nanoTime() - t0) / 1e9)} s")
        controller.setAppVisible(false)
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
}
