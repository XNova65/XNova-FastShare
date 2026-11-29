package com.fastshare.android.turbo

import android.content.Context
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.wifi.WifiManager
import android.net.wifi.WifiNetworkSpecifier
import android.os.Build
import androidx.annotation.RequiresApi
import java.io.IOException
import java.net.Inet4Address
import java.net.InetAddress
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** Joined direct link to the PC. Release it after the transfer so the phone returns to normal Wi-Fi. */
class TurboConnection internal constructor(
    /** Set when joined as an ordinary Wi-Fi network; null for Wi-Fi Direct, whose subnet routes on its own. */
    val network: Network?,
    val localAddress: InetAddress,
    val linkDescription: String,
    private val release: () -> Unit,
    /** The PC's address on the link, from the link's own settings. */
    val gateway: InetAddress? = null,
) : AutoCloseable {
    override fun close() = release()
}

/**
 * Joins the PC-hosted Turbo Wi-Fi with a local-only [WifiNetworkSpecifier] request.
 * Android shows one system "connect to device" approval. Sockets must be created through
 * [TurboConnection.network] so traffic uses the direct link while internet stays on the
 * phone's normal network.
 */
/** The join was withdrawn because the files are already coming over Wi-Fi. */
class JoinCancelled : IOException("The files are coming over Wi-Fi instead")

object TurboLink {
    fun isSupported(): Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q

    @RequiresApi(Build.VERSION_CODES.Q)
    fun join(context: Context, offer: TurboOffer, timeoutMillis: Long = 45_000,
             cancelled: java.util.concurrent.atomic.AtomicBoolean? = null): TurboConnection {
        // No prompt: join as a Wi-Fi Direct client with the credentials both devices know.
        // Prompt-free Wi-Fi Direct join is off for now: Windows' network isn't accepted as a Wi-Fi Direct group yet.
        // P2pJoin.join(context, offer.ssid, offer.passphrase, minOf(timeoutMillis, 25_000), cancelled)?.let { return it }
        if (cancelled?.get() == true) throw JoinCancelled()
        val connectivity = context.getSystemService(ConnectivityManager::class.java)
        val specifier = WifiNetworkSpecifier.Builder()
            .setSsid(offer.ssid)
            .setWpa2Passphrase(offer.passphrase)
            .build()
        val request = NetworkRequest.Builder()
            .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
            .removeCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .setNetworkSpecifier(specifier)
            .build()

        val ready = CountDownLatch(1)
        var joined: Network? = null
        var failure: String? = null
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                joined = network
                ready.countDown()
            }

            override fun onUnavailable() {
                failure = "The phone could not join the PC's Turbo link. Make sure the code is on screen and try again."
                ready.countDown()
            }
        }
        connectivity.requestNetwork(request, callback)
        val released = java.util.concurrent.atomic.AtomicBoolean(false)
        val release = {
            if (released.compareAndSet(false, true)) runCatching { connectivity.unregisterNetworkCallback(callback) }
            Unit
        }
        try {
            val deadline = System.currentTimeMillis() + timeoutMillis
            while (!ready.await(300, TimeUnit.MILLISECONDS)) {
                // The PC gave up waiting and is already sending over Wi-Fi: withdraw the request so no prompt lingers.
                if (cancelled?.get() == true) throw JoinCancelled()
                if (System.currentTimeMillis() > deadline) throw IOException("Timed out joining the Turbo link")
            }
            failure?.let { throw IOException(it) }
            val network = requireNotNull(joined)
            val address = waitForIpv4(connectivity, network)
            return TurboConnection(network, address, describe(context), release, gatewayOf(connectivity, network))
        } catch (error: Throwable) {
            release()
            throw error
        }
    }

    private fun waitForIpv4(connectivity: ConnectivityManager, network: Network): InetAddress {
        repeat(40) {
            val address = connectivity.getLinkProperties(network)?.let(::ipv4)
            if (address != null) return address
            Thread.sleep(250)
        }
        throw IOException("The Turbo link did not provide an address")
    }

    private fun gatewayOf(connectivity: ConnectivityManager, network: Network): InetAddress? {
        val properties = connectivity.getLinkProperties(network) ?: return null
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            properties.dhcpServerAddress?.takeIf { it is Inet4Address && !it.isAnyLocalAddress }?.let { return it }
        }
        return properties.routes.mapNotNull { it.gateway }.firstOrNull { it is Inet4Address && !it.isAnyLocalAddress }
    }

    private fun ipv4(properties: LinkProperties): InetAddress? = properties.linkAddresses
        .map { it.address }
        .firstOrNull { it is Inet4Address && !it.isLoopbackAddress && !it.isLinkLocalAddress }

    @Suppress("DEPRECATION")
    private fun describe(context: Context): String = runCatching {
        // With a secondary STA connection connectionInfo may describe the primary link; it's informational only.
        val info = context.applicationContext.getSystemService(WifiManager::class.java).connectionInfo
        val band = if (info.frequency >= 5_925) "6 GHz" else if (info.frequency >= 4_900) "5 GHz" else "2.4 GHz"
        "$band · ${info.linkSpeed} Mbps"
    }.getOrDefault("Direct link")
}
