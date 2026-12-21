package com.lumeread.app.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.Build
import android.os.ParcelFileDescriptor
import android.util.LruCache
import com.lumeread.app.pdf.NormalizedRect
import com.lumeread.app.pdf.PageCropMeta
import com.lumeread.app.pdf.PdfAnnotationParser
import com.lumeread.app.pdf.PdfLink
import com.lumeread.app.pdf.PdfLinkHitTester
import com.lumeread.app.pdf.PdfLinkTarget
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream

/**
 * Thread-safe, low-RAM wrapper over Android's native PdfRenderer.
 * Adds exact per-page margin crop tracking and dual-path clickable link extraction:
 * - Android 15+ (API 35+): native PdfRenderer.Page.getLinkContents() / getGotoLinks()
 * - Android 7–14 (API 24–34): zero-dependency pure-Kotlin PdfAnnotationParser
 */
class PdfPageRenderer private constructor(
    private val pfd: ParcelFileDescriptor,
    private val renderer: PdfRenderer,
    private val fallbackLinks: Map<Int, List<PdfLink>>
) {
    val pageCount: Int = renderer.pageCount

    private val mutex = Mutex()
    private val pageAspectRatios = arrayOfNulls<Float>(pageCount)
    private val pageCropMeta = arrayOfNulls<PageCropMeta>(pageCount)
    private val nativeLinksCache = HashMap<Int, List<PdfLink>>()

    private val maxCacheBytes: Int = run {
        val maxMem = Runtime.getRuntime().maxMemory()
        (maxMem / 6L).coerceIn(16L * 1024L * 1024L, 48L * 1024L * 1024L).toInt()
    }

    private val cache = object : LruCache<Int, Bitmap>(maxCacheBytes) {
        override fun sizeOf(key: Int, value: Bitmap): Int = value.byteCount
    }

    fun getCachedPage(pageIndex: Int): Bitmap? = cache.get(pageIndex)
    fun getAspectRatio(pageIndex: Int): Float? = pageAspectRatios.getOrNull(pageIndex)
    fun getCropMeta(pageIndex: Int): PageCropMeta = pageCropMeta.getOrNull(pageIndex) ?: PageCropMeta.FULL

    fun clearCache() {
        cache.evictAll()
        pageAspectRatios.fill(null)
        pageCropMeta.fill(null)
    }

    suspend fun getLinks(pageIndex: Int): List<PdfLink> = withContext(Dispatchers.IO) {
        if (pageIndex < 0 || pageIndex >= pageCount) return@withContext emptyList()
        if (Build.VERSION.SDK_INT >= 35) {
            nativeLinksCache[pageIndex]?.let { return@withContext it }
            mutex.withLock {
                nativeLinksCache[pageIndex]?.let { return@withLock it }
                val extracted = extractNativeLinksApi35(pageIndex)
                val finalLinks = if (extracted.isNotEmpty()) extracted else fallbackLinks[pageIndex].orEmpty()
                nativeLinksCache[pageIndex] = finalLinks
                finalLinks
            }
        } else {
            fallbackLinks[pageIndex].orEmpty()
        }
    }

    private fun extractNativeLinksApi35(pageIndex: Int): List<PdfLink> {
        if (Build.VERSION.SDK_INT < 35) return emptyList()
        return runCatching {
            renderer.openPage(pageIndex).use { page ->
                val pw = page.width.coerceAtLeast(1).toFloat()
                val ph = page.height.coerceAtLeast(1).toFloat()
                val result = ArrayList<PdfLink>()

                for (link in page.linkContents) {
                    val uri = link.uri?.toString() ?: continue
                    val target = PdfLinkHitTester.validateTarget(PdfLinkTarget.ExternalUri(uri), pageCount) ?: continue
                    for (rect in link.bounds) {
                        val norm = NormalizedRect(
                            left = (rect.left / pw).coerceIn(0f, 1f),
                            top = (rect.top / ph).coerceIn(0f, 1f),
                            right = (rect.right / pw).coerceIn(0f, 1f),
                            bottom = (rect.bottom / ph).coerceIn(0f, 1f)
                        )
                        if (norm.right > norm.left && norm.bottom > norm.top) {
                            result.add(PdfLink(norm, target))
                        }
                    }
                }

                for (goTo in page.gotoLinks) {
                    val destPage = goTo.destination.pageNumber
                    val target = PdfLinkHitTester.validateTarget(PdfLinkTarget.InternalPage(destPage), pageCount) ?: continue
                    for (rect in goTo.bounds) {
                        val norm = NormalizedRect(
                            left = (rect.left / pw).coerceIn(0f, 1f),
                            top = (rect.top / ph).coerceIn(0f, 1f),
                            right = (rect.right / pw).coerceIn(0f, 1f),
                            bottom = (rect.bottom / ph).coerceIn(0f, 1f)
                        )
                        if (norm.right > norm.left && norm.bottom > norm.top) {
                            result.add(PdfLink(norm, target))
                        }
                    }
                }
                result
            }
        }.getOrDefault(emptyList())
    }

    suspend fun renderPage(
        pageIndex: Int,
        targetWidthPx: Int,
        cropMargins: Boolean
    ): Bitmap? = withContext(Dispatchers.IO) {
        if (pageIndex < 0 || pageIndex >= pageCount) return@withContext null
        cache.get(pageIndex)?.let { cached ->
            if (!cached.isRecycled) return@withContext cached
        }

        mutex.withLock {
            cache.get(pageIndex)?.let { cached ->
                if (!cached.isRecycled) return@withLock cached
            }

            runCatching {
                renderer.openPage(pageIndex).use { page ->
                    val rawRatio = page.height.toFloat() / page.width.coerceAtLeast(1).toFloat()
                    val renderWidth = targetWidthPx.coerceIn(600, 2200)
                    val renderHeight = (renderWidth * rawRatio).toInt().coerceIn(200, 3400)

                    val rawBitmap = Bitmap.createBitmap(
                        renderWidth,
                        renderHeight,
                        Bitmap.Config.ARGB_8888
                    )
                    val canvas = Canvas(rawBitmap)
                    canvas.drawColor(Color.WHITE)

                    page.render(
                        rawBitmap,
                        null,
                        null,
                        PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY
                    )

                    val (finalBitmap, cropMeta) = if (cropMargins) {
                        trimWhiteMargins(rawBitmap)
                    } else {
                        rawBitmap to PageCropMeta.FULL
                    }

                    pageCropMeta[pageIndex] = cropMeta
                    pageAspectRatios[pageIndex] =
                        finalBitmap.height.toFloat() / finalBitmap.width.coerceAtLeast(1).toFloat()
                    cache.put(pageIndex, finalBitmap)
                    finalBitmap
                }
            }.getOrNull()
        }
    }

    private fun trimWhiteMargins(src: Bitmap): Pair<Bitmap, PageCropMeta> {
        val w = src.width
        val h = src.height
        // Single-row buffer (~8 KB) to avoid multi-MB OOM spikes
        val rowPixels = IntArray(w)
        val step = 8
        var minX = w
        var minY = h
        var maxX = -1
        var maxY = -1

        var y = 0
        while (y < h) {
            src.getPixels(rowPixels, 0, w, 0, y, w, 1)
            var x = 0
            while (x < w) {
                val c = rowPixels[x]
                val r = (c shr 16) and 0xFF
                val g = (c shr 8) and 0xFF
                val b = c and 0xFF
                if (r < 245 || g < 245 || b < 245) {
                    if (x < minX) minX = x
                    if (x > maxX) maxX = x
                    if (y < minY) minY = y
                    if (y > maxY) maxY = y
                }
                x += step
            }
            y += step
        }

        if (maxX <= minX || maxY <= minY) return src to PageCropMeta.FULL

        val padX = (w * 0.025f).toInt().coerceAtLeast(12)
        val padY = (h * 0.02f).toInt().coerceAtLeast(12)

        val left = (minX - padX).coerceAtLeast(0)
        val top = (minY - padY).coerceAtLeast(0)
        val right = (maxX + step + padX).coerceAtMost(w)
        val bottom = (maxY + step + padY).coerceAtMost(h)

        val cropW = right - left
        val cropH = bottom - top

        if (cropW < 120 || cropH < 120 || (cropW > w * 0.94f && cropH > h * 0.94f)) {
            return src to PageCropMeta.FULL
        }

        val cropped = Bitmap.createBitmap(src, left, top, cropW, cropH)
        if (cropped !== src) src.recycle()

        val meta = PageCropMeta(
            leftRatio = left.toFloat() / w.toFloat(),
            topRatio = top.toFloat() / h.toFloat(),
            widthRatio = cropW.toFloat() / w.toFloat(),
            heightRatio = cropH.toFloat() / h.toFloat()
        )
        return cropped to meta
    }

    fun close() {
        cache.evictAll()
        nativeLinksCache.clear()
        runCatching { renderer.close() }
        runCatching { pfd.close() }
    }

    companion object {
        suspend fun open(context: Context, uri: Uri, filePath: String?): Result<PdfPageRenderer> =
            withContext(Dispatchers.IO) {
                runCatching {
                    val pfd = if (!filePath.isNullOrBlank() && File(filePath).canRead()) {
                        ParcelFileDescriptor.open(File(filePath), ParcelFileDescriptor.MODE_READ_ONLY)
                    } else {
                        context.contentResolver.openFileDescriptor(uri, "r")
                            ?: error("Cannot open PDF file")
                    }
                    val renderer = PdfRenderer(pfd)

                    // Only pre-parse fallback links when below API 35 (or when small enough)
                    val fallbackLinks = if (Build.VERSION.SDK_INT < 35) {
                        parseLinksSafely(context, uri, filePath)
                    } else {
                        emptyMap()
                    }
                    PdfPageRenderer(pfd, renderer, fallbackLinks)
                }
            }

        private fun parseLinksSafely(
            context: Context,
            uri: Uri,
            filePath: String?
        ): Map<Int, List<PdfLink>> = runCatching {
            val bytes: ByteArray? = if (!filePath.isNullOrBlank()) {
                val f = File(filePath)
                if (f.canRead() && f.length() in 1..PdfAnnotationParser.MAX_PDF_BYTES.toLong()) {
                    FileInputStream(f).use { it.readBytes() }
                } else null
            } else {
                context.contentResolver.openInputStream(uri)?.use { stream ->
                    val out = java.io.ByteArrayOutputStream()
                    val buf = ByteArray(8192)
                    var total = 0
                    while (true) {
                        val n = stream.read(buf)
                        if (n <= 0) break
                        total += n
                        if (total > PdfAnnotationParser.MAX_PDF_BYTES) return@use null
                        out.write(buf, 0, n)
                    }
                    out.toByteArray()
                }
            }
            if (bytes != null) PdfAnnotationParser.parseLinks(bytes) else emptyMap()
        }.getOrDefault(emptyMap())
    }
}
