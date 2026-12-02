package com.fastshare.android.model

import com.fastshare.android.network.TrustedDevice

/** Where "Send clipboard" sends to. Pure, so it is easy to test. */
object LastTarget {
    /**
     * The paired device you last sent something to (History keeps its name), else the first paired PC, else null.
     * Received transfers don't count: sending text back to whoever just sent you something is not the rule here.
     */
    fun pick(trusted: List<TrustedDevice>, history: List<HistoryEntry>): TrustedDevice? {
        history.asSequence().filter { !it.received }.sortedByDescending { it.time }.forEach { entry ->
            trusted.firstOrNull { it.name.equals(entry.peer, ignoreCase = true) }?.let { return it }
        }
        return trusted.firstOrNull { it.platform != "android" }
    }
}

/** What "Send clipboard" does with what was copied. */
sealed interface ClipboardPlan {
    data object NothingCopied : ClipboardPlan
    data object NoDevice : ClipboardPlan
    data object TooLong : ClipboardPlan
    data class Send(val device: TrustedDevice, val text: String) : ClipboardPlan
}

object ClipboardSend {
    fun plan(text: String?, trusted: List<TrustedDevice>, history: List<HistoryEntry>): ClipboardPlan {
        if (text.isNullOrBlank()) return ClipboardPlan.NothingCopied
        if (text.toByteArray(Charsets.UTF_8).size > TextShare.MAX_BYTES) return ClipboardPlan.TooLong
        val device = LastTarget.pick(trusted, history) ?: return ClipboardPlan.NoDevice
        return ClipboardPlan.Send(device, text)
    }

    fun message(plan: ClipboardPlan): String = when (plan) {
        ClipboardPlan.NothingCopied -> "Nothing copied"
        ClipboardPlan.NoDevice -> "Pair a device first"
        ClipboardPlan.TooLong -> "That text is too long to send. Share it as a file instead."
        is ClipboardPlan.Send -> "Copied text sent to ${plan.device.name}"
    }
}
