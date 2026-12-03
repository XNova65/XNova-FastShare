package com.fastshare.android.model

import com.fastshare.android.network.TrustedDevice
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ShareTargetsTest {
    private fun device(letter: Char, name: String, pairedAt: Long = 0L) =
        TrustedDevice(letter.toString().repeat(64), name, pairedAt, "192.168.0.10", 39771, linkSecret = "e".repeat(64))

    private fun sent(peer: String, time: Long, received: Boolean = false) =
        HistoryEntry(time, received, peer, "a.txt", "text/plain", 1, 10, null, null)

    private val key = "one".toByteArray()

    private val desk = device('a', "Desk PC", pairedAt = 10)
    private val laptop = device('b', "Laptop", pairedAt = 20)
    private val phone = device('c', "Galaxy M35", pairedAt = 30)
    private val tablet = device('d', "Tablet", pairedAt = 40)
    private val old = device('f', "Old PC", pairedAt = 5)

    @Test fun theDeviceSentToMostRecentlyComesFirst() {
        val history = listOf(sent("Desk PC", 300), sent("Laptop", 500), sent("Desk PC", 400))
        assertEquals(listOf(laptop, desk), ShareTargets.rank(listOf(desk, laptop), history))
    }

    @Test fun devicesNeverSentToFollowNewestPairingFirst() {
        assertEquals(listOf(old, tablet, phone, laptop), ShareTargets.rank(listOf(old, laptop, phone, tablet), listOf(sent("Old PC", 1))))
    }

    @Test fun receivedFilesAndUnpairedNamesDoNotCount() {
        val history = listOf(sent("Desk PC", 900, received = true), sent("Someone else", 800), sent("laptop", 100))
        assertEquals(listOf(laptop, desk), ShareTargets.rank(listOf(desk, laptop), history))
    }

    @Test fun atMostFourAndFewerWhenAndroidAllowsFewer() {
        val all = listOf(desk, laptop, phone, tablet, old)
        assertEquals(listOf(tablet, phone, laptop, desk), ShareTargets.rank(all, emptyList()))
        assertEquals(listOf(tablet, phone), ShareTargets.rank(all, emptyList(), limit = 2))
        assertEquals(emptyList<TrustedDevice>(), ShareTargets.rank(emptyList(), emptyList()))
    }

    @Test fun theIdStaysTheSameAndGivesNothingAway() {
        val id = ShareTargets.idOf(key, desk.fingerprint)
        assertEquals(id, ShareTargets.idOf(key, desk.fingerprint))
        assertEquals(id, ShareTargets.idOf(key, desk.copy(name = "New name", address = "10.0.0.2").fingerprint))
        assertNotEquals(id, ShareTargets.idOf(key, laptop.fingerprint))
        assertEquals(16, id.length)
        assertFalse(desk.fingerprint.contains(id))
        assertFalse(id.contains(desk.address!!))
        assertFalse(desk.linkSecret!!.contains(id))
    }

    @Test fun anotherAppCannotWorkOutAnIdWithoutThisPhonesKey() {
        val forged = ShareTargets.idOf("another".toByteArray(), desk.fingerprint)
        assertNotEquals(ShareTargets.idOf(key, desk.fingerprint), forged)
        assertNull(ShareTargets.match(key, forged, listOf(desk)))
    }

    @Test fun theChosenDeviceIsFoundByItsId() {
        val paired = listOf(desk, laptop, phone)
        paired.forEach { assertEquals(it, ShareTargets.match(key, ShareTargets.idOf(key, it.fingerprint), paired)) }
    }

    @Test fun unknownAndStaleIdsMatchNothing() {
        val paired = listOf(desk, laptop)
        assertNull("no longer paired", ShareTargets.match(key, ShareTargets.idOf(key, phone.fingerprint), paired))
        assertNull("the fingerprint is not an id", ShareTargets.match(key, desk.fingerprint, paired))
        listOf(null, "", " ", "x".repeat(100_000), ShareTargets.idOf(key, desk.fingerprint).uppercase() + "0", ShareTargets.idOf(key, desk.fingerprint).dropLast(1))
            .forEach { assertNull(ShareTargets.match(key, it, paired)) }
        assertNull(ShareTargets.match(key, ShareTargets.idOf(key, desk.fingerprint), emptyList()))
    }

    @Test fun oneOfSeveralNamesakesIsStillTheOneChosen() {
        val twin = device('b', "Desk PC")
        assertTrue(ShareTargets.match(key, ShareTargets.idOf(key, twin.fingerprint), listOf(desk, twin)) === twin)
    }

    @Test fun sharingWhileSendingJoinsOnlyWhenItGoesToTheSameCertificate() {
        assertTrue("a plain share", ShareTargets.joins(null, listOf(desk.fingerprint)))
        assertTrue("no send running", ShareTargets.joins(desk.fingerprint, emptyList()))
        assertTrue(ShareTargets.joins(desk.fingerprint, listOf(desk.fingerprint)))
        assertFalse(ShareTargets.joins(desk.fingerprint, listOf(laptop.fingerprint)))
        assertFalse("the other one would get it too", ShareTargets.joins(desk.fingerprint, listOf(desk.fingerprint, laptop.fingerprint)))
        assertFalse("a device whose certificate is not known", ShareTargets.joins(desk.fingerprint, listOf(null)))
        assertFalse("the announced id is not the certificate", ShareTargets.joins(desk.fingerprint, listOf(desk.deviceId)))
    }

    @Test fun theWaitingMessageNamesTheDeviceBeingSentTo() {
        assertEquals("Waiting for the send to Laptop to finish", ShareTargets.waitingFor(listOf("Laptop")))
        assertEquals("Waiting for the current send to finish", ShareTargets.waitingFor(listOf("Laptop", "Desk PC")))
        assertEquals("Waiting for the current send to finish", ShareTargets.waitingFor(emptyList()))
    }

    @Test fun aShareIsHandledOnlyWhenItIsNew() {
        assertTrue(ShareTargets.isNewShare(restored = false, fromRecents = false, handled = false))
        assertFalse("the screen was rebuilt", ShareTargets.isNewShare(restored = true, fromRecents = false, handled = false))
        assertFalse("reopened from Recents", ShareTargets.isNewShare(restored = false, fromRecents = true, handled = false))
        assertFalse("already handled", ShareTargets.isNewShare(restored = false, fromRecents = false, handled = true))
    }

    @Test fun aWaitingShareSaysHowManyFilesAndForWhom() {
        assertEquals("Waiting: 1 file for Laptop", ShareTargets.waitingLine(1, "Laptop"))
        assertEquals("Waiting: 3 files for Desk PC", ShareTargets.waitingLine(3, "Desk PC"))
    }

    @Test fun sharesThatWereWaitingWhenFastShareEndedAreMentionedOnce() {
        val note = ShareTargets.unsentNote(listOf("Laptop" to 1, "Desk PC" to 3))
        assertFalse(note.contains("content://"))
        assertEquals("1 file for Laptop wasn't sent. Share it again.\n3 files for Desk PC weren't sent. Share them again.",
            ShareTargets.unsentMessage(note))
        assertNull(ShareTargets.unsentMessage(ShareTargets.unsentNote(emptyList())))
        assertNull(ShareTargets.unsentMessage(null))
        listOf("", "not json", "[{\"name\":5}]", "{}").forEach { assertNull(it, ShareTargets.unsentMessage(it)) }
    }

    @Test fun aWaitingShareWhoseDeviceIsNotFoundSaysItKeepsWaiting() {
        assertEquals("Laptop isn't nearby right now. Your files are waiting for it.", ShareTargets.stillWaiting("Laptop"))
    }

    @Test fun theSavedNoteIsSmallWhateverIsWaiting() {
        val many = (1..30).map { "Device $it" to it }
        val message = ShareTargets.unsentMessage(ShareTargets.unsentNote(many))!!
        assertEquals(ShareTargets.UNSENT_LIMIT, message.lines().size)
        assertTrue(message.lines().first().startsWith("1 file for Device 1 "))
        val long = ShareTargets.unsentMessage(ShareTargets.unsentNote(listOf("x".repeat(500) to 2)))!!
        assertEquals("2 files for ${"x".repeat(ShareTargets.UNSENT_NAME_LIMIT)} weren't sent. Share them again.", long)
    }

    @Test fun notesFromSeveralRestartsAddUpUntilShownAndStaySmall() {
        val first = ShareTargets.unsentNote(listOf("Laptop" to 1))
        val second = ShareTargets.unsentNote(listOf("Desk PC" to 2))
        assertEquals("1 file for Laptop wasn't sent. Share it again.\n2 files for Desk PC weren't sent. Share them again.",
            ShareTargets.unsentMessage(ShareTargets.mergeUnsent(first, second)))
        assertEquals(first, ShareTargets.mergeUnsent(first, null))
        assertEquals(first, ShareTargets.mergeUnsent(null, first))
        assertEquals(first, ShareTargets.mergeUnsent("damaged", first))
        assertNull(ShareTargets.mergeUnsent(null, ShareTargets.unsentNote(emptyList())))
        assertNull(ShareTargets.mergeUnsent(null, null))
        val full = ShareTargets.unsentNote((1..20).map { "Old $it" to 1 })
        val merged = ShareTargets.unsentMessage(ShareTargets.mergeUnsent(full, second))!!
        assertEquals(ShareTargets.UNSENT_LIMIT, merged.lines().size)
        assertTrue("the newest are kept", merged.lines().last().contains("Desk PC"))
    }
}
