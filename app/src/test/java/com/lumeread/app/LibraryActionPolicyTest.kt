package com.lumeread.app

import com.lumeread.app.data.LibraryFilterEngine
import com.lumeread.app.model.DocType
import com.lumeread.app.model.LibraryActionPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LibraryActionPolicyTest {

    @Test
    fun detectsSpecificCategoriesOnly() {
        assertFalse(LibraryActionPolicy.isSpecificCategory(LibraryFilterEngine.CATEGORY_ALL))
        assertFalse(LibraryActionPolicy.isSpecificCategory(LibraryFilterEngine.CATEGORY_OTHER))
        assertFalse(LibraryActionPolicy.isSpecificCategory("   "))
        assertTrue(LibraryActionPolicy.isSpecificCategory("Study"))
        assertTrue(LibraryActionPolicy.isSpecificCategory("Work"))
    }

    @Test
    fun resolvesContextAwareAddButtonLabels() {
        assertEquals("Add File", LibraryActionPolicy.resolveAddLabel("All", null))
        assertEquals("Add PDF", LibraryActionPolicy.resolveAddLabel("All", DocType.PDF))
        assertEquals("Add MD", LibraryActionPolicy.resolveAddLabel("Other", DocType.MD))
        assertEquals("Add to Study", LibraryActionPolicy.resolveAddLabel("Study", null))
        assertEquals("Add to Study", LibraryActionPolicy.resolveAddLabel("Study", DocType.PDF))
        assertTrue(LibraryActionPolicy.resolveAddLabel("VeryLongCategoryNameHere", null).endsWith("…"))
    }

    @Test
    fun resolvesSmartPickerMimeTypes() {
        assertEquals(listOf("application/pdf"), LibraryActionPolicy.resolvePickerMimeTypes(DocType.PDF).toList())
        assertTrue(LibraryActionPolicy.resolvePickerMimeTypes(DocType.ZIP).contains("application/zip"))
        assertTrue(LibraryActionPolicy.resolvePickerMimeTypes(DocType.MD).contains("*/*"))
        assertTrue(LibraryActionPolicy.resolvePickerMimeTypes(null).contains("application/pdf"))
    }

    @Test
    fun resolvesEmptyStatesByContext() {
        val searchState = LibraryActionPolicy.resolveEmptyState("Study", null, "python")
        assertEquals("No matching files", searchState.title)
        assertNull(searchState.actionLabel)

        val catState = LibraryActionPolicy.resolveEmptyState("Study", DocType.PDF, "")
        assertEquals("No PDF in Study", catState.title)
        assertEquals("+ Add to Study", catState.actionLabel)

        val otherState = LibraryActionPolicy.resolveEmptyState("Other", null, "")
        assertEquals("All caught up", otherState.title)
        assertNull(otherState.actionLabel)

        val allState = LibraryActionPolicy.resolveEmptyState("All", null, "")
        assertEquals("+ Add File", allState.actionLabel)
    }
}
