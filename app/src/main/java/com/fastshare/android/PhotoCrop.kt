package com.fastshare.android

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Rect
import android.net.Uri
import androidx.compose.foundation.Canvas as ComposeCanvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Which part of a picture the circle shows: a square [side] wide with its top-left corner at ([left], [top]), in picture pixels. */
data class CropRegion(val left: Float, val top: Float, val side: Float)

/**
 * The maths behind the circle crop. The picture is first scaled so it just covers a square window of [window] pixels, then
 * zoomed by [zoom] (1 = just covers) and moved by ([moveX], [moveY]) pixels from the middle.
 */
object PhotoCrop {
    const val MAX_ZOOM = 6f

    /** How far the picture may move in each direction before the window would show empty space. */
    fun maxMove(width: Int, height: Int, window: Float, zoom: Float): Pair<Float, Float> {
        val scale = window / minOf(width, height) * zoom
        return maxOf(0f, (width * scale - window) / 2f) to maxOf(0f, (height * scale - window) / 2f)
    }

    fun clampMove(width: Int, height: Int, window: Float, zoom: Float, moveX: Float, moveY: Float): Offset {
        val (limitX, limitY) = maxMove(width, height, window, zoom)
        return Offset(moveX.coerceIn(-limitX, limitX), moveY.coerceIn(-limitY, limitY))
    }

    /** The square of the picture that ends up in the window, in picture pixels. */
    fun region(width: Int, height: Int, window: Float, zoom: Float, moveX: Float, moveY: Float): CropRegion {
        val scale = window / minOf(width, height) * zoom
        val side = window / scale
        val centerX = width / 2f - moveX / scale
        val centerY = height / 2f - moveY / scale
        return CropRegion(centerX - side / 2f, centerY - side / 2f, side)
    }

    /** Cuts [region] out of [source] as a [size]-pixel square. */
    fun cut(source: Bitmap, region: CropRegion, size: Int): Bitmap {
        val out = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val left = region.left.coerceIn(0f, (source.width - region.side).coerceAtLeast(0f))
        val top = region.top.coerceIn(0f, (source.height - region.side).coerceAtLeast(0f))
        val side = region.side.coerceAtMost(minOf(source.width, source.height).toFloat())
        Canvas(out).drawBitmap(source, Rect(left.toInt(), top.toInt(), (left + side).toInt(), (top + side).toInt()), Rect(0, 0, size, size), null)
        return out
    }

    /** Opens a picture for cropping: shrunk to a sensible size, and turned upright the way the camera meant it. */
    fun load(context: Context, uri: Uri, longestSide: Int = 2048): Bitmap? = runCatching {
        val resolver = context.contentResolver
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sample = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= longestSide) sample *= 2
        val decoded = resolver.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample })
        } ?: return null
        val orientation = runCatching {
            resolver.openInputStream(uri)?.use { android.media.ExifInterface(it).getAttributeInt(android.media.ExifInterface.TAG_ORIENTATION, 1) }
        }.getOrNull() ?: 1
        val matrix = Matrix()
        when (orientation) {
            android.media.ExifInterface.ORIENTATION_ROTATE_90 -> matrix.postRotate(90f)
            android.media.ExifInterface.ORIENTATION_ROTATE_180 -> matrix.postRotate(180f)
            android.media.ExifInterface.ORIENTATION_ROTATE_270 -> matrix.postRotate(270f)
            android.media.ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.postScale(-1f, 1f)
            android.media.ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.postScale(1f, -1f)
            else -> return decoded
        }
        Bitmap.createBitmap(decoded, 0, 0, decoded.width, decoded.height, matrix, true)
    }.getOrNull()
}

/**
 * A full-screen editor for the photo shown in this device's circle: drag to move, pinch to zoom, and the circle shows
 * exactly what other devices will see. [onUse] gets the cropped square.
 */
@Composable
fun PhotoCropDialog(uri: Uri, onUse: (Bitmap) -> Unit, onCancel: () -> Unit) {
    Dialog(onDismissRequest = onCancel, properties = DialogProperties(usePlatformDefaultWidth = false, dismissOnClickOutside = false)) {
        val context = LocalContext.current
        val picture by produceState<Bitmap?>(null, uri) { value = withContext(Dispatchers.IO) { PhotoCrop.load(context, uri) } }
        Box(Modifier.fillMaxSize().background(Color(0xFF080A10))) {
            val bitmap = picture
            if (bitmap == null) {
                Text("Opening your picture…", Modifier.align(Alignment.Center), color = Color.White, fontSize = 15.sp)
            } else {
                Cropper(bitmap, onUse, onCancel)
            }
        }
    }
}

@Composable
internal fun Cropper(bitmap: Bitmap, onUse: (Bitmap) -> Unit, onCancel: () -> Unit) {
    var zoom by remember { mutableFloatStateOf(1f) }
    var move by remember { mutableStateOf(Offset.Zero) }
    // The size of the square window on screen, in pixels: the crop is worked out relative to it.
    var windowPx by remember { mutableFloatStateOf(0f) }
    val image = remember(bitmap) { bitmap.asImageBitmap() }
    Column(
        // A dialog is not given the system bar insets, so the bottom keeps its own room for the gesture bar.
        Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().padding(start = 20.dp, end = 20.dp, top = 28.dp, bottom = 44.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text("Move and zoom", color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.Bold, modifier = Modifier.fillMaxWidth())
        Text("Drag to move, pinch to zoom. The circle is what others see.", color = Color(0xFFB6BCCB), fontSize = 14.sp,
            modifier = Modifier.fillMaxWidth().padding(top = 4.dp))
        Spacer(Modifier.weight(1f))
        BoxWithConstraints(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            val window = minOf(maxWidth, 360.dp)
            windowPx = with(androidx.compose.ui.platform.LocalDensity.current) { window.toPx() }
            Box(
                Modifier.size(window).clipToBounds().background(Color.Black)
                    .pointerInput(bitmap) {
                        detectTransformGestures { _, pan, gestureZoom, _ ->
                            zoom = (zoom * gestureZoom).coerceIn(1f, PhotoCrop.MAX_ZOOM)
                            move = PhotoCrop.clampMove(bitmap.width, bitmap.height, windowPx, zoom, move.x + pan.x, move.y + pan.y)
                        }
                    },
            ) {
                Image(
                    image, "Your picture", Modifier.fillMaxSize().graphicsLayer {
                        // Zooming keeps the picture covering the window, so the move is re-limited as the zoom changes.
                        val limited = PhotoCrop.clampMove(bitmap.width, bitmap.height, windowPx, zoom, move.x, move.y)
                        scaleX = zoom; scaleY = zoom; translationX = limited.x; translationY = limited.y
                    },
                    contentScale = ContentScale.Crop,
                )
                // Everything outside the circle is dimmed, so what stays bright is what others see.
                ComposeCanvas(Modifier.fillMaxSize()) {
                    val circle = Path().apply { addOval(androidx.compose.ui.geometry.Rect(Offset.Zero, Size(this@ComposeCanvas.size.width, this@ComposeCanvas.size.height))) }
                    val dim = Path().apply {
                        fillType = PathFillType.EvenOdd
                        addRect(androidx.compose.ui.geometry.Rect(Offset.Zero, this@ComposeCanvas.size))
                        addPath(circle)
                    }
                    drawPath(dim, Color(0xB3080A10))
                    drawPath(circle, Color.White, style = Stroke(2.dp.toPx()))
                }
            }
        }
        Spacer(Modifier.weight(1f))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            FilledTonalButton(onClick = onCancel, modifier = Modifier.weight(1f).heightIn(min = 52.dp)) { Text("Cancel") }
            Button(
                onClick = {
                    if (windowPx > 0f) {
                        val limited = PhotoCrop.clampMove(bitmap.width, bitmap.height, windowPx, zoom, move.x, move.y)
                        onUse(PhotoCrop.cut(bitmap, PhotoCrop.region(bitmap.width, bitmap.height, windowPx, zoom, limited.x, limited.y), 192))
                    }
                },
                modifier = Modifier.weight(1f).heightIn(min = 52.dp),
                colors = androidx.compose.material3.ButtonDefaults.buttonColors(containerColor = Color.White, contentColor = Color(0xFF0E1014)),
            ) { Text("Use photo", fontWeight = FontWeight.SemiBold) }
        }
    }
}
