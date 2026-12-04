package com.fastshare.android.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

/** Design 27 · 3: the note on the Send screen when photos or videos were left out because their location stayed. */
class LeftOutNoteTest {
    @Test fun titleFollowsTheCountsAndKinds() {
        assertEquals("1 video left out", LeftOutNote(photos = 0, videos = 1).title)
        assertEquals("2 videos left out", LeftOutNote(photos = 0, videos = 2).title)
        assertEquals("1 photo left out", LeftOutNote(photos = 1, videos = 0).title)
        assertEquals("4 photos left out", LeftOutNote(photos = 4, videos = 0).title)
        assertEquals("3 photos and videos left out", LeftOutNote(photos = 2, videos = 1).title)
        assertEquals("2 photos and videos left out", LeftOutNote(photos = 1, videos = 1).title)
    }

    @Test fun bodyIsSingularForOneAndPluralForMore() {
        assertEquals("Couldn't remove its location, so it wasn't added. It stays on your phone.", LeftOutNote(1, 0).body)
        assertEquals("Couldn't remove its location, so it wasn't added. It stays on your phone.", LeftOutNote(0, 1).body)
        assertEquals("Couldn't remove their location, so they weren't added. They stay on your phone.", LeftOutNote(0, 2).body)
        assertEquals("Couldn't remove their location, so they weren't added. They stay on your phone.", LeftOutNote(1, 1).body)
    }

    @Test fun bodySaysWhenTheReasonWasNoFreeSpace() {
        assertEquals("There wasn't enough free space to remove its location, so it wasn't added. It stays on your phone.",
            LeftOutNote(0, 1, noSpace = true).body)
        assertEquals("There wasn't enough free space to remove their location, so they weren't added. They stay on your phone.",
            LeftOutNote(3, 0, noSpace = true).body)
    }

    @Test fun oneLineJoinsTitleAndBody() {
        assertEquals("1 video left out. Couldn't remove its location, so it wasn't added. It stays on your phone.", LeftOutNote(0, 1).line)
    }

    @Test fun nothingLeftOutMeansNoNote() {
        assertNull(LeftOutNote.of(photos = 0, videos = 0))
        assertEquals(LeftOutNote(1, 2, noSpace = true), LeftOutNote.of(1, 2, noSpace = true))
    }

    @Test fun addingUpKeepsTheKindsAndTheSpaceReason() {
        assertEquals(LeftOutNote(3, 1, noSpace = true), LeftOutNote(2, 0) + LeftOutNote(1, 1, noSpace = true))
        assertEquals(LeftOutNote(0, 1), null + LeftOutNote(0, 1))
    }

    private val note = LeftOutNote(0, 1)

    @Test fun closingTheNoteRemovesIt() {
        assertNull(LeftOutNote.after(note, LeftOutNote.Event.Closed))
    }

    @Test fun aNewSelectionReplacesIt() {
        val other = LeftOutNote(2, 0)
        assertEquals(other, LeftOutNote.after(note, LeftOutNote.Event.Chosen(other)))
        // New files chosen with nothing left out: the old note goes.
        assertNull(LeftOutNote.after(note, LeftOutNote.Event.Chosen(null)))
    }

    @Test fun clearingTheSelectionRemovesIt() {
        assertNull(LeftOutNote.after(note, LeftOutNote.Event.SelectionCleared))
    }

    @Test fun moreLeftOutWithoutANewChoiceAddsUp() {
        // The location switch turned off, or a recent photo tapped that couldn't be cleaned: 3 photos and then 1 more is 4.
        val three = LeftOutNote(3, 0)
        assertEquals("4 photos left out", LeftOutNote.after(three, LeftOutNote.Event.LeftOut(LeftOutNote(1, 0)))!!.title)
        assertEquals(LeftOutNote(1, 0), LeftOutNote.after(null, LeftOutNote.Event.LeftOut(LeftOutNote(1, 0))))
    }

    // Review 1: every way a choice can end says what was left out; none drops it.
    private val left = LeftOutNote(0, 1, noSpace = true)

    @Test fun aChoiceThatBecomesTheSelectionReplacesTheNote() {
        assertEquals(LeftOutNote.Routed(left, null), LeftOutNote.route(LeftOutNote.SelectionPath.Chosen, note, left))
        assertEquals(LeftOutNote.Routed(null, null), LeftOutNote.route(LeftOutNote.SelectionPath.Chosen, note, null))
    }

    @Test fun aChoiceJoiningTheRunningSendGoesToTheAddedNotice() {
        assertEquals(LeftOutNote.Routed(note, left), LeftOutNote.route(LeftOutNote.SelectionPath.JoinedRunningSend, note, left))
    }

    @Test fun aChoiceHeldForItsDeviceAddsToTheNote() {
        assertEquals(LeftOutNote.Routed(note + left, null), LeftOutNote.route(LeftOutNote.SelectionPath.HeldForDevice, note, left))
        assertEquals(LeftOutNote.Routed(note, null), LeftOutNote.route(LeftOutNote.SelectionPath.HeldForDevice, note, null))
    }

    @Test fun aChoiceRefusedWhileBusyAddsToTheNote() {
        assertEquals(LeftOutNote.Routed(left, null), LeftOutNote.route(LeftOutNote.SelectionPath.Busy, null, left))
    }

    // Review 2: files shared into a running send that were all left out keep their kinds and reason.
    @Test fun addedFilesAllLeftOutCountOnlyTheUnreadableAsUnreadable() {
        assertEquals(1, LeftOutNote.unreadable(chosen = 3, leftOut = LeftOutNote(1, 1)))
        assertEquals(3, LeftOutNote.unreadable(chosen = 3, leftOut = null))
        assertEquals(0, LeftOutNote.unreadable(chosen = 1, leftOut = LeftOutNote(0, 1)))
    }

    @Test fun addedNoticeSaysBothReasons() {
        assertEquals("1 added file couldn't be read and was left out. 1 video left out. There wasn't enough free space to remove its location, so it wasn't added. It stays on your phone.",
            LeftOutNote.addedNotice(1, LeftOutNote(0, 1, noSpace = true)))
        assertEquals("1 video left out. Couldn't remove its location, so it wasn't added. It stays on your phone.", LeftOutNote.addedNotice(0, LeftOutNote(0, 1)))
        assertNull(LeftOutNote.addedNotice(0, null))
    }

    // Review 4: a waiting share's note goes on screen only if that share is still the chosen files.
    @Test fun aChosenWaitingShareAddsItsNote() {
        assertEquals(LeftOutNote.ShareResult(note + left.copy(notSent = true), null),
            LeftOutNote.forWaitingShare(note, left, chosen = true, nothingSentTo = null))
    }

    @Test fun aWaitingShareNoLongerChosenSaysItInItsMessage() {
        val result = LeftOutNote.forWaitingShare(note, LeftOutNote(0, 1), chosen = false, nothingSentTo = null)
        assertSame(note, result.note)
        assertEquals("1 video left out. Couldn't remove its location, so it wasn't sent. It stays on your phone.", result.message)
    }

    @Test fun aWaitingShareWithNothingLeftSaysNothingWasSent() {
        assertEquals(LeftOutNote.ShareResult(LeftOutNote(2, 0, notSent = true), "Nothing was sent to Office PC."),
            LeftOutNote.forWaitingShare(null, LeftOutNote(2, 0), chosen = true, nothingSentTo = "Office PC"))
        assertEquals(LeftOutNote.ShareResult(null,
            "2 photos left out. Couldn't remove their location, so they weren't sent. They stay on your phone. Nothing was sent to Office PC."),
            LeftOutNote.forWaitingShare(null, LeftOutNote(2, 0), chosen = false, nothingSentTo = "Office PC"))
    }

    // Review 7: files taken out of a choice already made (switch turned off, a waiting share) weren't sent, not "added".
    @Test fun filesTakenOutOfAChoiceWerentSent() {
        assertEquals("Couldn't remove its location, so it wasn't sent. It stays on your phone.", LeftOutNote(0, 1, notSent = true).body)
        assertEquals("There wasn't enough free space to remove their location, so they weren't sent. They stay on your phone.",
            LeftOutNote(1, 1, noSpace = true, notSent = true).body)
        // The approved design's case is unchanged.
        assertEquals("Couldn't remove its location, so it wasn't added. It stays on your phone.", LeftOutNote(0, 1).body)
    }

    @Test fun sendingErrorsAndStatusChangesKeepIt() {
        assertSame(note, LeftOutNote.after(note, LeftOutNote.Event.Sent))
        assertSame(note, LeftOutNote.after(note, LeftOutNote.Event.Error))
        assertSame(note, LeftOutNote.after(note, LeftOutNote.Event.StatusChanged))
        assertSame(note, LeftOutNote.after(note, LeftOutNote.Event.SendDone))
    }

    @Test fun uiStateStartsWithoutANoteAndKeepsItApartFromErrors() {
        val state = UiState(leftOutNote = note, error = "Couldn't connect")
        assertEquals(note, state.copy(error = null, status = "Ready").leftOutNote)
        assertNull(UiState().leftOutNote)
    }
    @Test fun addedTallyKeepsUnreadableWhenLocationLeftOutComesLater() {
        // A share joined the running send with 1 unreadable file; a later added part left a video out for its location.
        val tally = AddedLeftOut().add(unreadable = 1).add(noLocation = LeftOutNote(0, 1))
        assertEquals("1 added file couldn't be read and was left out. 1 video left out. Couldn't remove its location, so it wasn't added. It stays on your phone.",
            tally.notice)
    }

    @Test fun addedTallyAddsUpEachKind() {
        val tally = AddedLeftOut().add(unreadable = 2, noLocation = LeftOutNote(1, 0)).add(unreadable = 1, noLocation = LeftOutNote(0, 1))
        assertEquals(AddedLeftOut(unreadable = 3, noLocation = LeftOutNote(1, 1)), tally)
        assertEquals("3 added files couldn't be read and were left out. 2 photos and videos left out. Couldn't remove their location, so they weren't added. They stay on your phone.",
            tally.notice)
    }

    @Test fun addedTallyKeepsItsAsideAfterLaterCounts() {
        val tally = AddedLeftOut().add(aside = "Folder photos keep their location.").add(unreadable = 1)
        assertEquals("1 added file couldn't be read and was left out. Folder photos keep their location.", tally.notice)
        assertEquals("Folder photos keep their location.", AddedLeftOut().add(aside = "Folder photos keep their location.").notice)
        assertEquals("1 video left out. Couldn't remove its location, so it wasn't added. It stays on your phone. Folder photos keep their location.",
            AddedLeftOut().add(aside = "Folder photos keep their location.").add(noLocation = LeftOutNote(0, 1)).notice)
    }

    @Test fun emptyAddedTallyHasNoNotice() {
        assertNull(AddedLeftOut().notice)
        assertNull(AddedLeftOut().add(unreadable = 0, noLocation = null, aside = null).notice)
    }
    @Test fun remapSwapsTheFilesDuringAReceive() {
        val note = LeftOutNote(1, 0, notSent = true)
        // "b" could not be cleaned (left out), "a" became its copy; a receive is running but no send.
        val r = LeftOutNote.remapped(busy = true, sending = false, files = listOf("a", "b", "c"), key = { it },
            replaced = mapOf("a" to "a'", "b" to null), current = null, leftOut = note)
        assertEquals(listOf("a'", "c"), r.files)
        assertEquals(note, r.note)
        assertEquals(false, r.deleteUnused)
    }

    @Test fun remapWhenIdleSwapsAndMayDeleteCopies() {
        val r = LeftOutNote.remapped(busy = false, sending = false, files = listOf("a"), key = { it },
            replaced = mapOf("a" to "a'"), current = null, leftOut = null)
        assertEquals(listOf("a'"), r.files)
        assertNull(r.note)
        assertEquals(true, r.deleteUnused)
    }

    @Test fun remapLeavesARunningSendAlone() {
        val older = LeftOutNote(0, 1)
        val r = LeftOutNote.remapped(busy = true, sending = true, files = listOf("a", "b"), key = { it },
            replaced = mapOf("a" to "a'", "b" to null), current = older, leftOut = LeftOutNote(1, 0, notSent = true))
        assertEquals(listOf("a", "b"), r.files)
        assertSame(older, r.note)
        assertEquals(false, r.deleteUnused)
    }

    @Test fun cleaningTwiceDoesNotAddTheNoteTwice() {
        val note = LeftOutNote(1, 0, notSent = true)
        val first = LeftOutNote.remapped(busy = true, sending = false, files = listOf("p"), key = { it },
            replaced = mapOf("p" to null), current = null, leftOut = note)
        assertEquals(emptyList<String>(), first.files)
        // The same photo reported again (a second cleaning of the same choice): it is no longer chosen, so it isn't counted again.
        val second = LeftOutNote.remapped(busy = false, sending = false, files = first.files, key = { it },
            replaced = mapOf("p" to null), current = first.note, leftOut = note)
        assertEquals(note, second.note)
    }
}
