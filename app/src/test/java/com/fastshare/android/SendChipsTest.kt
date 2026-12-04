package com.fastshare.android

import org.junit.Assert.assertEquals
import org.junit.Test

class SendChipsTest {
    private fun chips(noFiles: Boolean = true, busy: Boolean = false, contactDraft: Boolean = false, paired: Boolean = true) =
        sendChipsFor(noFiles = noFiles, busy = busy, contactDraft = contactDraft, paired = paired)

    @Test
    fun nothingChosenAndPairedShowsAllThreeInOrder() {
        assertEquals(listOf(SendChip.Folder, SendChip.Contact, SendChip.Clipboard), chips())
    }

    @Test
    fun noPairedDeviceHidesOnlyClipboard() {
        assertEquals(listOf(SendChip.Folder, SendChip.Contact), chips(paired = false))
    }

    @Test
    fun aContactBeingDraftedHidesOnlyContact() {
        assertEquals(listOf(SendChip.Folder, SendChip.Clipboard), chips(contactDraft = true))
        assertEquals(listOf(SendChip.Folder), chips(contactDraft = true, paired = false))
    }

    @Test
    fun filesChosenOrBusyHidesTheWholeRow() {
        assertEquals(emptyList<SendChip>(), chips(noFiles = false))
        assertEquals(emptyList<SendChip>(), chips(busy = true))
        assertEquals(emptyList<SendChip>(), chips(noFiles = false, busy = true, contactDraft = true, paired = false))
    }

    @Test
    fun everyChipSaysWhatItSendsToTalkBack() {
        assertEquals("Folder", SendChip.Folder.label)
        assertEquals("Contact", SendChip.Contact.label)
        assertEquals("Clipboard", SendChip.Clipboard.label)
        assertEquals("Send a whole folder", SendChip.Folder.spoken)
        assertEquals("Send a contact", SendChip.Contact.spoken)
        assertEquals("Send clipboard", SendChip.Clipboard.spoken)
    }
}
