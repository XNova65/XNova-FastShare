package com.fastshare.android

import android.content.ContentUris
import android.content.Context
import android.net.Uri
import android.provider.MediaStore
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import com.fastshare.android.model.IncomingOffer
import com.fastshare.android.model.SelectedFile
import com.fastshare.android.model.TransferProgress
import com.fastshare.android.network.LanClientCallbacks
import com.fastshare.android.network.LanServerCallbacks
import com.fastshare.android.network.LanTransferClient
import com.fastshare.android.network.LanTransferServer
import com.fastshare.android.network.LanDiscoveryService
import com.fastshare.android.network.TransferTls
import java.io.File
import java.net.InetAddress
import java.util.UUID
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
@SdkSuppress(minSdkVersion = 29)
class LargeFileInteropTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val args get() = InstrumentationRegistry.getArguments()
    private val sizeBytes get() = args.getString("sizeBytes")?.toLongOrNull() ?: (2L * 1024 * 1024 * 1024 + 317)

    @Test
    fun receivesLargeWindowsTransferOverPinnedTls() {
        assumeTrue("Run through tools/interop/run-android-windows.ps1", args.getString("interopMode") == "windows-to-android")
        val fileName = "fastshare-from-windows-${UUID.randomUUID()}.bin"
        val received = CountDownLatch(1)
        val failure = AtomicReference<String?>(null)
        val transferStartedAt = AtomicLong(0)
        val useWifi = args.getString("networkMode") == "wifi"
        val callbacks = object : LanServerCallbacks {
            override fun onStatus(message: String) {
                if (message.startsWith("Received ")) {
                    val startedAt = transferStartedAt.get()
                    if (startedAt != 0L) {
                        val seconds = (System.nanoTime() - startedAt) / 1_000_000_000.0
                        val mebibytesPerSecond = sizeBytes / seconds / (1024.0 * 1024.0)
                        android.util.Log.i("FastShareInterop", "THROUGHPUT|WindowsToAndroid|$sizeBytes|${"%.3f".format(java.util.Locale.US, seconds)}|${"%.2f".format(java.util.Locale.US, mebibytesPerSecond)}")
                    }
                }
                if (message.startsWith("Received ")) received.countDown()
                if (message.startsWith("Transfer stopped:")) {
                    failure.set(message)
                    received.countDown()
                }
            }

            override fun requestApproval(offer: IncomingOffer): Boolean =
                offer.files.singleOrNull()?.let { it.name == fileName && it.size == sizeBytes } ?: false

            override fun onProgress(progress: TransferProgress) {
                transferStartedAt.compareAndSet(0, System.nanoTime())
            }
        }
        val server = LanTransferServer(context, callbacks)
        try {
            val session = if (useWifi) server.start() else server.startForInteropTest(InetAddress.getByName("0.0.0.0"))
            println("INTEROP_SESSION|${session.sessionId}|${session.certificateFingerprint}|${session.comparisonCode}|${session.address}|$fileName|$sizeBytes")
            assertTrue("Windows transfer did not complete", received.await(5, TimeUnit.MINUTES))
            failure.get()?.let { throw AssertionError(it) }
            assertEquals(sizeBytes, receivedFileSize(fileName))
            assertEquals(1, deleteReceivedFile(fileName))
        } finally {
            server.close()
        }
    }

    @Test
    fun sendsLargeAndroidTransferToWindowsOverPinnedTls() {
        assumeTrue("Run through tools/interop/run-android-windows.ps1", args.getString("interopMode") == "android-to-windows")
        val fileName = "fastshare-from-android-${UUID.randomUUID()}.bin"
        val source = File(context.cacheDir, fileName)
        java.io.RandomAccessFile(source, "rw").use { it.setLength(sizeBytes) }
        val sessionId = requireNotNull(args.getString("sessionId"))
        val fingerprint = requireNotNull(args.getString("fingerprint"))
        val expectedCode = TransferTls.pairingCode(sessionId, fingerprint)
        val statuses = mutableListOf<String>()
        val transferStartedAt = System.nanoTime()
        val useWifi = args.getString("networkMode") == "wifi"
        try {
            val peer = if (useWifi) {
                LanDiscoveryService().discover("", 8_000).singleOrNull {
                    it.sessionId == sessionId && it.certificateFingerprint == fingerprint
                } ?: throw AssertionError("Windows PC did not appear in Wi-Fi discovery")
            } else null
            LanTransferClient(context, object : LanClientCallbacks {
                override fun onStatus(message: String) { statuses += message }
                override fun onProgress(progress: TransferProgress) = Unit
                override fun confirmPairingCode(code: String): Boolean = code == expectedCode
            }).send(
                peer?.address ?: (args.getString("host") ?: "127.0.0.1"),
                peer?.port ?: (args.getString("port")?.toIntOrNull() ?: LanTransferServer.PORT),
                peer?.sessionId ?: sessionId,
                peer?.certificateFingerprint ?: fingerprint,
                "FastShare Android test",
                listOf(SelectedFile(Uri.fromFile(source), fileName, sizeBytes, "application/octet-stream")),
                listOf(UUID.randomUUID().toString().replace("-", "")),
            )
            assertTrue("Android send failed: ${statuses.joinToString(" | ")}", statuses.any { it == "Sent 1 verified file(s)" })
            val seconds = (System.nanoTime() - transferStartedAt) / 1_000_000_000.0
            val mebibytesPerSecond = sizeBytes / seconds / (1024.0 * 1024.0)
            android.util.Log.i("FastShareInterop", "THROUGHPUT|AndroidToWindows|$sizeBytes|${"%.3f".format(java.util.Locale.US, seconds)}|${"%.2f".format(java.util.Locale.US, mebibytesPerSecond)}")
        } finally {
            source.delete()
        }
    }

    private fun receivedFileSize(name: String): Long {
        val resolver = context.contentResolver
        resolver.query(
            MediaStore.Downloads.EXTERNAL_CONTENT_URI,
            arrayOf(MediaStore.Downloads._ID, MediaStore.Downloads.SIZE),
            "${MediaStore.Downloads.DISPLAY_NAME}=? AND ${MediaStore.Downloads.RELATIVE_PATH}=?",
            arrayOf(name, "${android.os.Environment.DIRECTORY_DOWNLOADS}/FastShare/"),
            null,
        ).use { cursor ->
            assertTrue("Received file was not published", cursor != null && cursor.moveToFirst())
            return cursor!!.getLong(1)
        }
    }

    private fun deleteReceivedFile(name: String): Int {
        val resolver = context.contentResolver
        resolver.query(
            MediaStore.Downloads.EXTERNAL_CONTENT_URI,
            arrayOf(MediaStore.Downloads._ID),
            "${MediaStore.Downloads.DISPLAY_NAME}=? AND ${MediaStore.Downloads.RELATIVE_PATH}=?",
            arrayOf(name, "${android.os.Environment.DIRECTORY_DOWNLOADS}/FastShare/"),
            null,
        ).use { cursor ->
            if (cursor == null || !cursor.moveToFirst()) return 0
            return resolver.delete(ContentUris.withAppendedId(MediaStore.Downloads.EXTERNAL_CONTENT_URI, cursor.getLong(0)), null, null)
        }
    }
}
