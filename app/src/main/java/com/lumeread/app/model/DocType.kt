package com.lumeread.app.model

import java.util.Locale

enum class DocType(
    val label: String,
    val extensions: Set<String>
) {
    PDF("PDF", setOf("pdf")),
    MD("MD", setOf("md", "markdown", "mdown")),
    TXT("TXT", setOf("txt", "log", "text")),
    ZIP("ZIP", setOf("zip"));

    companion object {
        val supportedExtensions: Set<String> = entries.flatMap { it.extensions }.toSet()

        fun fromFileName(fileName: String?): DocType? {
            if (fileName.isNullOrBlank()) return null
            val clean = fileName.trim().substringAfterLast('/').substringAfterLast('\\')
            val dot = clean.lastIndexOf('.')
            if (dot <= 0 || dot == clean.lastIndex) return null
            val ext = clean.substring(dot + 1).lowercase(Locale.ROOT)
            return entries.firstOrNull { ext in it.extensions }
        }

        fun fromMimeType(mimeType: String?): DocType? {
            val mime = mimeType?.trim()?.substringBefore(';')?.lowercase(Locale.ROOT) ?: return null
            return when (mime) {
                "application/pdf" -> PDF
                "text/markdown", "text/x-markdown" -> MD
                "text/plain" -> TXT
                "application/zip", "application/x-zip-compressed" -> ZIP
                else -> null
            }
        }
    }
}
