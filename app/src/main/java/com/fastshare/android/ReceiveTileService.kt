package com.fastshare.android

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import com.fastshare.android.network.ReceiveChoice
import com.fastshare.android.network.ReceiveTile
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * The FastShare tile in Quick Settings: shows who may send to this phone, and a tap opens it to anyone or closes it again.
 * Looking at the tile starts nothing; only a tap that opens does.
 */
class ReceiveTileService : TileService() {
    private val controller = TransferController.shared
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var watching: Job? = null

    override fun onStartListening() {
        watching?.cancel()
        watching = scope.launch {
            controller.state.map { it.onlyMyDevices to it.receiveOpenUntil }.distinctUntilChanged().collectLatest {
                show()
                // The time left counts down, and it closes by itself without any change of state.
                while (controller.receiveWindow.isOpen) {
                    delay(1_000)
                    show()
                }
            }
        }
    }

    override fun onStopListening() {
        watching?.cancel()
        watching = null
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    override fun onClick() {
        AppLog.init(this)
        // Closing is always allowed; opening to strangers needs the phone's owner.
        if (!ReceiveTile.isOpen(TransferController.receiveChoice(this))) {
            if (isLocked) unlockAndRun(::open) else open()
            return
        }
        controller.chooseReceive(this, ReceiveChoice.OnlyMyDevices)
        AppLog.i("Phase: the tile closed receiving to strangers")
        show()
    }

    private fun open() {
        val current = TransferController.receiveChoice(this)
        // Opened elsewhere while the phone was being unlocked: the tap has nothing left to do.
        if (ReceiveTile.isOpen(current)) return
        val choice = ReceiveTile.afterTap(current, TransferController.lastOpenChoice(this))
        controller.chooseReceive(this, choice)
        AppLog.i("Phase: the tile opened receiving: $choice")
        show()
        // The background service receives with the app closed. With it turned off (or refused by Android) FastShare only
        // receives while it is on screen, so it is opened.
        val receiving = controller.appVisible || (TransferController.backgroundEnabled(this) && TransferService.start(this))
        if (!receiving) openApp()
    }

    private fun show() {
        val tile = qsTile ?: return
        val current = TransferController.receiveChoice(this)
        val subtitle = ReceiveTile.subtitle(current, countdownText(controller.receiveWindow.remainingMillis))
        tile.label = "FastShare"
        tile.state = if (ReceiveTile.isOpen(current)) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) tile.subtitle = subtitle
        else tile.contentDescription = "FastShare, $subtitle"
        tile.updateTile()
    }

    @SuppressLint("StartActivityAndCollapseDeprecated")
    @Suppress("DEPRECATION")
    private fun openApp() {
        val intent = Intent(this, MainActivity::class.java).setAction(ACTION_QS_TILE_PREFERENCES)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startActivityAndCollapse(PendingIntent.getActivity(this, 8, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
        } else startActivityAndCollapse(intent)
    }

    companion object {
        fun component(context: Context) = ComponentName(context, ReceiveTileService::class.java)

        /** The choice changed elsewhere: asks Android to let the tile show it. */
        fun refresh(context: Context) {
            runCatching { requestListeningState(context, component(context)) }.onFailure { AppLog.w("Couldn't refresh the tile", it) }
        }
    }
}
