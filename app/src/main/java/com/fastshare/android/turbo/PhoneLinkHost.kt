package com.fastshare.android.turbo

import android.annotation.SuppressLint
import android.content.Context
import android.net.wifi.p2p.WifiP2pConfig
import android.net.wifi.p2p.WifiP2pGroup
import android.net.wifi.p2p.WifiP2pManager
import android.os.Build
import android.os.Looper
import androidx.annotation.RequiresApi
import com.fastshare.android.AppLog
import java.net.Inet4Address
import java.net.InetAddress
import java.net.NetworkInterface
import java.security.SecureRandom
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Phone to phone: the receiving phone opens a private Wi-Fi Direct group (5 GHz when it can) with a one-time
 * name and password, and the sending phone joins it with [P2pJoin]. Files then go phone to phone without the
 * router, while both phones stay on their normal Wi-Fi. No prompt on either phone: the app supplies the password.
 */
@RequiresApi(Build.VERSION_CODES.Q)
class PhoneLinkHost private constructor(
    private val manager: WifiP2pManager,
    private val channel: WifiP2pManager.Channel,
    val ssid: String,
    val passphrase: String,
    val localAddress: InetAddress,
    /** The group's channel, so the other phone can join straight away instead of scanning for it. */
    val frequency: Int,
) : AutoCloseable {
    private val open = AtomicBoolean(true)

    /**
     * The group's state. [GroupState.UNKNOWN] means Android didn't answer in time: it answers on the main thread, which
     * can be busy for a few seconds (a screen waking), so that must never be read as the group being gone.
     */
    @SuppressLint("MissingPermission")
    fun groupState(): GroupState {
        if (!open.get()) return GroupState.GONE
        val answered = CountDownLatch(1)
        var found = false
        val asked = runCatching {
            manager.requestGroupInfo(channel) { g -> found = g != null; answered.countDown() }
        }.isSuccess
        if (!asked || !answered.await(2, TimeUnit.SECONDS)) return GroupState.UNKNOWN
        return if (found) GroupState.UP else GroupState.GONE
    }

    override fun close() {
        if (!open.compareAndSet(true, false)) return
        runCatching { manager.removeGroup(channel, null) }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) runCatching { channel.close() }
        AppLog.i("Phase: phone link closed")
    }

    companion object {
        private val random = SecureRandom()
        private const val LETTERS = "abcdefghijkmnpqrstuvwxyzABCDEFGHJKLMNPQRSTUVWXYZ23456789"
        private fun token(length: Int) = (1..length).map { LETTERS[random.nextInt(LETTERS.length)] }.joinToString("")

        /** Opens the group and returns it once this phone has its address on it, or null if it can't. */
        @SuppressLint("MissingPermission")
        fun open(context: Context, timeoutMillis: Long = 10_000, peerMhz: Int? = null): PhoneLinkHost? {
            val app = context.applicationContext
            val manager = app.getSystemService(WifiP2pManager::class.java) ?: return null
            val channel = manager.initialize(app, Looper.getMainLooper(), null) ?: return null
            // A group left over from before would make createGroup fail.
            if (group(manager, channel) != null) {
                runCatching { manager.removeGroup(channel, null) }
                val until = System.currentTimeMillis() + 2_000
                while (group(manager, channel) != null && System.currentTimeMillis() < until) Thread.sleep(100)
            }
            // Android requires the name to start with "DIRECT-" and two more characters.
            val ssid = "DIRECT-FS-" + token(6)
            val passphrase = token(16)
            // Best on 5 GHz: the same channel as the router, so the radio doesn't hop between two channels. A phone on
            // 2.4 GHz tries 5 GHz first (see LinkChannels).
            val routerMhz = runCatching {
                @Suppress("DEPRECATION") app.getSystemService(android.net.wifi.WifiManager::class.java)?.connectionInfo?.frequency
            }.getOrNull()
            for (choice in LinkChannels.toTry(routerMhz, peerMhz)) {
                val band = choice.toString()
                val choose: (WifiP2pConfig.Builder) -> WifiP2pConfig.Builder = { b ->
                    when (choice) {
                        is LinkChannel.Frequency -> b.setGroupOperatingFrequency(choice.mhz)
                        LinkChannel.Band5GHz -> b.setGroupOperatingBand(WifiP2pConfig.GROUP_OWNER_BAND_5GHZ)
                        LinkChannel.Auto -> b.setGroupOperatingBand(WifiP2pConfig.GROUP_OWNER_BAND_AUTO)
                    }
                }
                val started = CountDownLatch(1)
                var ok = false
                val config = choose(WifiP2pConfig.Builder().setNetworkName(ssid).setPassphrase(passphrase)).enablePersistentMode(false).build()
                manager.createGroup(channel, config, object : WifiP2pManager.ActionListener {
                    override fun onSuccess() { ok = true; started.countDown() }
                    override fun onFailure(reason: Int) { AppLog.i("Phase: phone link group failed (band $band, reason $reason)"); started.countDown() }
                })
                started.await(5, TimeUnit.SECONDS)
                if (!ok) continue
                val deadline = System.currentTimeMillis() + timeoutMillis
                while (System.currentTimeMillis() < deadline) {
                    val g = group(manager, channel)
                    if (g != null && g.isGroupOwner) {
                        val local = runCatching {
                            NetworkInterface.getByName(g.`interface`)?.inetAddresses?.toList()?.firstOrNull { it is Inet4Address && !it.isLoopbackAddress }
                        }.getOrNull()
                        if (local != null) {
                            // Some phones create the group but ignore the name and password that were asked for. The other phone
                            // has to join with what the group really uses, so read it back instead of trusting the request.
                            val realSsid = g.networkName?.takeIf { it.startsWith("DIRECT-") } ?: ssid
                            val realPassphrase = g.passphrase?.takeIf { it.length in 8..63 } ?: passphrase
                            if (realSsid != ssid || realPassphrase != passphrase) {
                                AppLog.i("Phase: this phone changed the link's name or password: using what it really uses")
                            }
                            AppLog.i("Phase: phone link group up on ${g.frequency} MHz")
                            return PhoneLinkHost(manager, channel, realSsid, realPassphrase, local, g.frequency)
                        }
                    }
                    Thread.sleep(150)
                }
                runCatching { manager.removeGroup(channel, null) }
            }
            // Some phones (seen on a Redmi, Android 12) refuse any group that asks for its own name and password, in
            // milliseconds, on every channel. A plain group, with the name and password Android picks, usually works there:
            // ask for that, then read the credentials back for the other phone to join with.
            plainGroup(manager, channel, timeoutMillis)?.let { return it }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) runCatching { channel.close() }
            return null
        }

        @SuppressLint("MissingPermission")
        private fun plainGroup(manager: WifiP2pManager, channel: WifiP2pManager.Channel, timeoutMillis: Long): PhoneLinkHost? {
            val started = CountDownLatch(1)
            var ok = false
            manager.createGroup(channel, object : WifiP2pManager.ActionListener {
                override fun onSuccess() { ok = true; started.countDown() }
                override fun onFailure(reason: Int) { AppLog.i("Phase: plain phone link group failed (reason $reason)"); started.countDown() }
            })
            started.await(5, TimeUnit.SECONDS)
            if (!ok) return null
            val deadline = System.currentTimeMillis() + timeoutMillis
            while (System.currentTimeMillis() < deadline) {
                val g = group(manager, channel)
                val password = g?.passphrase
                if (g != null && g.isGroupOwner && !g.networkName.isNullOrEmpty() && !password.isNullOrEmpty()) {
                    val local = runCatching {
                        NetworkInterface.getByName(g.`interface`)?.inetAddresses?.toList()?.firstOrNull { it is Inet4Address && !it.isLoopbackAddress }
                    }.getOrNull()
                    if (local != null) {
                        AppLog.i("Phase: plain phone link group up on ${g.frequency} MHz as ${g.networkName}")
                        return PhoneLinkHost(manager, channel, g.networkName, password, local, g.frequency)
                    }
                }
                Thread.sleep(150)
            }
            runCatching { manager.removeGroup(channel, null) }
            return null
        }

        @SuppressLint("MissingPermission")
        private fun group(manager: WifiP2pManager, channel: WifiP2pManager.Channel): WifiP2pGroup? {
            val done = CountDownLatch(1)
            var result: WifiP2pGroup? = null
            manager.requestGroupInfo(channel) { g -> result = g; done.countDown() }
            done.await(2, TimeUnit.SECONDS)
            return result
        }
    }
}
