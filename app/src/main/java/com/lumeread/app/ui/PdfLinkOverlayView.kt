package com.lumeread.app.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.util.AttributeSet
import android.view.View
import com.lumeread.app.pdf.PageCropMeta
import com.lumeread.app.pdf.PdfLink

/**
 * Ultra-lightweight optional overlay drawing subtle translucent outlines over clickable PDF links.
 * Zero drawing cost when disabled or when a page has no links.
 */
class PdfLinkOverlayView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    private var links: List<PdfLink> = emptyList()
    private var crop: PageCropMeta = PageCropMeta.FULL
    private var showHighlights: Boolean = false

    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0x1E0A84FF
        style = Paint.Style.FILL
    }
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0x800A84FF.toInt()
        style = Paint.Style.STROKE
        strokeWidth = 1.5f * resources.displayMetrics.density
    }
    private val rectF = RectF()
    private val cornerRadius = 4f * resources.displayMetrics.density

    fun setData(newLinks: List<PdfLink>, newCrop: PageCropMeta, enabled: Boolean) {
        links = newLinks
        crop = newCrop
        showHighlights = enabled
        visibility = if (enabled && newLinks.isNotEmpty()) VISIBLE else GONE
        if (visibility == VISIBLE) invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        if (!showHighlights || links.isEmpty() || width <= 0 || height <= 0) return
        val cw = crop.widthRatio.coerceAtLeast(0.01f)
        val ch = crop.heightRatio.coerceAtLeast(0.01f)
        val vw = width.toFloat()
        val vh = height.toFloat()

        for (link in links) {
            val b = link.bounds
            val l = ((b.left - crop.leftRatio) / cw) * vw
            val t = ((b.top - crop.topRatio) / ch) * vh
            val r = ((b.right - crop.leftRatio) / cw) * vw
            val bt = ((b.bottom - crop.topRatio) / ch) * vh
            if (r <= 0f || bt <= 0f || l >= vw || t >= vh) continue
            rectF.set(l.coerceAtLeast(0f), t.coerceAtLeast(0f), r.coerceAtMost(vw), bt.coerceAtMost(vh))
            canvas.drawRoundRect(rectF, cornerRadius, cornerRadius, fillPaint)
            canvas.drawRoundRect(rectF, cornerRadius, cornerRadius, strokePaint)
        }
    }
}
