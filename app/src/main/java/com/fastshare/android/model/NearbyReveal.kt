package com.fastshare.android.model

/**
 * When the Send tab scrolls the Nearby devices row into view above the floating tab bar.
 *
 * Once per selection: when files are first chosen, and once more if the devices themselves first
 * appear while those files are still chosen (the row turns from "Looking for devices" into the
 * devices to tap). Never again for the same selection, so it can't fight the person's own scrolling.
 */
object NearbyReveal {
    /** What has been done for the current selection. */
    data class Memory(val chosen: Boolean = false, val shownDevices: Boolean = false)

    /** The new memory, and whether to scroll the row into view now. */
    fun next(memory: Memory, filesChosen: Boolean, devicesShown: Boolean): Pair<Memory, Boolean> = when {
        !filesChosen -> Memory() to false
        !memory.chosen -> Memory(chosen = true, shownDevices = devicesShown) to true
        devicesShown && !memory.shownDevices -> memory.copy(shownDevices = true) to true
        else -> memory to false
    }
}
