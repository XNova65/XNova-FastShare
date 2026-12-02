package com.fastshare.android

import android.app.Service
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.IBinder

/**
 * Does nothing but hold read access to files shared from other apps: the access handed over with each start lasts until
 * this service stops, so the files stay readable after the screen they were shared to is gone. Nothing is copied.
 */
class SharedFilesService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // Restarted after FastShare itself was ended: the files that waited are gone with it.
        if (flags and START_FLAG_REDELIVERY != 0) {
            stopSelf()
            return START_NOT_STICKY
        }
        // With this answer (and no stopSelf) Android keeps each start, and the access that came with it.
        return START_REDELIVER_INTENT
    }

    companion object {
        fun hold(context: Context, files: List<Uri>) {
            val clip = ClipData.newRawUri(null, files.first())
            files.drop(1).forEach { clip.addItem(ClipData.Item(it)) }
            val intent = Intent(context, SharedFilesService::class.java).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            intent.clipData = clip
            runCatching { context.startService(intent) }.onFailure { AppLog.w("Couldn't keep access to shared files", it) }
        }

        fun letGo(context: Context) {
            context.stopService(Intent(context, SharedFilesService::class.java))
        }
    }
}
