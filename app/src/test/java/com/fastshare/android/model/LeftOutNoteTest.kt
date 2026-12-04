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

    @Test fun moreLeftOutWithoutANewChoiceReplacesIt() {
        // The location switch turned off, or a recent photo tapped that couldn't be cleaned.
        val other = LeftOutNote(1, 0)
        assertEquals(other, LeftOutNote.after(note, LeftOutNote.Event.LeftOut(other)))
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
}
