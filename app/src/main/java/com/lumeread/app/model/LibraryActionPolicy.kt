package com.lumeread.app.model

import com.lumeread.app.data.LibraryFilterEngine

/**
 * Pure-Kotlin UX policy for the context-aware floating Add pill, SAF MIME filter,
 * and empty-state messaging across All, Other, custom categories, and type filters.
 */
object LibraryActionPolicy {

    data class EmptyStateSpec(
        val title: String,
        val subtitle: String,
        val actionLabel: String?
    )

    fun isSpecificCategory(selectedCategory: String): Boolean {
        return selectedCategory.isNotBlank() &&
            !selectedCategory.equals(LibraryFilterEngine.CATEGORY_ALL, ignoreCase = true) &&
            !selectedCategory.equals(LibraryFilterEngine.CATEGORY_OTHER, ignoreCase = true)
    }

    fun resolveAddLabel(selectedCategory: String, selectedType: DocType?): String {
        if (isSpecificCategory(selectedCategory)) {
            val shortCat = if (selectedCategory.length > 16) {
                selectedCategory.take(15) + "…"
            } else {
                selectedCategory
            }
            return "Add to $shortCat"
        }
        return when (selectedType) {
            DocType.PDF -> "Add PDF"
            DocType.MD -> "Add MD"
            DocType.TXT -> "Add TXT"
            DocType.ZIP -> "Add ZIP"
            null -> "Add File"
        }
    }

    /**
     * Note: Android file managers often classify `.md` as `application/octet-stream`,
     * so MD/All intentionally include a wildcard MIME fallback while PDF/ZIP stay crisp.
     */
    fun resolvePickerMimeTypes(selectedType: DocType?): Array<String> = when (selectedType) {
        DocType.PDF -> arrayOf("application/pdf")
        DocType.ZIP -> arrayOf("application/zip", "application/x-zip-compressed")
        DocType.TXT -> arrayOf("text/plain", "*/*")
        DocType.MD, null -> arrayOf(
            "application/pdf",
            "text/markdown",
            "text/plain",
            "application/zip",
            "application/x-zip-compressed",
            "*/*"
        )
    }

    fun resolveEmptyState(
        selectedCategory: String,
        selectedType: DocType?,
        searchQuery: String
    ): EmptyStateSpec {
        val cleanQuery = searchQuery.trim()
        if (cleanQuery.isNotEmpty()) {
            return EmptyStateSpec(
                title = "No matching files",
                subtitle = "Nothing matches “$cleanQuery”.",
                actionLabel = null
            )
        }

        if (isSpecificCategory(selectedCategory)) {
            val typePart = selectedType?.label ?: "files"
            return EmptyStateSpec(
                title = "No $typePart in $selectedCategory",
                subtitle = "Pick from your library or import a new file into $selectedCategory.",
                actionLabel = "+ Add to $selectedCategory"
            )
        }

        if (selectedCategory.equals(LibraryFilterEngine.CATEGORY_OTHER, ignoreCase = true)) {
            return EmptyStateSpec(
                title = "All caught up",
                subtitle = "Every document in this view is already organized into a category.",
                actionLabel = null
            )
        }

        val addLabel = resolveAddLabel(selectedCategory, selectedType)
        val noun = selectedType?.label ?: "documents"
        return EmptyStateSpec(
            title = "No $noun yet",
            subtitle = "Tap $addLabel to open a PDF, Markdown, Text, or ZIP file.",
            actionLabel = "+ $addLabel"
        )
    }
}
