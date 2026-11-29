package com.fastshare.android.turbo

import android.annotation.SuppressLint
import android.bluetooth.BluetoothManager
import android.bluetooth.le.AdvertiseCallback
import android.bluetooth.le.AdvertiseData
import android.bluetooth.le.AdvertiseSettings
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import com.fastshare.android.network.TrustedDevice
import java.security.MessageDigest
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/**
 * Values both paired devices derive from the secret agreed while pairing. Bluetooth carries only a
 * short code that changes every five minutes; the direct-link name and password never go over the
 * air. The Windows app computes the same values.
 */
object LinkKeys {
    const val REQUEST_LINK: Byte = 1  // phone → PC: open the link, I'm sending
    const val OFFER_LINK: Byte = 2    // PC → phone: the link is open, come and receive
    /** Windows Mobile Hotspot's own address. */
    const val PC_LINK_ADDRESS = "192.168.137.1"
    const val PC_RENDEZVOUS_PORT = 39_772
    const val PC_LINK_RECEIVER_PORT = 39_773

    fun secret(initiatorFingerprint: String, responderFingerprint: String, initiatorNonce: String, responderNonce: String): String =
        hex(MessageDigest.getInstance("SHA-256").digest(
            "fastshare-link-v1|$initiatorFingerprint|$responderFingerprint|$initiatorNonce|$responderNonce".toByteArray(Charsets.UTF_8)))

    /** A Wi-Fi Direct name ("DIRECT-" plus two characters), so the phone can join with no prompt. */
    fun ssid(secret: String): String {
        val code = mac(secret, "ssid").take(6).uppercase()
        return "DIRECT-${code.take(2)}-FastShare-${code.drop(2)}"
    }
    fun passphrase(secret: String) = mac(secret, "psk").take(24)
    fun sessionId(secret: String) = mac(secret, "sid").take(32)
    fun window(epochMillis: Long) = epochMillis / 1000 / 300

    fun token(secret: String, type: Byte, window: Long): ByteArray =
        hmac(secret, "fs-ble-v1|$type|$window").copyOf(8)

    fun payload(secret: String, type: Byte, epochMillis: Long): ByteArray =
        byteArrayOf(0x46, 0x53, 0x01, type) + token(secret, type, window(epochMillis))

    /** The paired device whose code this is, allowing for clocks a few minutes apart. */
    fun match(payload: ByteArray, type: Byte, devices: List<TrustedDevice>, epochMillis: Long): TrustedDevice? {
        if (payload.size != 12 || payload[0] != 0x46.toByte() || payload[1] != 0x53.toByte() || payload[2] != 0x01.toByte() || payload[3] != type) return null
        val code = payload.copyOfRange(4, 12)
        val now = window(epochMillis)
        return devices.firstOrNull { device ->
            val secret = device.linkSecret ?: return@firstOrNull false
            (-1..1).any { offset -> MessageDigest.isEqual(code, token(secret, type, now + offset)) }
        }
    }

    /** The details a QR code would carry, rebuilt from the pairing so no code is needed. */
    fun offer(device: TrustedDevice, pcSends: Boolean): TurboOffer {
        val secret = requireNotNull(device.linkSecret)
        return if (pcSends) {
            TurboOffer(TurboOffer.MODE_SEND, ssid(secret), passphrase(secret), PC_LINK_ADDRESS, PC_RENDEZVOUS_PORT,
                sessionId(secret), device.fingerprint, device.name)
        } else {
            TurboOffer(TurboOffer.MODE_RECEIVE, ssid(secret), passphrase(secret), PC_LINK_ADDRESS, PC_LINK_RECEIVER_PORT,
                device.deviceId, device.fingerprint, device.name)
        }
    }

    private fun mac(secret: String, label: String) = hex(hmac(secret, "fastshare-link-v1|$label"))

    private fun hmac(secret: String, message: String): ByteArray = Mac.getInstance("HmacSHA256").run {
        init(SecretKeySpec(unhex(secret), "HmacSHA256"))
        doFinal(message.toByteArray(Charsets.UTF_8))
    }

    private fun hex(bytes: ByteArray) = bytes.joinToString("") { "%02x".format(it) }
    private fun unhex(value: String) = ByteArray(value.length / 2) { value.substring(it * 2, it * 2 + 2).toInt(16).toByte() }
}

/**
 * Bluetooth Low Energy for paired devices with no shared Wi-Fi. Listening uses a hardware-filtered,
 * low-power scan that only wakes the app for FastShare codes. Transmitting happens only while a
 * link is starting, then stops.
 */
@SuppressLint("MissingPermission")
class BleLinkService(context: Context) {
    companion object { private const val COMPANY_ID = 0xFFFF }

    private val adapter = context.getSystemService(BluetoothManager::class.java)?.adapter
    private var scanCallback: ScanCallback? = null
    private var advertiseCallback: AdvertiseCallback? = null

    val available: Boolean get() = adapter?.isEnabled == true

    /** Calls [onPayload] with each FastShare code heard nearby. Returns false when Bluetooth can't be used. */
    @Synchronized
    fun startListening(onPayload: (ByteArray) -> Unit): Boolean {
        if (scanCallback != null) return true
        val scanner = adapter?.takeIf { it.isEnabled }?.bluetoothLeScanner ?: return false
        val callback = object : ScanCallback() {
            override fun onScanResult(callbackType: Int, result: ScanResult) {
                result.scanRecord?.getManufacturerSpecificData(COMPANY_ID)?.let(onPayload)
            }

            // The system can end a scan; forget it so the next check starts a fresh one.
            override fun onScanFailed(errorCode: Int) = forget(this)
        }
        val filter = ScanFilter.Builder()
            .setManufacturerData(COMPANY_ID, byteArrayOf(0x46, 0x53, 0x01, LinkKeys.OFFER_LINK), byteArrayOf(-1, -1, -1, -1))
            .build()
        val settings = ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_POWER).build()
        return runCatching { scanner.startScan(listOf(filter), settings, callback) }
            .onSuccess { scanCallback = callback }.isSuccess
    }

    @Synchronized
    private fun forget(callback: ScanCallback) {
        if (scanCallback === callback) scanCallback = null
    }

    /** Bluetooth was switched off or restarted, which silently ends any scan. */
    @Synchronized
    fun reset() {
        scanCallback = null
        advertiseCallback = null
    }

    @Synchronized
    fun stopListening() {
        val callback = scanCallback ?: return
        runCatching { adapter?.bluetoothLeScanner?.stopScan(callback) }
        scanCallback = null
    }

    /** Asks a paired PC to open the link, for up to [millis]. */
    @Synchronized
    fun advertise(payload: ByteArray, millis: Int): Boolean {
        stopAdvertising()
        val advertiser = adapter?.takeIf { it.isEnabled }?.bluetoothLeAdvertiser ?: return false
        val callback = object : AdvertiseCallback() {}
        val settings = AdvertiseSettings.Builder()
            .setAdvertiseMode(AdvertiseSettings.ADVERTISE_MODE_LOW_LATENCY)
            .setTxPowerLevel(AdvertiseSettings.ADVERTISE_TX_POWER_MEDIUM)
            .setConnectable(false)
            .setTimeout(millis.coerceAtMost(180_000))
            .build()
        val data = AdvertiseData.Builder().addManufacturerData(COMPANY_ID, payload).setIncludeDeviceName(false).build()
        return runCatching { advertiser.startAdvertising(settings, data, callback) }
            .onSuccess { advertiseCallback = callback }.isSuccess
    }

    @Synchronized
    fun stopAdvertising() {
        val callback = advertiseCallback ?: return
        runCatching { adapter?.bluetoothLeAdvertiser?.stopAdvertising(callback) }
        advertiseCallback = null
    }
}
