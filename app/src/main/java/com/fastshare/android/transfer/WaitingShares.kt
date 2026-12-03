package com.fastshare.android.transfer

/**
 * Files shared to a device while the phone was busy, in line. Each share keeps its own files and its own device; none is ever
 * replaced by a later one. One share at a time is being sent; it leaves the line only when that send ends well, and goes back
 * to its place when it does not. The person can also remove a share.
 */
class WaitingShares<F, T> {
    data class Share<F, T>(val id: Long, val files: List<F>, val target: T)

    private val line = mutableListOf<Share<F, T>>()
    private var nextId = 1L
    private var sendingId: Long? = null

    /** Every share still to be delivered, the one being sent included, oldest first. */
    @get:Synchronized
    val all: List<Share<F, T>> get() = line.toList()

    /** The shares waiting, as they are listed: all but the one being sent. */
    @get:Synchronized
    val waiting: List<Share<F, T>> get() = line.filter { it.id != sendingId }

    /** The share being sent now. */
    @get:Synchronized
    val sending: Share<F, T>? get() = line.firstOrNull { it.id == sendingId }

    /** The files of every share still to be delivered, so access to them is kept. */
    @get:Synchronized
    val files: List<F> get() = line.flatMap { it.files }

    @Synchronized
    fun hold(files: List<F>, target: T): Share<F, T> = Share(nextId++, files, target).also(line::add)

    /** Starts sending the oldest waiting share that [where] allows. Null when one is being sent already, or none may go. */
    @Synchronized
    fun startFirst(where: (Share<F, T>) -> Boolean = { true }): Share<F, T>? {
        if (sendingId != null) return null
        return line.firstOrNull(where)?.also { sendingId = it.id }
    }

    /** Starts sending this share now. Null when another one is being sent, or it is not in line. */
    @Synchronized
    fun start(id: Long): Share<F, T>? {
        if (sendingId != null) return null
        return line.firstOrNull { it.id == id }?.also { sendingId = it.id }
    }

    /** The share's send ended: [sent] when all of it got through, and only then does it leave the line. */
    @Synchronized
    fun finished(id: Long, sent: Boolean) {
        if (sendingId != id) return
        sendingId = null
        if (sent) line.removeAll { it.id == id }
    }

    /**
     * Gives a share in line new files in place of its own (its photos swapped for copies without location), keeping its place,
     * its device and whether it is being sent. False when it is no longer in line.
     */
    @Synchronized
    fun replace(id: Long, files: List<F>): Boolean {
        val index = line.indexOfFirst { it.id == id }
        if (index < 0) return false
        line[index] = line[index].copy(files = files)
        return true
    }

    /** Removes a waiting share without sending it. */
    @Synchronized
    fun remove(id: Long): Boolean {
        if (id == sendingId) return false
        return line.removeAll { it.id == id }
    }

    companion object {
        /** Whether a share's own files all got through: none of them is among what its send [leftOver]. */
        fun <F> shareDelivered(share: List<F>, leftOver: List<F>): Boolean = share.none { it in leftOver }

        /** What a send delivered to every device it was meant for: all of [sent], or null if any of it is left over. */
        fun <F> deliveredToAll(sent: List<F>, endedWell: Boolean, leftOver: List<F>): List<F>? =
            if (endedWell && leftOver.isEmpty()) sent else null

        /**
         * Whether a waiting share may take the place of the [chosen] files: only when nothing is chosen, or they are the very
         * list a send just [delivered] to everyone. Files that only look the same were not sent.
         */
        fun <F> mayReplaceChosen(chosen: List<F>, delivered: List<F>?): Boolean = chosen.isEmpty() || (delivered != null && chosen === delivered)
    }
}
