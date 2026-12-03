package com.fastshare.android.transfer

/**
 * Files shared to a device while the phone was busy, in line. Each share keeps its own files and its own device; none is ever
 * replaced by a later one, and each leaves the line only when it is sent or removed.
 */
class WaitingShares<F, T> {
    data class Share<F, T>(val id: Long, val files: List<F>, val target: T)

    private val line = mutableListOf<Share<F, T>>()
    private var nextId = 1L

    /** The shares waiting, oldest first. */
    @get:Synchronized
    val all: List<Share<F, T>> get() = line.toList()

    /** The files of every waiting share, so access to them is kept. */
    @get:Synchronized
    val files: List<F> get() = line.flatMap { it.files }

    @Synchronized
    fun hold(files: List<F>, target: T): Share<F, T> = Share(nextId++, files, target).also(line::add)

    /** Takes out the oldest share that [where] allows, to send it. */
    @Synchronized
    fun takeFirst(where: (Share<F, T>) -> Boolean = { true }): Share<F, T>? = line.firstOrNull(where)?.also(line::remove)

    /** Takes out one share, to send it now. */
    @Synchronized
    fun take(id: Long): Share<F, T>? = line.firstOrNull { it.id == id }?.also(line::remove)

    /** Removes one share without sending it. */
    @Synchronized
    fun remove(id: Long): Boolean = line.removeAll { it.id == id }
}
