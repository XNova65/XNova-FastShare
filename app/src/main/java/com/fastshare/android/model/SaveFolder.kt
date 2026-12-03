package com.fastshare.android.model

/** Where a received file is saved: photos and videos go to the gallery, everything else to Downloads. */
object SaveFolder {
    enum class Target(val relativePath: String) {
        PICTURES("Pictures/FastShare"),
        MOVIES("Movies/FastShare"),
        DOWNLOADS("Download/FastShare"),
    }

    private val pictureTypes = mapOf(
        "jpg" to "image/jpeg", "jpeg" to "image/jpeg", "png" to "image/png", "heic" to "image/heic",
        "heif" to "image/heif", "webp" to "image/webp", "gif" to "image/gif",
    )
    private val videoTypes = mapOf(
        "mp4" to "video/mp4", "mov" to "video/quicktime", "mkv" to "video/x-matroska",
        "webm" to "video/webm", "3gp" to "video/3gpp",
    )

    /** The name decides when it has an extension; the type only decides for a name without one. */
    fun forName(name: String, mime: String?): Target {
        val dot = name.lastIndexOf('.')
        if (dot > 0 && dot < name.length - 1) {
            val extension = name.substring(dot + 1).lowercase()
            return when (extension) {
                in pictureTypes -> Target.PICTURES
                in videoTypes -> Target.MOVIES
                else -> Target.DOWNLOADS
            }
        }
        val type = mime?.lowercase().orEmpty()
        return when {
            type in pictureTypes.values -> Target.PICTURES
            type in videoTypes.values -> Target.MOVIES
            else -> Target.DOWNLOADS
        }
    }

    /** A file inside a sent folder always stays under Download/FastShare, so the folder structure is kept. */
    fun forFile(name: String, mime: String?, folder: String?): Target =
        if (folder.isNullOrBlank()) forName(name, mime) else Target.DOWNLOADS

    /** Every one of [targets] is in the gallery (Pictures or Movies). */
    @JvmName("allTargetsInGallery")
    fun allInGallery(targets: List<Target>): Boolean = targets.isNotEmpty() && targets.none { it == Target.DOWNLOADS }

    /** The whole batch goes to the gallery: photos and videos only, none of them inside a sent folder. */
    fun allInGallery(files: List<OfferedFile>): Boolean = allInGallery(files.map { forFile(it.name, it.mimeType, it.folder) })

    /** Where a batch will be saved, in words, for the offer screen. */
    fun describe(files: List<OfferedFile>): String {
        val media = files.count { forFile(it.name, it.mimeType, it.folder) != Target.DOWNLOADS }
        return when (media) {
            0 -> "Downloads/FastShare"
            files.size -> "Gallery"
            else -> "Gallery and Downloads/FastShare"
        }
    }

    /** The gallery only takes a matching type, so a generic one is replaced by the one the extension implies. */
    fun mimeFor(name: String, mime: String, target: Target): String {
        val extension = name.substringAfterLast('.', "").lowercase()
        return when (target) {
            Target.PICTURES -> mime.takeIf { it.startsWith("image/") } ?: pictureTypes[extension] ?: "image/jpeg"
            Target.MOVIES -> mime.takeIf { it.startsWith("video/") } ?: videoTypes[extension] ?: "video/mp4"
            Target.DOWNLOADS -> mime.ifBlank { "application/octet-stream" }
        }
    }
}
