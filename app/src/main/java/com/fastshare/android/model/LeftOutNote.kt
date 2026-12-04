package com.fastshare.android.model

/**
 * Design 27 · 3: photos and videos left out of the chosen files because their location could not be removed (with
 * "Send location with photos and videos" off), shown as a note in the Send screen's files card. Kept pure so the wording
 * and when it goes away are easy to test.
 *
 * [notSent]: the files were taken out of a choice already made (the switch turned off, a waiting share), so they "weren't
 * sent" rather than "weren't added".
 */
data class LeftOutNote(val photos: Int, val videos: Int, val noSpace: Boolean = false, val notSent: Boolean = false) {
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
        val what = if (notSent) "sent" else "added"
        return if (one) "$reason its location, so it wasn't $what. It stays on your phone."
        else "$reason their location, so they weren't $what. They stay on your phone."
    }

    /** Title and body on one line, for places with room for a single line of text. */
    val line: String get() = "$title. $body"

    /** What can happen to the note. Only closing it, choosing files again or clearing the choice removes it. */
    sealed interface Event {
        /** The person tapped the note's ×. */
        data object Closed : Event
        /** New files were chosen: their own note (or none) takes the old one's place. */
        data class Chosen(val note: LeftOutNote?) : Event
        /** More photos or videos were left out without a new choice (the switch turned off, a recent photo tapped): they add up. */
        data class LeftOut(val note: LeftOutNote) : Event
        /** The chosen files were cleared (Cancel). */
        data object SelectionCleared : Event
        data object Sent : Event
        data object SendDone : Event
        data object Error : Event
        data object StatusChanged : Event
    }

    /** How a new choice of files ended. */
    enum class SelectionPath {
        /** It became the chosen files. */
        Chosen,
        /** It joined the send that is running. */
        JoinedRunningSend,
        /** It waits in line for its device. */
        HeldForDevice,
        /** A transfer is running: it was refused, to be shared again later. */
        Busy,
    }

    /** Where a choice's note goes: [note] is the Send screen's note afterwards, [added] what to add to the running send's notice. */
    data class Routed(val note: LeftOutNote?, val added: LeftOutNote?)

    /** What a waiting share's cleaning leaves: the Send screen's note, and a message for when it isn't (or no longer) on screen. */
    /** The chosen files after the location switch's cleaning, the note, and whether unused copies may be deleted now. */
    data class Remapped<F>(val files: List<F>, val note: LeftOutNote?, val deleteUnused: Boolean)

    data class ShareResult(val note: LeftOutNote?, val message: String?)

    companion object {
        /** A note for what was left out, or null when nothing was. */
        fun of(photos: Int, videos: Int, noSpace: Boolean = false): LeftOutNote? =
            if (photos + videos > 0) LeftOutNote(photos, videos, noSpace) else null

        /** The note after [event]: it stays until closed, replaced by a new choice, or the choice is cleared. */
        fun after(current: LeftOutNote?, event: Event): LeftOutNote? = when (event) {
            Event.Closed, Event.SelectionCleared -> null
            is Event.Chosen -> event.note
            is Event.LeftOut -> current + event.note
            Event.Sent, Event.SendDone, Event.Error, Event.StatusChanged -> current
        }

        /** Every way a choice ends says what of it was left out: none drops [leftOut]. */
        fun route(path: SelectionPath, current: LeftOutNote?, leftOut: LeftOutNote?): Routed = when (path) {
            SelectionPath.Chosen -> Routed(after(current, Event.Chosen(leftOut)), null)
            SelectionPath.JoinedRunningSend -> Routed(current, leftOut)
            SelectionPath.HeldForDevice, SelectionPath.Busy ->
                Routed(if (leftOut != null) after(current, Event.LeftOut(leftOut)) else current, null)
        }

        /**
         * The location switch's cleaning of the chosen [files] ended: [replaced] maps a file's [key] to its new version, or
         * null for one left out. The files are swapped (even while a receive runs) unless a send is moving them ([sending]).
         * [leftOut] is added to the note only when the swap really takes a file out, so the same photo is never counted twice.
         * Unused copies may be deleted only when nothing is [busy].
         */
        fun <F, K> remapped(busy: Boolean, sending: Boolean, files: List<F>, key: (F) -> K, replaced: Map<K, F?>,
                            current: LeftOutNote?, leftOut: LeftOutNote?): Remapped<F> {
            if (sending) return Remapped(files, current, deleteUnused = false)
            val takesOut = files.any { key(it).let { k -> k in replaced && replaced[k] == null } }
            return Remapped(
                files.mapNotNull { key(it).let { k -> if (k in replaced) replaced[k] else it } },
                if (leftOut != null && takesOut) after(current, Event.LeftOut(leftOut)) else current,
                deleteUnused = !busy,
            )
        }

        /** Of [chosen] files none of which could be chosen, those that couldn't be read (the rest were left out for location). */
        fun unreadable(chosen: Int, leftOut: LeftOutNote?): Int = (chosen - (leftOut?.count ?: 0)).coerceAtLeast(0)

        /** The running send's notice for added files left out: unreadable ones and those left out for their location. */
        fun addedNotice(unreadable: Int, noLocation: LeftOutNote?): String? =
            listOfNotNull(AddedFilesCopy.leftOut(unreadable), noLocation?.line).joinToString(" ").ifEmpty { null }

        /**
         * A waiting share whose photos and videos were cleaned and [leftOut] some. Shown in the note only when the share is
         * still the [chosen] files; otherwise it is said in the message. [nothingSentTo] names the device when nothing was left.
         */
        fun forWaitingShare(current: LeftOutNote?, leftOut: LeftOutNote?, chosen: Boolean, nothingSentTo: String?): ShareResult {
            val unsent = leftOut?.copy(notSent = true)
            val nothing = nothingSentTo?.let { "Nothing was sent to $it." }
            return if (chosen) ShareResult(if (unsent != null) after(current, Event.LeftOut(unsent)) else current, nothing)
            else ShareResult(current, listOfNotNull(unsent?.line, nothing).joinToString(" ").ifEmpty { null })
        }
    }
}

/** Two notes together: the counts add up, and either one's lack of space (or files not sent) is said. */
operator fun LeftOutNote?.plus(other: LeftOutNote): LeftOutNote =
    if (this == null) other else LeftOutNote(photos + other.photos, videos + other.videos, noSpace || other.noSpace, notSent || other.notSent)

/**
 * What the running send had to leave out of the files added to it: [unreadable] files, photos and videos left out for
 * their location ([noLocation]), and a plain [aside] such as a folder's location notice. Kept as one tally so the notice
 * is always built from all of it, never from part of it.
 */
data class AddedLeftOut(val unreadable: Int = 0, val noLocation: LeftOutNote? = null, val aside: String? = null) {
    fun add(unreadable: Int = 0, noLocation: LeftOutNote? = null, aside: String? = null): AddedLeftOut = AddedLeftOut(
        this.unreadable + unreadable.coerceAtLeast(0),
        if (noLocation != null) this.noLocation + noLocation else this.noLocation,
        aside ?: this.aside,
    )

    /** The running send's notice, or null when nothing was left out. */
    val notice: String? get() =
        listOfNotNull(LeftOutNote.addedNotice(unreadable, noLocation), aside).joinToString(" ").ifEmpty { null }
}
