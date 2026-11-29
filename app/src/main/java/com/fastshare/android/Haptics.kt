package com.fastshare.android

import android.content.Context
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager

/** Short, crisp taps for the moments that matter: files start arriving, and they're all safely saved. */
object Haptics {
    fun start(context: Context) = play(context, VibrationEffect.EFFECT_CLICK, 25)

    fun done(context: Context) = play(context, VibrationEffect.EFFECT_HEAVY_CLICK, 45)

    private fun play(context: Context, predefined: Int, fallbackMillis: Long) {
        val vibrator = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            context.getSystemService(VibratorManager::class.java)?.defaultVibrator
        } else {
            @Suppress("DEPRECATION")
            context.getSystemService(Vibrator::class.java)
        } ?: return
        if (!vibrator.hasVibrator()) return
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) vibrator.vibrate(VibrationEffect.createPredefined(predefined))
            else vibrator.vibrate(VibrationEffect.createOneShot(fallbackMillis, VibrationEffect.DEFAULT_AMPLITUDE))
        }
    }
}
