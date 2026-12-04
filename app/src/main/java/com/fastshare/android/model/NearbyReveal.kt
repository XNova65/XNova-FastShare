package com.fastshare.android.model

/**
 * When the Send tab scrolls the Nearby devices row into view above the floating tab bar.
 *
 * Once per selection: when files are first chosen, and once more if the devices themselves first
 * appear while those files are still chosen (the row turns from "Looking for devices" into the
 * devices to tap). Never again for the same selection, never while a send runs or the done view
 * shows, and never after the person has scrolled the tab themselves during the selection.
 */
object NearbyReveal {
    /** What has been seen and done for the current selection. Kept across tab switches and rotation. */
    data class Memory(val chosen: Boolean = false, val shownDevices: Boolean = false, val userScrolled: Boolean = false)

    /**
     * The new memory, and whether to scroll the row into view now. When [mayScroll] is false (a send
     * running, or the done view), what was seen is still recorded so it doesn't scroll later for it.
     */
    fun next(memory: Memory, filesChosen: Boolean, devicesShown: Boolean, mayScroll: Boolean): Pair<Memory, Boolean> {
        val (next, wanted) = when {
            !filesChosen -> Memory() to false
            !memory.chosen -> Memory(chosen = true, shownDevices = devicesShown) to true
            devicesShown && !memory.shownDevices -> memory.copy(shownDevices = true) to true
            else -> memory to false
        }
        return next to (wanted && mayScroll && !next.userScrolled)
    }

    /** The person dragged the tab: no more automatic scrolls for this selection. */
    fun dragged(memory: Memory): Memory = if (memory.chosen) memory.copy(userScrolled = true) else memory

    /** Checked again just before scrolling, since a drag may have come in while waiting. */
    fun mayStillScroll(memory: Memory): Boolean = memory.chosen && !memory.userScrolled

    /**
     * How tall a box, from the row's top, to bring into view. Normally the row plus the bar's room below it;
     * when that is taller than the screen (landscape, several lines of devices) the box ends where the row's
     * top sits [keepAbove] below the top of the screen, so the card's "Nearby devices" title stays in view.
     */
    fun revealHeight(row: Float, room: Float, viewport: Float, keepAbove: Float): Float {
        val wanted = row + room
        if (viewport <= 0f || wanted <= viewport) return wanted
        return maxOf(1f, viewport - keepAbove)
    }

    fun save(memory: Memory): List<Boolean> = listOf(memory.chosen, memory.shownDevices, memory.userScrolled)

    fun restore(saved: List<Boolean>): Memory = Memory(
        chosen = saved.getOrElse(0) { false }, shownDevices = saved.getOrElse(1) { false }, userScrolled = saved.getOrElse(2) { false },
    )
}
