package com.fastshare.android.model

/** A contact as FastShare sends and shows it: a name, phone numbers, email addresses and postal addresses. */
data class ContactCard(
    val name: String,
    val phones: List<String> = emptyList(),
    val emails: List<String> = emptyList(),
    val addresses: List<String> = emptyList(),
) {
    /** One or two letters for the round avatar: the first letters of the first and last word. */
    val initials: String
        get() {
            val words = name.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
            if (words.isEmpty()) return ""
            val first = words.first().take(1)
            val last = if (words.size > 1) words.last().take(1) else ""
            return (first + last).uppercase()
        }
}

/** Which parts of a contact go in the card. The address stays private unless it is ticked. */
data class ContactFields(
    val name: Boolean = true,
    val phones: Boolean = true,
    val emails: Boolean = true,
    val address: Boolean = false,
)

/**
 * vCard 3.0 (RFC 2426) cards: built to send a contact, read to show one that arrived. Pure, so it is easy to test.
 * Reading is lenient (2.1 and 4.0 cards from other apps work too) and skips photos and anything it doesn't use.
 */
object VCard {
    /** Bigger files are not read as contacts: a contact without its photo is a few hundred bytes. */
    const val MAX_BYTES = 64 * 1024
    /** At most this many phone numbers, emails and addresses each: a card from anyone can't flood the screen. */
    const val MAX_ENTRIES = 20
    /** Longer names, numbers and addresses are cut to this many characters. */
    const val MAX_VALUE = 256

    private val contactTypes = setOf("text/vcard", "text/x-vcard", "text/directory")

    fun isContactFile(name: String, mime: String): Boolean =
        name.endsWith(".vcf", ignoreCase = true) || mime.substringBefore(';').trim().lowercase() in contactTypes

    /** A safe file name for the card, such as "Ada Lovelace.vcf". */
    fun fileName(card: ContactCard): String {
        val base = card.name.trim().replace(Regex("[\\\\/:*?\"<>|\\p{Cntrl}]"), "_").take(80).trim()
        return (base.ifEmpty { "Contact" }) + ".vcf"
    }

    fun build(card: ContactCard, fields: ContactFields): String {
        val lines = buildList {
            add("BEGIN:VCARD")
            add("VERSION:3.0")
            // FN and N are both required in 3.0, so they are written even when the name is not ticked (then empty).
            val name = if (fields.name) card.name.trim() else ""
            add("FN:" + escape(name))
            val words = name.split(Regex("\\s+")).filter { it.isNotEmpty() }
            val family = if (words.size > 1) words.last() else ""
            val given = if (words.size > 1) words.dropLast(1).joinToString(" ") else words.firstOrNull().orEmpty()
            add("N:${escape(family)};${escape(given)};;;")
            // A phone number is not text: its pause commas stay as they are.
            if (fields.phones) card.phones.filter { it.isNotBlank() }.forEach { add("TEL;TYPE=CELL:" + escapePhone(it.trim())) }
            if (fields.emails) card.emails.filter { it.isNotBlank() }.forEach { add("EMAIL;TYPE=INTERNET:" + escape(it.trim())) }
            if (fields.address) card.addresses.filter { it.isNotBlank() }.forEach { add("ADR;TYPE=HOME:;;${escape(it.trim())};;;;") }
            add("END:VCARD")
        }
        return lines.joinToString("") { fold(it) + "\r\n" }
    }

    private fun escapePhone(value: String) = value.replace(Regex("[\\r\\n;\\\\]"), " ")

    /** Backslash first, then the characters that mean something in a value. */
    fun escape(value: String): String = value
        .replace("\\", "\\\\")
        .replace(",", "\\,")
        .replace(";", "\\;")
        .replace("\r\n", "\n").replace("\r", "\n")
        .replace("\n", "\\n")

    /** Lines longer than 75 bytes go on as lines starting with a space, never cutting a character in two. */
    private fun fold(line: String): String {
        val out = StringBuilder()
        var used = 0
        var limit = 75
        var i = 0
        while (i < line.length) {
            val cp = line.codePointAt(i)
            val chars = Character.charCount(cp)
            val bytes = String(Character.toChars(cp)).toByteArray(Charsets.UTF_8).size
            if (used + bytes > limit) {
                out.append("\r\n ")
                used = 0
                limit = 74
            }
            out.appendCodePoint(cp)
            used += bytes
            i += chars
        }
        return out.toString()
    }

    /** The first contact in [bytes], or null when it isn't a contact, has nothing in it or is too big. */
    fun parse(bytes: ByteArray): ContactCard? {
        if (bytes.size > MAX_BYTES) return null
        val text = String(bytes, Charsets.UTF_8).removePrefix("﻿")
        var inCard = false
        var fn: String? = null
        var n: String? = null
        val phones = mutableListOf<String>()
        val emails = mutableListOf<String>()
        val addresses = mutableListOf<String>()
        for (line in unfold(text)) {
            val colon = line.indexOf(':')
            if (colon <= 0) continue
            val head = line.substring(0, colon)
            val parts = head.split(';')
            val property = parts.first().substringAfterLast('.').trim().uppercase()
            val params = parts.drop(1).map { it.trim().uppercase() }
            var value = line.substring(colon + 1)
            if (!inCard) {
                if (property == "BEGIN" && value.trim().equals("VCARD", ignoreCase = true)) inCard = true
                continue
            }
            if (property == "END") break
            if (params.any { it == "ENCODING=QUOTED-PRINTABLE" || it == "QUOTED-PRINTABLE" }) value = decodeQuotedPrintable(value, params)
            when (property) {
                "FN" -> if (fn == null) fn = unescape(value).trim().take(MAX_VALUE)
                "N" -> if (n == null) n = value
                "TEL" -> if (phones.size < MAX_ENTRIES) unescape(value).trim().removePrefix("tel:").take(MAX_VALUE).takeIf { it.isNotEmpty() }?.let(phones::add)
                "EMAIL" -> if (emails.size < MAX_ENTRIES) unescape(value).trim().take(MAX_VALUE).takeIf { it.isNotEmpty() }?.let(emails::add)
                "ADR" -> if (addresses.size < MAX_ENTRIES) splitComponents(value).map { it.trim() }.filter { it.isNotEmpty() }
                    .takeIf { it.isNotEmpty() }?.let { addresses.add(it.joinToString("\n").take(MAX_VALUE)) }
                // PHOTO, LOGO, NOTE and the rest are not shown, so they are not kept.
            }
        }
        if (!inCard) return null
        val name = fn?.takeIf { it.isNotEmpty() } ?: n?.let(::structuredName).orEmpty().take(MAX_VALUE)
        if (name.isEmpty() && phones.isEmpty() && emails.isEmpty() && addresses.isEmpty()) return null
        return ContactCard(name, phones, emails, addresses)
    }

    /** "Family;Given;Additional;Prefix;Suffix" read in the order people write it. */
    private fun structuredName(value: String): String {
        val c = splitComponents(value).map { it.trim() } + List(5) { "" }
        return listOf(c[3], c[1], c[2], c[0], c[4]).filter { it.isNotEmpty() }.joinToString(" ")
    }

    /** Joins folded lines (starting with a space or tab) and quoted-printable soft breaks (ending with '='). */
    private fun unfold(text: String): List<String> {
        val raw = text.replace("\r\n", "\n").replace("\r", "\n").split('\n')
        // Built up in place: joining strings over and over is slow on a big card.
        val out = mutableListOf<StringBuilder>()
        for (line in raw) {
            val last = out.lastOrNull()
            when {
                (line.startsWith(" ") || line.startsWith("\t")) && last != null -> last.append(line, 1, line.length)
                last != null && last.endsWith("=") && isQuotedPrintable(last) -> last.setLength(last.length - 1).also { last.append(line) }
                else -> out.add(StringBuilder(line))
            }
        }
        return out.map { it.toString() }
    }

    private fun isQuotedPrintable(line: CharSequence): Boolean {
        val colon = line.indexOf(':').let { if (it < 0) line.length else it }
        return line.subSequence(0, colon).toString().uppercase().contains("QUOTED-PRINTABLE")
    }

    private fun decodeQuotedPrintable(value: String, params: List<String>): String {
        val charset = params.firstOrNull { it.startsWith("CHARSET=") }?.substringAfter('=')
            ?.let { runCatching { charset(it) }.getOrNull() } ?: Charsets.UTF_8
        val bytes = java.io.ByteArrayOutputStream()
        var i = 0
        while (i < value.length) {
            val c = value[i]
            if (c == '=' && i + 2 < value.length && value[i + 1].isHex() && value[i + 2].isHex()) {
                bytes.write(value.substring(i + 1, i + 3).toInt(16))
                i += 3
            } else {
                bytes.write(c.toString().toByteArray(charset))
                i++
            }
        }
        return String(bytes.toByteArray(), charset)
    }

    private fun Char.isHex() = this in '0'..'9' || this in 'A'..'F' || this in 'a'..'f'

    /** Splits on ';' that is not escaped, then unescapes each part. */
    private fun splitComponents(value: String): List<String> {
        val parts = mutableListOf<String>()
        val current = StringBuilder()
        var i = 0
        while (i < value.length) {
            val c = value[i]
            if (c == '\\' && i + 1 < value.length) {
                current.append(c).append(value[i + 1]); i += 2; continue
            }
            if (c == ';') { parts.add(unescape(current.toString())); current.clear() } else current.append(c)
            i++
        }
        parts.add(unescape(current.toString()))
        return parts
    }

    private fun unescape(value: String): String {
        val out = StringBuilder()
        var i = 0
        while (i < value.length) {
            val c = value[i]
            if (c == '\\' && i + 1 < value.length) {
                when (val next = value[i + 1]) {
                    'n', 'N' -> out.append('\n')
                    else -> out.append(next)
                }
                i += 2
            } else { out.append(c); i++ }
        }
        return out.toString()
    }
}
