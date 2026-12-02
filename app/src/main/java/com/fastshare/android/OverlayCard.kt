package com.fastshare.android

import android.animation.ObjectAnimator
import android.content.Context
import android.content.Intent
import com.fastshare.android.model.SaveFolder
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.TextUtils
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import java.util.Locale
import kotlin.math.abs

/**
 * The card that slides down over whatever app is open while files arrive, like AirDrop: who is
 * sending, live progress, then a tick and Open. Needs "Display over other apps", which the user
 * turns on once in Settings; without it the notification cards are used instead.
 */
object OverlayCard {
    private val main = Handler(Looper.getMainLooper())
    private var root: FrameLayout? = null
    private var title: TextView? = null
    private var detail: TextView? = null
    private var bar: ProgressBar? = null
    private var badge: TextView? = null
    private var initial: TextView? = null
    private var tile: FrameLayout? = null
    private var preview: ImageView? = null
    private var play: TextView? = null
    private var more: TextView? = null
    private var open: TextView? = null
    private var savedUri: Uri? = null
    private var savedMime: String = ""
    private var savedName: String = ""
    private val hide = Runnable { slideAway() }

    fun allowed(context: Context) = Settings.canDrawOverlays(context)

    fun permissionIntent(context: Context) =
        Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:${context.packageName}"))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    fun begin(context: Context, sender: String, what: String, firstName: String = "", firstMime: String = "", count: Int = 1) = main.post {
        if (!allowed(context)) return@post
        val card = root ?: create(context.applicationContext) ?: return@post
        main.removeCallbacks(hide)
        title?.text = "Receiving from $sender"
        showKind(firstName, firstMime, count)
        detail?.text = what
        bar?.visibility = View.VISIBLE
        bar?.progress = 0
        badge?.visibility = View.GONE
        open?.visibility = View.GONE
        card.alpha = 1f
    }

    fun progress(fraction: Float, bytesPerSecond: Long, file: String) = main.post {
        val progressBar = bar ?: return@post
        if (open?.visibility == View.VISIBLE) return@post
        ObjectAnimator.ofInt(progressBar, "progress", (fraction * 1000).toInt()).setDuration(400).start()
        detail?.text = String.format(Locale.US, "%d%% · %.0f MB/s · %s", (fraction * 100).toInt(), bytesPerSecond / 1e6, file)
    }

    fun finish(context: Context, headline: String, line: String, uri: Uri?, mime: String, firstName: String = "", count: Int = 1) = main.post {
        if (!allowed(context)) return@post
        root ?: create(context.applicationContext) ?: return@post
        savedUri = uri
        savedMime = mime
        savedName = firstName
        title?.text = headline
        detail?.text = line
        if (initial?.text.isNullOrEmpty()) showKind(firstName, mime, count)
        if (uri != null && (mime.startsWith("image/") || mime.startsWith("video/"))) loadPreview(context.applicationContext, uri, mime.startsWith("video/"))
        bar?.visibility = View.GONE
        open?.text = if (SaveFolder.forName(firstName, mime) != SaveFolder.Target.DOWNLOADS) "Gallery" else "Open"
        open?.visibility = if (uri != null) View.VISIBLE else View.GONE
        badge?.apply {
            visibility = View.VISIBLE
            scaleX = 0.2f
            scaleY = 0.2f
            animate().scaleX(1f).scaleY(1f).setDuration(420).setInterpolator(OvershootInterpolator(3f)).start()
        }
        main.removeCallbacks(hide)
        main.postDelayed(hide, 7_000)
    }

    fun dismiss() = main.post { slideAway() }

    /** A coloured tile with a symbol for the kind of file, shown until (or instead of) a real preview. */
    private fun showKind(name: String, mime: String, count: Int) {
        val (symbol, top, bottom) = kindOf(name, mime, count)
        initial?.text = symbol
        tile?.background = GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(top, bottom)).apply {
            cornerRadius = (tile?.resources?.displayMetrics?.density ?: 1f) * 14f
        }
        preview?.visibility = View.GONE
        play?.visibility = View.GONE
        more?.apply { visibility = if (count > 1) View.VISIBLE else View.GONE; text = "+${count - 1}" }
    }

    private fun kindOf(name: String, mime: String, count: Int): Triple<String, Int, Int> {
        val ext = name.substringAfterLast('.', "").lowercase(Locale.US)
        return when {
            mime.startsWith("image/") -> Triple("\uD83D\uDDBC\uFE0F", Color.rgb(255, 170, 120), Color.rgb(255, 120, 160))
            mime.startsWith("video/") -> Triple("\uD83C\uDFAC", Color.rgb(140, 120, 255), Color.rgb(90, 160, 255))
            mime.startsWith("audio/") -> Triple("\uD83C\uDFB5", Color.rgb(255, 120, 200), Color.rgb(180, 120, 255))
            mime == "application/pdf" || ext == "pdf" -> Triple("\uD83D\uDCD5", Color.rgb(255, 120, 110), Color.rgb(230, 80, 90))
            ext == "apk" -> Triple("\uD83D\uDCE6", Color.rgb(120, 220, 150), Color.rgb(60, 180, 120))
            ext in setOf("zip", "rar", "7z", "tar", "gz") -> Triple("\uD83D\uDDDC\uFE0F", Color.rgb(230, 190, 110), Color.rgb(200, 150, 80))
            count > 1 -> Triple("\uD83D\uDCC1", Color.rgb(120, 190, 255), Color.rgb(90, 140, 255))
            else -> Triple("\uD83D\uDCC4", Color.rgb(140, 166, 255), Color.rgb(183, 155, 255))
        }
    }

    /** Loads the photo or video frame off the main thread, then fades it in over the symbol. */
    private fun loadPreview(context: Context, uri: Uri, video: Boolean) {
        Thread({
            val size = (96 * context.resources.displayMetrics.density).toInt()
            val bitmap = runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    context.contentResolver.loadThumbnail(uri, android.util.Size(size, size), null)
                } else {
                    context.contentResolver.openInputStream(uri)?.use { input ->
                        android.graphics.BitmapFactory.decodeStream(input, null, android.graphics.BitmapFactory.Options().apply { inSampleSize = 8 })
                    }
                }
            }.getOrNull() ?: return@Thread
            main.post {
                val image = preview ?: return@post
                image.setImageBitmap(bitmap)
                image.alpha = 0f
                image.visibility = View.VISIBLE
                image.animate().alpha(1f).setDuration(260).start()
                play?.visibility = if (video) View.VISIBLE else View.GONE
            }
        }, "FastShare-CardPreview").apply { isDaemon = true }.start()
    }

    private fun create(context: Context): FrameLayout? {
        val windows = context.getSystemService(WindowManager::class.java) ?: return null
        val density = context.resources.displayMetrics.density
        fun dp(value: Int) = (value * density).toInt()

        val card = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(14))
            background = GradientDrawable().apply {
                cornerRadius = dp(24).toFloat()
                setColor(Color.argb(242, 24, 26, 34))
                setStroke(dp(1), Color.argb(70, 255, 255, 255))
            }
            elevation = dp(12).toFloat()
        }
        val row = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val avatar = FrameLayout(context)
        // The preview tile: a symbol for the kind of file while it arrives, then the photo or video frame.
        tile = FrameLayout(context).apply {
            clipToOutline = true
            background = GradientDrawable().apply { cornerRadius = dp(14).toFloat(); setColor(Color.rgb(140, 166, 255)) }
        }
        initial = TextView(context).apply { textSize = 24f; gravity = Gravity.CENTER }
        tile!!.addView(initial, FrameLayout.LayoutParams(dp(56), dp(56)))
        preview = ImageView(context).apply { scaleType = ImageView.ScaleType.CENTER_CROP; visibility = View.GONE }
        tile!!.addView(preview, FrameLayout.LayoutParams(dp(56), dp(56)))
        play = TextView(context).apply {
            text = "\u25B6"; setTextColor(Color.WHITE); textSize = 11f; gravity = Gravity.CENTER; visibility = View.GONE
            background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(Color.argb(150, 0, 0, 0)) }
        }
        tile!!.addView(play, FrameLayout.LayoutParams(dp(22), dp(22), Gravity.CENTER))
        more = TextView(context).apply {
            setTextColor(Color.WHITE); textSize = 10f; typeface = Typeface.DEFAULT_BOLD; visibility = View.GONE
            setPadding(dp(5), dp(1), dp(5), dp(1))
            background = GradientDrawable().apply { cornerRadius = dp(8).toFloat(); setColor(Color.argb(170, 0, 0, 0)) }
        }
        tile!!.addView(more, FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT,
            Gravity.BOTTOM or Gravity.START).apply { setMargins(dp(4), 0, 0, dp(4)) })
        avatar.addView(tile, FrameLayout.LayoutParams(dp(56), dp(56)))
        badge = TextView(context).apply {
            text = "✓"
            setTextColor(Color.rgb(14, 42, 28))
            textSize = 12f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(Color.rgb(93, 224, 165)); setStroke(dp(2), Color.rgb(24, 26, 34)) }
            visibility = View.GONE
        }
        avatar.addView(badge, FrameLayout.LayoutParams(dp(20), dp(20), Gravity.BOTTOM or Gravity.END))
        row.addView(avatar, LinearLayout.LayoutParams(dp(62), dp(62)))
        val texts = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(12), 0, 0, 0) }
        title = TextView(context).apply {
            setTextColor(Color.rgb(245, 246, 248)); textSize = 15f; typeface = Typeface.DEFAULT_BOLD
            maxLines = 1; ellipsize = TextUtils.TruncateAt.END
        }
        detail = TextView(context).apply {
            setTextColor(Color.argb(190, 245, 246, 248)); textSize = 13f; maxLines = 1; ellipsize = TextUtils.TruncateAt.END
        }
        texts.addView(title)
        texts.addView(detail)
        row.addView(texts, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        open = TextView(context).apply {
            text = "Open"
            setTextColor(Color.rgb(16, 19, 24)); textSize = 14f; typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(16), dp(8), dp(16), dp(8))
            background = GradientDrawable().apply { cornerRadius = dp(20).toFloat(); setColor(Color.WHITE) }
            visibility = View.GONE
            setOnClickListener { openReceived(context) }
        }
        row.addView(open)
        card.addView(row)
        bar = ProgressBar(context, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 1000
            progressTintList = android.content.res.ColorStateList.valueOf(Color.rgb(93, 224, 165))
            progressBackgroundTintList = android.content.res.ColorStateList.valueOf(Color.argb(60, 255, 255, 255))
        }
        card.addView(bar, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(6)).apply { topMargin = dp(12) })

        val frame = FrameLayout(context).apply { setPadding(dp(12), dp(8), dp(12), dp(8)) }
        frame.addView(card)
        // Tap opens FastShare; a flick upward puts the card away.
        var downY = 0f
        card.setOnTouchListener { view, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> downY = event.rawY
                MotionEvent.ACTION_UP -> {
                    if (downY - event.rawY > dp(24)) slideAway()
                    else if (abs(downY - event.rawY) < dp(8)) {
                        context.startActivity(Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP))
                        slideAway()
                    }
                    view.performClick()
                }
            }
            true
        }
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP
            y = dp(28)
        }
        return runCatching {
            windows.addView(frame, params)
            frame.translationY = -dp(160).toFloat()
            frame.animate().translationY(0f).setDuration(380).setInterpolator(OvershootInterpolator(0.8f)).start()
            root = frame
            frame
        }.getOrNull()
    }

    private fun openReceived(context: Context) {
        val uri = savedUri
        val view = uri?.let { Intent(Intent.ACTION_VIEW).setDataAndType(it, savedMime.ifBlank { "*/*" }).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION) }
        val intent = if (view != null) {
            // A photo or video opens straight in the gallery app; anything else lets the person pick.
            if (SaveFolder.forName(savedName, savedMime) != SaveFolder.Target.DOWNLOADS) view else Intent.createChooser(view, "Open with")
        } else Intent(android.app.DownloadManager.ACTION_VIEW_DOWNLOADS)
        runCatching { context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
        slideAway()
    }

    private fun slideAway() {
        val frame = root ?: return
        main.removeCallbacks(hide)
        root = null
        tile = null; preview = null; play = null; more = null; initial = null
        frame.animate().translationY(-frame.height.toFloat() - 40f).alpha(0f).setDuration(240)
            .setInterpolator(DecelerateInterpolator())
            .withEndAction {
                runCatching { frame.context.getSystemService(WindowManager::class.java).removeView(frame) }
            }.start()
    }

    @Suppress("unused")
    private val sdk = Build.VERSION.SDK_INT
}
