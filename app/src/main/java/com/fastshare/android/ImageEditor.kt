package com.fastshare.android

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas as AndroidCanvas
import android.graphics.ColorMatrix as AndroidColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Matrix
import android.graphics.Paint
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.fastshare.android.network.PcEntry
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** The part of a picture that is kept, as fractions of its width and height (0 to 1). */
data class CropBox(val left: Float, val top: Float, val right: Float, val bottom: Float) {
    val width get() = right - left
    val height get() = bottom - top

    companion object {
        val Full = CropBox(0f, 0f, 1f, 1f)
    }
}

/** How a crop box moves and resizes while a finger drags it. Pure arithmetic, so it is tested without a screen. */
object CropMath {
    /** The smallest side a box may shrink to, as a fraction of the picture. */
    const val MIN = 0.08f

    /** The box's width over its height in fractions, for a picture-shaped [aspect] (width / height), or null for a free box. */
    fun ratioFor(aspect: Float?, imageWidth: Int, imageHeight: Int): Float? = aspect?.let { it * imageHeight / imageWidth }

    /** Moves the whole box, never past the edges of the picture. */
    fun move(box: CropBox, dx: Float, dy: Float): CropBox {
        val x = dx.coerceIn(-box.left, 1f - box.right)
        val y = dy.coerceIn(-box.top, 1f - box.bottom)
        return CropBox(box.left + x, box.top + y, box.right + x, box.bottom + y)
    }

    /**
     * Drags one corner (0 top left, 1 top right, 2 bottom left, 3 bottom right). With a [ratio] the opposite corner stays put
     * and the box keeps its shape.
     */
    fun resize(box: CropBox, corner: Int, dx: Float, dy: Float, ratio: Float?): CropBox {
        var l = box.left; var t = box.top; var r = box.right; var b = box.bottom
        // Each edge that moves is held between the picture's edge and the edge that stays, so the box can't flip or vanish.
        if (corner == 0 || corner == 2) l = (box.left + dx).coerceIn(0f, box.right - MIN) else r = (box.right + dx).coerceIn(box.left + MIN, 1f)
        if (corner == 0 || corner == 1) t = (box.top + dy).coerceIn(0f, box.bottom - MIN) else b = (box.bottom + dy).coerceIn(box.top + MIN, 1f)
        if (ratio == null) return CropBox(l, t, r, b)
        // Keep the shape, never smaller than the minimum on either side, and never past the picture's edge.
        val availW = if (corner == 0 || corner == 2) r else 1f - l
        val availH = if (corner == 0 || corner == 1) b else 1f - t
        val minW = maxOf(MIN, MIN * ratio)
        val w = minOf(r - l, (b - t) * ratio).coerceAtLeast(minW).coerceAtMost(minOf(availW, availH * ratio))
        val h = w / ratio
        return when (corner) {
            0 -> CropBox(r - w, b - h, r, b)
            1 -> CropBox(l, b - h, l + w, b)
            2 -> CropBox(r - w, t, r, t + h)
            else -> CropBox(l, t, l + w, t + h)
        }
    }

    /** The biggest box of this [ratio] that fits in [box], kept around its centre. */
    fun fit(box: CropBox, ratio: Float): CropBox {
        var w = box.width
        var h = box.height
        if (w / h > ratio) w = h * ratio else h = w / ratio
        val left = ((box.left + box.right) / 2 - w / 2).coerceIn(0f, 1f - w)
        val top = ((box.top + box.bottom) / 2 - h / 2).coerceIn(0f, 1f - h)
        return CropBox(left, top, left + w, top + h)
    }
}

/** Turning, flipping, cropping and brightening a picture, and reading and writing it. */
object ImageEdit {
    /** The longest side the editor works at; bigger pictures are shrunk to fit in memory (and then can only be saved as a copy). */
    const val MAX_EDGE = 4096

    class Decoded(val bitmap: Bitmap, val shrunk: Boolean)

    /** Decodes the picture upright (the camera's rotation note is applied) and no larger than [MAX_EDGE]. */
    fun decode(bytes: ByteArray): Decoded? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sample = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / sample > MAX_EDGE) sample *= 2
        val raw = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample }) ?: return null
        val orientation = runCatching {
            android.media.ExifInterface(ByteArrayInputStream(bytes)).getAttributeInt(android.media.ExifInterface.TAG_ORIENTATION, 1)
        }.getOrDefault(1)
        return Decoded(upright(raw, orientation), sample > 1)
    }

    private fun upright(source: Bitmap, orientation: Int): Bitmap {
        val matrix = Matrix()
        when (orientation) {
            2 -> matrix.postScale(-1f, 1f)
            3 -> matrix.postRotate(180f)
            4 -> matrix.postScale(1f, -1f)
            5 -> { matrix.postRotate(90f); matrix.postScale(-1f, 1f) }
            6 -> matrix.postRotate(90f)
            7 -> { matrix.postRotate(-90f); matrix.postScale(-1f, 1f) }
            8 -> matrix.postRotate(-90f)
            else -> return source
        }
        return Bitmap.createBitmap(source, 0, 0, source.width, source.height, matrix, true)
    }

    /** The picture flipped (left to right) and then turned [quarterTurns] times clockwise. */
    fun turned(source: Bitmap, quarterTurns: Int, flipped: Boolean): Bitmap {
        val turns = ((quarterTurns % 4) + 4) % 4
        if (turns == 0 && !flipped) return source
        val matrix = Matrix()
        if (flipped) matrix.preScale(-1f, 1f)
        matrix.postRotate(90f * turns)
        return Bitmap.createBitmap(source, 0, 0, source.width, source.height, matrix, true)
    }

    /** The kept part of [turned], made lighter or darker by [brightness] (-1 to 1). */
    fun finish(turned: Bitmap, crop: CropBox, brightness: Float): Bitmap {
        val x = (crop.left * turned.width).toInt().coerceIn(0, turned.width - 1)
        val y = (crop.top * turned.height).toInt().coerceIn(0, turned.height - 1)
        val w = (crop.width * turned.width).toInt().coerceIn(1, turned.width - x)
        val h = (crop.height * turned.height).toInt().coerceIn(1, turned.height - y)
        val kept = if (x == 0 && y == 0 && w == turned.width && h == turned.height) turned else Bitmap.createBitmap(turned, x, y, w, h)
        if (brightness == 0f) return kept
        val result = Bitmap.createBitmap(kept.width, kept.height, Bitmap.Config.ARGB_8888)
        val paint = Paint().apply { colorFilter = ColorMatrixColorFilter(AndroidColorMatrix(brightnessMatrix(brightness))) }
        AndroidCanvas(result).drawBitmap(kept, 0f, 0f, paint)
        return result
    }

    /** A colour matrix that adds [brightness] (-1 to 1) of light. The same numbers the preview uses. */
    fun brightnessMatrix(brightness: Float): FloatArray {
        val add = brightness * 90f
        return floatArrayOf(
            1f, 0f, 0f, 0f, add,
            0f, 1f, 0f, 0f, add,
            0f, 0f, 1f, 0f, add,
            0f, 0f, 0f, 1f, 0f,
        )
    }

    fun encode(bitmap: Bitmap, png: Boolean): ByteArray {
        val out = ByteArrayOutputStream()
        if (png) bitmap.compress(Bitmap.CompressFormat.PNG, 100, out) else bitmap.compress(Bitmap.CompressFormat.JPEG, 93, out)
        return out.toByteArray()
    }

    fun isEditable(name: String): Boolean = name.substringAfterLast('.', "").lowercase() in setOf("jpg", "jpeg", "png", "webp", "bmp")
}

private val Danger = Color(0xFFFF7A7A)

/**
 * Edit a picture from the PC: turn, flip, crop (free or to a shape) and brighten, then save a copy beside it, or replace the
 * original (which goes to the PC's Recycle Bin first). [saveImage] sends the finished picture and returns the name it was
 * saved under.
 */
@Composable
fun ImageEditor(
    entry: PcEntry, entryPath: String, folderPath: String,
    loadImage: suspend (String) -> ByteArray,
    saveImage: suspend (folder: String, name: String, bytes: ByteArray, replace: String?) -> String,
    onClose: () -> Unit, onSaved: (String) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val scope = rememberCoroutineScope()
    var decoded by remember { mutableStateOf<ImageEdit.Decoded?>(null) }
    var loadFailed by remember { mutableStateOf<String?>(null) }
    var turns by remember { mutableStateOf(0) }
    var flipped by remember { mutableStateOf(false) }
    var crop by remember { mutableStateOf(CropBox.Full) }
    var aspect by remember { mutableStateOf<Float?>(null) }
    var brightness by remember { mutableStateOf(0f) }
    var saving by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(entryPath) {
        runCatching {
            val bytes = loadImage(entryPath)
            withContext(Dispatchers.Default) { ImageEdit.decode(bytes) } ?: throw java.io.IOException("That picture can't be opened here.")
        }.onSuccess { decoded = it }.onFailure { loadFailed = it.message?.takeIf(String::isNotBlank) ?: "Couldn't open that picture." }
    }

    val source = decoded?.bitmap
    val turned = remember(source, turns, flipped) { source?.let { ImageEdit.turned(it, turns, flipped) } }
    val ext = entry.name.substringAfterLast('.', "").lowercase()
    val keepsFormat = ext in setOf("jpg", "jpeg", "png")
    val canReplace = keepsFormat && decoded?.shrunk == false

    fun setAspect(value: Float?) {
        aspect = value
        val t = turned ?: return
        CropMath.ratioFor(value, t.width, t.height)?.let { crop = CropMath.fit(crop, it) }
    }

    fun save(replace: Boolean) {
        val t = turned ?: return
        saving = true; problem = null
        scope.launch {
            runCatching {
                val (bytes, name) = withContext(Dispatchers.Default) {
                    val result = ImageEdit.finish(t, crop, brightness)
                    val png = ext == "png" // a JPEG stays a JPEG; a copy of a WebP or BMP is saved as a JPEG
                    val encoded = ImageEdit.encode(result, png)
                    val base = entry.name.substringBeforeLast('.')
                    encoded to if (replace) entry.name else "$base (edited)" + if (png) ".png" else ".jpg"
                }
                saveImage(folderPath, name, bytes, if (replace) entryPath else null)
            }.onSuccess { onSaved(it) }
                .onFailure { problem = it.message?.takeIf(String::isNotBlank) ?: "Couldn't save that on the PC."; saving = false }
        }
    }

    Dialog(onDismissRequest = { if (!saving) onClose() }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Box(Modifier.fillMaxSize().background(Color(0xFF05060A))) {
            // A dialog is not given the system bar insets, so the edges keep their own room.
            Column(Modifier.fillMaxSize().padding(start = 16.dp, end = 16.dp, top = 40.dp, bottom = 44.dp)) {
                Text("Edit picture", fontSize = 20.sp, fontWeight = FontWeight.Bold)
                Text(entry.name, color = colors.onSurfaceVariant, fontSize = 12.sp, maxLines = 1)
                Spacer(Modifier.size(10.dp))
                Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                    when {
                        loadFailed != null -> Text(loadFailed!!, color = Danger)
                        turned == null -> Text("Opening the picture…", color = colors.onSurfaceVariant)
                        else -> CropCanvas(turned, crop, brightness, CropMath.ratioFor(aspect, turned.width, turned.height)) { crop = it }
                    }
                }
                if (turned != null) {
                    Spacer(Modifier.size(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        FilledTonalButton(onClick = { turns = (turns + 3) % 4; crop = CropBox.Full; aspect = null }, enabled = !saving) { Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) { RotateGlyph(clockwise = false, color = MaterialTheme.colorScheme.onSecondaryContainer); Text("Left") } }
                        FilledTonalButton(onClick = { turns = (turns + 1) % 4; crop = CropBox.Full; aspect = null }, enabled = !saving) { Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) { RotateGlyph(clockwise = true, color = MaterialTheme.colorScheme.onSecondaryContainer); Text("Right") } }
                        FilledTonalButton(onClick = { flipped = !flipped; crop = CropBox.Full; aspect = null }, enabled = !saving) { Text("Flip") }
                        TextButton(onClick = { turns = 0; flipped = false; crop = CropBox.Full; aspect = null; brightness = 0f }, enabled = !saving) { Text("Reset") }
                    }
                    Row(Modifier.horizontalScroll(rememberScrollState()).padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf<Pair<String, Float?>>("Free" to null, "1:1" to 1f, "4:3" to 4f / 3f, "3:4" to 3f / 4f, "16:9" to 16f / 9f, "9:16" to 9f / 16f)
                            .forEach { (label, value) -> AspectChip(label, aspect == value) { setAspect(value) } }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 4.dp)) {
                        Text("Brightness", fontSize = 13.sp, color = colors.onSurfaceVariant)
                        Slider(value = brightness, onValueChange = { brightness = it }, valueRange = -1f..1f, modifier = Modifier.weight(1f).padding(start = 12.dp))
                    }
                    if (decoded?.shrunk == true) Text(
                        "This picture is very large, so it is edited at reduced size and can only be saved as a copy.",
                        color = colors.onSurfaceVariant, fontSize = 12.sp,
                    )
                    problem?.let { Text(it, color = Danger, fontSize = 13.sp, modifier = Modifier.padding(top = 4.dp)) }
                    Spacer(Modifier.size(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        TextButton(onClick = onClose, enabled = !saving) { Text("Cancel") }
                        if (canReplace) FilledTonalButton(onClick = { save(true) }, enabled = !saving) { Text("Replace") }
                        Button(
                            onClick = { save(false) }, enabled = !saving, modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                            shape = RoundedCornerShape(24.dp),
                            colors = androidx.compose.material3.ButtonDefaults.buttonColors(containerColor = Color.White, contentColor = Color(0xFF0E1014)),
                        ) { Text(if (saving) "Saving…" else "Save a copy", fontWeight = FontWeight.SemiBold, maxLines = 1) }
                    }
                    if (canReplace) Text(
                        "Replace puts the original in the PC's Recycle Bin first, so you can get it back.",
                        color = colors.onSurfaceVariant, fontSize = 11.sp, modifier = Modifier.padding(top = 6.dp, start = 4.dp),
                    )
                } else {
                    Spacer(Modifier.size(8.dp))
                    TextButton(onClick = onClose) { Text("Close") }
                }
            }
        }
    }
}

@Composable
private fun AspectChip(label: String, selected: Boolean, onClick: () -> Unit) {
    Text(
        label, fontSize = 13.sp, fontWeight = FontWeight.SemiBold,
        color = if (selected) Color(0xFF0E1014) else MaterialTheme.colorScheme.onSurface,
        modifier = Modifier.clip(RoundedCornerShape(17.dp)).background(if (selected) Color.White else Color(0x33FFFFFF))
            .clickable(onClick = onClick).padding(horizontal = 14.dp, vertical = 8.dp),
    )
}

/** The picture with a crop box over it: drag inside to move it, drag a corner to resize it. */
@Composable
private fun CropCanvas(picture: Bitmap, crop: CropBox, brightness: Float, ratio: Float?, onCrop: (CropBox) -> Unit) {
    val image = remember(picture) { picture.asImageBitmap() }
    val cropNow by rememberUpdatedState(crop)
    val ratioNow by rememberUpdatedState(ratio)
    val onCropNow by rememberUpdatedState(onCrop)
    val grab = with(LocalDensity.current) { 44.dp.toPx() }
    val handle = with(LocalDensity.current) { 9.dp.toPx() }
    val line = with(LocalDensity.current) { 2.dp.toPx() }
    fun fitRect(size: IntSize): Triple<Offset, Float, Float> {
        val scale = minOf(size.width / picture.width.toFloat(), size.height / picture.height.toFloat())
        val w = picture.width * scale
        val h = picture.height * scale
        return Triple(Offset((size.width - w) / 2, (size.height - h) / 2), w, h)
    }
    Canvas(
        Modifier.fillMaxSize().pointerInput(picture) {
            var mode = -2 // -2 nothing, -1 move, 0..3 a corner
            detectDragGestures(
                onDragStart = { start ->
                    val (origin, w, h) = fitRect(size)
                    val box = cropNow
                    val corners = listOf(
                        Offset(origin.x + box.left * w, origin.y + box.top * h), Offset(origin.x + box.right * w, origin.y + box.top * h),
                        Offset(origin.x + box.left * w, origin.y + box.bottom * h), Offset(origin.x + box.right * w, origin.y + box.bottom * h),
                    )
                    val nearest = corners.indices.minByOrNull { (corners[it] - start).getDistance() }!!
                    mode = when {
                        (corners[nearest] - start).getDistance() <= grab -> nearest
                        start.x in corners[0].x..corners[3].x && start.y in corners[0].y..corners[3].y -> -1
                        else -> -2
                    }
                },
                onDrag = { change, drag ->
                    change.consume()
                    val (_, w, h) = fitRect(size)
                    val dx = drag.x / w
                    val dy = drag.y / h
                    when {
                        mode == -1 -> onCropNow(CropMath.move(cropNow, dx, dy))
                        mode >= 0 -> onCropNow(CropMath.resize(cropNow, mode, dx, dy, ratioNow))
                    }
                },
            )
        },
    ) {
        val (origin, w, h) = fitRect(IntSize(size.width.toInt(), size.height.toInt()))
        drawImage(
            image, dstOffset = IntOffset(origin.x.toInt(), origin.y.toInt()), dstSize = IntSize(w.toInt(), h.toInt()),
            colorFilter = if (brightness == 0f) null else ColorFilter.colorMatrix(ColorMatrix(ImageEdit.brightnessMatrix(brightness))),
        )
        val l = origin.x + crop.left * w
        val t = origin.y + crop.top * h
        val r = origin.x + crop.right * w
        val b = origin.y + crop.bottom * h
        val dim = Color(0xB0000000)
        // Everything outside the kept part is dimmed.
        drawRect(dim, Offset(origin.x, origin.y), Size(w, t - origin.y))
        drawRect(dim, Offset(origin.x, b), Size(w, origin.y + h - b))
        drawRect(dim, Offset(origin.x, t), Size(l - origin.x, b - t))
        drawRect(dim, Offset(r, t), Size(origin.x + w - r, b - t))
        drawRect(Color.White, Offset(l, t), Size(r - l, b - t), style = Stroke(line))
        // Thirds, to help line things up.
        for (i in 1..2) {
            drawLine(Color(0x66FFFFFF), Offset(l + (r - l) * i / 3, t), Offset(l + (r - l) * i / 3, b), line / 2)
            drawLine(Color(0x66FFFFFF), Offset(l, t + (b - t) * i / 3), Offset(r, t + (b - t) * i / 3), line / 2)
        }
        listOf(Offset(l, t), Offset(r, t), Offset(l, b), Offset(r, b)).forEach { drawCircle(Color.White, handle, it) }
    }
}
