package com.fastshare.android.tap

import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction

/**
 * What a receiving phone hands over when another phone touches it: who it is and how to reach it. The same facts its Wi-Fi
 * beacon gives, plus a one-time [token]. It carries no secret: the send that follows still checks the certificate, and a
 * phone that isn't paired is still asked to accept.
 *
 * Layout (version 1, big-endian):
 * version (1) · flags (1: bit 0 has a Wi-Fi address, bit 1 can host a Wi-Fi Direct link) · device id (16) · session id (16) ·
 * certificate fingerprint (32) · token (16) · [IPv4 address (4) · port (2), only with bit 0] · name length (1) · name (UTF-8).
 * Bytes after the name are ignored, so a later version can add fields at the end.
 *
 * Never put a secret in here. Any reader that touches the phone gets it, and the "Only my devices" check before handing it over
 * trusts the fingerprint the reader claims (paired fingerprints are public in the Wi-Fi beacon). That is fine only because
 * everything here is already in the beacon. [canHostDirectLink] is informational for now: every send still starts on the Wi-Fi.
 */
data class HandoverRecord(
    val deviceId: String,
    val displayName: String,
    val sessionId: String,
    val certificateFingerprint: String,
    val token: String,
    /** Its address on the shared Wi-Fi, or null when it isn't on one. */
    val address: String?,
    val port: Int,
    /** Whether it can open a Wi-Fi Direct link for the sender to join. */
    val canHostDirectLink: Boolean,
) {
    fun encode(): ByteArray {
        require(deviceId.isHex(16) && sessionId.isHex(16) && certificateFingerprint.isHex(32) && token.isHex(16)) { "Malformed id" }
        val ip = address?.let { requireNotNull(ipv4(it)) { "Not an IPv4 address" } }
        val name = utf8Prefix(displayName, MAX_NAME_BYTES)
        val buffer = ByteBuffer.allocate(FIXED_BYTES + (if (ip != null) 6 else 0) + 1 + name.size)
        buffer.put(VERSION.toByte())
        buffer.put(((if (ip != null) FLAG_ADDRESS else 0) or (if (canHostDirectLink) FLAG_HOSTS_LINK else 0)).toByte())
        buffer.put(Hex.decode(deviceId)).put(Hex.decode(sessionId)).put(Hex.decode(certificateFingerprint)).put(Hex.decode(token))
        if (ip != null) buffer.put(ip).putShort(port.toShort())
        buffer.put(name.size.toByte()).put(name)
        return buffer.array()
    }

    companion object {
        const val VERSION = 1
        /** Longest name sent, in UTF-8 bytes: the whole record must fit one short NFC response. */
        const val MAX_NAME_BYTES = 64
        /** Anything larger did not come from FastShare, and is not read at all. */
        const val MAX_SIZE = 256
        private const val FLAG_ADDRESS = 0x01
        private const val FLAG_HOSTS_LINK = 0x02
        private const val FIXED_BYTES = 2 + 16 + 16 + 32 + 16

        /** Reads a record from a phone this one knows nothing about: null for anything short, too long, or out of range. */
        fun decode(bytes: ByteArray): HandoverRecord? {
            if (bytes.size < FIXED_BYTES + 1 || bytes.size > MAX_SIZE) return null
            val buffer = ByteBuffer.wrap(bytes)
            if (buffer.get().toInt() != VERSION) return null
            val flags = buffer.get().toInt()
            val deviceId = hex(buffer, 16)
            val sessionId = hex(buffer, 16)
            val fingerprint = hex(buffer, 32)
            val token = hex(buffer, 16)
            var address: String? = null
            var port = 0
            if (flags and FLAG_ADDRESS != 0) {
                if (buffer.remaining() < 6 + 1) return null
                val ip = ByteArray(4).also(buffer::get)
                port = buffer.short.toInt() and 0xFFFF
                address = reachableAddress(ip) ?: return null
                if (port == 0) return null
            }
            if (buffer.remaining() < 1) return null
            val nameLength = buffer.get().toInt() and 0xFF
            if (nameLength > MAX_NAME_BYTES || buffer.remaining() < nameLength) return null
            val nameBytes = ByteArray(nameLength).also(buffer::get)
            val name = strictUtf8(nameBytes) ?: return null
            return HandoverRecord(
                deviceId, cleanName(name), sessionId, fingerprint, token, address, port,
                canHostDirectLink = flags and FLAG_HOSTS_LINK != 0,
            )
        }

        /** Whether [text] is an IPv4 address that can go in a record (the same rule [decode] applies). */
        fun isUsableAddress(text: String): Boolean = ipv4(text)?.let(::reachableAddress) != null

        private fun hex(buffer: ByteBuffer, count: Int): String = Hex.encode(ByteArray(count).also(buffer::get))

        private fun strictUtf8(bytes: ByteArray): String? = try {
            Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(bytes)).toString()
        } catch (_: CharacterCodingException) {
            null
        }

        /** A name another phone chose: no control characters, and never empty. */
        private fun cleanName(name: String): String =
            name.filterNot { it.isISOControl() }.trim().ifEmpty { "Android device" }

        /** A unicast address a phone on the same Wi-Fi could have; null for loopback, link-local, multicast and broadcast. */
        private fun reachableAddress(ip: ByteArray): String? {
            val a = ip[0].toInt() and 0xFF
            val b = ip[1].toInt() and 0xFF
            if (a == 0 || a == 127 || a >= 224 || (a == 169 && b == 254)) return null
            return ip.joinToString(".") { (it.toInt() and 0xFF).toString() }
        }

        private fun ipv4(text: String): ByteArray? {
            val parts = text.split(".")
            if (parts.size != 4) return null
            val values = parts.map { part -> part.toIntOrNull()?.takeIf { it in 0..255 && part.all(Char::isDigit) } ?: return null }
            return ByteArray(4) { values[it].toByte() }
        }

        /** The longest start of [text] that fits [maxBytes] of UTF-8 without cutting a character in half. */
        private fun utf8Prefix(text: String, maxBytes: Int): ByteArray {
            val out = java.io.ByteArrayOutputStream()
            var i = 0
            while (i < text.length) {
                val next = text.offsetByCodePoints(i, 1)
                val bytes = text.substring(i, next).toByteArray(Charsets.UTF_8)
                if (out.size() + bytes.size > maxBytes) break
                out.write(bytes)
                i = next
            }
            return out.toByteArray()
        }

        private fun String.isHex(bytes: Int) = matches(Regex("[0-9a-fA-F]{${bytes * 2}}"))
    }
}
