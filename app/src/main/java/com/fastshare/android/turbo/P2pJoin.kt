package com.fastshare.android.turbo

import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.wifi.p2p.WifiP2pConfig
import android.net.wifi.p2p.WifiP2pInfo
import android.net.wifi.p2p.WifiP2pManager
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.core.content.ContextCompat
import java.net.Inet4Address
import java.net.InetAddress
import java.net.NetworkInterface
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Joins the PC's Wi-Fi Direct network as a Wi-Fi Direct client, using the name and password both
 * devices already know. Android allows this without any "Connect to device?" prompt, because the
 * app supplies the credentials itself. It runs beside the phone's normal Wi-Fi, which stays connected.
 */
@RequiresApi(Build.VERSION_CODES.Q)
object P2pJoin {
    /**
     * How long to wait for a join. Don't shorten it: Android cannot be relied on to cancel a pending join (cancelConnect() was seen
     * to fail), so a join given up on can still complete later and break the fallback started in its place. Seen on a Redmi: its
     * search found the group about 4 s after asking, 1.2 s after a 3 s limit had given up. A join that works returns at once.
     */
    const val JOIN_MILLIS = 8_000L

    /** The same for a phone invited to join the sender's group. [PhoneInviteClient] waits longer than this for its answer. */
    const val INVITED_JOIN_MILLIS = 7_000L

    /** Returns the link, or null if Wi-Fi Direct couldn't join, so the caller can fall back. */
    @SuppressLint("MissingPermission")
    fun join(context: Context, ssid: String, passphrase: String, timeoutMillis: Long, cancelled: AtomicBoolean?, frequency: Int? = null,
             stuck: StuckSearch? = null, notBeforeMillis: Long = 0): TurboConnection? {
        if (!ssid.startsWith("DIRECT-")) return null
        val manager = context.getSystemService(WifiP2pManager::class.java) ?: return null
        val channel = manager.initialize(context, context.mainLooper, null) ?: return null
        val formed = CountDownLatch(1)
        var info: WifiP2pInfo? = null
        var failed = false
        // While this phone resets its own Wi-Fi Direct, any group that comes and goes belongs to the reset, not to the join.
        val resetting = AtomicBoolean(false)
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                if (intent.action != WifiP2pManager.WIFI_P2P_CONNECTION_CHANGED_ACTION || resetting.get()) return
                manager.requestConnectionInfo(channel) { current ->
                    if (!resetting.get() && current != null && current.groupFormed && !current.isGroupOwner && current.groupOwnerAddress != null) {
                        info = current
                        formed.countDown()
                    }
                }
            }
        }
        ContextCompat.registerReceiver(context, receiver, IntentFilter(WifiP2pManager.WIFI_P2P_CONNECTION_CHANGED_ACTION),
            ContextCompat.RECEIVER_NOT_EXPORTED)
        val released = AtomicBoolean(false)
        val release = {
            if (released.compareAndSet(false, true)) {
                // A refused or unfinished request must not stay pending: it blocks this phone from hosting a group.
                runCatching { manager.cancelConnect(channel, null) }
                runCatching { manager.removeGroup(channel, null) }
                runCatching { context.unregisterReceiver(receiver) }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) runCatching { channel.close() }
            }
            Unit
        }
        return try {
            // Searching every channel is slow and often misses; look straight on the PC's channel when it's known.
            val builder = WifiP2pConfig.Builder()
                .setNetworkName(ssid)
                .setPassphrase(passphrase)
                .enablePersistentMode(false)
            (frequency?.takeIf { it > 0 } ?: frequencyOf(context, ssid))?.let { builder.setGroupOperatingFrequency(it) }
            val config = builder.build()
            // Wi-Fi Direct may still be switching on (Android sets it up on first use): wait until it's ready.
            awaitEnabled(manager, channel, 4_000)
            // A group or request left over from a transfer a moment ago can leave a phone silent for many seconds (seen on a
            // Redmi that failed right after another transfer and joined in 1.4 s on a clean start). Start from nothing.
            clearLeftovers(manager, channel)
            if (stuck?.resetFirst == true) resetSearch(manager, channel)
            var attempts = 0
            fun tryConnect() {
                attempts++
                manager.connect(channel, config, object : WifiP2pManager.ActionListener {
                    override fun onSuccess() {}
                    override fun onFailure(reason: Int) {
                        com.fastshare.android.AppLog.i("Phase: Wi-Fi Direct join refused (reason $reason, try $attempts)")
                        // Busy (another request finishing) or not ready yet: one more try a moment later.
                        if (attempts < 3 && (reason == WifiP2pManager.BUSY || reason == WifiP2pManager.ERROR)) {
                            android.os.Handler(context.mainLooper).postDelayed({ tryConnect() }, 700)
                        } else {
                            failed = true
                            formed.countDown()
                        }
                    }
                })
            }
            // A group that has only just come up may not be visible yet. Getting ready above counts toward that wait.
            Thread.sleep(JoinTiming.stillToWait(notBeforeMillis, android.os.SystemClock.elapsedRealtime()))
            tryConnect()
            val startedAt = System.currentTimeMillis()
            var deadline = startedAt + timeoutMillis
            var askedAgain = false
            while (!formed.await(300, TimeUnit.MILLISECONDS)) {
                if (cancelled?.get() == true) throw JoinCancelled()
                val now = System.currentTimeMillis()
                // Nothing at all after a while (not even a refusal): the search is stuck, and asking again alone only renews the
                // same stuck search. Reset it (when joining a phone), then ask again, once.
                if (!askedAgain && !failed && info == null && now - startedAt > (stuck?.retryAfterMillis ?: (timeoutMillis / 2))) {
                    askedAgain = true
                    com.fastshare.android.AppLog.i("Phase: Wi-Fi Direct join is slow: asking again")
                    runCatching { manager.cancelConnect(channel, null) }
                    if (stuck != null) {
                        stuck.onStall()
                        val resetStartedAt = System.currentTimeMillis()
                        resetting.set(true)
                        try { resetSearch(manager, channel) } finally { resetting.set(false) }
                        deadline += System.currentTimeMillis() - resetStartedAt
                        tryConnect()
                    } else {
                        android.os.Handler(context.mainLooper).postDelayed({ if (info == null && !failed) tryConnect() }, 400)
                    }
                }
                if (now > deadline) break
            }
            val joined = info
            if (failed || joined == null) {
                release()
                return null
            }
            val local = waitForLocalAddress(joined.groupOwnerAddress) ?: run {
                release()
                return null
            }
            TurboConnection(null, local, "Wi-Fi Direct", release, joined.groupOwnerAddress)
        } catch (error: Throwable) {
            release()
            throw error
        }
    }

    /**
     * Ends any group this phone is still in and any join request still pending, then waits until Android really has no group
     * left. This matters: Android's Wi-Fi Direct service treats connect() as "invite someone into my group" while this phone
     * still owns one, and answers BUSY while a group is being torn down (AOSP WifiP2pServiceImpl: GroupCreatedState and
     * OngoingGroupRemovalState). A join sent a moment after our own group closed therefore fails.
     */
    @SuppressLint("MissingPermission")
    fun clearLeftovers(manager: WifiP2pManager, channel: WifiP2pManager.Channel, alsoRemove: Boolean = true) {
        runCatching { manager.cancelConnect(channel, null) }
        runCatching { manager.stopPeerDiscovery(channel, null) }
        fun inGroup(): Boolean {
            val seen = CountDownLatch(2)
            var group = false
            runCatching { manager.requestGroupInfo(channel) { g -> if (g != null) group = true; seen.countDown() } }.onFailure { seen.countDown() }
            runCatching { manager.requestConnectionInfo(channel) { c -> if (c != null && c.groupFormed) group = true; seen.countDown() } }.onFailure { seen.countDown() }
            seen.await(1, TimeUnit.SECONDS)
            return group
        }
        val present = inGroup()
        if (present && alsoRemove) {
            com.fastshare.android.AppLog.i("Phase: ending a leftover Wi-Fi Direct group before joining")
            val removed = CountDownLatch(1)
            runCatching {
                manager.removeGroup(channel, object : WifiP2pManager.ActionListener {
                    override fun onSuccess() { removed.countDown() }
                    override fun onFailure(reason: Int) { removed.countDown() }
                })
            }.onFailure { removed.countDown() }
            removed.await(1500, TimeUnit.MILLISECONDS)
        }
        JoinTiming.waitAfterClearing(present, ::inGroup, System::currentTimeMillis, Thread::sleep)
    }

    /**
     * Opens a plain group and closes it at once, before a phone joins another phone's group. Without this the search for that
     * group can get stuck and never find it, although it is there. Seen on a Redmi (Android 12): after one successful join the
     * next failed every time, with "No matched BSS exists, try to find it by scan" and nothing more; each time it then found the
     * group about half a second after the Redmi opened a group of its own. Failing to open one here is harmless: join anyway.
     */
    @SuppressLint("MissingPermission")
    private fun resetSearch(manager: WifiP2pManager, channel: WifiP2pManager.Channel) {
        val startedAt = System.currentTimeMillis()
        val answered = CountDownLatch(1)
        var opened = false
        runCatching {
            manager.createGroup(channel, object : WifiP2pManager.ActionListener {
                override fun onSuccess() { opened = true; answered.countDown() }
                override fun onFailure(reason: Int) { com.fastshare.android.AppLog.i("Phase: Wi-Fi Direct reset not possible (reason $reason)"); answered.countDown() }
            })
        }.onFailure { answered.countDown() }
        answered.await(2, TimeUnit.SECONDS)
        if (!opened) return
        // The group has to really be up before closing it does anything.
        val until = System.currentTimeMillis() + 2_000
        while (System.currentTimeMillis() < until) {
            val asked = CountDownLatch(1)
            var up = false
            manager.requestGroupInfo(channel) { group -> up = group != null; asked.countDown() }
            asked.await(500, TimeUnit.MILLISECONDS)
            if (up) break
            Thread.sleep(50)
        }
        clearLeftovers(manager, channel)
        com.fastshare.android.AppLog.i("Phase: Wi-Fi Direct reset before joining took ${System.currentTimeMillis() - startedAt} ms")
    }

    /** Waits (briefly) until Wi-Fi Direct reports it's switched on. */
    @SuppressLint("MissingPermission")
    private fun awaitEnabled(manager: WifiP2pManager, channel: WifiP2pManager.Channel, timeoutMillis: Long) {
        val deadline = System.currentTimeMillis() + timeoutMillis
        while (System.currentTimeMillis() < deadline) {
            val done = CountDownLatch(1)
            var enabled = false
            manager.requestP2pState(channel) { state -> enabled = state == WifiP2pManager.WIFI_P2P_STATE_ENABLED; done.countDown() }
            done.await(1, TimeUnit.SECONDS)
            if (enabled) return
            Thread.sleep(150)
        }
    }

    /** The PC's channel, from the phone's last Wi-Fi scan, refreshing the scan once if needed. */
    @SuppressLint("MissingPermission")
    private fun frequencyOf(context: Context, ssid: String): Int? {
        val wifi = context.getSystemService(android.net.wifi.WifiManager::class.java) ?: return null
        fun find() = runCatching {
            wifi.scanResults.firstOrNull { result ->
                (if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) result.wifiSsid?.toString()?.trim('"') else @Suppress("DEPRECATION") result.SSID) == ssid
            }?.frequency
        }.getOrNull()
        find()?.let { return it }
        @Suppress("DEPRECATION") runCatching { wifi.startScan() }
        repeat(12) {
            Thread.sleep(500)
            find()?.let { return it }
        }
        return null
    }

    /** This phone's address on the Wi-Fi Direct link, once the PC has handed one out. */
    private fun waitForLocalAddress(groupOwner: InetAddress): InetAddress? {
        val prefix = groupOwner.address.copyOf(3)
        repeat(40) {
            val address = runCatching {
                NetworkInterface.getNetworkInterfaces().toList()
                    .filter { it.isUp && (it.name.startsWith("p2p") || it.name.contains("p2p")) }
                    .flatMap { it.inetAddresses.toList() }
                    .filterIsInstance<Inet4Address>()
                    .firstOrNull { it.address.copyOf(3).contentEquals(prefix) && it != groupOwner }
            }.getOrNull()
            if (address != null) return address
            Thread.sleep(250)
        }
        return null
    }
}
