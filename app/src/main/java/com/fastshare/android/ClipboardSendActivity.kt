package com.fastshare.android

import android.app.Activity
import android.content.ClipboardManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.widget.Toast

/**
 * "Send clipboard" from FastShare's notification. Since Android 10 an app may read the clipboard only while one of its
 * windows has focus, so this screen has no content: it opens for a moment, reads what was copied once it has focus,
 * hands the text to the normal send, says where it went and closes.
 */
class ClipboardSendActivity : Activity() {
    private val handler = Handler(Looper.getMainLooper())
    private var handled = false
    /** Focus may never come (on the lock screen, for one): never leave an invisible window over the screen. */
    private val giveUp = Runnable { if (!handled) { handled = true; AppLog.w("Send clipboard: no focus, nothing read"); close() } }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        TransferController.shared.attach(this)
        handler.postDelayed(giveUp, 1_500)
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (!hasFocus || handled) return
        handled = true
        handler.removeCallbacks(giveUp)
        val text = runCatching { copiedText(this) }.onFailure { AppLog.w("Couldn't read the clipboard", it) }.getOrNull()
        Toast.makeText(applicationContext, TransferController.shared.sendClipboard(text), Toast.LENGTH_SHORT).show()
        close()
    }

    override fun onDestroy() {
        handler.removeCallbacks(giveUp)
        super.onDestroy()
    }

    @Suppress("DEPRECATION")
    private fun close() {
        finish()
        overridePendingTransition(0, 0)
    }

    companion object {
        /** The copied text, or null. Only real text: a copied picture's address is not something to paste. */
        fun copiedText(context: android.content.Context): String? {
            val clip = context.getSystemService(ClipboardManager::class.java)?.primaryClip ?: return null
            if (clip.itemCount == 0) return null
            return clip.getItemAt(0).text?.toString()
        }
    }
}
