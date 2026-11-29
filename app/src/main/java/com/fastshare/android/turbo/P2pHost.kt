package com.fastshare.android.turbo

import android.annotation.SuppressLint
import android.content.Context
import android.net.wifi.p2p.WifiP2pGroup
import android.net.wifi.p2p.WifiP2pManager
import android.os.Build
import android.os.Looper
import androidx.annotation.RequiresApi
import com.fastshare.android.AppLog
import java.io.IOException
import java.net.Inet4Address
import java.net.InetAddress
import java.net.NetworkInterface
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Makes this phone reachable over Wi-Fi Direct so the PC can connect straight to it, while the
 * phone stays on its normal Wi-Fi. Files then skip the router: about five times faster, and the
 * internet keeps working. The first link shows Android's PIN once; later links connect on their own.
 */
@RequiresApi(Build.VERSION_CODES.Q)
class P2pHost private constructor(
    private val manager: WifiP2pManager,
    private val channel: WifiP2pManager.Channel,
) : AutoCloseable {
    private val open = AtomicBoolean(true)
    private val linked = AtomicBoolean(false)

    /** This phone's Wi-Fi Direct name and address, which the PC looks for. */
    var name: String? = null
        private set
    var address: String? = null
        private set

    @SuppressLint("MissingPermission")
    private fun readIdentity() {
        val done = CountDownLatch(1)
        manager.requestDeviceInfo(channel) { device ->
            name = device?.deviceName
            address = device?.deviceAddress
            done.countDown()
        }
        done.await(3, TimeUnit.SECONDS)
    }

    /**
     * Stays visible to the PC. A search lasts about two minutes; it's renewed only once it has
     * really stopped and no link is forming, because restarting it mid-connection breaks the link.
     */
    @SuppressLint("MissingPermission")
    private fun keepVisible() {
        runCatching { manager.discoverPeers(channel, null) }
        // Answer only once Android is really searching, so the PC's first connect attempt finds it.
        val deadline = System.currentTimeMillis() + 2_500
        while (!searchingNow() && System.currentTimeMillis() < deadline) Thread.sleep(100)
        var started = System.currentTimeMillis()
        Thread({
            while (open.get()) {
                repeat(5) { if (open.get()) Thread.sleep(400) }
                // Android pauses the search the moment a PC's invitation arrives, while the link forms.
                // Restarting it then breaks the link, so it's renewed only after the search could have
                // timed out by itself (about two minutes), never just because it briefly stopped.
                if (System.currentTimeMillis() - started < 100_000) continue
                if (!open.get() || linked.get() || group() != null || searching()) continue
                runCatching { manager.discoverPeers(channel, null) }
                started = System.currentTimeMillis()
            }
        }, "FastShare-P2pVisible").apply { isDaemon = true }.start()
    }

    /**
     * A link left over from before (FastShare was closed by Android while holding one) would make the PC's
     * new connection fail; the phone ends it first so the PC finds a clean phone.
     */
    @SuppressLint("MissingPermission")
    private fun clearLeftover() {
        if (group() == null) return
        AppLog.i("Phase: ending a leftover Wi-Fi Direct link")
        runCatching { manager.removeGroup(channel, null) }
        val deadline = System.currentTimeMillis() + 2_000
        while (group() != null && System.currentTimeMillis() < deadline) Thread.sleep(100)
    }

    private fun searchingNow(): Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && searching()

    /** Whether Android is still searching (and so still visible to the PC). */
    private fun searching(): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return true
        val done = CountDownLatch(1)
        var active = true
        manager.requestDiscoveryState(channel) { state ->
            active = state == WifiP2pManager.WIFI_P2P_DISCOVERY_STARTED
            done.countDown()
        }
        done.await(1, TimeUnit.SECONDS)
        return active
    }

    @SuppressLint("MissingPermission")
    private fun group(): WifiP2pGroup? {
        val done = CountDownLatch(1)
        var result: WifiP2pGroup? = null
        manager.requestGroupInfo(channel) { group ->
            result = group
            done.countDown()
        }
        done.await(2, TimeUnit.SECONDS)
        return result
    }

    /** This phone's address on the link once the PC has connected. */
    fun awaitLink(timeoutMillis: Long, cancelled: AtomicBoolean?): InetAddress {
        val deadline = System.currentTimeMillis() + timeoutMillis
        while (System.currentTimeMillis() < deadline) {
            if (cancelled?.get() == true || !open.get()) throw JoinCancelled()
            val group = group()
            if (group != null && (group.isGroupOwner || group.owner != null)) {
                val local = runCatching {
                    NetworkInterface.getByName(group.`interface`)?.inetAddresses?.toList()
                        ?.firstOrNull { it is Inet4Address && !it.isLoopbackAddress }
                }.getOrNull()
                if (local != null) {
                    // Linked: stop searching, since a search hops channels and slows the transfer.
                    linked.set(true)
                    runCatching { manager.stopPeerDiscovery(channel, null) }
                    return local
                }
            }
            Thread.sleep(300)
        }
        throw IOException("The PC didn't connect over Wi-Fi Direct")
    }

    /** Whether the PC is still linked; false once it has left (or this host was closed). */
    fun stillLinked(): Boolean = open.get() && group() != null

    /** The link as a [TurboConnection]; closing it ends the Wi-Fi Direct link. */
    fun connection(timeoutMillis: Long, cancelled: AtomicBoolean?, pcAddress: InetAddress? = null): TurboConnection {
        val local = awaitLink(timeoutMillis, cancelled)
        return TurboConnection(null, local, "Wi-Fi Direct", ::close, pcAddress)
    }

    override fun close() {
        if (!open.compareAndSet(true, false)) return
        runCatching { manager.stopPeerDiscovery(channel, null) }
        runCatching { manager.removeGroup(channel, null) }
        runCatching { channel.close() }
    }

    companion object {
        /** Marks Turbo details that mean "Wi-Fi Direct": there's no network to join. */
        const val MARKER = "wifi-direct"

        fun isMarker(offer: TurboOffer) = offer.ssid == MARKER

        /** Starts being visible over Wi-Fi Direct, or returns null if this phone can't. */
        fun open(context: Context): P2pHost? = runCatching {
            val app = context.applicationContext
            val manager = app.getSystemService(WifiP2pManager::class.java) ?: return null
            val channel = manager.initialize(app, Looper.getMainLooper(), null) ?: return null
            P2pHost(manager, channel).also { host ->
                host.readIdentity()
                if (host.name == null && host.address == null) {
                    host.close()
                    return null
                }
                host.clearLeftover()
                host.keepVisible()
            }
        }.onFailure { AppLog.w("Wi-Fi Direct unavailable", it) }.getOrNull()
    }
}
