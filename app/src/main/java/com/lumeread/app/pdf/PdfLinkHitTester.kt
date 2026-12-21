package com.lumeread.app.pdf

import com.lumeread.app.reader.SafeUrlValidator
import kotlin.math.max
import kotlin.math.min

/**
 * Pure-Kotlin coordinate hit-tester for clickable PDF links.
 * Properly maps a tap in ZoomableRecyclerView screen coordinates back to
 * normalized uncropped PDF page coordinates across zoom, pan, and margin crop.
 */
object PdfLinkHitTester {

    /**
     * Converts a raw tap `(tapX, tapY)` on `ZoomableRecyclerView` into un-zoomed
     * RecyclerView coordinates `(contentX, contentY)`.
     */
    fun invertZoom(
        tapX: Float,
        tapY: Float,
        scaleFactor: Float,
        panX: Float,
        panY: Float
    ): Pair<Float, Float> {
        val safeScale = if (scaleFactor > 0.01f) scaleFactor else 1f
        return ((tapX - panX) / safeScale) to ((tapY - panY) / safeScale)
    }

    /**
     * Maps a tap inside a page item view `[0..viewWidth, 0..viewHeight]` to normalized
     * uncropped page coordinates, then finds the matching [PdfLink] if any.
     */
    fun findLinkAt(
        links: List<PdfLink>,
        localX: Float,
        localY: Float,
        viewWidth: Float,
        viewHeight: Float,
        crop: PageCropMeta = PageCropMeta.FULL,
        slopRatioX: Float = 0.012f,
        slopRatioY: Float = 0.012f
    ): PdfLink? {
        if (links.isEmpty() || viewWidth <= 1f || viewHeight <= 1f) return null
        val visX = (localX / viewWidth).coerceIn(0f, 1f)
        val visY = (localY / viewHeight).coerceIn(0f, 1f)

        val pageX = crop.leftRatio + visX * crop.widthRatio
        val pageY = crop.topRatio + visY * crop.heightRatio

        // Prefer smallest overlapping link rect so nested/tight links win accurately
        var best: PdfLink? = null
        var bestArea = Float.MAX_VALUE
        for (link in links) {
            if (link.bounds.contains(pageX, pageY, slopRatioX, slopRatioY)) {
                val area = (link.bounds.right - link.bounds.left) * (link.bounds.bottom - link.bounds.top)
                if (area < bestArea) {
                    bestArea = area
                    best = link
                }
            }
        }
        return best
    }

    /**
     * Converts a PDF bottom-left-origin `/Rect [x1 y1 x2 y2]` relative to `mediaBox`
     * into a normalized top-left-origin [NormalizedRect] accounting for `/Rotate`.
     */
    fun normalizePdfRect(
        rect: FloatArray,
        mediaBox: FloatArray,
        rotateDegrees: Int
    ): NormalizedRect? {
        if (rect.size < 4 || mediaBox.size < 4) return null
        val mbLeft = min(mediaBox[0], mediaBox[2])
        val mbBottom = min(mediaBox[1], mediaBox[3])
        val mbW = max(mediaBox[0], mediaBox[2]) - mbLeft
        val mbH = max(mediaBox[1], mediaBox[3]) - mbBottom
        if (mbW <= 1f || mbH <= 1f) return null

        val rx1 = (min(rect[0], rect[2]) - mbLeft) / mbW
        val rx2 = (max(rect[0], rect[2]) - mbLeft) / mbW
        val ry1 = (min(rect[1], rect[3]) - mbBottom) / mbH
        val ry2 = (max(rect[1], rect[3]) - mbBottom) / mbH

        // Top-left normalized coordinates for rotation = 0
        val uLeft = rx1.coerceIn(0f, 1f)
        val uRight = rx2.coerceIn(0f, 1f)
        val uTop = (1f - ry2).coerceIn(0f, 1f)
        val uBottom = (1f - ry1).coerceIn(0f, 1f)

        val norm = when (((rotateDegrees % 360) + 360) % 360) {
            90 -> NormalizedRect(
                left = 1f - uBottom,
                top = uLeft,
                right = 1f - uTop,
                bottom = uRight
            )
            180 -> NormalizedRect(
                left = 1f - uRight,
                top = 1f - uBottom,
                right = 1f - uLeft,
                bottom = 1f - uTop
            )
            270 -> NormalizedRect(
                left = uTop,
                top = 1f - uRight,
                right = uBottom,
                bottom = 1f - uLeft
            )
            else -> NormalizedRect(uLeft, uTop, uRight, uBottom)
        }
        return if (norm.right > norm.left && norm.bottom > norm.top) norm else null
    }

    /**
     * Validates external link targets defensively before launching an intent.
     */
    fun validateTarget(target: PdfLinkTarget, pageCount: Int): PdfLinkTarget? = when (target) {
        is PdfLinkTarget.ExternalUri -> SafeUrlValidator.sanitizeExternalUrl(target.url)
            ?.let { PdfLinkTarget.ExternalUri(it) }
        is PdfLinkTarget.InternalPage -> if (target.pageIndex in 0 until pageCount) target else null
    }
}
