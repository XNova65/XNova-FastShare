package com.fastshare.android.receive

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.media.MediaMetadataRetriever
import android.net.Uri
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import java.io.File
import java.util.zip.ZipInputStream

/** What a received file actually contains, read from the file itself. */
sealed interface FilePreview {
    data class Picture(val image: ImageBitmap) : FilePreview
    data class Song(val art: ImageBitmap?, val title: String?, val artist: String?, val album: String?) : FilePreview
    data class Document(val heading: String?, val paragraphs: List<String>) : FilePreview
    data class Sheet(val rows: List<List<String>>) : FilePreview
    data class Slide(val title: String?, val lines: List<String>) : FilePreview
    data class Archive(val entries: List<Pair<String, String>>, val total: Int) : FilePreview
    data class App(val icon: ImageBitmap?, val name: String, val version: String?, val packageName: String) : FilePreview
    data class Text(val lines: List<String>) : FilePreview
}

object Content {
    fun read(context: Context, uri: Uri, kind: FileKind, name: String): FilePreview? = runCatching {
        when (kind) {
            FileKind.PHOTO, FileKind.VIDEO, FileKind.PDF -> Previews.load(context, uri, kind)?.let { FilePreview.Picture(it) }
            FileKind.MUSIC -> song(context, uri)
            FileKind.WORD -> if (name.endsWith(".docx", true)) document(context, uri) else null
            FileKind.EXCEL -> if (name.endsWith(".xlsx", true)) sheet(context, uri) else null
            FileKind.SLIDES -> if (name.endsWith(".pptx", true)) slide(context, uri) else null
            FileKind.ARCHIVE -> if (name.endsWith(".zip", true)) archive(context, uri) else null
            FileKind.APP -> app(context, uri)
            FileKind.CODE -> Previews.firstLines(context, uri, 10).takeIf { it.isNotEmpty() }?.let { FilePreview.Text(it) }
            FileKind.FOLDER, FileKind.OTHER -> null
        }
    }.getOrNull()

    private fun song(context: Context, uri: Uri): FilePreview.Song = MediaMetadataRetriever().run {
        try {
            setDataSource(context, uri)
            val art = embeddedPicture?.let { android.graphics.BitmapFactory.decodeByteArray(it, 0, it.size)?.asImageBitmap() }
            FilePreview.Song(art, extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE),
                extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST), extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUM))
        } finally { release() }
    }

    /** Reads one part of an Office file (they're zip archives of XML). */
    private fun part(context: Context, uri: Uri, wanted: (String) -> Boolean, limit: Int = 2_000_000): Map<String, String> {
        val found = HashMap<String, String>()
        context.contentResolver.openInputStream(uri)?.use { raw ->
            ZipInputStream(raw.buffered()).use { zip ->
                while (true) {
                    val entry = zip.nextEntry ?: break
                    if (wanted(entry.name)) found[entry.name] = String(zip.readNBytesCompat(limit), Charsets.UTF_8)
                }
            }
        }
        return found
    }

    private fun ZipInputStream.readNBytesCompat(limit: Int): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        val buffer = ByteArray(16 * 1024)
        while (out.size() < limit) {
            val n = read(buffer); if (n < 0) break
            out.write(buffer, 0, n)
        }
        return out.toByteArray()
    }

    private val tag = Regex("<[^>]+>")
    private fun unescape(s: String) = s.replace("&amp;", "&").replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"").replace("&apos;", "'")

    private fun document(context: Context, uri: Uri): FilePreview.Document? {
        val xml = part(context, uri, { it == "word/document.xml" })["word/document.xml"] ?: return null
        val paragraphs = Regex("<w:p[ >].*?</w:p>", RegexOption.DOT_MATCHES_ALL).findAll(xml).map { p ->
            val heading = p.value.contains("w:val=\"Heading") || p.value.contains("w:val=\"Title")
            val text = Regex("<w:t[^>]*>(.*?)</w:t>", RegexOption.DOT_MATCHES_ALL).findAll(p.value).joinToString("") { unescape(it.groupValues[1]) }.trim()
            heading to text
        }.filter { it.second.isNotEmpty() }.take(8).toList()
        if (paragraphs.isEmpty()) return null
        val heading = paragraphs.firstOrNull { it.first }?.second ?: paragraphs.first().second.takeIf { it.length < 70 }
        val body = paragraphs.map { it.second }.filter { it != heading }.take(3)
        return FilePreview.Document(heading, body)
    }

    private fun sheet(context: Context, uri: Uri): FilePreview.Sheet? {
        val parts = part(context, uri, { it == "xl/sharedStrings.xml" || it == "xl/worksheets/sheet1.xml" })
        val shared = parts["xl/sharedStrings.xml"]?.let { s ->
            Regex("<si>(.*?)</si>", RegexOption.DOT_MATCHES_ALL).findAll(s).map { unescape(it.groupValues[1].replace(tag, "")) }.toList()
        }.orEmpty()
        val sheet = parts["xl/worksheets/sheet1.xml"] ?: return null
        val rows = Regex("<row[^>]*>(.*?)</row>", RegexOption.DOT_MATCHES_ALL).findAll(sheet).take(7).map { row ->
            Regex("<c ([^>]*?)(/>|>(.*?)</c>)", RegexOption.DOT_MATCHES_ALL).findAll(row.groupValues[1]).take(5).map { c ->
                val attrs = c.groupValues[1]
                val value = Regex("<v>(.*?)</v>").find(c.groupValues[3])?.groupValues?.get(1)
                    ?: Regex("<t[^>]*>(.*?)</t>").find(c.groupValues[3])?.groupValues?.get(1) ?: ""
                if (attrs.contains("t=\"s\"")) shared.getOrNull(value.toIntOrNull() ?: -1).orEmpty() else unescape(value)
            }.toList()
        }.filter { it.any(String::isNotBlank) }.toList()
        return rows.takeIf { it.isNotEmpty() }?.let { FilePreview.Sheet(it) }
    }

    private fun slide(context: Context, uri: Uri): FilePreview.Slide? {
        val xml = part(context, uri, { it == "ppt/slides/slide1.xml" })["ppt/slides/slide1.xml"] ?: return null
        val texts = Regex("<a:p>(.*?)</a:p>", RegexOption.DOT_MATCHES_ALL).findAll(xml).map { p ->
            Regex("<a:t>(.*?)</a:t>", RegexOption.DOT_MATCHES_ALL).findAll(p.value).joinToString("") { unescape(it.groupValues[1]) }.trim()
        }.filter { it.isNotEmpty() }.take(4).toList()
        if (texts.isEmpty()) return null
        return FilePreview.Slide(texts.first(), texts.drop(1))
    }

    private fun archive(context: Context, uri: Uri): FilePreview.Archive? {
        val tops = LinkedHashMap<String, Pair<Int, Long>>()
        var total = 0
        context.contentResolver.openInputStream(uri)?.use { raw ->
            ZipInputStream(raw.buffered()).use { zip ->
                while (true) {
                    val entry = zip.nextEntry ?: break
                    if (entry.isDirectory) continue
                    total++
                    val parts = entry.name.split('/')
                    val key = if (parts.size > 1) parts.first() + "/" else entry.name
                    val (count, size) = tops[key] ?: (0 to 0L)
                    tops[key] = (count + 1) to (size + maxOf(0L, entry.size))
                    if (total > 20_000) break
                }
            }
        }
        if (tops.isEmpty()) return null
        val entries = tops.entries.take(6).map { (name, v) -> name to if (name.endsWith("/")) "${v.first} files" else bytesShort(v.second) }
        return FilePreview.Archive(entries, total)
    }

    private fun app(context: Context, uri: Uri): FilePreview.App? {
        // Android only reads an app's details from a file path, so a private copy is made first.
        val copy = File(context.cacheDir, "preview.apk")
        try {
            context.contentResolver.openInputStream(uri)?.use { input -> copy.outputStream().use { input.copyTo(it) } } ?: return null
            val pm = context.packageManager
            val info = pm.getPackageArchiveInfo(copy.path, 0) ?: return null
            val app = info.applicationInfo ?: return null
            app.sourceDir = copy.path; app.publicSourceDir = copy.path
            val icon = runCatching {
                val drawable = app.loadIcon(pm)
                val bitmap = Bitmap.createBitmap(192, 192, Bitmap.Config.ARGB_8888)
                drawable.setBounds(0, 0, 192, 192); drawable.draw(Canvas(bitmap)); bitmap.asImageBitmap()
            }.getOrNull()
            return FilePreview.App(icon, app.loadLabel(pm).toString(), info.versionName, info.packageName)
        } finally { copy.delete() }
    }

    fun bytesShort(value: Long): String = when {
        value >= 1_000_000_000 -> String.format(java.util.Locale.US, "%.1f GB", value / 1e9)
        value >= 1_000_000 -> String.format(java.util.Locale.US, "%.1f MB", value / 1e6)
        value >= 1_000 -> String.format(java.util.Locale.US, "%.0f KB", value / 1e3)
        else -> "$value B"
    }

    /** The colour of a picture, calmed down so it glows rather than shouts. */
    fun toneOf(image: ImageBitmap): Color {
        val bitmap = image.asAndroidBitmapCompat() ?: return FileKind.OTHER.color
        val small = Bitmap.createScaledBitmap(bitmap, 24, 24, true)
        var r = 0f; var g = 0f; var b = 0f; var weight = 0f
        for (x in 0 until 24) for (y in 0 until 24) {
            val p = small.getPixel(x, y)
            val cr = (p shr 16 and 0xFF) / 255f; val cg = (p shr 8 and 0xFF) / 255f; val cb = (p and 0xFF) / 255f
            val max = maxOf(cr, cg, cb); val min = minOf(cr, cg, cb)
            val w = (max - min) + 0.05f  // colourful pixels count more than grey ones
            r += cr * w; g += cg * w; b += cb * w; weight += w
        }
        val hsv = FloatArray(3)
        android.graphics.Color.RGBToHSV((r / weight * 255).toInt(), (g / weight * 255).toInt(), (b / weight * 255).toInt(), hsv)
        hsv[1] = hsv[1].coerceIn(0.25f, 0.55f); hsv[2] = hsv[2].coerceIn(0.62f, 0.78f)
        return Color(android.graphics.Color.HSVToColor(hsv))
    }

    private fun ImageBitmap.asAndroidBitmapCompat(): Bitmap? = runCatching { this.asAndroidBitmap() }.getOrNull()

    /** A considered colour per kind of document, for files without a picture. */
    fun toneOf(kind: FileKind): Color = when (kind) {
        FileKind.PDF -> Color(0xFFC9453E)
        FileKind.WORD -> Color(0xFF4F7BC0)
        FileKind.EXCEL -> Color(0xFF3F8F5E)
        FileKind.SLIDES -> Color(0xFFD0663A)
        FileKind.ARCHIVE -> Color(0xFFB89458)
        FileKind.APP -> Color(0xFF6FB38A)
        FileKind.CODE -> Color(0xFF9BB2D6)
        FileKind.MUSIC -> Color(0xFFC2453F)
        else -> Color(0xFF8E8B85)
    }
}
