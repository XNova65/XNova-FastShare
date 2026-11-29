package com.fastshare.android

import android.content.Context
import android.net.Uri
import android.util.Log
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
import com.fastshare.android.network.SendOutcome
import com.fastshare.android.turbo.P2pJoin
import com.fastshare.android.turbo.PhoneLinkHost
import java.io.File
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Phone-to-phone over a Wi-Fi Direct group, driven from adb with no screen and no activity. Run `host` on the
 * receiving phone and `join` on the sending phone (see the instrumentation arguments below). Results are logged
 * under the tag FsBgTest.
 */
@RunWith(AndroidJUnit4::class)
@SdkSuppress(minSdkVersion = 29)
class PhoneLinkBackgroundTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val args get() = InstrumentationRegistry.getArguments()
    private fun log(message: String) = Log.i("FsBgTest", message)

    /** Receiving phone: opens the group, prints how to join it, and waits for one transfer. */
    @Test
    fun host() {
        assumeTrue(args.getString("role") == "host")
        val received = CountDownLatch(1)
        val startedAt = AtomicLong(0)
        val callbacks = object : LanServerCallbacks {
            override fun onStatus(message: String) {
                log("server: $message")
                if (message.startsWith("Received ")) received.countDown()
            }
            override fun requestApproval(offer: IncomingOffer): Boolean = true
            override fun onProgress(progress: TransferProgress) { startedAt.compareAndSet(0, System.nanoTime()) }
        }
        val t0 = System.nanoTime()
        val group = PhoneLinkHost.open(context)
        log("host: group ${if (group != null) "up" else "FAILED"} in ${(System.nanoTime() - t0) / 1_000_000} ms")
        if (group == null) throw AssertionError("could not open the group")
        val server = LanTransferServer(context, callbacks)
        try {
            val session = server.startTurbo(group.localAddress)
            log("HOSTINFO|${group.ssid}|${group.passphrase}|${group.frequency}|${group.localAddress.hostAddress}|${session.port}|${session.sessionId}|${session.certificateFingerprint}")
            val done = received.await(args.getString("waitSeconds")?.toLongOrNull() ?: 90L, TimeUnit.SECONDS)
            log("host: transfer ${if (done) "received" else "NOT received"}")
            assertTrue("nothing arrived", done)
        } finally {
            server.close()
            group.close()
        }
    }

    /** Sending phone: joins the group named by the arguments (with a time limit) and sends a file over it. */
    @Test
    fun join() {
        assumeTrue(args.getString("role") == "join")
        val ssid = requireNotNull(args.getString("ssid"))
        val pass = requireNotNull(args.getString("pass"))
        val freq = args.getString("freq")?.toIntOrNull()
        val port = requireNotNull(args.getString("port")).toInt()
        val sessionId = requireNotNull(args.getString("sessionId"))
        val fingerprint = requireNotNull(args.getString("fingerprint"))
        val timeoutMs = args.getString("joinTimeoutMs")?.toLongOrNull() ?: 5_000L
        val sizeBytes = args.getString("sizeBytes")?.toLongOrNull() ?: (100L * 1024 * 1024)

        val t0 = System.nanoTime()
        val connection = P2pJoin.join(context, ssid, pass, timeoutMs, null, freq)
        val joinMs = (System.nanoTime() - t0) / 1_000_000
        log("join: ${if (connection != null) "JOINED" else "FAILED"} in $joinMs ms (limit $timeoutMs ms)")
        if (connection == null) return

        val name = "fastshare-bgtest-${UUID.randomUUID()}.bin"
        val source = File(context.cacheDir, name)
        java.io.RandomAccessFile(source, "rw").use { it.setLength(sizeBytes) }
        try {
            connection.use {
                val statuses = mutableListOf<String>()
                val host = connection.gateway?.hostAddress ?: args.getString("host")!!
                val t1 = System.nanoTime()
                val outcome = LanTransferClient(context, object : LanClientCallbacks {
                    override fun onStatus(message: String) { statuses += message }
                    override fun onProgress(progress: TransferProgress) = Unit
                    override fun confirmPairingCode(code: String): Boolean = true
                }).send(host, port, sessionId, fingerprint, "FastShare bg test",
                    listOf(SelectedFile(Uri.fromFile(source), name, sizeBytes, "application/octet-stream")),
                    listOf(UUID.randomUUID().toString().replace("-", "")), null, "test phone")
                val seconds = (System.nanoTime() - t1) / 1e9
                log("join: send $outcome in ${"%.2f".format(java.util.Locale.US, seconds)} s = " +
                    "${"%.1f".format(java.util.Locale.US, sizeBytes / seconds / 1e6)} MB/s; $statuses")
                assertTrue("send did not finish: $outcome $statuses", outcome == SendOutcome.SENT)
            }
        } finally {
            source.delete()
        }
    }
}
