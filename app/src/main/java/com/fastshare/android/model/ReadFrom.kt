package com.fastshare.android.model

/**
 * Where a chosen file is read from, kept pure so it is easy to test. Its picture on this phone is drawn from the original
 * as it was picked: the picture never leaves the phone, so its location doesn't matter, and a video's version without
 * location is a one-way stream that a thumbnail reader can't seek in. Its bytes as sent are what [LocationSetting.howToOpen]
 * says, so a video chosen without location is always sent without it.
 */
object ReadFrom {
    /** The end of the address authority of a video chosen without location: "content://<app>.nolocation/<id>/<name>". */
    const val NO_LOCATION_SUFFIX = ".nolocation"
    private const val CONTENT = "content://"

    /** The id of a video chosen without location, or null if [address] is any other file. */
    fun idOf(address: String): String? {
        if (!address.startsWith(CONTENT)) return null
        val rest = address.substring(CONTENT.length)
        val authority = rest.substringBefore('/')
        if (!authority.endsWith(NO_LOCATION_SUFFIX) || authority.length == rest.length) return null
        return rest.substring(authority.length + 1).substringBefore('/').substringBefore('?').takeIf { it.isNotEmpty() }
    }

    fun isWithoutLocation(address: String): Boolean = idOf(address) != null

    /** The address a chosen file's picture is drawn from: the original behind a video chosen without location, else itself. */
    fun preview(address: String, originalOf: (id: String) -> String?): String = idOf(address)?.let(originalOf) ?: address

    /** How a chosen file is opened to be sent: a video chosen without location always goes without it. */
    fun send(address: String, sendLocation: Boolean, stillOriginal: Boolean): LocationSetting.Open =
        LocationSetting.howToOpen(isWithoutLocation(address), sendLocation, stillOriginal)

    /**
     * Whether writing a video without location failed only because the reader closed its end first: a thumbnail maker
     * or player that has read what it needed. Normal, not a failure of the video.
     */
    fun readerLeftEarly(error: Throwable): Boolean = generateSequence(error) { it.cause }.take(8).any { e ->
        e is java.io.IOException && e.message.orEmpty().let { "EPIPE" in it || it.contains("Broken pipe", ignoreCase = true) }
    }
}
