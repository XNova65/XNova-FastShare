package com.fastshare.android.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VCardTest {
    private val ada = ContactCard(
        name = "Ada Lovelace",
        phones = listOf("+44 20 7946 0000", "020 7946 0001"),
        emails = listOf("ada@example.com"),
        addresses = listOf("12 St James's Square\nLondon"),
    )

    @Test
    fun buildsAVersion3CardWithCrlfLines() {
        val text = VCard.build(ada, ContactFields())
        val lines = text.split("\r\n")
        assertEquals("BEGIN:VCARD", lines.first())
        assertEquals("VERSION:3.0", lines[1])
        assertTrue(lines.contains("FN:Ada Lovelace"))
        assertTrue(lines.contains("N:Lovelace;Ada;;;"))
        assertTrue(lines.contains("TEL;TYPE=CELL:+44 20 7946 0000"))
        assertTrue(lines.contains("TEL;TYPE=CELL:020 7946 0001"))
        assertTrue(lines.contains("EMAIL;TYPE=INTERNET:ada@example.com"))
        assertEquals("END:VCARD", lines[lines.size - 2])
        assertEquals("", lines.last())
        assertFalse(text.replace("\r\n", "").contains('\n'))
    }

    @Test
    fun addressIsLeftOutUnlessChosen() {
        assertFalse(VCard.build(ada, ContactFields()).contains("ADR"))
        val withAddress = VCard.build(ada, ContactFields(address = true))
        assertTrue(withAddress.contains("ADR;TYPE=HOME:;;12 St James's Square\\nLondon;;;;"))
    }

    @Test
    fun uncheckedFieldsAreLeftOut() {
        val text = VCard.build(ada, ContactFields(phones = false, emails = false))
        assertFalse(text.contains("TEL"))
        assertFalse(text.contains("EMAIL"))
        assertTrue(text.contains("FN:Ada Lovelace"))
    }

    @Test
    fun escapesBackslashCommaSemicolonAndNewline() {
        assertEquals("a\\\\b\\,c\\;d\\ne", VCard.escape("a\\b,c;d\ne"))
        assertEquals("a\\ne", VCard.escape("a\r\ne"))
        val text = VCard.build(ContactCard("Smith, Jr; Bob"), ContactFields())
        assertTrue(text.contains("FN:Smith\\, Jr\\; Bob"))
    }

    @Test
    fun foldsLongLinesWithoutSplittingCharacters() {
        val name = "Zoë " + "Ünïcödé".repeat(20)
        val text = VCard.build(ContactCard(name), ContactFields())
        text.split("\r\n").forEach { line -> assertTrue(line.toByteArray(Charsets.UTF_8).size <= 75) }
        // Unfolded and parsed again, it is the same name.
        assertEquals(name, VCard.parse(text.toByteArray(Charsets.UTF_8))?.name)
    }

    @Test
    fun roundTripsThroughTheParser() {
        val parsed = VCard.parse(VCard.build(ada, ContactFields(address = true)).toByteArray(Charsets.UTF_8))
        assertEquals(ada, parsed)
    }

    @Test
    fun readsOtherAppsCards() {
        val google = """
            BEGIN:VCARD
            VERSION:2.1
            N;CHARSET=UTF-8;ENCODING=QUOTED-PRINTABLE:=C3=89lodie;Dupont;;;
            FN;CHARSET=UTF-8;ENCODING=QUOTED-PRINTABLE:Dupont =C3=89lodie
            item1.TEL;type=CELL;type=pref:+33 6 12 34 56 78
            TEL;HOME:01 23 45 67 89
            item2.EMAIL;type=INTERNET:elodie@example.fr
            X-ANDROID-CUSTOM:vnd.android.cursor.item/nickname;Lolo
            PHOTO;ENCODING=BASE64;TYPE=JPEG:/9j/4AAQSkZJRgABAQ
             AAAQABAAD
            END:VCARD
        """.trimIndent().replace("\n", "\r\n")
        val card = VCard.parse(google.toByteArray(Charsets.UTF_8))!!
        assertEquals("Dupont Élodie", card.name)
        assertEquals(listOf("+33 6 12 34 56 78", "01 23 45 67 89"), card.phones)
        assertEquals(listOf("elodie@example.fr"), card.emails)
    }

    @Test
    fun usesTheStructuredNameWhenThereIsNoFormattedName() {
        val text = "BEGIN:VCARD\nVERSION:3.0\nN:Hopper;Grace;Brewster;Rear Adm.;\nTEL:123\nEND:VCARD\n"
        assertEquals("Rear Adm. Grace Brewster Hopper", VCard.parse(text.toByteArray())?.name)
    }

    @Test
    fun unfoldsTabContinuationsAndUnescapesValues() {
        val text = "BEGIN:VCARD\r\nVERSION:3.0\r\nFN:Long\r\n\tName\\, Esq.\r\nADR:;;1 Road\\nTown;;;;\r\nEND:VCARD\r\n"
        val card = VCard.parse(text.toByteArray())!!
        assertEquals("LongName, Esq.", card.name)
        assertEquals(listOf("1 Road\nTown"), card.addresses)
    }

    @Test
    fun takesOnlyTheFirstCard() {
        val text = "BEGIN:VCARD\nFN:One\nEND:VCARD\nBEGIN:VCARD\nFN:Two\nTEL:2\nEND:VCARD\n"
        val card = VCard.parse(text.toByteArray())!!
        assertEquals("One", card.name)
        assertEquals(emptyList<String>(), card.phones)
    }

    @Test
    fun refusesWhatIsNotAContactOrIsTooBig() {
        assertNull(VCard.parse("hello".toByteArray()))
        assertNull(VCard.parse("BEGIN:VCARD\nEND:VCARD\n".toByteArray()))
        val huge = "BEGIN:VCARD\nFN:Big\nNOTE:" + "x".repeat(VCard.MAX_BYTES) + "\nEND:VCARD\n"
        assertNull(VCard.parse(huge.toByteArray()))
    }

    @Test
    fun recognisesContactFiles() {
        assertTrue(VCard.isContactFile("Ada.vcf", "application/octet-stream"))
        assertTrue(VCard.isContactFile("card", "text/x-vcard"))
        assertTrue(VCard.isContactFile("card", "text/vcard"))
        assertFalse(VCard.isContactFile("notes.txt", "text/plain"))
    }

    @Test
    fun namesTheFileAfterTheContact() {
        assertEquals("Ada Lovelace.vcf", VCard.fileName(ada))
        assertEquals("a_b.vcf", VCard.fileName(ContactCard("a/b")))
        assertEquals("Contact.vcf", VCard.fileName(ContactCard("  ")))
    }

    @Test
    fun aHugeCardIsCutDownToSize() {
        val text = StringBuilder("BEGIN:VCARD\r\nVERSION:3.0\r\nFN:" + "N".repeat(5_000) + "\r\n")
        repeat(4_000) { text.append("TEL:$it\r\n") }
        repeat(300) { text.append("EMAIL:a$it@example.com\r\n") }
        text.append("ADR:;;" + "x".repeat(2_000) + ";;;;\r\nEND:VCARD\r\n")
        val bytes = text.toString().toByteArray()
        assertTrue(bytes.size <= VCard.MAX_BYTES)
        val card = VCard.parse(bytes)!!
        assertEquals(VCard.MAX_ENTRIES, card.phones.size)
        assertEquals(VCard.MAX_ENTRIES, card.emails.size)
        assertEquals(VCard.MAX_VALUE, card.name.length)
        assertEquals(VCard.MAX_VALUE, card.addresses.single().length)
        assertEquals("0", card.phones.first())
    }

    @Test
    fun phoneNumbersKeepTheirPauseCommas() {
        val text = VCard.build(ContactCard("Desk", phones = listOf("+1 555 0100,,123")), ContactFields())
        assertTrue(text.contains("TEL;TYPE=CELL:+1 555 0100,,123"))
        assertEquals(listOf("+1 555 0100,,123"), VCard.parse(text.toByteArray())?.phones)
    }

    @Test
    fun initialsForTheAvatar() {
        assertEquals("AL", ContactCard("Ada Lovelace").initials)
        assertEquals("É", ContactCard("élodie").initials)
        assertEquals("GH", ContactCard("Grace Brewster Hopper").initials)
        assertEquals("", ContactCard("").initials)
    }
}
