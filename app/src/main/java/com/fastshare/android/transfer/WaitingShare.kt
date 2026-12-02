package com.fastshare.android.transfer

/**
 * Files shared to one device while a send to another is running. They never join that send: they wait for it, then go to
 * their own device by themselves when it ended well, or simply stay chosen after a Stop or a failure.
 */
class WaitingShare<F, T> {
    sealed interface After<out F, out T> {
        /** Choose [files] and send them to [target]. */
        data class Send<F, T>(val files: List<F>, val target: T) : After<F, T>
        /** Choose [files] again, and send nothing. */
        data class KeepChosen<F, T>(val files: List<F>, val target: T) : After<F, T>
    }

    private var held: Pair<List<F>, T>? = null

    /** The files waiting, so access to them is kept. */
    @get:Synchronized
    val files: List<F> get() = held?.first.orEmpty()

    /** [files] wait for [target]; a newer share takes the place of an older one. */
    @Synchronized
    fun hold(files: List<F>, target: T) {
        held = files to target
    }

    /** The running send ended: what to do with the waiting files, once. Null when nothing waits. */
    @Synchronized
    fun take(endedWell: Boolean): After<F, T>? {
        val (files, target) = held ?: return null
        held = null
        return if (endedWell) After.Send(files, target) else After.KeepChosen(files, target)
    }
}
