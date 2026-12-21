package com.lumeread.app.data

import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.provider.OpenableColumns
import com.lumeread.app.model.DocItem
import com.lumeread.app.model.DocSource
import com.lumeread.app.model.DocType
import java.io.File

/**
 * Discovers PDF, Markdown, plain text, and ZIP documents across device storage
 * while staying lightweight (no hidden/cache/Android-data crawling).
 */
object DocScanner {

    private val SKIP_DIRS = setOf("android", "cache", ".thumbnails", ".trash", "node_modules", ".git")
    private const val MAX_SCAN_DEPTH = 6
    private const val MAX_SCANNED_FILES = 1500

    fun scanDevice(context: Context): List<DocItem> {
        val byKey = LinkedHashMap<String, DocItem>()

        // 1. Fast MediaStore query (works on scoped storage too)
        scanMediaStore(context, byKey)

        // 2. Direct filesystem walk when All Files Access is granted (catches .md/.zip MediaStore may miss)
        val hasAllFiles = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            Environment.isExternalStorageManager()
        } else {
            true
        }
        if (hasAllFiles && byKey.size < MAX_SCANNED_FILES) {
            val root = Environment.getExternalStorageDirectory()
            if (root != null && root.exists() && root.canRead()) {
                walkDirectory(root, depth = 0, out = byKey)
            }
        }

        return byKey.values.toList()
    }

    private fun scanMediaStore(context: Context, out: MutableMap<String, DocItem>) {
        val collection: Uri = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL)
        } else {
            MediaStore.Files.getContentUri("external")
        }

        val projection = arrayOf(
            MediaStore.Files.FileColumns._ID,
            MediaStore.Files.FileColumns.DISPLAY_NAME,
            MediaStore.Files.FileColumns.SIZE,
            MediaStore.Files.FileColumns.DATE_MODIFIED,
            MediaStore.Files.FileColumns.DATA,
            MediaStore.Files.FileColumns.MIME_TYPE
        )

        runCatching {
            context.contentResolver.query(
                collection,
                projection,
                null,
                null,
                "${MediaStore.Files.FileColumns.DATE_MODIFIED} DESC"
            )?.use { cursor ->
                val idIdx = cursor.getColumnIndex(MediaStore.Files.FileColumns._ID)
                val nameIdx = cursor.getColumnIndex(MediaStore.Files.FileColumns.DISPLAY_NAME)
                val sizeIdx = cursor.getColumnIndex(MediaStore.Files.FileColumns.SIZE)
                val dateIdx = cursor.getColumnIndex(MediaStore.Files.FileColumns.DATE_MODIFIED)
                val dataIdx = cursor.getColumnIndex(MediaStore.Files.FileColumns.DATA)
                val mimeIdx = cursor.getColumnIndex(MediaStore.Files.FileColumns.MIME_TYPE)

                while (cursor.moveToNext() && out.size < MAX_SCANNED_FILES) {
                    val path = if (dataIdx >= 0) cursor.getString(dataIdx) else null
                    val rawName = (if (nameIdx >= 0) cursor.getString(nameIdx) else null)
                        ?: path?.substringAfterLast('/')
                        ?: continue
                    val mime = if (mimeIdx >= 0) cursor.getString(mimeIdx) else null
                    val type = DocType.fromFileName(rawName)
                        ?: DocType.fromMimeType(mime)
                        ?: continue
                    if (path != null && isHiddenOrSkippedPath(path)) continue

                    val size = if (sizeIdx >= 0) cursor.getLong(sizeIdx) else 0L
                    if (size <= 0L && type != DocType.TXT) continue

                    val id = if (idIdx >= 0) cursor.getLong(idIdx) else continue
                    val contentUri = ContentUris.withAppendedId(collection, id)
                    val dateSec = if (dateIdx >= 0) cursor.getLong(dateIdx) else 0L
                    val key = if (!path.isNullOrBlank()) "path:$path" else "uri:$contentUri"

                    if (!out.containsKey(key)) {
                        out[key] = DocItem(
                            key = key,
                            uriString = contentUri.toString(),
                            filePath = path,
                            name = rawName,
                            sizeBytes = size,
                            dateModifiedMillis = dateSec * 1000L,
                            type = type,
                            source = DocSource.AUTO_SCANNED
                        )
                    }
                }
            }
        }
    }

    private fun walkDirectory(dir: File, depth: Int, out: MutableMap<String, DocItem>) {
        if (depth > MAX_SCAN_DEPTH || out.size >= MAX_SCANNED_FILES) return
        val children = runCatching { dir.listFiles() }.getOrNull() ?: return
        for (file in children) {
            if (out.size >= MAX_SCANNED_FILES) break
            val name = file.name
            if (name.startsWith(".")) continue
            if (file.isDirectory) {
                if (name.lowercase() in SKIP_DIRS) continue
                walkDirectory(file, depth + 1, out)
            } else if (file.isFile) {
                val type = DocType.fromFileName(name) ?: continue
                val size = file.length()
                if (size <= 0L && type != DocType.TXT) continue
                val key = "path:${file.absolutePath}"
                if (!out.containsKey(key)) {
                    out[key] = DocItem(
                        key = key,
                        uriString = Uri.fromFile(file).toString(),
                        filePath = file.absolutePath,
                        name = name,
                        sizeBytes = size,
                        dateModifiedMillis = file.lastModified(),
                        type = type,
                        source = DocSource.AUTO_SCANNED
                    )
                }
            }
        }
    }

    fun isHiddenOrSkippedPath(path: String): Boolean {
        val lower = path.lowercase().replace('\\', '/')
        return lower.contains("/android/data/") ||
            lower.contains("/android/obb/") ||
            lower.contains("/.trash/") ||
            lower.contains("/.thumbnails/") ||
            lower.contains("/cache/")
    }

    fun fromPickedUri(context: Context, uri: Uri, mimeHint: String? = null): DocItem? {
        runCatching {
            val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION
            context.contentResolver.takePersistableUriPermission(uri, flags)
        }

        var displayName = uri.lastPathSegment?.substringAfterLast('/') ?: "Document"
        var sizeBytes = 0L

        runCatching {
            context.contentResolver.query(
                uri,
                arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE),
                null,
                null,
                null
            )?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val nIdx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    val sIdx = cursor.getColumnIndex(OpenableColumns.SIZE)
                    if (nIdx >= 0 && !cursor.isNull(nIdx)) displayName = cursor.getString(nIdx)
                    if (sIdx >= 0 && !cursor.isNull(sIdx)) sizeBytes = cursor.getLong(sIdx)
                }
            }
        }

        val mime = mimeHint ?: context.contentResolver.getType(uri)
        val type = DocType.fromFileName(displayName) ?: DocType.fromMimeType(mime) ?: return null

        return DocItem(
            key = "uri:$uri",
            uriString = uri.toString(),
            filePath = if (uri.scheme == "file") uri.path else null,
            name = displayName,
            sizeBytes = sizeBytes,
            dateModifiedMillis = System.currentTimeMillis(),
            type = type,
            source = DocSource.IMPORTED
        )
    }

    fun deleteDocument(context: Context, item: DocItem): Boolean {
        if (item.source == DocSource.IMPORTED && item.filePath == null) {
            return true // remove imported reference from library only
        }
        val path = item.filePath
        if (!path.isNullOrBlank()) {
            val file = File(path)
            if (file.exists()) {
                val deleted = runCatching { file.delete() }.getOrDefault(false)
                if (deleted) return true
            }
        }
        val uri = runCatching { Uri.parse(item.uriString) }.getOrNull() ?: return false
        return runCatching {
            if (DocumentsContract.isDocumentUri(context, uri)) {
                DocumentsContract.deleteDocument(context.contentResolver, uri)
            } else {
                context.contentResolver.delete(uri, null, null) > 0
            }
        }.getOrDefault(false)
    }
}
