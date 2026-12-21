package com.lumeread.app.data

import com.lumeread.app.model.DocType
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.util.Locale
import java.util.zip.ZipInputStream

/**
 * Pure-Kotlin native ZIP document resolver using built-in `java.util.zip` (0 KB extra library).
 * Protects against Zip Slip (`../`, leading `/`, `\`, drive letters) and zip-bomb memory spikes.
 */
object ZipDocResolver {

    const val MAX_TEXT_BYTES = 4 * 1024 * 1024   // 4 MB cap for a Markdown/text entry
    const val MAX_IMAGE_BYTES = 8 * 1024 * 1024  // 8 MB cap per embedded image
    private const val MAX_ENTRIES = 2000

    private val IMAGE_MIMES = mapOf(
        "png" to "image/png",
        "jpg" to "image/jpeg",
        "jpeg" to "image/jpeg",
        "gif" to "image/gif",
        "webp" to "image/webp",
        "bmp" to "image/bmp",
        "svg" to "image/svg+xml"
    )

    data class ZipEntryData(
        val normalizedPath: String,
        val bytes: ByteArray,
        val mimeType: String
    )

    /**
     * Normalizes a relative ZIP entry path safely. Returns `null` for traversal or invalid paths.
     */
    fun normalizeZipPath(raw: String?): String? {
        if (raw.isNullOrBlank()) return null
        if (raw.contains('\u0000')) return null
        val replaced = raw.replace('\\', '/').trim()
        if (replaced.startsWith("/") || replaced.matches(Regex("""^[A-Za-z]:.*"""))) return null

        val parts = replaced.split('/')
        val stack = ArrayDeque<String>()
        for (part in parts) {
            when (part) {
                "", "." -> continue
                ".." -> return null // strictly disallow parent traversal inside ZIP entries
                else -> stack.addLast(part)
            }
        }
        return if (stack.isEmpty()) null else stack.joinToString("/")
    }

    /**
     * Lists all readable Markdown and plain-text entries inside a ZIP stream,
     * sorted with `README.md` (shallowest first) at the top.
     */
    fun listDocEntries(streamProvider: () -> InputStream?): List<String> {
        val docs = ArrayList<String>()
        val input = streamProvider() ?: return emptyList()
        input.use { raw ->
            ZipInputStream(raw).use { zis ->
                var seen = 0
                while (seen < MAX_ENTRIES) {
                    val entry = zis.nextEntry ?: break
                    seen++
                    if (entry.isDirectory) continue
                    val norm = normalizeZipPath(entry.name) ?: continue
                    val type = DocType.fromFileName(norm)
                    if (type == DocType.MD || type == DocType.TXT) {
                        docs.add(norm)
                    }
                }
            }
        }
        return docs.sortedWith(
            compareBy<String>(
                { !(it.substringAfterLast('/').equals("readme.md", ignoreCase = true)) },
                { DocType.fromFileName(it) != DocType.MD },
                { it.count { ch -> ch == '/' } },
                { it.lowercase(Locale.ROOT) }
            )
        )
    }

    /**
     * Reads a single text/Markdown entry from a ZIP file with strict size cap.
     */
    fun readEntryBytes(
        streamProvider: () -> InputStream?,
        targetNormalizedPath: String,
        maxBytes: Int
    ): ByteArray? {
        val target = normalizeZipPath(targetNormalizedPath) ?: return null
        val input = streamProvider() ?: return null
        input.use { raw ->
            ZipInputStream(raw).use { zis ->
                var seen = 0
                while (seen < MAX_ENTRIES) {
                    val entry = zis.nextEntry ?: break
                    seen++
                    if (entry.isDirectory) continue
                    val norm = normalizeZipPath(entry.name) ?: continue
                    if (norm == target) {
                        return readBounded(zis, maxBytes)
                    }
                }
            }
        }
        return null
    }

    /**
     * Resolves an image entry requested by `WebViewAssetLoader` for `/zip/<path>`.
     */
    fun readImageEntry(zipFile: File?, streamProvider: () -> InputStream?, requestedPath: String): ZipEntryData? {
        val norm = normalizeZipPath(requestedPath) ?: return null
        val ext = norm.substringAfterLast('.', "").lowercase(Locale.ROOT)
        val mime = IMAGE_MIMES[ext] ?: return null

        val bytes = if (zipFile != null && zipFile.canRead()) {
            runCatching {
                java.util.zip.ZipFile(zipFile).use { zf ->
                    val exact = zf.getEntry(norm)
                        ?: zf.entries().asSequence().firstOrNull { !it.isDirectory && normalizeZipPath(it.name) == norm }
                        ?: return@use null
                    zf.getInputStream(exact).use { readBounded(it, MAX_IMAGE_BYTES) }
                }
            }.getOrNull()
        } else {
            readEntryBytes(streamProvider, norm, MAX_IMAGE_BYTES)
        } ?: return null

        return ZipEntryData(norm, bytes, mime)
    }

    fun parentDir(normalizedPath: String): String {
        val idx = normalizedPath.lastIndexOf('/')
        return if (idx < 0) "" else normalizedPath.substring(0, idx)
    }

    fun mimeForImageName(fileName: String): String? {
        val ext = fileName.substringAfterLast('.', "").lowercase(Locale.ROOT)
        return IMAGE_MIMES[ext]
    }

    private fun readBounded(input: InputStream, maxBytes: Int): ByteArray? {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(8192)
        var total = 0
        while (true) {
            val n = input.read(buf)
            if (n <= 0) break
            total += n
            if (total > maxBytes) return null
            out.write(buf, 0, n)
        }
        return out.toByteArray()
    }
}
