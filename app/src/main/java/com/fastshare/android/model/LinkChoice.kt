package com.fastshare.android.model

/** When forming a direct link gets a send there sooner than the router would. */
object LinkChoice {
    private const val MB = 1024L * 1024

    /**
     * Phone to phone. Measured on a Redmi 9 Power and a Galaxy M35 sharing one router: the router moved 3-11 MB/s, a
     * direct link started in 3.5-4.5 s and then moved about 33 MB/s, so it won above roughly 30-50 MB.
     */
    private const val PHONE_BYTES = 64 * MB

    /** To a PC, in Auto. Measured earlier: that link took 8-40 s to form and slowed the router send meanwhile. */
    private const val PC_AUTO_BYTES = 250 * MB

    /** To a PC under "Fastest": more eager, but not for a file the router moves in a few seconds. */
    private const val PC_FASTEST_BYTES = 64 * MB

    fun worthDirectLink(mode: LinkMode, bytes: Long, toPhone: Boolean): Boolean = when (mode) {
        LinkMode.WIFI -> false
        LinkMode.DIRECT -> bytes >= if (toPhone) PHONE_BYTES else PC_FASTEST_BYTES
        LinkMode.AUTO -> bytes >= if (toPhone) PHONE_BYTES else PC_AUTO_BYTES
    }
}
