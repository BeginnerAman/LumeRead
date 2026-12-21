package com.lumeread.app.pdf

/**
 * Normalized rectangle in top-left origin page space: values in [0f, 1f].
 */
data class NormalizedRect(
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float
) {
    fun contains(x: Float, y: Float, padX: Float = 0f, padY: Float = 0f): Boolean {
        return x >= (left - padX) && x <= (right + padX) &&
            y >= (top - padY) && y <= (bottom + padY)
    }
}

sealed class PdfLinkTarget {
    data class ExternalUri(val url: String) : PdfLinkTarget()
    data class InternalPage(val pageIndex: Int) : PdfLinkTarget()
}

data class PdfLink(
    val bounds: NormalizedRect,
    val target: PdfLinkTarget
)

/**
 * Normalized visible rectangle kept after optional white-margin auto-crop.
 * Defaults to full page (0, 0, 1, 1).
 */
data class PageCropMeta(
    val leftRatio: Float = 0f,
    val topRatio: Float = 0f,
    val widthRatio: Float = 1f,
    val heightRatio: Float = 1f
) {
    companion object {
        val FULL = PageCropMeta()
    }
}
