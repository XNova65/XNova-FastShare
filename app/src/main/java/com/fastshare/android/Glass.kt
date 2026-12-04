package com.fastshare.android

import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas as AndroidCanvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import android.os.Build
import android.util.Size
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.asAndroidPath
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.fastshare.android.model.SelectedFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Dark glass colours. Text sits on frosted panels, so it is always light. */
val GlassColors: ColorScheme = darkColorScheme(
    primary = Color(0xFFB9C8FF), onPrimary = Color(0xFF101830),
    primaryContainer = Color(0x33FFFFFF), onPrimaryContainer = Color.White,
    secondaryContainer = Color(0x29FFFFFF), onSecondaryContainer = Color.White,
    background = Color(0xFF0B0D14), onBackground = Color(0xFFF5F6F8),
    surface = Color(0xFF0B0D14), onSurface = Color(0xFFF5F6F8),
    surfaceContainerLowest = Color(0x1FFFFFFF), surfaceContainerHigh = Color(0x24FFFFFF),
    surfaceContainer = Color(0xFF1A1D27), surfaceContainerHighest = Color(0xFF242836),
    onSurfaceVariant = Color(0xB8F5F6F8), outline = Color(0x52FFFFFF), outlineVariant = Color(0x2EFFFFFF),
    error = Color(0xFFFF9D96),
)

/** What the glass panels frost: the sharp backdrop, a heavily blurred copy, and where the screen sits. */
@Immutable
class Backdrop(val sharp: ImageBitmap, val frosted: ImageBitmap) {
    var rootSize: IntSize = IntSize.Zero
}

val LocalBackdrop = staticCompositionLocalOf<Backdrop?> { null }

/** How the app lays itself out in the current window: decided once, at the root, from the window's size. */
val LocalScreenLayout = androidx.compose.runtime.compositionLocalOf { com.fastshare.android.model.ScreenLayout(400, 800) }

/**
 * How much of the bottom of a tab the floating tab bar covers (the bar, its gap and the gesture bar). Each tab's
 * scrolling content ends with this much room, so its last card scrolls fully clear of the bar.
 */
val LocalBottomBarSpace = androidx.compose.runtime.compositionLocalOf { 0.dp }

/**
 * Full-screen backdrop behind every screen: the first photo being shared when there is one, so the
 * glass floats over real content, otherwise a dusk scene drawn once at start. Blurring is done once
 * by scaling the image down and back up, so the frosted panels cost nothing per frame.
 */
@Composable
fun GlassBackdrop(files: List<SelectedFile>, content: @Composable () -> Unit) {
    val context = LocalContext.current
    val photo = files.firstOrNull { it.mimeType.startsWith("image/") }?.uri
    // The user's own wallpaper when they've chosen one (Settings), otherwise the dusk scene.
    val wallpaperVersion by Wallpaper.version.collectAsState()
    val scene = remember { makeBackdrop(defaultScene()) }
    val wallpaper by produceState<Backdrop?>(null, wallpaperVersion) {
        value = withContext(Dispatchers.IO) { Wallpaper.load(context)?.let(::makeBackdrop) }
    }
    val fallback = wallpaper ?: scene
    val chosen by produceState<Backdrop?>(null, photo) {
        value = photo?.let { uri ->
            withContext(Dispatchers.IO) {
                runCatching {
                    val bitmap = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        context.contentResolver.loadThumbnail(uri, Size(720, 1280), null)
                    } else {
                        context.contentResolver.openInputStream(uri)?.use { input ->
                            BitmapFactory.decodeStream(input, null, BitmapFactory.Options().apply { inSampleSize = 4 })
                        }
                    }
                    bitmap?.let(::makeBackdrop)
                }.getOrNull()
            }
        }
    }
    val backdrop = chosen ?: fallback
    BoxWithConstraints(Modifier.fillMaxSize()) {
        backdrop.rootSize = IntSize(constraints.maxWidth, constraints.maxHeight)
        // The window's size, measured here anyway: every screen adapts to it, live as the window changes.
        val fontScale = androidx.compose.ui.platform.LocalDensity.current.fontScale
        val layout = remember(maxWidth, maxHeight, fontScale) { com.fastshare.android.model.ScreenLayout.from(maxWidth.value, maxHeight.value, fontScale) }
        Crossfade(backdrop, animationSpec = tween(450), label = "backdrop") { shown ->
            // The scrim that keeps white text readable is already painted into the picture (see makeBackdrop):
            // one full-screen layer instead of two, which weaker phone GPUs feel on every frame.
            Image(shown.sharp, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        }
        CompositionLocalProvider(LocalBackdrop provides backdrop, LocalScreenLayout provides layout, androidx.compose.material3.LocalContentColor provides Color(0xFFF5F6F8)) { content() }
    }
}

/** The backdrop again, for full-screen sheets that cover the main screen. */
@Composable
fun BackdropLayer() {
    val backdrop = LocalBackdrop.current ?: return
    Box(Modifier.fillMaxSize()) {
        Image(backdrop.sharp, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        // The picture already carries the scrim; this brings it to the same depth sheets always had.
        Box(Modifier.fillMaxSize().drawBehind { drawRect(Color(0x66000000)) })
    }
}

/**
 * Frosted glass: the blurred backdrop showing through, a light tint, a top sheen and a fine edge.
 * [strength] raises the tint for panels that carry a lot of text.
 */
fun Modifier.glass(shape: Shape = RoundedCornerShape(24.dp), strength: Float = 1f, edge: Boolean = true, shine: Boolean = true): Modifier = composed {
    val backdrop = LocalBackdrop.current
    val position = remember { mutableStateOf(Offset.Zero) }
    val glassy = this
        .onGloballyPositioned { position.value = it.boundsInRoot().topLeft }
        // Shape, path and sheen are built once per size, not again on every frame.
        .drawWithCache {
            val outline = shape.createOutline(size, layoutDirection, this)
            // A rounded rectangle with the same radius on every corner (almost every panel) is drawn as a round rect:
            // phone GPUs draw that natively, while a general path costs much more each frame.
            val simple = (outline as? Outline.Rounded)?.roundRect?.takeIf {
                it.topLeftCornerRadius == it.topRightCornerRadius && it.topLeftCornerRadius == it.bottomLeftCornerRadius &&
                    it.topLeftCornerRadius == it.bottomRightCornerRadius
            } ?: (outline as? Outline.Rectangle)?.rect?.let { androidx.compose.ui.geometry.RoundRect(it) }
            val radius = simple?.topLeftCornerRadius ?: CornerRadius.Zero
            val path = when (outline) {
                is Outline.Rectangle -> Path().apply { addRect(outline.rect) }
                is Outline.Rounded -> Path().apply { addRoundRect(outline.roundRect) }
                is Outline.Generic -> outline.path
            }
            // Tint and top sheen as one fill (the darkening is already in the frosted picture): two layers per panel.
            val tintAlpha = 0.10f * strength
            val sheenAndTint = if (shine) Brush.verticalGradient(
                0f to Color.White.copy(alpha = tintAlpha + 0.12f * (1 - tintAlpha)),
                0.45f to Color.White.copy(alpha = tintAlpha), 1f to Color.White.copy(alpha = tintAlpha),
                endY = size.height) else androidx.compose.ui.graphics.SolidColor(Color.White.copy(alpha = tintAlpha))
            // The frosted backdrop fills the shape as a pattern, lined up with the screen behind it: one cheap fill
            // instead of a full-screen image through a rounded clip (heavy on phone GPUs while things slide).
            val ready = backdrop != null && backdrop.rootSize != IntSize.Zero
            val shader = if (ready) android.graphics.BitmapShader(backdrop!!.frosted.asAndroidBitmap(), Shader.TileMode.CLAMP, Shader.TileMode.CLAMP) else null
            val frost = shader?.let { androidx.compose.ui.graphics.ShaderBrush(it) }
            val frostPaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG or android.graphics.Paint.FILTER_BITMAP_FLAG or android.graphics.Paint.DITHER_FLAG)
            val place = android.graphics.Matrix()
            val (srcOffset, srcSize) = if (ready) cropFor(backdrop!!.frosted, backdrop.rootSize) else IntOffset.Zero to IntSize(1, 1)
            onDrawBehind {
                if (shader != null && frost != null) {
                    place.setTranslate(-srcOffset.x.toFloat(), -srcOffset.y.toFloat())
                    place.postScale(backdrop!!.rootSize.width / srcSize.width.toFloat(), backdrop.rootSize.height / srcSize.height.toFloat())
                    place.postTranslate(-position.value.x, -position.value.y)
                    shader.setLocalMatrix(place)
                    // Smoothed and dithered: the small blurred picture is stretched a lot, and without these the
                    // soft gradients show as visible steps and blocks.
                    frostPaint.shader = shader
                    drawIntoCanvas {
                        if (simple != null) it.nativeCanvas.drawRoundRect(simple.left, simple.top, simple.right, simple.bottom, radius.x, radius.y, frostPaint)
                        else it.nativeCanvas.drawPath(path.asAndroidPath(), frostPaint)
                    }
                }
                if (simple != null) drawRoundRect(sheenAndTint, Offset(simple.left, simple.top),
                    androidx.compose.ui.geometry.Size(simple.width, simple.height), radius)
                else drawPath(path, sheenAndTint)
            }
        }
    if (edge) glassy.border(1.dp, Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.34f), Color.White.copy(alpha = 0.10f))), shape) else glassy
}

/**
 * One slice of a tall glass card built row by row (a lazy list): glass, plus just its part of the card's edge,
 * the top of the card on the first row, the bottom on the last, and the sides on every row, so it reads as one card.
 */
fun Modifier.glassSlice(first: Boolean, last: Boolean, radius: Dp = 24.dp): Modifier {
    val shape = RoundedCornerShape(topStart = if (first) radius else 0.dp, topEnd = if (first) radius else 0.dp,
        bottomStart = if (last) radius else 0.dp, bottomEnd = if (last) radius else 0.dp)
    // Only the top slice carries the card's sheen; on every row it would read as stripes.
    return glass(shape, edge = false, shine = first).drawWithCache {
        val r = radius.toPx(); val w = 1.dp.toPx()
        // A full card outline, stretched past the slice where the card continues, then cut to the slice.
        val top = if (first) w / 2 else -3 * r
        val bottom = if (last) size.height - w / 2 else size.height + 3 * r
        val edgeColor = Color.White.copy(alpha = if (first) 0.26f else 0.16f)
        onDrawBehind {
            clipRect {
                drawRoundRect(edgeColor, Offset(w / 2, top), androidx.compose.ui.geometry.Size(size.width - w, bottom - top), CornerRadius(r), style = Stroke(w))
            }
        }
    }
}

/** The part of [image] that a centre-crop to [target] shows. */
private fun cropFor(image: ImageBitmap, target: IntSize): Pair<IntOffset, IntSize> {
    val imageRatio = image.width.toFloat() / image.height
    val targetRatio = target.width.toFloat() / target.height
    return if (imageRatio > targetRatio) {
        val width = (image.height * targetRatio).toInt().coerceAtLeast(1)
        IntOffset((image.width - width) / 2, 0) to IntSize(width, image.height)
    } else {
        val height = (image.width / targetRatio).toInt().coerceAtLeast(1)
        IntOffset(0, (image.height - height) / 2) to IntSize(image.width, height)
    }
}

private fun makeBackdrop(source: Bitmap): Backdrop {
    // Blurred once, here, never per frame: halved step by step (so every pixel counts, no skipped rows that show as
    // blocks), softened with a few box-blur passes while tiny, then grown back smoothly.
    val small = boxBlurred(halvedTo(source, 72), radius = 2, passes = 3)
    val frosted = Bitmap.createScaledBitmap(small, 360, (360f * source.height / source.width).toInt().coerceAtLeast(2), true)
    // A bright picture (a white document, snow, the sky) would turn the glass nearly white and hide the white
    // text on it: dim it down to the brightness of an ordinary photo. Dark pictures are left as they are.
    val dim = (MAX_BACKDROP_LIGHT / averageLight(small)).coerceAtMost(1f)
    val sharp = withScrim(if (dim >= 0.98f) source else dimmed(source, dim))
    // The glass's 18% darkening is baked into the frosted copy, so panels don't draw it every frame.
    return Backdrop(sharp.asImageBitmap(), dimmed(frosted, (if (dim >= 0.98f) 1f else dim) * (1f - GLASS_DARKEN)).asImageBitmap())
}

/** [source] halved again and again (each step averages 2x2 pixels) and then scaled to [width] pixels wide. */
private fun halvedTo(source: Bitmap, width: Int): Bitmap {
    var image = source
    while (image.width / 2 >= width) {
        val half = Bitmap.createScaledBitmap(image, image.width / 2, (image.height / 2).coerceAtLeast(2), true)
        if (image !== source) image.recycle() // each step is needed only for the next: keep the peak memory low
        image = half
    }
    val out = Bitmap.createScaledBitmap(image, width, (width.toFloat() * source.height / source.width).toInt().coerceAtLeast(2), true)
    if (image !== source && image !== out) image.recycle()
    return out
}

/** A soft blur of a small bitmap: [passes] box blurs of [radius] pixels across, then down (three come close to a Gaussian). */
private fun boxBlurred(source: Bitmap, radius: Int, passes: Int): Bitmap {
    val w = source.width; val h = source.height
    val pixels = IntArray(w * h).also { source.getPixels(it, 0, w, 0, 0, w, h) }
    val spare = IntArray(w * h)
    fun blur(from: IntArray, to: IntArray, length: Int, lines: Int, step: Int, lineStep: Int) {
        val span = 2 * radius + 1
        for (line in 0 until lines) {
            val base = line * lineStep
            for (i in 0 until length) {
                var r = 0; var g = 0; var b = 0
                for (k in -radius..radius) {
                    val p = from[base + (i + k).coerceIn(0, length - 1) * step]
                    r += (p shr 16) and 0xFF; g += (p shr 8) and 0xFF; b += p and 0xFF
                }
                to[base + i * step] = (0xFF shl 24) or ((r / span) shl 16) or ((g / span) shl 8) or (b / span)
            }
        }
    }
    repeat(passes) {
        blur(pixels, spare, length = w, lines = h, step = 1, lineStep = w)
        blur(spare, pixels, length = h, lines = w, step = w, lineStep = 1)
    }
    return Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply { setPixels(pixels, 0, w, 0, 0, w, h) }
}

/** How much the glass darkens what shows through it. */
private const val GLASS_DARKEN = 0.18f

/** A copy of [source] with the soft top-and-bottom scrim that keeps white text readable painted in. */
private fun withScrim(source: Bitmap): Bitmap {
    val out = source.copy(Bitmap.Config.ARGB_8888, true)
    val paint = Paint().apply {
        shader = LinearGradient(0f, 0f, 0f, out.height.toFloat(), intArrayOf(0x59000000, 0x33000000, 0x80000000.toInt()), null, Shader.TileMode.CLAMP)
    }
    AndroidCanvas(out).drawRect(0f, 0f, out.width.toFloat(), out.height.toFloat(), paint)
    return out
}

/** How bright a picture may be behind glass (0 = black, 1 = white), measured as average luminance. */
private const val MAX_BACKDROP_LIGHT = 0.36f

/** Average luminance of a (small) bitmap, 0..1. */
private fun averageLight(bitmap: Bitmap): Float {
    val pixels = IntArray(bitmap.width * bitmap.height)
    bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
    var sum = 0.0
    for (p in pixels) sum += (0.2126 * ((p shr 16) and 0xFF) + 0.7152 * ((p shr 8) and 0xFF) + 0.0722 * (p and 0xFF)) / 255.0
    return (sum / pixels.size).toFloat().coerceAtLeast(0.01f)
}

/** A copy of [source] with every colour scaled by [factor] (darker, same hues). */
private fun dimmed(source: Bitmap, factor: Float): Bitmap {
    val out = Bitmap.createBitmap(source.width, source.height, Bitmap.Config.ARGB_8888)
    val paint = Paint(Paint.FILTER_BITMAP_FLAG).apply {
        colorFilter = android.graphics.ColorMatrixColorFilter(android.graphics.ColorMatrix().apply { setScale(factor, factor, factor, 1f) })
    }
    AndroidCanvas(out).drawBitmap(source, 0f, 0f, paint)
    return out
}

/** A dusk sky over hills, used until the user picks a photo. */
private fun defaultScene(): Bitmap {
    val width = 540
    val height = 1170
    val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
    val canvas = AndroidCanvas(bitmap)
    val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    paint.shader = LinearGradient(0f, 0f, 0f, height.toFloat(),
        intArrayOf(0xFF1B2450.toInt(), 0xFF5A3F7A.toInt(), 0xFFD9826A.toInt(), 0xFF2A1F38.toInt()),
        floatArrayOf(0f, 0.45f, 0.62f, 1f), Shader.TileMode.CLAMP)
    canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), paint)
    paint.shader = RadialGradient(width * 0.7f, height * 0.58f, width * 0.55f, 0x99FFC08A.toInt(), 0x00FFC08A, Shader.TileMode.CLAMP)
    canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), paint)
    paint.shader = null
    val ridges = listOf(0xFF3B2C4E.toInt() to 0.63f, 0xFF2A2140.toInt() to 0.70f, 0xFF1A1529.toInt() to 0.79f, 0xFF100D1A.toInt() to 0.88f)
    ridges.forEachIndexed { index, (color, base) ->
        paint.color = color
        val path = android.graphics.Path()
        path.moveTo(0f, height.toFloat())
        var x = 0f
        while (x <= width) {
            val wave = kotlin.math.sin((x / width) * (3.2f + index) + index * 1.7f) * 26f + kotlin.math.sin((x / width) * 9f + index) * 9f
            path.lineTo(x, height * base + wave)
            x += 6f
        }
        path.lineTo(width.toFloat(), height.toFloat())
        path.close()
        canvas.drawPath(path, paint)
    }
    return bitmap
}

