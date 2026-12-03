package com.fastshare.android.transfer

/**
 * Files added while a send is running. They wait here and go to the same devices as a new send right after the current one
 * ends well; the files already being sent are never touched. This only decides what goes next, the sending is done elsewhere.
 */
class AddedFiles<F, D>(private val key: (F) -> Any) {
    sealed interface Next<out F, out D> {
        /** Send [files] now to [devices]: that send is the running one from here on. */
        data class FollowUp<F, D>(val files: List<F>, val devices: List<D>) : Next<F, D>
        /** Nothing more is sent. [stillChosen] is what did not reach every device, to try again (empty when all of it did). */
        data class Ended<F>(val stillChosen: List<F>) : Next<F, Nothing>
    }

    private var devices: List<D>? = null
    private var running = emptyList<F>()
    private var queue = emptyList<F>()
    /** Files of earlier parts of this send that a device did not get. */
    private var owed = emptyList<F>()

    /** How many files go next, or null when no send is running. */
    @get:Synchronized
    val waiting: Int? get() = if (devices == null) null else queue.size

    /** The devices the running send goes to; none when no send is running. */
    @get:Synchronized
    val sendingTo: List<D> get() = devices.orEmpty()

    @Synchronized
    fun begin(files: List<F>, to: List<D>) {
        devices = to
        running = files
        queue = emptyList()
        owed = emptyList()
    }

    enum class Join { NoSend, Joined, Refused }

    /** Like [add], but only when [accept] agrees, given the devices of the running send. Decided and done in one step. */
    @Synchronized
    fun addIf(files: List<F>, accept: (List<D>) -> Boolean): Join {
        val to = devices ?: return Join.NoSend
        if (!accept(to)) return Join.Refused
        add(files)
        return Join.Joined
    }

    /** Queues [files], leaving out those already in the send or the queue. False when no send is running: a normal selection. */
    @Synchronized
    fun add(files: List<F>): Boolean {
        if (devices == null) return false
        val known = (running + queue).mapTo(HashSet(), key)
        queue = queue + files.filter { known.add(key(it)) }
        return true
    }

    /**
     * The files the running part really sends, in place of those [finish] handed out (photos swapped for copies without
     * location, some left out), so what is kept chosen afterwards is what was sent. Nothing changes when no send is running.
     */
    @Synchronized
    fun replaceRunning(files: List<F>) {
        if (devices != null) running = files
    }

    /** The running send ended: [done] are the devices that have all of it. Null when none was running. */
    @Synchronized
    fun finish(done: Collection<D>, stopped: Boolean): Next<F, D>? {
        val targets = devices ?: return null
        val reached = targets.filter { it in done }
        val all = reached.size == targets.size
        val next = queue
        queue = emptyList()
        if (next.isNotEmpty() && reached.isNotEmpty() && !stopped) {
            if (!all) owed = (owed + running + next).distinctBy(key)
            devices = reached
            running = next
            return Next.FollowUp(next, reached)
        }
        val left = (owed + (if (all) emptyList() else running) + next).distinctBy(key)
        devices = null
        running = emptyList()
        owed = emptyList()
        return Next.Ended(left)
    }
}
