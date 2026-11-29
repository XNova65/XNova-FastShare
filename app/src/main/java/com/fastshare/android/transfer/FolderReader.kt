package com.fastshare.android.transfer

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import com.fastshare.android.model.SelectedFile

/** Lists every file inside a folder the user picked, keeping each file's path inside it. */
object FolderReader {
    private const val MAX_FILES = 10_001

    fun read(context: Context, tree: Uri): List<SelectedFile> {
        val rootId = DocumentsContract.getTreeDocumentId(tree)
        val rootName = displayName(context, DocumentsContract.buildDocumentUriUsingTree(tree, rootId)) ?: "Shared folder"
        val out = ArrayList<SelectedFile>()
        walk(context, tree, rootId, safeFileName(rootName), out, depth = 0)
        return out
    }

    private fun walk(context: Context, tree: Uri, parentId: String, folder: String, out: MutableList<SelectedFile>, depth: Int) {
        if (depth > 16 || out.size >= MAX_FILES) return
        val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, parentId)
        val projection = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE,
            DocumentsContract.Document.COLUMN_SIZE,
        )
        val subfolders = ArrayList<Pair<String, String>>()
        context.contentResolver.query(children, projection, null, null, null)?.use { cursor ->
            while (cursor.moveToNext() && out.size < MAX_FILES) {
                val id = cursor.getString(0) ?: continue
                val name = safeFileName(cursor.getString(1) ?: "shared-file")
                val mime = cursor.getString(2) ?: "application/octet-stream"
                if (mime == DocumentsContract.Document.MIME_TYPE_DIR) {
                    subfolders += id to "$folder/$name"
                } else {
                    val known = !cursor.isNull(3)
                    out += SelectedFile(
                        uri = DocumentsContract.buildDocumentUriUsingTree(tree, id),
                        name = name,
                        size = if (known) cursor.getLong(3).coerceAtLeast(0) else 0L,
                        mimeType = mime,
                        sizeKnown = known,
                        folder = folder,
                    )
                }
            }
        }
        subfolders.forEach { (id, path) -> walk(context, tree, id, path, out, depth + 1) }
    }

    private fun displayName(context: Context, uri: Uri): String? = runCatching {
        context.contentResolver.query(uri, arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME), null, null, null)
            ?.use { if (it.moveToFirst()) it.getString(0) else null }
    }.getOrNull()
}
