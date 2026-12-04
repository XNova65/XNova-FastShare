package com.fastshare.android.transfer

import android.content.Context
import com.fastshare.android.model.SelectedFile
import java.io.FileNotFoundException
import java.io.InputStream

/**
 * The one place a file's bytes are opened to be sent. The controller sets [gate], which reads "Send location with photos
 * and videos" at that moment: so a send started just before the switch was turned off still sends no location, and with
 * the switch on a photo or video is opened with its location (where Android allows it).
 */
object SendSource {
    @Volatile var gate: ((Context, SelectedFile) -> InputStream)? = null

    fun open(context: Context, file: SelectedFile): InputStream =
        gate?.invoke(context, file)
            ?: context.contentResolver.openInputStream(file.uri)
            ?: throw FileNotFoundException("Could not open ${file.name}")
}
