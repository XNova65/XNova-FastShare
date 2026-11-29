package com.fastshare.android.network

import com.fastshare.android.model.OfferedFile

/**
 * What one tap on Accept allows a device that isn't paired: the direct link, and exactly the files the person saw,
 * without being asked a second time. It is bound to the sender's certificate (which it cannot fake), runs out after
 * [lifetimeMillis], is spent when the files have arrived, is never saved, and never makes the sender a paired device.
 */
class LinkGrants(
    private val lifetimeMillis: Long = 120_000,
    private val now: () -> Long = { System.nanoTime() / 1_000_000 },
) {
    private class Grant(val files: List<OfferedFile>, val until: Long)

    private val grants = HashMap<String, Grant>()

    /** The person pressed Accept for [files] from the device with this certificate. */
    @Synchronized fun grant(fingerprint: String?, files: List<OfferedFile>) {
        if (fingerprint != null) grants[fingerprint] = Grant(files.toList(), now() + lifetimeMillis)
    }

    /** Whether this device may set up the direct link now. */
    @Synchronized fun allowsLink(fingerprint: String?): Boolean = live(fingerprint) != null

    /** Whether this offer is the one already accepted: the very same files, nothing added, renamed or resized. */
    @Synchronized fun accepts(fingerprint: String?, files: List<OfferedFile>): Boolean = live(fingerprint)?.files == files

    /** The files arrived, or the person stopped them: the permission is gone. */
    @Synchronized fun end(fingerprint: String?) {
        if (fingerprint != null) grants.remove(fingerprint)
    }

    /**
     * A transfer accepted under a grant broke off. The sender may try again (say over Wi-Fi after the link failed)
     * for another [lifetimeMillis], however long the broken attempt ran. Revives nothing that was never granted.
     */
    @Synchronized fun retryLater(fingerprint: String?, files: List<OfferedFile>) {
        if (fingerprint != null && grants[fingerprint]?.files == files) grants[fingerprint] = Grant(files.toList(), now() + lifetimeMillis)
    }

    private fun live(fingerprint: String?): Grant? {
        val grant = fingerprint?.let(grants::get) ?: return null
        if (now() < grant.until) return grant
        return null          // kept for retryLater; a new grant or end() replaces or removes it
    }
}
