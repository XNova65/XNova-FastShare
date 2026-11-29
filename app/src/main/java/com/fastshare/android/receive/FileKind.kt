package com.fastshare.android.receive

import androidx.compose.ui.graphics.Color
import java.util.Locale

/** What a file is, which decides how its preview is drawn. */
enum class FileKind(val noun: String, val badge: String, val color: Color) {
    PHOTO("Photo", "IMG", Color(0xFF8AA2FF)),
    VIDEO("Video", "VID", Color(0xFF7B8CFF)),
    MUSIC("Music", "MP3", Color(0xFFB765FF)),
    PDF("PDF", "PDF", Color(0xFFE5484D)),
    WORD("Document", "DOCX", Color(0xFF2B579A)),
    EXCEL("Spreadsheet", "XLSX", Color(0xFF1D6F42)),
    SLIDES("Slides", "PPTX", Color(0xFFC43E1C)),
    ARCHIVE("Archive", "ZIP", Color(0xFFB7791F)),
    APP("App", "APK", Color(0xFF2ECC71)),
    CODE("Text", "TXT", Color(0xFF3B3F4A)),
    FOLDER("Folder", "DIR", Color(0xFF5B8DEF)),
    OTHER("File", "FILE", Color(0xFF8AA2FF));

    companion object {
        private val code = setOf("txt", "md", "json", "xml", "csv", "log", "js", "ts", "kt", "java", "py", "c", "cpp", "h", "cs", "go", "rs", "html", "css", "sh", "yml", "yaml", "ini", "sql")

        fun extension(name: String) = name.substringAfterLast('.', "").lowercase(Locale.US)

        fun of(name: String, mime: String, inFolder: Boolean = false): FileKind {
            val ext = extension(name)
            return when {
                mime.startsWith("image/") || ext in setOf("jpg", "jpeg", "png", "webp", "heic", "heif", "gif", "bmp") -> PHOTO
                mime.startsWith("video/") || ext in setOf("mp4", "mkv", "mov", "webm", "avi", "3gp") -> VIDEO
                mime.startsWith("audio/") || ext in setOf("mp3", "m4a", "aac", "wav", "flac", "ogg", "opus") -> MUSIC
                mime == "application/pdf" || ext == "pdf" -> PDF
                ext in setOf("doc", "docx", "odt", "rtf") -> WORD
                ext in setOf("xls", "xlsx", "ods") -> EXCEL
                ext in setOf("ppt", "pptx", "odp", "key") -> SLIDES
                ext in setOf("zip", "rar", "7z", "tar", "gz", "tgz", "bz2", "xz") -> ARCHIVE
                ext in setOf("apk", "apks", "xapk") -> APP
                mime.startsWith("text/") || ext in code -> CODE
                inFolder -> OTHER
                else -> OTHER
            }
        }

        /** The kind that best describes a whole batch: all photos stay "photos", a mix is "files". */
        fun ofBatch(kinds: List<FileKind>, fromFolder: Boolean): FileKind = when {
            fromFolder -> FOLDER
            kinds.isEmpty() -> OTHER
            kinds.all { it == kinds.first() } -> kinds.first()
            else -> OTHER
        }

        fun plural(kind: FileKind, count: Int): String = when (kind) {
            PHOTO -> if (count == 1) "photo" else "photos"
            VIDEO -> if (count == 1) "video" else "videos"
            MUSIC -> if (count == 1) "song" else "songs"
            else -> if (count == 1) "file" else "files"
        }
    }
}
