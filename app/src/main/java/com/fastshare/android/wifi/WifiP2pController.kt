package com.fastshare.android.wifi

import android.Manifest
import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.net.NetworkInfo
import android.net.wifi.p2p.WifiP2pConfig
import android.net.wifi.p2p.WifiP2pDevice
import android.net.wifi.p2p.WifiP2pDeviceList
import android.net.wifi.p2p.WifiP2pInfo
import android.net.wifi.p2p.WifiP2pManager
import android.os.Build
import androidx.core.content.ContextCompat
import java.util.concurrent.atomic.AtomicBoolean

/** Public-API Wi-Fi P2P lifecycle. No hidden APIs or reflection are used. */
class WifiP2pController(
    private val context: Context,
    private val callbacks: Callbacks,
) {
    interface Callbacks {
        fun onStatus(message: String)
        fun onPeers(peers: List<WifiP2pDevice>)
        fun onConnection(info: WifiP2pInfo)
        fun onDisconnected()
    }

    private val manager = context.getSystemService(Context.WIFI_P2P_SERVICE) as WifiP2pManager
    private val channel = manager.initialize(context, context.mainLooper, null)
    private val registered = AtomicBoolean(false)
    private var highBandAttempted = false

    private val peerListener = WifiP2pManager.PeerListListener { list: WifiP2pDeviceList ->
        callbacks.onPeers(list.deviceList.toList())
    }

    private val connectionListener = WifiP2pManager.ConnectionInfoListener { info ->
        if (info.groupFormed) callbacks.onConnection(info) else callbacks.onDisconnected()
    }

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.action) {
                WifiP2pManager.WIFI_P2P_STATE_CHANGED_ACTION -> {
                    val enabled = intent.getIntExtra(WifiP2pManager.EXTRA_WIFI_STATE, -1) ==
                        WifiP2pManager.WIFI_P2P_STATE_ENABLED
                    callbacks.onStatus(if (enabled) "Wi-Fi Direct is enabled" else "Turn on Wi-Fi")
                }
                WifiP2pManager.WIFI_P2P_PEERS_CHANGED_ACTION -> requestPeers()
                WifiP2pManager.WIFI_P2P_CONNECTION_CHANGED_ACTION -> {
                    val network = intent.getParcelableExtra<NetworkInfo>(
                        WifiP2pManager.EXTRA_NETWORK_INFO,
                    )
                    if (network?.isConnected == true) {
                        manager.requestConnectionInfo(channel, connectionListener)
                    } else {
                        callbacks.onDisconnected()
                    }
                }
            }
        }
    }

    fun start() {
        if (!hasPermission()) {
            callbacks.onStatus("Nearby Wi-Fi permission is required")
            return
        }
        if (registered.compareAndSet(false, true)) {
            val filter = IntentFilter().apply {
                addAction(WifiP2pManager.WIFI_P2P_STATE_CHANGED_ACTION)
                addAction(WifiP2pManager.WIFI_P2P_PEERS_CHANGED_ACTION)
                addAction(WifiP2pManager.WIFI_P2P_CONNECTION_CHANGED_ACTION)
                addAction(WifiP2pManager.WIFI_P2P_THIS_DEVICE_CHANGED_ACTION)
            }
            ContextCompat.registerReceiver(
                context,
                receiver,
                filter,
                ContextCompat.RECEIVER_NOT_EXPORTED,
            )
        }
        callbacks.onStatus("Wi-Fi Direct is ready")
    }

    @SuppressLint("MissingPermission")
    fun discover() {
        if (!hasPermission()) {
            callbacks.onStatus("Grant Nearby Wi-Fi permission first")
            return
        }
        callbacks.onStatus("Searching for receivers…")
        manager.discoverPeers(channel, actionListener("Discovery started") {
            callbacks.onStatus("Could not start discovery: ${reason(it)}")
        })
    }

    fun startReceiverGroup() {
        if (!hasPermission()) {
            callbacks.onStatus("Grant Nearby Wi-Fi permission first")
            return
        }
        highBandAttempted = false
        createGroupPreferHighBand()
    }

    @SuppressLint("MissingPermission")
    fun connect(peer: WifiP2pDevice) {
        if (!hasPermission()) {
            callbacks.onStatus("Grant Nearby Wi-Fi permission first")
            return
        }
        val config = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            WifiP2pConfig.Builder()
                .setDeviceAddress(android.net.MacAddress.fromString(peer.deviceAddress))
                .enablePersistentMode(false)
                .build()
        } else {
            WifiP2pConfig().apply {
                deviceAddress = peer.deviceAddress
                groupOwnerIntent = 0
                wps.setup = android.net.wifi.WpsInfo.PBC
            }
        }
        callbacks.onStatus("Connecting to ${peer.deviceName}…")
        manager.connect(channel, config, actionListener("Connection requested") {
            callbacks.onStatus("Connection failed: ${reason(it)}")
        })
    }

    fun stopGroup() {
        if (!hasPermission()) return
        manager.removeGroup(channel, actionListener("Disconnected") {
            callbacks.onStatus("Could not disconnect: ${reason(it)}")
        })
    }

    fun close() {
        if (registered.compareAndSet(true, false)) {
            runCatching { context.unregisterReceiver(receiver) }
        }
        stopGroup()
    }

    @SuppressLint("MissingPermission")
    private fun createGroupPreferHighBand() {
        callbacks.onStatus("Starting receiver…")
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && !highBandAttempted) {
            highBandAttempted = true
            val config = WifiP2pConfig.Builder()
                .setGroupOperatingBand(WifiP2pConfig.GROUP_OWNER_BAND_5GHZ)
                .enablePersistentMode(false)
                .build()
            manager.createGroup(channel, config, actionListener("Receiver ready on 5 GHz") {
                callbacks.onStatus("5 GHz unavailable; trying automatic band")
                createGroupAutomatic()
            })
        } else {
            createGroupAutomatic()
        }
    }

    @SuppressLint("MissingPermission")
    private fun createGroupAutomatic() {
        manager.createGroup(channel, actionListener("Receiver ready") {
            callbacks.onStatus("Could not create receiver group: ${reason(it)}")
        })
    }

    @SuppressLint("MissingPermission")
    private fun requestPeers() {
        if (hasPermission()) manager.requestPeers(channel, peerListener)
    }

    private fun hasPermission(): Boolean {
        val permission = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            Manifest.permission.NEARBY_WIFI_DEVICES
        } else {
            Manifest.permission.ACCESS_FINE_LOCATION
        }
        return ContextCompat.checkSelfPermission(context, permission) ==
            PackageManager.PERMISSION_GRANTED
    }

    private fun actionListener(
        success: String,
        failure: (Int) -> Unit,
    ) = object : WifiP2pManager.ActionListener {
        override fun onSuccess() = callbacks.onStatus(success)
        override fun onFailure(reason: Int) = failure(reason)
    }

    private fun reason(value: Int): String = when (value) {
        WifiP2pManager.BUSY -> "Wi-Fi P2P is busy"
        WifiP2pManager.ERROR -> "framework error"
        WifiP2pManager.P2P_UNSUPPORTED -> "Wi-Fi Direct is unsupported"
        else -> "error $value"
    }
}
