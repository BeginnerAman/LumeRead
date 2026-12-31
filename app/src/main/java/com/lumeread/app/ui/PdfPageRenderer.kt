package com.lumeread.app.ui

import android.app.ActivityManager
import android.content.ComponentCallbacks2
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
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Crash-safe, hang-proof, low-RAM wrapper over Android's native PdfRenderer.
 * - Opens in <100 ms: ZERO blocking link scan before Page 1 renders.
 * - Native `nativeLock` strictly synchronizes `close()` against active `openPage()`/`render()`
 *   calls so pressing Back mid-render can NEVER throw IllegalStateException or native SIGSEGV.
 * - Low-RAM aware bitmap cache & `trimMemory()` support.
 */
class PdfPageRenderer private constructor(
    private val context: Context,
    private val uri: Uri,
    private val filePath: String?,
    private val pfd: ParcelFileDescriptor,
    private val renderer: PdfRenderer,
    private val isLowRamDevice: Boolean
) {
    val pageCount: Int = renderer.pageCount

    private val nativeLock = Any()
    private val linkMutex = Mutex()
    private val closed = AtomicBoolean(false)
    private val pageAspectRatios = arrayOfNulls<Float>(pageCount)
    private val pageCropMeta = arrayOfNulls<PageCropMeta>(pageCount)
    private val nativeLinksCache = HashMap<Int, List<PdfLink>>()

    @Volatile
    private var fallbackLinksLoaded = false

    @Volatile
    private var fallbackLinks: Map<Int, List<PdfLink>> = emptyMap()

    private val maxRenderWidth: Int = if (isLowRamDevice) 1500 else 2000

    private val maxCacheBytes: Int = run {
        val maxMem = Runtime.getRuntime().maxMemory()
        val divisor = if (isLowRamDevice) 8L else 6L
        val minBytes = if (isLowRamDevice) 8L * 1024L * 1024L else 16L * 1024L * 1024L
        val maxBytes = if (isLowRamDevice) 24L * 1024L * 1024L else 48L * 1024L * 1024L
        (maxMem / divisor).coerceIn(minBytes, maxBytes).toInt()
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

    @Suppress("DEPRECATION")
    fun trimMemory(level: Int) {
        when {
            level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL ||
                level >= ComponentCallbacks2.TRIM_MEMORY_MODERATE -> cache.evictAll()
            level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW ||
                level >= ComponentCallbacks2.TRIM_MEMORY_BACKGROUND -> cache.trimToSize(maxCacheBytes / 2)
        }
    }

    suspend fun getLinks(pageIndex: Int): List<PdfLink> = withContext(Dispatchers.IO) {
        if (closed.get() || pageIndex < 0 || pageIndex >= pageCount) return@withContext emptyList()
        if (Build.VERSION.SDK_INT >= 35) {
            synchronized(nativeLock) {
                if (closed.get()) return@withContext emptyList()
                nativeLinksCache[pageIndex]?.let { return@withContext it }
                val extracted = extractNativeLinksApi35Locked(pageIndex)
                nativeLinksCache[pageIndex] = extracted
                extracted
            }
        } else {
            ensureFallbackLinksLoaded()
            fallbackLinks[pageIndex].orEmpty()
        }
    }

    private suspend fun ensureFallbackLinksLoaded() {
        if (fallbackLinksLoaded || closed.get()) return
        linkMutex.withLock {
            if (fallbackLinksLoaded || closed.get()) return
            fallbackLinks = parseFallbackLinksSafely()
            fallbackLinksLoaded = true
        }
    }

    private fun parseFallbackLinksSafely(): Map<Int, List<PdfLink>> = runCatching {
        val cancelCheck = { closed.get() }
        val f = filePath?.let { File(it) }?.takeIf { it.exists() && it.canRead() }
        if (f != null) {
            return@runCatching PdfAnnotationParser.parseLinksFromFile(
                file = f,
                deadlineMs = PdfAnnotationParser.DEFAULT_DEADLINE_MS,
                isCancelled = cancelCheck
            )
        }

        val pfdSize = runCatching { pfd.statSize }.getOrDefault(-1L)
        if (pfdSize <= 0L || pfdSize > PdfAnnotationParser.MAX_PDF_BYTES.toLong()) {
            return@runCatching emptyMap()
        }

        val bytes = context.contentResolver.openInputStream(uri)?.use { stream ->
            val out = java.io.ByteArrayOutputStream()
            val buf = ByteArray(8192)
            var total = 0
            while (!closed.get()) {
                val n = stream.read(buf)
                if (n <= 0) break
                total += n
                if (total > PdfAnnotationParser.MAX_PDF_BYTES) return@use null
                out.write(buf, 0, n)
            }
            if (closed.get()) null else out.toByteArray()
        } ?: return@runCatching emptyMap()

        PdfAnnotationParser.parseLinks(
            pdfBytes = bytes,
            deadlineMs = PdfAnnotationParser.DEFAULT_DEADLINE_MS,
            isCancelled = cancelCheck
        )
    }.getOrDefault(emptyMap())

    private fun extractNativeLinksApi35Locked(pageIndex: Int): List<PdfLink> {
        if (Build.VERSION.SDK_INT < 35 || closed.get()) return emptyList()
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
        if (closed.get() || pageIndex < 0 || pageIndex >= pageCount) return@withContext null
        cache.get(pageIndex)?.let { cached ->
            if (!cached.isRecycled) return@withContext cached
        }

        var cachedHit: Bitmap? = null
        val renderedPair = synchronized(nativeLock) {
            if (closed.get()) return@synchronized null
            val cached = cache.get(pageIndex)
            if (cached != null && !cached.isRecycled) {
                cachedHit = cached
                return@synchronized null
            }
            runCatching {
                renderer.openPage(pageIndex).use { page ->
                    val rawRatio = page.height.toFloat() / page.width.coerceAtLeast(1).toFloat()
                    val renderWidth = targetWidthPx.coerceIn(600, maxRenderWidth)
                    val renderHeight = (renderWidth * rawRatio).toInt().coerceIn(200, 3000)

                    val rawBitmap = Bitmap.createBitmap(
                        renderWidth,
                        renderHeight,
                        Bitmap.Config.ARGB_8888
                    )
                    Canvas(rawBitmap).drawColor(Color.WHITE)
                    page.render(rawBitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                    rawBitmap
                }
            }.getOrNull()
        }
        cachedHit?.let { return@withContext it }
        if (renderedPair == null) return@withContext null

        if (closed.get()) {
            renderedPair.recycle()
            return@withContext null
        }

        val (finalBitmap, cropMeta) = if (cropMargins) {
            trimWhiteMargins(renderedPair)
        } else {
            renderedPair to PageCropMeta.FULL
        }

        if (closed.get()) {
            finalBitmap.recycle()
            return@withContext null
        }

        pageCropMeta[pageIndex] = cropMeta
        pageAspectRatios[pageIndex] =
            finalBitmap.height.toFloat() / finalBitmap.width.coerceAtLeast(1).toFloat()
        cache.put(pageIndex, finalBitmap)
        finalBitmap
    }

    private fun trimWhiteMargins(src: Bitmap): Pair<Bitmap, PageCropMeta> {
        val w = src.width
        val h = src.height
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

        return cropped to PageCropMeta(
            leftRatio = left.toFloat() / w.toFloat(),
            topRatio = top.toFloat() / h.toFloat(),
            widthRatio = cropW.toFloat() / w.toFloat(),
            heightRatio = cropH.toFloat() / h.toFloat()
        )
    }

    /**
     * Thread-safe close: signals cancellation first, waits for any in-flight native
     * `openPage()`/`render()` to finish under `nativeLock`, then frees native resources cleanly.
     */
    fun close() {
        if (!closed.compareAndSet(false, true)) return
        cache.evictAll()
        fallbackLinks = emptyMap()
        synchronized(nativeLock) {
            nativeLinksCache.clear()
            runCatching { renderer.close() }
            runCatching { pfd.close() }
        }
    }

    companion object {
        suspend fun open(context: Context, uri: Uri, filePath: String?): Result<PdfPageRenderer> =
            withContext(Dispatchers.IO) {
                runCatching {
                    val appCtx = context.applicationContext
                    val pfd = if (!filePath.isNullOrBlank() && File(filePath).canRead()) {
                        ParcelFileDescriptor.open(File(filePath), ParcelFileDescriptor.MODE_READ_ONLY)
                    } else {
                        appCtx.contentResolver.openFileDescriptor(uri, "r")
                            ?: error("Cannot open PDF file")
                    }
                    val renderer = PdfRenderer(pfd)
                    val am = appCtx.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
                    val lowRam = am == null || am.isLowRamDevice || am.memoryClass <= 128

                    PdfPageRenderer(appCtx, uri, filePath, pfd, renderer, lowRam)
                }
            }
    }
}
