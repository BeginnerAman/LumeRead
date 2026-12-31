package com.lumeread.app

import android.content.Intent
import android.content.res.Configuration
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.SeekBar
import android.widget.Toast
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updatePadding
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.lumeread.app.data.DocStore
import com.lumeread.app.data.ShareHelper
import com.lumeread.app.databinding.ActivityPdfReaderBinding
import com.lumeread.app.model.DocType
import com.lumeread.app.pdf.PdfBackStack
import com.lumeread.app.pdf.PdfLinkHitTester
import com.lumeread.app.pdf.PdfLinkTarget
import com.lumeread.app.ui.GlassDialogs
import com.lumeread.app.ui.PdfPageAdapter
import com.lumeread.app.ui.PdfPageRenderer
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

class PdfReaderActivity : AppCompatActivity() {

    private lateinit var binding: ActivityPdfReaderBinding
    private lateinit var store: DocStore
    private lateinit var layoutManager: LinearLayoutManager

    private var renderer: PdfPageRenderer? = null
    private var pageAdapter: PdfPageAdapter? = null

    private var docKey: String = ""
    private var currentPage: Int = 0
    private var totalPages: Int = 0
    private var barsVisible: Boolean = true
    private var nightMode: Boolean = false
    private var cropMargins: Boolean = false
    private var highlightLinks: Boolean = false
    private var keepScreenOn: Boolean = false
    private var shouldPersistProgress: Boolean = false
    private var autoHideJob: Job? = null
    private var tapLookupJob: Job? = null
    private val backStack = PdfBackStack(maxDepth = 5)
    private var activeUriString: String? = null
    private var activeFilePath: String? = null
    private var activeTitle: String = "Document"

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        binding = ActivityPdfReaderBinding.inflate(layoutInflater)
        setContentView(binding.root)

        store = DocStore(this)
        nightMode = store.isPdfNightMode()
        cropMargins = store.isPdfCropEnabled()
        highlightLinks = store.isPdfHighlightLinks()
        keepScreenOn = store.isKeepScreenOn()
        applyNightBackground()
        applyKeepScreenOn()
        updateToggleStates()
        applyOrientationBarLayout(
            resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        )

        ViewCompat.setOnApplyWindowInsetsListener(binding.readerRoot) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            v.updatePadding(top = bars.top, bottom = bars.bottom, left = bars.left, right = bars.right)
            insets
        }

        val isExternalView = intent.action == Intent.ACTION_VIEW
        val isExternalSend = intent.action == Intent.ACTION_SEND
        val uri: Uri?
        val filePath: String?
        val title: String

        if (isExternalView || isExternalSend) {
            // Untrusted external caller: accept only intent.data / EXTRA_STREAM and ignore internal extras
            uri = if (isExternalSend) {
                androidx.core.content.IntentCompat.getParcelableExtra(
                    intent, Intent.EXTRA_STREAM, Uri::class.java
                ) ?: intent.data
            } else {
                intent.data
            }
            filePath = null
            docKey = ""
            shouldPersistProgress = false
            title = resolveTitle(uri) ?: "Document"
        } else {
            val uriStr = intent.getStringExtra(EXTRA_URI) ?: intent.data?.toString()
            uri = uriStr?.let { runCatching { Uri.parse(it) }.getOrNull() }
            filePath = intent.getStringExtra(EXTRA_PATH)
            docKey = intent.getStringExtra(EXTRA_KEY) ?: uriStr.orEmpty()
            shouldPersistProgress = docKey.isNotEmpty()
            title = intent.getStringExtra(EXTRA_TITLE) ?: resolveTitle(uri) ?: "Document"
        }
        binding.tvReaderTitle.text = title
        activeUriString = uri?.toString()
        activeFilePath = filePath
        activeTitle = title

        binding.btnBack.setOnClickListener { finish() }

        binding.btnBackJump.setOnClickListener {
            val target = backStack.pop() ?: return@setOnClickListener
            updateBackJumpPill()
            jumpToPage(target, rememberReturn = false)
        }

        binding.btnLinksToggle.setOnClickListener {
            highlightLinks = !highlightLinks
            store.setPdfHighlightLinks(highlightLinks)
            updateToggleStates()
            pageAdapter?.highlightLinks = highlightLinks
            toast(if (highlightLinks) "Link Highlights: On" else "Link Highlights: Off")
            scheduleAutoHide()
        }

        binding.btnSharePdf.setOnClickListener {
            ShareHelper.shareDocument(this, activeUriString, activeFilePath, activeTitle, DocType.PDF)
            scheduleAutoHide()
        }

        binding.btnScreenOnToggle.setOnClickListener {
            keepScreenOn = !keepScreenOn
            store.setKeepScreenOn(keepScreenOn)
            applyKeepScreenOn()
            updateToggleStates()
            toast(if (keepScreenOn) "Keep Screen On: On" else "Keep Screen On: Off")
            scheduleAutoHide()
        }

        binding.btnCropToggle.setOnClickListener {
            cropMargins = !cropMargins
            store.setPdfCropEnabled(cropMargins)
            updateToggleStates()
            pageAdapter?.cropMargins = cropMargins
            toast(if (cropMargins) "Auto-Crop Margins: On" else "Auto-Crop Margins: Off")
            scheduleAutoHide()
        }

        binding.btnNightToggle.setOnClickListener {
            nightMode = !nightMode
            store.setPdfNightMode(nightMode)
            applyNightBackground()
            updateToggleStates()
            pageAdapter?.nightMode = nightMode
            scheduleAutoHide()
        }

        binding.tvPageCounter.setOnClickListener { showGoToPageDialog() }
        binding.tvCornerPagePill.setOnClickListener { showGoToPageDialog() }

        binding.rvPages.onSingleTapAt = { contentX, contentY ->
            handleTapAt(contentX, contentY)
        }

        if (uri == null) {
            showError("Invalid PDF document.")
            return
        }
        openDocument(uri, filePath)
    }

    private fun handleTapAt(contentX: Float, contentY: Float) {
        val activeRenderer = renderer
        val child = binding.rvPages.findChildViewUnder(contentX, contentY)
        if (activeRenderer == null || child == null) {
            toggleBars()
            return
        }
        val pageIndex = binding.rvPages.getChildAdapterPosition(child)
        if (pageIndex == RecyclerView.NO_POSITION) {
            toggleBars()
            return
        }

        val localX = contentX - child.left
        val localY = contentY - child.top
        val viewW = child.width.toFloat()
        val viewH = child.height.toFloat()
        val crop = activeRenderer.getCropMeta(pageIndex)

        tapLookupJob?.cancel()
        tapLookupJob = lifecycleScope.launch {
            val links = activeRenderer.getLinks(pageIndex)
            val hit = PdfLinkHitTester.findLinkAt(links, localX, localY, viewW, viewH, crop)
            if (hit == null) {
                toggleBars()
            } else {
                when (val target = hit.target) {
                    is PdfLinkTarget.InternalPage -> jumpToPage(target.pageIndex, rememberReturn = true)
                    is PdfLinkTarget.ExternalUri -> confirmAndOpenExternalLink(target.url)
                }
            }
        }
    }

    private fun updateBackJumpPill() {
        val prev = backStack.peek()
        if (prev != null) {
            val suffix = if (backStack.size > 1) " (${backStack.size})" else ""
            binding.btnBackJump.text = "← Pg ${prev + 1}$suffix"
            binding.btnBackJump.visibility = View.VISIBLE
        } else {
            binding.btnBackJump.visibility = View.GONE
        }
    }

    private fun jumpToPage(targetIndex: Int, rememberReturn: Boolean) {
        if (!::layoutManager.isInitialized || totalPages <= 0) return
        val safeTarget = targetIndex.coerceIn(0, totalPages - 1)
        if (rememberReturn && safeTarget != currentPage) {
            backStack.push(currentPage)
            updateBackJumpPill()
        }
        currentPage = safeTarget
        updatePageLabel(safeTarget)
        binding.seekPage.progress = safeTarget
        binding.rvPages.resetZoom()
        layoutManager.scrollToPositionWithOffset(safeTarget, 0)
    }

    private fun showGoToPageDialog() {
        if (totalPages <= 1) return
        autoHideJob?.cancel()
        GlassDialogs.input(
            context = this,
            title = "Go to Page (1–$totalPages)",
            hint = "Page number",
            initialText = (currentPage + 1).toString(),
            saveText = "Go"
        ) { raw ->
            val target = raw.toIntOrNull()
            if (target == null || target !in 1..totalPages) {
                toast("Enter a page between 1 and $totalPages")
            } else {
                jumpToPage(target - 1, rememberReturn = true)
            }
            scheduleAutoHide()
        }
    }

    private fun confirmAndOpenExternalLink(url: String) {
        val display = if (url.length > 72) url.take(69) + "…" else url
        GlassDialogs.confirm(
            context = this,
            title = "Open External Link?",
            message = display,
            confirmText = "Open"
        ) {
            runCatching {
                startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
            }.onFailure {
                toast("No app available to open this link")
            }
        }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        applyOrientationBarLayout(newConfig.orientation == Configuration.ORIENTATION_LANDSCAPE)
        binding.rvPages.resetZoom()
        binding.rvPages.post {
            val newWidth = calculatePageWidthPx()
            pageAdapter?.updatePageWidth(newWidth)
            if (::layoutManager.isInitialized && totalPages > 0) {
                layoutManager.scrollToPositionWithOffset(currentPage.coerceIn(0, totalPages - 1), 0)
            }
        }
    }

    private fun applyOrientationBarLayout(isLandscape: Boolean) {
        val d = resources.displayMetrics.density
        val topLp = binding.topBar.layoutParams as FrameLayout.LayoutParams
        val bottomLp = binding.bottomBar.layoutParams as FrameLayout.LayoutParams
        if (isLandscape) {
            topLp.height = (42 * d).toInt()
            topLp.topMargin = (6 * d).toInt()
            topLp.marginStart = (18 * d).toInt()
            topLp.marginEnd = (18 * d).toInt()
            bottomLp.width = (400 * d).toInt()
            bottomLp.height = (40 * d).toInt()
            bottomLp.bottomMargin = (8 * d).toInt()
            bottomLp.marginStart = 0
            bottomLp.marginEnd = 0
            bottomLp.gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
        } else {
            topLp.height = (50 * d).toInt()
            topLp.topMargin = (10 * d).toInt()
            topLp.marginStart = (14 * d).toInt()
            topLp.marginEnd = (14 * d).toInt()
            bottomLp.width = ViewGroup.LayoutParams.MATCH_PARENT
            bottomLp.height = (50 * d).toInt()
            bottomLp.bottomMargin = (14 * d).toInt()
            bottomLp.marginStart = (14 * d).toInt()
            bottomLp.marginEnd = (14 * d).toInt()
            bottomLp.gravity = Gravity.BOTTOM
        }
        binding.topBar.layoutParams = topLp
        binding.bottomBar.layoutParams = bottomLp
    }

    private fun applyKeepScreenOn() {
        if (keepScreenOn) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }

    private fun updateToggleStates() {
        val activeColor = ContextCompat.getColor(this, R.color.accent_blue)
        val normalColor = ContextCompat.getColor(this, R.color.text_primary)
        binding.btnScreenOnToggle.setColorFilter(if (keepScreenOn) activeColor else normalColor)
        binding.btnCropToggle.setColorFilter(if (cropMargins) activeColor else normalColor)
        binding.btnLinksToggle.setColorFilter(if (highlightLinks) activeColor else normalColor)
        binding.btnNightToggle.setColorFilter(if (nightMode) activeColor else normalColor)
    }

    private fun calculatePageWidthPx(): Int {
        val rvWidth = binding.rvPages.width
        val baseWidth = if (rvWidth > 0) rvWidth else resources.displayMetrics.widthPixels
        val marginPx = (12 * resources.displayMetrics.density).toInt()
        return (baseWidth - marginPx).coerceAtLeast(480)
    }

    private fun openDocument(uri: Uri, filePath: String?) {
        lifecycleScope.launch {
            val result = PdfPageRenderer.open(this@PdfReaderActivity, uri, filePath)
            binding.progressReader.visibility = View.GONE

            result.onFailure { err ->
                val msg = if (err is SecurityException ||
                    err.localizedMessage?.contains("password", ignoreCase = true) == true
                ) {
                    "This PDF is password-protected. Please unlock it first to read."
                } else {
                    err.localizedMessage ?: "Unable to open this PDF (it may be damaged)."
                }
                showError(msg)
            }.onSuccess { pdfRenderer ->
                renderer = pdfRenderer
                totalPages = pdfRenderer.pageCount
                if (totalPages <= 0) {
                    showError("This PDF has no pages.")
                    return@onSuccess
                }

                val savedPage = if (shouldPersistProgress) {
                    store.getProgress(docKey).currentPage.coerceIn(0, totalPages - 1)
                } else 0
                if (shouldPersistProgress) {
                    store.savePdfProgress(docKey, savedPage, totalPages)
                }

                val widthPx = calculatePageWidthPx()
                layoutManager = LinearLayoutManager(this@PdfReaderActivity)
                pageAdapter = PdfPageAdapter(pdfRenderer, lifecycleScope, widthPx).apply {
                    this.nightMode = this@PdfReaderActivity.nightMode
                    this.cropMargins = this@PdfReaderActivity.cropMargins
                    this.highlightLinks = this@PdfReaderActivity.highlightLinks
                }
                binding.rvPages.layoutManager = layoutManager
                binding.rvPages.adapter = pageAdapter
                binding.rvPages.setItemViewCacheSize(3)

                currentPage = savedPage
                updatePageLabel(savedPage)
                binding.seekPage.max = (totalPages - 1).coerceAtLeast(0)
                binding.seekPage.progress = savedPage
                if (savedPage > 0) layoutManager.scrollToPositionWithOffset(savedPage, 0)

                binding.rvPages.addOnScrollListener(object : RecyclerView.OnScrollListener() {
                    override fun onScrolled(recyclerView: RecyclerView, dx: Int, dy: Int) {
                        val dominant = resolveDominantVisiblePage(recyclerView)
                        if (dominant != currentPage) {
                            currentPage = dominant
                            updatePageLabel(dominant)
                            binding.seekPage.progress = dominant
                        }
                    }
                })

                binding.seekPage.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                    override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                        if (fromUser) {
                            currentPage = progress
                            updatePageLabel(progress)
                            layoutManager.scrollToPositionWithOffset(progress, 0)
                        }
                    }
                    override fun onStartTrackingTouch(seekBar: SeekBar?) { autoHideJob?.cancel() }
                    override fun onStopTrackingTouch(seekBar: SeekBar?) { scheduleAutoHide() }
                })

                scheduleAutoHide()
            }
        }
    }

    private fun resolveDominantVisiblePage(recyclerView: RecyclerView): Int {
        if (totalPages <= 0) return 0
        if (!recyclerView.canScrollVertically(1) ||
            layoutManager.findLastCompletelyVisibleItemPosition() == totalPages - 1
        ) return totalPages - 1
        if (!recyclerView.canScrollVertically(-1) ||
            layoutManager.findFirstCompletelyVisibleItemPosition() == 0
        ) return 0

        val rvTop = recyclerView.paddingTop
        val rvBottom = recyclerView.height - recyclerView.paddingBottom
        var bestPos = layoutManager.findFirstVisibleItemPosition()
        var bestVisibleHeight = -1

        for (i in 0 until recyclerView.childCount) {
            val child = recyclerView.getChildAt(i) ?: continue
            val pos = recyclerView.getChildAdapterPosition(child)
            if (pos == RecyclerView.NO_POSITION) continue
            val visibleH = (minOf(child.bottom, rvBottom) - maxOf(child.top, rvTop)).coerceAtLeast(0)
            if (visibleH > bestVisibleHeight) {
                bestVisibleHeight = visibleH
                bestPos = pos
            }
        }
        return bestPos.coerceIn(0, totalPages - 1)
    }

    private fun updatePageLabel(index: Int) {
        val text = "${index + 1} / $totalPages"
        binding.tvPageCounter.text = text
        binding.tvCornerPagePill.text = text
    }

    private fun scheduleAutoHide() {
        autoHideJob?.cancel()
        if (!barsVisible) return
        autoHideJob = lifecycleScope.launch {
            delay(2500L)
            if (barsVisible) setBarsVisible(false)
        }
    }

    private fun toggleBars() {
        autoHideJob?.cancel()
        setBarsVisible(!barsVisible)
        if (barsVisible) scheduleAutoHide()
    }

    private fun setBarsVisible(visible: Boolean) {
        barsVisible = visible
        val targetAlpha = if (visible) 1f else 0f

        binding.topBar.animate().cancel()
        binding.topBar.animate().alpha(targetAlpha).setDuration(160).withStartAction {
            if (visible) binding.topBar.visibility = View.VISIBLE
        }.withEndAction {
            if (!barsVisible) binding.topBar.visibility = View.GONE
        }.start()

        binding.bottomBar.animate().cancel()
        binding.bottomBar.animate().alpha(targetAlpha).setDuration(160).withStartAction {
            if (visible) binding.bottomBar.visibility = View.VISIBLE
        }.withEndAction {
            if (!barsVisible) binding.bottomBar.visibility = View.GONE
        }.start()

        val pillAlpha = if (visible) 0f else 0.92f
        binding.tvCornerPagePill.animate().cancel()
        binding.tvCornerPagePill.animate().alpha(pillAlpha).setDuration(160).withStartAction {
            if (!visible && totalPages > 0) binding.tvCornerPagePill.visibility = View.VISIBLE
        }.withEndAction {
            if (barsVisible) binding.tvCornerPagePill.visibility = View.GONE
        }.start()
    }

    private fun applyNightBackground() {
        val bgColor = if (nightMode) Color.parseColor("#05070B")
        else ContextCompat.getColor(this, R.color.reader_bg)
        binding.readerRoot.setBackgroundColor(bgColor)
    }

    private fun resolveTitle(uri: Uri?): String? {
        if (uri == null) return null
        return runCatching {
            contentResolver.query(uri, null, null, null, null)?.use { c ->
                if (c.moveToFirst()) {
                    val idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (idx >= 0) return@use c.getString(idx)
                }
                null
            }
        }.getOrNull() ?: uri.lastPathSegment
    }

    private fun showError(msg: String) {
        binding.progressReader.visibility = View.GONE
        binding.readerError.visibility = View.VISIBLE
        binding.tvReaderError.text = msg
    }

    private fun toast(msg: String) {
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
    }

    override fun onPause() {
        super.onPause()
        if (shouldPersistProgress && totalPages > 0) {
            store.savePdfProgress(docKey, currentPage, totalPages)
        }
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        renderer?.trimMemory(level)
    }

    override fun onDestroy() {
        autoHideJob?.cancel()
        tapLookupJob?.cancel()
        backStack.clear()
        renderer?.close()
        renderer = null
        super.onDestroy()
    }

    companion object {
        const val EXTRA_URI = "extra_uri"
        const val EXTRA_KEY = "extra_key"
        const val EXTRA_PATH = "extra_path"
        const val EXTRA_TITLE = "extra_title"
    }
}
