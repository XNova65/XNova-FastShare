package com.fastshare.android.turbo

import android.net.Uri

/**
 * Payload of the PC's Turbo QR code / deep link:
 * fastshare://turbo?v=2&mode=recv|send&ssid=&psk=&host=&port=&sid=&fp=&name=
 *
 * mode=recv: the PC receives; the phone sends to host:port (a normal FastShare receiver).
 * mode=send: the PC sends; the phone starts a receiver and reports it to host:port (rendezvous).
 */
data class TurboOffer(
    val mode: String,
    val ssid: String,
    val passphrase: String,
    val host: String,
    val port: Int,
    val sessionId: String,
    val fingerprint: String,
    val pcName: String,
) {
    val pcReceives: Boolean get() = mode == MODE_RECEIVE

    companion object {
        const val MODE_RECEIVE = "recv"
        const val MODE_SEND = "send"

        fun parse(text: String): TurboOffer? = runCatching { parse(Uri.parse(text.trim())) }.getOrNull()

        fun parse(uri: Uri): TurboOffer? {
            if (uri.scheme != "fastshare" || uri.host != "turbo") return null
            if (uri.getQueryParameter("v") != "2") return null
            val mode = uri.getQueryParameter("mode")?.takeIf { it == MODE_RECEIVE || it == MODE_SEND } ?: return null
            val ssid = uri.getQueryParameter("ssid")?.takeIf { it.isNotBlank() && it.length <= 32 } ?: return null
            val psk = uri.getQueryParameter("psk")?.takeIf { it.length in 8..63 } ?: return null
            val host = uri.getQueryParameter("host")?.takeIf { it.matches(IPV4) } ?: return null
            val port = uri.getQueryParameter("port")?.toIntOrNull()?.takeIf { it in 1..65_535 } ?: return null
            val sid = uri.getQueryParameter("sid")?.lowercase()?.takeIf { it.matches(HEX32) } ?: return null
            val fp = uri.getQueryParameter("fp")?.lowercase()?.takeIf { it.matches(HEX64) } ?: return null
            val name = uri.getQueryParameter("name")?.take(80)?.ifBlank { null } ?: "PC"
            return TurboOffer(mode, ssid, psk, host, port, sid, fp, name)
        }

        private val IPV4 = Regex("""^(25[0-5]|2[0-4]\d|1?\d?\d)(\.(25[0-5]|2[0-4]\d|1?\d?\d)){3}$""")
        private val HEX32 = Regex("^[0-9a-f]{32}$")
        private val HEX64 = Regex("^[0-9a-f]{64}$")
    }
}
