package com.fastshare.android.receive

import android.content.Context
import android.graphics.PixelFormat
import android.os.Build
import android.view.Gravity
import android.view.WindowManager
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.ComposeView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.savedstate.SavedStateRegistry
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner

/**
 * A floating system window (drawn over other apps) that hosts Compose. Compose needs a lifecycle and
 * saved-state owner, which an Activity normally provides; this window is its own.
 */
class OverlayWindow(
    context: Context,
    private val params: WindowManager.LayoutParams,
    content: @Composable () -> Unit,
) : LifecycleOwner, SavedStateRegistryOwner {
    private val registry = LifecycleRegistry(this)
    private val savedState = SavedStateRegistryController.create(this)
    private val windows = context.getSystemService(WindowManager::class.java)
    private val view = ComposeView(context).apply { setContent(content) }
    private var attached = false

    override val lifecycle: Lifecycle get() = registry
    override val savedStateRegistry: SavedStateRegistry get() = savedState.savedStateRegistry

    init {
        savedState.performAttach()
        savedState.performRestore(null)
        registry.handleLifecycleEvent(Lifecycle.Event.ON_CREATE)
        view.setViewTreeLifecycleOwner(this)
        view.setViewTreeSavedStateRegistryOwner(this)
    }

    val isShowing get() = attached

    fun show(): Boolean {
        if (attached) return true
        attached = runCatching { windows.addView(view, params) }.isSuccess
        if (attached) {
            registry.handleLifecycleEvent(Lifecycle.Event.ON_START)
            registry.handleLifecycleEvent(Lifecycle.Event.ON_RESUME)
        }
        return attached
    }

    /** Moves the window up or down (for a window placed from the top), e.g. to slide it in. */
    fun moveTo(y: Int) {
        if (!attached || params.y == y) return
        params.y = y
        runCatching { windows.updateViewLayout(view, params) }
    }

    fun close() {
        if (!attached) return
        attached = false
        registry.handleLifecycleEvent(Lifecycle.Event.ON_PAUSE)
        registry.handleLifecycleEvent(Lifecycle.Event.ON_STOP)
        runCatching { windows.removeView(view) }
    }

    companion object {
        private const val OVERLAY = WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY

        private fun base(width: Int, height: Int, flags: Int) = WindowManager.LayoutParams(width, height, OVERLAY, flags, PixelFormat.TRANSLUCENT).apply {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
            // Reach under the status and gesture bars too, edge to edge.
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) fitInsetsTypes = 0
        }

        /** Covers the home screen; what's behind is dimmed and (Android 12+) blurred. Touchable. */
        fun stage() = base(
            WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or WindowManager.LayoutParams.FLAG_DIM_BEHIND or
                (if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) WindowManager.LayoutParams.FLAG_BLUR_BEHIND else 0),
        ).apply {
            dimAmount = 0.6f
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) blurBehindRadius = 70
        }

        /** The liquid bar at the top; the app underneath keeps working. */
        fun bar() = base(
            WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
        ).apply { gravity = Gravity.TOP }

        /**
         * A card at the top, only as big as the card itself, so the app around and below it keeps taking
         * touches (the status bar too). Starts at [y] from the top; it may sit above the screen to slide in.
         */
        fun drop(width: Int, y: Int) = base(
            width, WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
        ).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            this.y = y
        }

        /**
         * The edge light. It never takes touches; Android only lets touches pass through an overlay
         * whose opacity is at most 0.8, so it stays at that.
         */
        fun edge() = base(
            WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
        ).apply { alpha = 0.8f }
    }
}
