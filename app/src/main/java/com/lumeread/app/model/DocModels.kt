package com.lumeread.app.model

import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

enum class DocSource {
    AUTO_SCANNED,
    IMPORTED
}

data class DocProgress(
    val currentPage: Int = 0,
    val totalPages: Int = 0,
    val scrollPct: Int = 0,
    val scrollY: Int = 0,
    val lastOpenedMillis: Long = 0L
) {
    val hasProgress: Boolean
        get() = totalPages > 0 || scrollPct > 0 || scrollY > 0
}

data class DocItem(
    val key: String,
    val uriString: String,
    val filePath: String?,
    val name: String,
    val sizeBytes: Long,
    val dateModifiedMillis: Long,
    val type: DocType,
    val source: DocSource,
    val customTitle: String? = null,
    val isPinned: Boolean = false
) {
    val displayName: String
        get() {
            val custom = customTitle?.trim()
            if (!custom.isNullOrEmpty()) return custom
            val dot = name.lastIndexOf('.')
            return if (dot > 0) name.substring(0, dot) else name
        }
}

enum class SortOrder(val label: String) {
    DATE_DESC("Newest First"),
    DATE_ASC("Oldest First"),
    NAME_ASC("Name (A–Z)"),
    NAME_DESC("Name (Z–A)"),
    SIZE_DESC("Largest First"),
    SIZE_ASC("Smallest First");

    companion object {
        fun fromName(raw: String?): SortOrder =
            entries.firstOrNull { it.name == raw } ?: DATE_DESC
    }
}

data class TypeFilterChip(
    val type: DocType?, // null means "All"
    val label: String,
    val count: Int,
    val isSelected: Boolean
)

sealed class CategoryChip {
    data class Filter(val name: String, val isSelected: Boolean, val count: Int) : CategoryChip()
    data object AddNew : CategoryChip()
}

sealed class DocListRow {
    data class DateHeader(val label: String, val count: Int) : DocListRow()
    data class DocEntry(
        val item: DocItem,
        val visibleCategory: String?, // null when redundant inside the same category tab
        val progress: DocProgress
    ) : DocListRow()
}

object DocFormatters {
    private val dateTimeFormat = ThreadLocal.withInitial {
        SimpleDateFormat("dd MMM yyyy", Locale.getDefault())
    }
    private val monthYearFormat = ThreadLocal.withInitial {
        SimpleDateFormat("MMMM yyyy", Locale.getDefault())
    }

    fun formatSize(bytes: Long): String {
        if (bytes <= 0L) return "0 KB"
        val kb = bytes / 1024.0
        if (kb < 1024.0) return String.format(Locale.US, "%.0f KB", kb.coerceAtLeast(1.0))
        val mb = kb / 1024.0
        if (mb < 1024.0) return String.format(Locale.US, "%.1f MB", mb)
        val gb = mb / 1024.0
        return String.format(Locale.US, "%.2f GB", gb)
    }

    fun formatShortDate(millis: Long): String {
        if (millis <= 0L) return "Unknown date"
        return dateTimeFormat.get()?.format(Date(millis)) ?: ""
    }

    fun dateSectionLabel(millis: Long, nowMillis: Long = System.currentTimeMillis()): String {
        if (millis <= 0L) return "Earlier"
        val now = Calendar.getInstance().apply { timeInMillis = nowMillis }
        val target = Calendar.getInstance().apply { timeInMillis = millis }

        val sameYear = now.get(Calendar.YEAR) == target.get(Calendar.YEAR)
        val dayDiff = now.get(Calendar.DAY_OF_YEAR) - target.get(Calendar.DAY_OF_YEAR)

        if (sameYear && dayDiff == 0) return "Today"
        if (sameYear && dayDiff == 1) return "Yesterday"

        val weekAgo = Calendar.getInstance().apply {
            timeInMillis = nowMillis
            add(Calendar.DAY_OF_YEAR, -7)
        }
        if (target.after(weekAgo) && !target.after(now)) return "This Week"

        return monthYearFormat.get()?.format(Date(millis)) ?: "Earlier"
    }

    fun progressLabel(type: DocType, progress: DocProgress): Pair<Int, String>? {
        return when (type) {
            DocType.PDF -> {
                if (progress.totalPages <= 0) return null
                val pageNum = (progress.currentPage + 1).coerceIn(1, progress.totalPages)
                val pct = ((pageNum * 100f) / progress.totalPages).toInt().coerceIn(2, 100)
                pct to "Pg $pageNum/${progress.totalPages}"
            }
            DocType.MD, DocType.TXT, DocType.ZIP -> {
                if (progress.scrollPct <= 0) return null
                val pct = progress.scrollPct.coerceIn(1, 100)
                pct to "$pct%"
            }
        }
    }
}
