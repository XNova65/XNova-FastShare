package com.fastshare.android.receive

import android.content.Context
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.provider.Settings

/**
 * The receive effect's vibrations, designed as a set: a soft double tap when files start coming, light
 * ticks per file, a "da-dum" when everything is saved, and a double thud when something goes wrong.
 * Uses rich haptic primitives where the phone has them, simple clicks otherwise, and nothing at all when
 * the user has turned touch feedback off.
 */
object FxHaptics {
    fun incoming(context: Context) = play(context, listOf(Prim.QUICK_RISE to 0.35f, Prim.CLICK to 0.6f), listOf(0, 18), VibrationEffect.EFFECT_DOUBLE_CLICK)
    fun fileStart(context: Context) = play(context, listOf(Prim.TICK to 0.2f), listOf(0), VibrationEffect.EFFECT_TICK)
    fun fileDone(context: Context) = play(context, listOf(Prim.TICK to 0.45f), listOf(0), VibrationEffect.EFFECT_TICK)
    fun tap(context: Context) = play(context, listOf(Prim.CLICK to 0.3f), listOf(0), VibrationEffect.EFFECT_CLICK)
    fun success(context: Context) = play(context, listOf(Prim.CLICK to 0.85f, Prim.TICK to 0.55f), listOf(0, 120), VibrationEffect.EFFECT_HEAVY_CLICK)
    fun warning(context: Context) = play(context, listOf(Prim.THUD to 0.7f, Prim.THUD to 0.7f), listOf(0, 110), VibrationEffect.EFFECT_DOUBLE_CLICK)

    private enum class Prim { CLICK, TICK, THUD, QUICK_RISE }

    private fun enabled(context: Context) = runCatching {
        Settings.System.getInt(context.contentResolver, Settings.System.HAPTIC_FEEDBACK_ENABLED, 1) != 0
    }.getOrDefault(true)

    private fun vibrator(context: Context): Vibrator? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        context.getSystemService(VibratorManager::class.java)?.defaultVibrator
    } else {
        @Suppress("DEPRECATION")
        context.getSystemService(Vibrator::class.java)
    }

    private fun play(context: Context, steps: List<Pair<Prim, Float>>, delays: List<Int>, fallback: Int) {
        if (!enabled(context)) return
        val vibrator = vibrator(context)?.takeIf { it.hasVibrator() } ?: return
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                val ids = steps.map { (p, _) ->
                    when (p) {
                        Prim.CLICK -> VibrationEffect.Composition.PRIMITIVE_CLICK
                        Prim.TICK -> VibrationEffect.Composition.PRIMITIVE_TICK
                        Prim.THUD -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) VibrationEffect.Composition.PRIMITIVE_THUD else VibrationEffect.Composition.PRIMITIVE_CLICK
                        Prim.QUICK_RISE -> VibrationEffect.Composition.PRIMITIVE_QUICK_RISE
                    }
                }
                if (vibrator.areAllPrimitivesSupported(*ids.toIntArray())) {
                    val composition = VibrationEffect.startComposition()
                    ids.forEachIndexed { i, id -> composition.addPrimitive(id, steps[i].second, delays.getOrElse(i) { 0 }) }
                    vibrator.vibrate(composition.compose())
                    return
                }
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) vibrator.vibrate(VibrationEffect.createPredefined(fallback))
            else vibrator.vibrate(VibrationEffect.createOneShot(30, VibrationEffect.DEFAULT_AMPLITUDE))
        }
    }
}
