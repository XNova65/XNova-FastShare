package com.fastshare.android

import android.graphics.Bitmap
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asAndroidPath
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.util.Locale

/**
 * FastShare's file-type icons, the same set the PC draws (Penpot: "File type icons", board 28, "real file look, modern"):
 * a soft white page with a shadow, its corner folded in the type's colour, a glossy colour badge with a white symbol, and
 * the extension. Folders are a glossy yellow folder. Small sizes show the page and badge only.
 * The same list is in windows/FastShare.Windows/Ui/FileIcons.cs; keep the two in step.
 */
object FileIcons {
    class Style(val id: String, val light: Long, val dark: Long, val symbol: String)

    val styles: Map<String, Style> = listOf(
        Style("app", 0xFF6BF2A8, 0xFF13A150, "M5 15a7 7 0 0 1 14 0z M8 8.5L6.5 6 M16 8.5L17.5 6 M9.5 12h.01 M14.5 12h.01"),
        Style("archive", 0xFFFFD45E, 0xFFE07F00, "M12 3v2 M12 7v2 M12 11v2 M10 15h4v4h-4z"),
        Style("pdf", 0xFFFF7E7E, 0xFFD11F2B, "M7 7h10 M7 11h10 M7 15h6"),
        Style("word", 0xFF73A9FF, 0xFF1F4FBF, "M4 6l3 12 5-9 5 9 3-12"),
        Style("sheet", 0xFF5BE38D, 0xFF15803D, "M5 5h14v14H5z M5 10h14 M5 14.5h14 M10 5v14"),
        Style("slides", 0xFFFFA673, 0xFFD9461C, "M3 5h18v10H3z M12 15v4 M8 20h8 M8 12v-2 M12 12V8 M16 12V9"),
        Style("music", 0xFFFF8FDA, 0xFFB026C9, "M9 18V6l11-2v12 M9 18a3 3 0 1 1-6 0 3 3 0 0 1 6 0z M20 16a3 3 0 1 1-6 0 3 3 0 0 1 6 0z"),
        Style("video", 0xFFB09BFF, 0xFF5B3FD1, "M8 5l11 7-11 7z"),
        Style("photo", 0xFF6ADBFF, 0xFF0284C7, "M3 5h18v14H3z M3 16l5-5 4 4 2-2 7 7 M16.5 9a1.5 1.5 0 1 1-3 0 1.5 1.5 0 0 1 3 0z"),
        Style("code", 0xFF6CEBD7, 0xFF0F766E, "M9 7l-6 5 6 5 M15 7l6 5-6 5 M13.5 4l-3 16"),
        Style("text", 0xFFC9D3E3, 0xFF5E6E88, "M5 6h14 M5 10h14 M5 14h14 M5 18h9"),
        Style("program", 0xFF9CC8FF, 0xFF1D4ED8, "M3 5h18v14H3z M3 9h18 M7 13l2.5 2L7 17 M12 17h5"),
        Style("folder", 0xFFFFE07A, 0xFFFFB72B, ""),
        Style("font", 0xFFDDB8FF, 0xFF7C3AED, "M3 19L8 5l5 14 M4.8 14h6.4 M17.5 12a3 3 0 1 1 0 6 3 3 0 0 1 0-6z M20.5 11v8"),
        Style("book", 0xFFF7C28E, 0xFF9A5B2E, "M4 5a2 2 0 0 1 2-2h13v15H6a2 2 0 0 0-2 2z M4 20a2 2 0 0 1 2-2h13v3H6a2 2 0 0 1-2-1z M9 7.5h6"),
        Style("disc", 0xFFE5EAF2, 0xFF5E6B80, "M12 3a9 9 0 1 1 0 18 9 9 0 0 1 0-18z M12 9.5a2.5 2.5 0 1 1 0 5 2.5 2.5 0 0 1 0-5z"),
        Style("other", 0xFFBCC7DB, 0xFF596884, "M7 7h10 M7 11h10 M7 15h6"),
    ).associateBy { it.id }

    private val byExtension: Map<String, String> = mapOf(
        "app" to "apk apks xapk aab",
        "archive" to "zip rar 7z tar gz tgz bz2 xz zst cab",
        "pdf" to "pdf",
        "word" to "doc docx odt rtf pages",
        "sheet" to "xls xlsx ods csv numbers",
        "slides" to "ppt pptx odp key",
        "music" to "mp3 m4a aac wav flac ogg opus wma amr mid midi",
        "video" to "mp4 mkv mov webm avi 3gp m4v wmv flv",
        "photo" to "jpg jpeg png webp heic heif gif bmp tif tiff svg raw dng psd ico",
        "code" to "js ts jsx tsx kt kts java py c cpp h hpp cs go rs html htm css scss sh bat ps1 json xml yml yaml toml sql swift dart php rb lua gradle",
        "text" to "txt md log ini cfg conf srt vtt",
        "program" to "exe msi msix appx dll appimage deb rpm jar",
        "font" to "ttf otf woff woff2",
        "book" to "epub mobi azw azw3 fb2 cbz cbr djvu",
        "disc" to "iso img dmg vhd vhdx bin dat",
    ).flatMap { (style, list) -> list.split(' ').map { it to style } }.toMap()

    // The page and folder colours, shared by every type.
    const val PAGE_TOP = 0xFFFFFFFF
    const val PAGE_BOTTOM = 0xFFEEF1F7
    const val PAGE_LINE = 0xFFD3D9E4
    const val FOLDER_BACK_TOP = 0xFFF7B733
    const val FOLDER_BACK_BOTTOM = 0xFFE08E0B

    fun extension(name: String) = name.substringAfterLast('.', "").lowercase(Locale.US)

    fun style(name: String, folder: Boolean = false): Style =
        styles.getValue(if (folder) "folder" else byExtension[extension(name)] ?: "other")

    /** "APK", "DOCX", "FILE"; a folder has none. At most four letters. */
    fun label(name: String, folder: Boolean = false): String =
        if (folder) "" else extension(name).uppercase(Locale.US).take(4).ifEmpty { "FILE" }

    /** Where everything sits on an [s]-wide square, as fractions shared with the PC. */
    class Layout(val s: Float, big: Boolean) {
        val x0 = s * 0.22f; val x1 = s * 0.88f; val y0 = s * 0.06f; val y1 = s * 0.90f
        val fold = s * 0.24f; val r = s * 0.07f
        val badgeX = s * 0.06f; val badgeY = s * if (big) 0.42f else 0.44f; val badge = s * if (big) 0.46f else 0.5f
        val badgeRadius = s * 0.12f
        val k = badge * 0.62f / 24f
        val symbolX = badgeX + badge * 0.19f; val symbolY = badgeY + badge * 0.19f
        val symbolStroke = maxOf(1.3f, badge * 0.075f)

        fun page() = Path().apply {
            moveTo(x0 + r, y0); lineTo(x1 - fold, y0); lineTo(x1, y0 + fold); lineTo(x1, y1 - r)
            quadraticTo(x1, y1, x1 - r, y1); lineTo(x0 + r, y1); quadraticTo(x0, y1, x0, y1 - r)
            lineTo(x0, y0 + r); quadraticTo(x0, y0, x0 + r, y0); close()
        }

        fun corner() = Path().apply {
            moveTo(x1 - fold, y0); lineTo(x1 - fold, y0 + fold - r); quadraticTo(x1 - fold, y0 + fold, x1 - fold + r, y0 + fold)
            lineTo(x1, y0 + fold); close()
        }
    }

    /** The same icon as a bitmap, for notifications. The extension is written from 96 px up. */
    fun bitmap(name: String, folder: Boolean, px: Int): Bitmap {
        val style = style(name, folder)
        val label = if (px >= 96) label(name, folder) else ""
        val s = px.toFloat()
        val out = Bitmap.createBitmap(px, px, Bitmap.Config.ARGB_8888)
        val canvas = android.graphics.Canvas(out)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        fun gradient(x0: Float, y0: Float, x1: Float, y1: Float, a: Long, b: Long) =
            LinearGradient(x0, y0, x1, y1, a.toInt(), b.toInt(), Shader.TileMode.CLAMP)
        paint.color = 0x38000000
        canvas.drawOval(RectF(s * 0.18f, s * 0.895f, s * 0.86f, s * 0.965f), paint)
        if (style.id == "folder") {
            paint.shader = gradient(0f, s * 0.18f, 0f, s * 0.86f, FOLDER_BACK_TOP, FOLDER_BACK_BOTTOM)
            canvas.drawRoundRect(RectF(s * 0.08f, s * 0.18f, s * 0.44f, s * 0.38f), s * 0.06f, s * 0.06f, paint)
            canvas.drawRoundRect(RectF(s * 0.08f, s * 0.26f, s * 0.92f, s * 0.86f), s * 0.07f, s * 0.07f, paint)
            paint.shader = gradient(0f, s * 0.34f, 0f, s * 0.86f, style.light, style.dark)
            canvas.drawRoundRect(RectF(s * 0.08f, s * 0.34f, s * 0.92f, s * 0.86f), s * 0.07f, s * 0.07f, paint)
            paint.shader = null; paint.color = 0x73FFFFFF
            canvas.drawRoundRect(RectF(s * 0.08f, s * 0.34f, s * 0.92f, s * 0.38f), s * 0.02f, s * 0.02f, paint)
            return out
        }
        val at = Layout(s, label.isNotEmpty())
        paint.shader = gradient(0f, at.y0, 0f, at.y1, PAGE_TOP, PAGE_BOTTOM)
        canvas.drawPath(at.page().asAndroidPath(), paint)
        paint.shader = gradient(at.x1 - at.fold, at.y0, at.x1, at.y0 + at.fold, style.light, style.dark)
        canvas.drawPath(at.corner().asAndroidPath(), paint)
        paint.shader = null
        if (label.isNotEmpty()) {
            paint.color = PAGE_LINE.toInt()
            for (y in floatArrayOf(0.40f, 0.50f, 0.60f)) canvas.drawRoundRect(RectF(s * 0.58f, s * y, s * 0.78f, s * (y + 0.035f)), s * 0.017f, s * 0.017f, paint)
        }
        val badge = RectF(at.badgeX, at.badgeY, at.badgeX + at.badge, at.badgeY + at.badge)
        paint.shader = gradient(badge.left, badge.top, badge.right, badge.bottom, style.light, style.dark)
        canvas.drawRoundRect(badge, at.badgeRadius, at.badgeRadius, paint)
        paint.shader = gradient(0f, badge.top, 0f, badge.top + at.badge * 0.55f, 0x73FFFFFF, 0x00FFFFFF)
        canvas.drawRoundRect(badge, at.badgeRadius, at.badgeRadius, paint)
        paint.shader = null
        val symbol = androidx.core.graphics.PathParser.createPathFromPathData(style.symbol)
        symbol.transform(Matrix().apply { setScale(at.k, at.k); postTranslate(at.symbolX, at.symbolY) })
        canvas.drawPath(symbol, Paint(Paint.ANTI_ALIAS_FLAG).apply {
            this.style = Paint.Style.STROKE; color = android.graphics.Color.WHITE; strokeWidth = at.symbolStroke
            strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND
        })
        if (label.isNotEmpty()) {
            val text = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = style.dark.toInt(); textAlign = Paint.Align.CENTER; typeface = Typeface.DEFAULT_BOLD
                textSize = s * if (label.length <= 3) 0.12f else 0.10f
            }
            canvas.drawText(label, s * 0.72f, s * 0.80f - (text.descent() + text.ascent()) / 2, text)
        }
        return out
    }
}

/** A file's type icon, as big as [modifier] makes it (square, centred). */
@Composable
fun FileIcon(name: String, folder: Boolean, modifier: Modifier) {
    val style = remember(name, folder) { FileIcons.style(name, folder) }
    val symbol = remember(style) { if (style.symbol.isEmpty()) null else PathParser().parsePathString(style.symbol).toPath() }
    val measurer = rememberTextMeasurer()
    BoxWithConstraints(modifier) {
        val label = if (minOf(maxWidth, maxHeight) >= 48.dp) FileIcons.label(name, folder) else ""
        Canvas(Modifier.fillMaxSize()) {
            val s = minOf(size.width, size.height)
            val light = Color(style.light)
            val dark = Color(style.dark)
            translate((size.width - s) / 2, (size.height - s) / 2) {
                drawOval(Color.Black.copy(alpha = 0.22f), Offset(s * 0.18f, s * 0.895f), Size(s * 0.68f, s * 0.07f))
                if (symbol == null) {
                    drawFolder(s, light, dark)
                    return@translate
                }
                val at = FileIcons.Layout(s, label.isNotEmpty())
                drawPath(at.page(), Brush.verticalGradient(listOf(Color(FileIcons.PAGE_TOP), Color(FileIcons.PAGE_BOTTOM)), at.y0, at.y1))
                drawPath(at.corner(), Brush.linearGradient(listOf(light, dark), Offset(at.x1 - at.fold, at.y0), Offset(at.x1, at.y0 + at.fold)))
                if (label.isNotEmpty()) for (y in floatArrayOf(0.40f, 0.50f, 0.60f)) {
                    drawRoundRect(Color(FileIcons.PAGE_LINE), Offset(s * 0.58f, s * y), Size(s * 0.2f, s * 0.035f), CornerRadius(s * 0.017f))
                }
                val badgeAt = Offset(at.badgeX, at.badgeY)
                val badgeSize = Size(at.badge, at.badge)
                val round = CornerRadius(at.badgeRadius)
                drawRoundRect(Brush.linearGradient(listOf(light, dark), badgeAt, Offset(at.badgeX + at.badge, at.badgeY + at.badge)), badgeAt, badgeSize, round)
                drawRoundRect(Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.45f), Color.Transparent), at.badgeY, at.badgeY + at.badge * 0.55f),
                    badgeAt, badgeSize, round)
                translate(at.symbolX, at.symbolY) {
                    scale(at.k, at.k, pivot = Offset.Zero) {
                        drawPath(symbol, Color.White, style = Stroke(at.symbolStroke / at.k, cap = StrokeCap.Round, join = StrokeJoin.Round))
                    }
                }
                if (label.isNotEmpty()) {
                    val text = measurer.measure(label, TextStyle(color = dark, fontWeight = FontWeight.Bold,
                        fontSize = (s * (if (label.length <= 3) 0.12f else 0.10f) / density / fontScale).sp))
                    drawText(text, topLeft = Offset(s * 0.72f - text.size.width / 2, s * 0.80f - text.size.height / 2))
                }
            }
        }
    }
}

private fun DrawScope.drawFolder(s: Float, light: Color, dark: Color) {
    val back = Brush.verticalGradient(listOf(Color(FileIcons.FOLDER_BACK_TOP), Color(FileIcons.FOLDER_BACK_BOTTOM)), s * 0.18f, s * 0.86f)
    drawRoundRect(back, Offset(s * 0.08f, s * 0.18f), Size(s * 0.36f, s * 0.2f), CornerRadius(s * 0.06f))
    drawRoundRect(back, Offset(s * 0.08f, s * 0.26f), Size(s * 0.84f, s * 0.6f), CornerRadius(s * 0.07f))
    drawRoundRect(Brush.verticalGradient(listOf(light, dark), s * 0.34f, s * 0.86f), Offset(s * 0.08f, s * 0.34f), Size(s * 0.84f, s * 0.52f), CornerRadius(s * 0.07f))
    drawRoundRect(Color.White.copy(alpha = 0.45f), Offset(s * 0.08f, s * 0.34f), Size(s * 0.84f, s * 0.04f), CornerRadius(s * 0.02f))
}
