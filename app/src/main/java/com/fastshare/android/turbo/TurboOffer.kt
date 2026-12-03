package com.fastshare.android.turbo

import android.net.Uri

/**
 * Payload of the PC's Turbo QR code / deep link:
 * fastshare://turbo?v=2&mode=recv|send&ssid=&psk=&host=&port=&sid=&fp=&name=
 *
 * mode=recv: the PC receives; the phone sends to host:port (a normal FastShare receiver).
 * mode=send: the PC sends; the phone starts a receiver and reports it to host:port (rendezvous).
 *
 * Optional, ignored by older versions: freq= (the Wi-Fi Direct group's channel, MHz), and for a code shown on a
 * phone's screen ([PhoneCode]) t= (a one-time token, 32 hex) and exp= (when the code expires, Unix seconds).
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
    val frequency: Int? = null,
    val token: String? = null,
    val expiresAtSeconds: Long? = null,
) {
    val pcReceives: Boolean get() = mode == MODE_RECEIVE

    /** Shown on another phone's screen (not a PC): the sender joins that phone's Wi-Fi Direct group. */
    val isPhoneCode: Boolean get() = token != null

    /** The URI for this offer. Values are percent-escaped (spaces as %20, never '+'), as Android's Uri.Builder does. */
    fun toUri(): String = buildString {
        append("fastshare://turbo?v=2")
        fun add(key: String, value: String) { append('&').append(key).append('=').append(escape(value)) }
        add("mode", mode)
        add("ssid", ssid)
        add("psk", passphrase)
        add("host", host)
        add("port", port.toString())
        add("sid", sessionId)
        add("fp", fingerprint)
        add("name", pcName)
        frequency?.let { add("freq", it.toString()) }
        token?.let { add("t", it) }
        expiresAtSeconds?.let { add("exp", it.toString()) }
    }

    /** Never prints the password: offers end up in logs and crash reports through string templates. */
    override fun toString(): String = "TurboOffer(mode=$mode, ssid=$ssid, host=$host, port=$port, name=$pcName, phoneCode=$isPhoneCode)"

    companion object {
        const val MODE_RECEIVE = "recv"
        const val MODE_SEND = "send"

        fun parse(text: String): TurboOffer? = runCatching { parse(Uri.parse(text.trim())) }.getOrNull()

        fun parse(uri: Uri): TurboOffer? = from(uri.scheme, uri.host, uri::getQueryParameter)

        /** Checks and reads an offer from its URI parts; [param] returns a decoded query value or null. */
        fun from(scheme: String?, host: String?, param: (String) -> String?): TurboOffer? {
            if (scheme != "fastshare" || host != "turbo") return null
            if (param("v") != "2") return null
            val mode = param("mode")?.takeIf { it == MODE_RECEIVE || it == MODE_SEND } ?: return null
            val ssid = param("ssid")?.takeIf { it.isNotBlank() && it.length <= 32 } ?: return null
            val psk = param("psk")?.takeIf { it.length in 8..63 } ?: return null
            val address = param("host")?.takeIf { it.matches(IPV4) } ?: return null
            val port = param("port")?.toIntOrNull()?.takeIf { it in 1..65_535 } ?: return null
            val sid = param("sid")?.lowercase()?.takeIf { it.matches(HEX32) } ?: return null
            val fp = param("fp")?.lowercase()?.takeIf { it.matches(HEX64) } ?: return null
            val name = param("name")?.take(80)?.ifBlank { null } ?: "PC"
            // Optional: a bad value is dropped, never fatal, so newer senders don't break older readers.
            val freq = param("freq")?.toIntOrNull()?.takeIf { it in 2_400..7_200 }
            val token = param("t")?.lowercase()?.takeIf { it.matches(HEX32) }
            val exp = param("exp")?.toLongOrNull()?.takeIf { it > 0 }
            return TurboOffer(mode, ssid, psk, address, port, sid, fp, name, freq, token, exp)
        }

        private fun escape(value: String): String = java.net.URLEncoder.encode(value, "UTF-8")
            .replace("+", "%20").replace("*", "%2A").replace("%7E", "~")

        private val IPV4 = Regex("""^(25[0-5]|2[0-4]\d|1?\d?\d)(\.(25[0-5]|2[0-4]\d|1?\d?\d)){3}$""")
        private val HEX32 = Regex("^[0-9a-f]{32}$")
        private val HEX64 = Regex("^[0-9a-f]{64}$")
    }
}
