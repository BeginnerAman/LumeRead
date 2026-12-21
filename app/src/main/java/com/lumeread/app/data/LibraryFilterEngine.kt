package com.lumeread.app.data

import com.lumeread.app.model.DocFormatters
import com.lumeread.app.model.DocItem
import com.lumeread.app.model.DocListRow
import com.lumeread.app.model.DocProgress
import com.lumeread.app.model.DocType
import com.lumeread.app.model.SortOrder
import java.util.Locale

/**
 * Pure Kotlin filtering, sorting, badge visibility, and date-grouping engine.
 * Kept free of Android framework classes for fast JVM unit testing.
 */
object LibraryFilterEngine {

    const val CATEGORY_ALL = "All"
    const val CATEGORY_OTHER = "Other"

    fun buildRows(
        items: List<DocItem>,
        assignments: Map<String, String>,
        progressMap: Map<String, DocProgress>,
        selectedType: DocType?,
        selectedCategory: String,
        query: String,
        sortOrder: SortOrder,
        nowMillis: Long = System.currentTimeMillis()
    ): List<DocListRow> {
        val cleanQuery = query.trim().lowercase(Locale.ROOT)
        val filtered = items.filter { item ->
            if (selectedType != null && item.type != selectedType) return@filter false

            val cat = assignments[item.key]
            val matchesCategory = when (selectedCategory) {
                CATEGORY_ALL -> true
                CATEGORY_OTHER -> cat.isNullOrBlank()
                else -> cat.equals(selectedCategory, ignoreCase = true)
            }
            if (!matchesCategory) return@filter false

            if (cleanQuery.isNotEmpty()) {
                val inName = item.displayName.lowercase(Locale.ROOT).contains(cleanQuery)
                val inFile = item.name.lowercase(Locale.ROOT).contains(cleanQuery)
                val inCat = cat?.lowercase(Locale.ROOT)?.contains(cleanQuery) == true
                if (!inName && !inFile && !inCat) return@filter false
            }
            true
        }

        val comparator = buildComparator(sortOrder)
        val sorted = filtered.sortedWith(comparator)

        val rows = ArrayList<DocListRow>(sorted.size + 8)
        val pinned = sorted.filter { it.isPinned }
        val regular = sorted.filterNot { it.isPinned }

        // Smart badge hiding: don't repeat the category name when already inside that category tab.
        val hideBadgeForCategory = selectedCategory != CATEGORY_ALL && selectedCategory != CATEGORY_OTHER

        if (pinned.isNotEmpty()) {
            rows.add(DocListRow.DateHeader("Pinned", pinned.size))
            for (item in pinned) {
                val cat = assignments[item.key]
                rows.add(
                    DocListRow.DocEntry(
                        item = item,
                        visibleCategory = if (hideBadgeForCategory) null else cat,
                        progress = progressMap[item.key] ?: DocProgress()
                    )
                )
            }
        }

        val useDateHeaders = sortOrder == SortOrder.DATE_DESC || sortOrder == SortOrder.DATE_ASC
        if (useDateHeaders) {
            val grouped = LinkedHashMap<String, MutableList<DocItem>>()
            for (item in regular) {
                val label = DocFormatters.dateSectionLabel(item.dateModifiedMillis, nowMillis)
                grouped.getOrPut(label) { mutableListOf() }.add(item)
            }
            for ((label, list) in grouped) {
                rows.add(DocListRow.DateHeader(label, list.size))
                for (item in list) {
                    val cat = assignments[item.key]
                    rows.add(
                        DocListRow.DocEntry(
                            item = item,
                            visibleCategory = if (hideBadgeForCategory) null else cat,
                            progress = progressMap[item.key] ?: DocProgress()
                        )
                    )
                }
            }
        } else {
            for (item in regular) {
                val cat = assignments[item.key]
                rows.add(
                    DocListRow.DocEntry(
                        item = item,
                        visibleCategory = if (hideBadgeForCategory) null else cat,
                        progress = progressMap[item.key] ?: DocProgress()
                    )
                )
            }
        }

        return rows
    }

    private fun buildComparator(sortOrder: SortOrder): Comparator<DocItem> {
        val base: Comparator<DocItem> = when (sortOrder) {
            SortOrder.DATE_DESC -> compareByDescending<DocItem> { it.dateModifiedMillis }
                .thenBy { it.displayName.lowercase(Locale.ROOT) }
            SortOrder.DATE_ASC -> compareBy<DocItem> { it.dateModifiedMillis }
                .thenBy { it.displayName.lowercase(Locale.ROOT) }
            SortOrder.NAME_ASC -> compareBy<DocItem> { it.displayName.lowercase(Locale.ROOT) }
            SortOrder.NAME_DESC -> compareByDescending<DocItem> { it.displayName.lowercase(Locale.ROOT) }
            SortOrder.SIZE_DESC -> compareByDescending<DocItem> { it.sizeBytes }
                .thenBy { it.displayName.lowercase(Locale.ROOT) }
            SortOrder.SIZE_ASC -> compareBy<DocItem> { it.sizeBytes }
                .thenBy { it.displayName.lowercase(Locale.ROOT) }
        }
        return base
    }

    fun countByType(items: List<DocItem>): Map<DocType, Int> {
        val counts = mutableMapOf<DocType, Int>()
        for (item in items) {
            counts[item.type] = (counts[item.type] ?: 0) + 1
        }
        return counts
    }

    fun countByCategory(
        items: List<DocItem>,
        assignments: Map<String, String>,
        categories: List<String>,
        selectedType: DocType?
    ): Map<String, Int> {
        val scoped = if (selectedType == null) items else items.filter { it.type == selectedType }
        val result = LinkedHashMap<String, Int>()
        result[CATEGORY_ALL] = scoped.size
        for (cat in categories) result[cat] = 0
        var uncategorized = 0
        for (item in scoped) {
            val cat = assignments[item.key]
            if (cat.isNullOrBlank()) {
                uncategorized++
            } else {
                val match = categories.firstOrNull { it.equals(cat, ignoreCase = true) }
                if (match != null) {
                    result[match] = (result[match] ?: 0) + 1
                } else {
                    uncategorized++
                }
            }
        }
        if (uncategorized > 0) result[CATEGORY_OTHER] = uncategorized
        return result
    }
}
