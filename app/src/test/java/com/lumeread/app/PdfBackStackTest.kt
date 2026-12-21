package com.lumeread.app

import com.lumeread.app.pdf.PdfBackStack
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PdfBackStackTest {

    @Test
    fun supportsMultiStepPushPopAndDeduplicatesConsecutive() {
        val stack = PdfBackStack(maxDepth = 5)
        assertTrue(stack.isEmpty)
        stack.push(0)
        stack.push(0) // duplicate ignored
        stack.push(4)
        stack.push(9)
        assertEquals(3, stack.size)
        assertEquals(9, stack.peek())
        assertEquals(9, stack.pop())
        assertEquals(4, stack.pop())
        assertEquals(0, stack.pop())
        assertNull(stack.pop())
    }

    @Test
    fun enforcesMaxDepthByDroppingOldestEntry() {
        val stack = PdfBackStack(maxDepth = 3)
        stack.push(1)
        stack.push(2)
        stack.push(3)
        stack.push(4) // drops 1
        assertEquals(3, stack.size)
        assertEquals(4, stack.pop())
        assertEquals(3, stack.pop())
        assertEquals(2, stack.pop())
        assertNull(stack.pop())
    }

    @Test
    fun ignoresNegativeAndClearsCleanly() {
        val stack = PdfBackStack()
        stack.push(-1)
        assertTrue(stack.isEmpty)
        stack.push(2)
        stack.push(7)
        stack.clear()
        assertTrue(stack.isEmpty)
        assertNull(stack.peek())
    }
}
