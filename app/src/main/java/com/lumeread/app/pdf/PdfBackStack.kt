package com.lumeread.app.pdf

/**
 * Bounded multi-step history stack for internal PDF link jumps (e.g. TOC -> Ch.3 -> Appendix).
 * Pure Kotlin for fast JVM unit testing.
 */
class PdfBackStack(private val maxDepth: Int = 5) {

    private val stack = ArrayDeque<Int>()

    val size: Int get() = stack.size
    val isEmpty: Boolean get() = stack.isEmpty()

    fun push(pageIndex: Int) {
        if (pageIndex < 0) return
        if (stack.lastOrNull() == pageIndex) return
        if (stack.size >= maxDepth) {
            stack.removeFirst()
        }
        stack.addLast(pageIndex)
    }

    fun peek(): Int? = stack.lastOrNull()

    fun pop(): Int? = if (stack.isEmpty()) null else stack.removeLast()

    fun clear() = stack.clear()
}
