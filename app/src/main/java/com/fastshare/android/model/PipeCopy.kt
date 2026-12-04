package com.fastshare.android.model

import java.io.InputStream
import java.io.OutputStream

/**
 * Copies a video without location into the pipe a reader opened, and says how it ended. Kept pure so the ending that
 * matters can be tested: a reader that closes its end early (a thumbnail maker or player that read what it needed) is
 * normal, not a failure, and is only noted; a real read failure is a warning and must reach the reader as an error.
 */
object PipeCopy {
    enum class End { Done, ReaderLeft, Failed }

    class Result(val end: End, val error: Throwable? = null)

    fun run(
        source: InputStream, out: OutputStream,
        note: (String) -> Unit, warn: (String, Throwable) -> Unit, buffer: Int = 256 * 1024,
    ): Result = try {
        source.use { input -> input.copyTo(out, buffer) }
        out.flush()
        Result(End.Done)
    } catch (error: Exception) {
        if (ReadFrom.readerLeftEarly(error)) {
            note("A video without location: the reader closed the pipe early (normal)")
            Result(End.ReaderLeft, error)
        } else {
            warn("A video without location couldn't be read", error)
            Result(End.Failed, error)
        }
    }
}
