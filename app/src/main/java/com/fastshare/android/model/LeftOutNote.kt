package com.fastshare.android.model

/**
 * Design 27 · 3: photos and videos left out of the chosen files because their location could not be removed (with
 * "Send location with photos and videos" off), shown as a note in the Send screen's files card. Kept pure so the wording
 * and when it goes away are easy to test.
 */
data class LeftOutNote(val photos: Int, val videos: Int, val noSpace: Boolean = false) {
    val count: Int get() = photos + videos

    /** "1 video left out", "2 photos left out", "3 photos and videos left out". */
    val title: String get() = when {
        photos > 0 && videos > 0 -> "$count photos and videos left out"
        videos > 0 -> if (videos == 1) "1 video left out" else "$videos videos left out"
        else -> if (photos == 1) "1 photo left out" else "$photos photos left out"
    }

    val body: String get() {
        val one = count == 1
        val reason = if (noSpace) "There wasn't enough free space to remove" else "Couldn't remove"
        return if (one) "$reason its location, so it wasn't added. It stays on your phone."
        else "$reason their location, so they weren't added. They stay on your phone."
    }

    /** Title and body on one line, for places with room for a single line of text. */
    val line: String get() = "$title. $body"

    /** What can happen to the note. Only closing it, choosing files again or clearing the choice changes it. */
    sealed interface Event {
        /** The person tapped the note's ×. */
        data object Closed : Event
        /** New files were chosen: their own note (or none) takes the old one's place. */
        data class Chosen(val note: LeftOutNote?) : Event
        /** More photos or videos were left out without a new choice (the switch turned off, a recent photo tapped). */
        data class LeftOut(val note: LeftOutNote) : Event
        /** The chosen files were cleared (Cancel). */
        data object SelectionCleared : Event
        data object Sent : Event
        data object SendDone : Event
        data object Error : Event
        data object StatusChanged : Event
    }

    companion object {
        /** A note for what was left out, or null when nothing was. */
        fun of(photos: Int, videos: Int, noSpace: Boolean = false): LeftOutNote? =
            if (photos + videos > 0) LeftOutNote(photos, videos, noSpace) else null

        /** The note after [event]: it stays until closed, replaced by a new choice, or the choice is cleared. */
        fun after(current: LeftOutNote?, event: Event): LeftOutNote? = when (event) {
            Event.Closed, Event.SelectionCleared -> null
            is Event.Chosen -> event.note
            is Event.LeftOut -> event.note
            Event.Sent, Event.SendDone, Event.Error, Event.StatusChanged -> current
        }
    }
}

/** Two notes together: the counts add up, and either one's lack of space is said. */
operator fun LeftOutNote?.plus(other: LeftOutNote): LeftOutNote =
    if (this == null) other else LeftOutNote(photos + other.photos, videos + other.videos, noSpace || other.noSpace)
