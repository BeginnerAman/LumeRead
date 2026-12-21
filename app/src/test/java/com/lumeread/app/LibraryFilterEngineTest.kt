package com.lumeread.app

import com.lumeread.app.data.LibraryFilterEngine
import com.lumeread.app.model.DocFormatters
import com.lumeread.app.model.DocItem
import com.lumeread.app.model.DocListRow
import com.lumeread.app.model.DocProgress
import com.lumeread.app.model.DocSource
import com.lumeread.app.model.DocType
import com.lumeread.app.model.SortOrder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Calendar

class LibraryFilterEngineTest {

    private val now = Calendar.getInstance().apply {
        set(2026, Calendar.DECEMBER, 21, 16, 0, 0)
        set(Calendar.MILLISECOND, 0)
    }.timeInMillis

    private val oneDay = 24L * 60 * 60 * 1000

    private val sampleDocs = listOf(
        DocItem("k1", "u1", null, "Alpha.pdf", 2048, now - 1000, DocType.PDF, DocSource.AUTO_SCANNED),
        DocItem("k2", "u2", null, "Notes.md", 512, now - oneDay, DocType.MD, DocSource.AUTO_SCANNED, isPinned = true),
        DocItem("k3", "u3", null, "Todo.txt", 100, now - 3 * oneDay, DocType.TXT, DocSource.IMPORTED),
        DocItem("k4", "u4", null, "Bundle.zip", 9000, now - 40 * oneDay, DocType.ZIP, DocSource.IMPORTED)
    )

    private val assignments = mapOf(
        "k1" to "Work",
        "k2" to "Study",
        "k3" to "Work"
    )

    @Test
    fun filtersByTypeAndCategoryWithSmartBadgeHiding() {
        // In "All" category -> badge should be visible
        val allRows = LibraryFilterEngine.buildRows(
            items = sampleDocs,
            assignments = assignments,
            progressMap = emptyMap(),
            selectedType = null,
            selectedCategory = LibraryFilterEngine.CATEGORY_ALL,
            query = "",
            sortOrder = SortOrder.DATE_DESC,
            nowMillis = now
        )
        val alphaInAll = allRows.filterIsInstance<DocListRow.DocEntry>().first { it.item.key == "k1" }
        assertEquals("Work", alphaInAll.visibleCategory)

        // Inside "Work" category -> badge should be hidden (redundant)
        val workRows = LibraryFilterEngine.buildRows(
            items = sampleDocs,
            assignments = assignments,
            progressMap = emptyMap(),
            selectedType = null,
            selectedCategory = "Work",
            query = "",
            sortOrder = SortOrder.DATE_DESC,
            nowMillis = now
        )
        val entries = workRows.filterIsInstance<DocListRow.DocEntry>()
        assertEquals(2, entries.size)
        assertTrue(entries.all { it.visibleCategory == null })
    }

    @Test
    fun pinnedDocumentsAlwaysAppearFirstUnderPinnedHeader() {
        val rows = LibraryFilterEngine.buildRows(
            items = sampleDocs,
            assignments = assignments,
            progressMap = emptyMap(),
            selectedType = null,
            selectedCategory = LibraryFilterEngine.CATEGORY_ALL,
            query = "",
            sortOrder = SortOrder.NAME_ASC,
            nowMillis = now
        )
        assertTrue(rows.first() is DocListRow.DateHeader)
        assertEquals("Pinned", (rows.first() as DocListRow.DateHeader).label)
        assertEquals("k2", (rows[1] as DocListRow.DocEntry).item.key)
    }

    @Test
    fun filtersOtherUncategorizedAndSearchQuery() {
        val otherRows = LibraryFilterEngine.buildRows(
            items = sampleDocs,
            assignments = assignments,
            progressMap = emptyMap(),
            selectedType = null,
            selectedCategory = LibraryFilterEngine.CATEGORY_OTHER,
            query = "",
            sortOrder = SortOrder.DATE_DESC,
            nowMillis = now
        ).filterIsInstance<DocListRow.DocEntry>()
        assertEquals(listOf("k4"), otherRows.map { it.item.key })

        val searchRows = LibraryFilterEngine.buildRows(
            items = sampleDocs,
            assignments = assignments,
            progressMap = emptyMap(),
            selectedType = DocType.PDF,
            selectedCategory = LibraryFilterEngine.CATEGORY_ALL,
            query = "alpha",
            sortOrder = SortOrder.SIZE_DESC,
            nowMillis = now
        ).filterIsInstance<DocListRow.DocEntry>()
        assertEquals(listOf("k1"), searchRows.map { it.item.key })
    }

    @Test
    fun sortsBySizeAndFormatsProgressProperly() {
        val rows = LibraryFilterEngine.buildRows(
            items = sampleDocs.map { it.copy(isPinned = false) },
            assignments = assignments,
            progressMap = emptyMap(),
            selectedType = null,
            selectedCategory = LibraryFilterEngine.CATEGORY_ALL,
            query = "",
            sortOrder = SortOrder.SIZE_DESC,
            nowMillis = now
        ).filterIsInstance<DocListRow.DocEntry>()
        assertEquals(listOf("k4", "k1", "k2", "k3"), rows.map { it.item.key })

        val pdfLabel = DocFormatters.progressLabel(DocType.PDF, DocProgress(currentPage = 2, totalPages = 10))
        assertEquals(30 to "Pg 3/10", pdfLabel)
        val mdLabel = DocFormatters.progressLabel(DocType.MD, DocProgress(scrollPct = 64))
        assertEquals(64 to "64%", mdLabel)
        assertNull(DocFormatters.progressLabel(DocType.TXT, DocProgress()))
    }

    @Test
    fun formatsSizesAndDateSections() {
        assertEquals("0 KB", DocFormatters.formatSize(0))
        assertEquals("1 KB", DocFormatters.formatSize(500))
        assertEquals("2.0 MB", DocFormatters.formatSize(2 * 1024 * 1024))
        assertEquals("Today", DocFormatters.dateSectionLabel(now - 5000, now))
        assertEquals("Yesterday", DocFormatters.dateSectionLabel(now - oneDay, now))
        assertEquals("This Week", DocFormatters.dateSectionLabel(now - 3 * oneDay, now))
    }

    @Test
    fun countsByTypeAndCategoryRespectTypeFilter() {
        val typeCounts = LibraryFilterEngine.countByType(sampleDocs)
        assertEquals(1, typeCounts[DocType.PDF])
        assertEquals(1, typeCounts[DocType.MD])
        assertEquals(1, typeCounts[DocType.TXT])
        assertEquals(1, typeCounts[DocType.ZIP])

        val catCounts = LibraryFilterEngine.countByCategory(
            items = sampleDocs,
            assignments = assignments,
            categories = listOf("Work", "Study"),
            selectedType = null
        )
        assertEquals(4, catCounts["All"])
        assertEquals(2, catCounts["Work"])
        assertEquals(1, catCounts["Study"])
        assertEquals(1, catCounts["Other"])
    }
}
