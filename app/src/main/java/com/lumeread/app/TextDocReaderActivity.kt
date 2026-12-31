package com.lumeread.app

import android.annotation.SuppressLint
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import android.text.Editable
import android.text.TextWatcher
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.webkit.JavascriptInterface
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updatePadding
import androidx.lifecycle.lifecycleScope
import androidx.webkit.WebViewAssetLoader
import com.lumeread.app.data.DocStore
import com.lumeread.app.data.ShareHelper
import com.lumeread.app.data.ZipDocResolver
import com.lumeread.app.databinding.ActivityTextReaderBinding
import com.lumeread.app.model.DocType
import com.lumeread.app.reader.SafeUrlValidator
import com.lumeread.app.ui.GlassDialogs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.File
import java.io.FileInputStream
import java.net.URLDecoder

class TextDocReaderActivity : AppCompatActivity() {

    private lateinit var binding: ActivityTextReaderBinding
    private lateinit var store: DocStore

    private var webView: WebView? = null
    private var docKey: String = ""
    private var shouldPersistProgress: Boolean = false
    private var docType: DocType = DocType.MD
    private var docUri: Uri? = null
    private var docFilePath: String? = null
    private var docContent: String = ""
    private var zipBaseDir: String? = null
    private var zipDocEntries: List<String> = emptyList()
    private var activeZipEntry: String? = null
    private var cachedZipTempFile: File? = null
    private var forcedPlainDueToSize: Boolean = false

    private var focusMode = false
    private var searchOpen = false
    private var lastScrollPct = 0
    private var lastScrollY = 0
    private var searchDebounceJob: Job? = null

    private data class TocItem(val id: String, val text: String, val depth: Int)
    private var tocItems: List<TocItem> = emptyList()

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        binding = ActivityTextReaderBinding.inflate(layoutInflater)
        setContentView(binding.root)

        store = DocStore(this)
        if (store.isKeepScreenOn()) {
            window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }

        ViewCompat.setOnApplyWindowInsetsListener(binding.textReaderRoot) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            v.updatePadding(top = bars.top, bottom = bars.bottom, left = bars.left, right = bars.right)
            insets
        }

        val isExternalView = intent.action == Intent.ACTION_VIEW
        val isExternalSend = intent.action == Intent.ACTION_SEND
        val title: String
        if (isExternalView || isExternalSend) {
            docUri = if (isExternalSend) {
                androidx.core.content.IntentCompat.getParcelableExtra(
                    intent, Intent.EXTRA_STREAM, Uri::class.java
                ) ?: intent.data
            } else {
                intent.data
            }
            docFilePath = null
            docKey = ""
            shouldPersistProgress = false
            title = resolveTitle(docUri) ?: "Document"
            docType = DocType.fromFileName(title) ?: DocType.fromMimeType(intent.type) ?: DocType.MD
        } else {
            val uriStr = intent.getStringExtra(EXTRA_URI) ?: intent.data?.toString()
            docUri = uriStr?.let { runCatching { Uri.parse(it) }.getOrNull() }
            docFilePath = intent.getStringExtra(EXTRA_PATH)
            docKey = intent.getStringExtra(EXTRA_KEY) ?: uriStr.orEmpty()
            shouldPersistProgress = docKey.isNotEmpty()
            title = intent.getStringExtra(EXTRA_TITLE) ?: resolveTitle(docUri) ?: "Document"
            val typeStr = intent.getStringExtra(EXTRA_TYPE)
            docType = DocType.entries.firstOrNull { it.name == typeStr }
                ?: DocType.fromFileName(title)
                ?: DocType.MD
        }

        binding.tvTitle.text = title
        setupBackNavigation()
        setupControls()

        if (docUri == null) {
            showError("Invalid document.")
            return
        }

        loadDocument()
    }

    private fun setupBackNavigation() {
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                when {
                    searchOpen -> toggleSearch(false)
                    focusMode -> setFocusMode(false)
                    else -> {
                        isEnabled = false
                        onBackPressedDispatcher.onBackPressed()
                    }
                }
            }
        })
    }

    private fun setupControls() {
        binding.btnBack.setOnClickListener { finish() }
        binding.btnToc.setOnClickListener { showTocOrZipPicker() }
        binding.btnSearchToggle.setOnClickListener { toggleSearch(!searchOpen) }
        binding.btnTune.setOnClickListener { showSettingsDialog() }

        binding.btnFindClose.setOnClickListener { toggleSearch(false) }
        binding.btnFindNext.setOnClickListener { evalJs("window.LumeRead?.nextMatch();") }
        binding.btnFindPrev.setOnClickListener { evalJs("window.LumeRead?.prevMatch();") }

        binding.etFind.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_SEARCH || actionId == EditorInfo.IME_ACTION_DONE) {
                evalJs("window.LumeRead?.nextMatch();")
                true
            } else {
                false
            }
        }

        binding.etFind.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                searchDebounceJob?.cancel()
                val q = s?.toString().orEmpty()
                searchDebounceJob = lifecycleScope.launch {
                    delay(180L)
                    evalJs("window.LumeRead?.search(${JSONObject.quote(q)});")
                }
            }
            override fun afterTextChanged(s: Editable?) = Unit
        })
    }

    private fun loadDocument(preferredZipEntry: String? = null) {
        if (preferredZipEntry != null) {
            // Reset stale state immediately before loading another entry from the same ZIP
            tocItems = emptyList()
            lastScrollPct = 0
            lastScrollY = 0
            binding.tvScrollPill.text = "0%"
        }
        binding.progressLoading.visibility = View.VISIBLE
        binding.errorBox.visibility = View.GONE

        lifecycleScope.launch {
            val loaded = withContext(Dispatchers.IO) {
                runCatching {
                    when (docType) {
                        DocType.ZIP -> loadZipEntry(preferredZipEntry)
                        DocType.MD, DocType.TXT -> {
                            zipBaseDir = null
                            zipDocEntries = emptyList()
                            activeZipEntry = null
                            val bytes = readSourceBytes(ZipDocResolver.MAX_TEXT_BYTES)
                                ?: error("File is too large or unreadable.")
                            bytes.toString(Charsets.UTF_8)
                        }
                        DocType.PDF -> error("PDF files open in PdfReaderActivity.")
                    }
                }
            }

            binding.progressLoading.visibility = View.GONE
            loaded.onFailure { err ->
                showError(err.localizedMessage ?: "Unable to read this document.")
            }.onSuccess { text ->
                docContent = text
                val isMd = docType == DocType.MD ||
                    activeZipEntry?.let { DocType.fromFileName(it) == DocType.MD } == true
                forcedPlainDueToSize = isMd && text.length > LARGE_MD_PLAIN_THRESHOLD
                if (forcedPlainDueToSize) {
                    toast("Large Markdown (${text.length / 1024} KB): opened in fast plain mode")
                }
                val progress = if (shouldPersistProgress) store.getProgress(docKey) else null
                lastScrollPct = progress?.scrollPct ?: 0
                lastScrollY = progress?.scrollY ?: 0
                binding.tvScrollPill.text = "$lastScrollPct%"
                ensureAndLoadWebView()
            }
        }
    }

    private fun getEffectiveZipFile(): File? {
        val direct = docFilePath?.let { File(it) }?.takeIf { it.exists() && it.canRead() }
        if (direct != null) return direct
        cachedZipTempFile?.takeIf { it.exists() && it.canRead() }?.let { return it }

        // Cache content:// ZIP once in cacheDir (<= 32 MB) so image lookups are O(1) via ZipFile
        val src = docUri?.let { runCatching { contentResolver.openInputStream(it) }.getOrNull() } ?: return null
        val temp = runCatching { File.createTempFile("lr_zip_", ".zip", cacheDir) }.getOrNull() ?: return null
        val ok = runCatching {
            src.use { input ->
                temp.outputStream().buffered().use { output ->
                    val buf = ByteArray(16384)
                    var total = 0L
                    while (true) {
                        val n = input.read(buf)
                        if (n <= 0) break
                        total += n
                        if (total > MAX_ZIP_TEMP_BYTES) return@runCatching false
                        output.write(buf, 0, n)
                    }
                    true
                }
            }
        }.getOrDefault(false)
        return if (ok) {
            cachedZipTempFile = temp
            temp
        } else {
            temp.delete()
            null
        }
    }

    private fun loadZipEntry(preferred: String?): String {
        val zipFile = getEffectiveZipFile()
        val entries = ZipDocResolver.listDocEntries {
            if (zipFile != null) runCatching { FileInputStream(zipFile) }.getOrNull() else openSourceStream()
        }
        if (entries.isEmpty()) error("No Markdown or text files found inside this ZIP.")
        zipDocEntries = entries
        val chosen = if (preferred != null && preferred in entries) preferred else entries.first()
        activeZipEntry = chosen
        zipBaseDir = ZipDocResolver.parentDir(chosen)
        val bytes = ZipDocResolver.readEntryBytes(
            { if (zipFile != null) runCatching { FileInputStream(zipFile) }.getOrNull() else openSourceStream() },
            chosen,
            ZipDocResolver.MAX_TEXT_BYTES
        ) ?: error("Could not read \"$chosen\" from ZIP.")
        runOnUiThread { binding.tvTitle.text = chosen.substringAfterLast('/') }
        return bytes.toString(Charsets.UTF_8)
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun ensureAndLoadWebView() {
        val existing = webView
        if (existing != null) {
            existing.reload()
            return
        }

        val assetLoader = WebViewAssetLoader.Builder()
            .addPathHandler("/assets/", WebViewAssetLoader.AssetsPathHandler(this))
            .addPathHandler("/zip/") { relPath ->
                val decoded = runCatching { URLDecoder.decode(relPath, "UTF-8") }.getOrDefault(relPath)
                val f = cachedZipTempFile?.takeIf { it.exists() && it.canRead() }
                    ?: docFilePath?.let { File(it) }?.takeIf { it.canRead() }
                val entry = ZipDocResolver.readImageEntry(f, { openSourceStream() }, decoded)
                if (entry != null) {
                    WebResourceResponse(entry.mimeType, null, ByteArrayInputStream(entry.bytes))
                } else {
                    WebResourceResponse("text/plain", "UTF-8", 404, "Not Found", emptyMap(), ByteArrayInputStream(ByteArray(0)))
                }
            }
            .build()

        val wv = WebView(this).apply {
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
            setBackgroundColor(themeBgColor())
            settings.apply {
                javaScriptEnabled = true
                domStorageEnabled = false
                allowFileAccess = false
                allowContentAccess = false
                @Suppress("DEPRECATION")
                allowFileAccessFromFileURLs = false
                @Suppress("DEPRECATION")
                allowUniversalAccessFromFileURLs = false
                setSupportMultipleWindows(false)
                setSupportZoom(false)
                builtInZoomControls = false
                cacheMode = WebSettings.LOAD_NO_CACHE
            }
            addJavascriptInterface(NativeBridge(), "NativeBridge")
            webViewClient = object : WebViewClient() {
                override fun shouldInterceptRequest(
                    view: WebView,
                    request: WebResourceRequest
                ): WebResourceResponse? = assetLoader.shouldInterceptRequest(request.url)

                override fun shouldOverrideUrlLoading(
                    view: WebView,
                    request: WebResourceRequest
                ): Boolean {
                    val url = request.url.toString()
                    if (url.startsWith("https://appassets.androidplatform.net/")) return false
                    confirmExternalLink(url)
                    return true
                }

                override fun onRenderProcessGone(
                    view: WebView?,
                    detail: RenderProcessGoneDetail?
                ): Boolean {
                    // Low-RAM OS killed the WebView renderer: release cleanly instead of crashing app
                    if (view != null) {
                        runCatching {
                            binding.webViewHost.removeView(view)
                            view.destroy()
                        }
                    }
                    webView = null
                    showError("Reader view was paused by Android to save memory. Reopen this file to continue.")
                    return true
                }
            }
        }

        webView = wv
        binding.webViewHost.removeAllViews()
        binding.webViewHost.addView(wv)
        wv.loadUrl("https://appassets.androidplatform.net/assets/reader/index.html")
    }

    private fun openSourceStream() = if (!docFilePath.isNullOrBlank() && File(docFilePath!!).canRead()) {
        runCatching { FileInputStream(File(docFilePath!!)) }.getOrNull()
    } else {
        docUri?.let { runCatching { contentResolver.openInputStream(it) }.getOrNull() }
    }

    private fun readSourceBytes(maxBytes: Int): ByteArray? {
        val stream = openSourceStream() ?: return null
        return stream.use { s ->
            val out = java.io.ByteArrayOutputStream()
            val buf = ByteArray(8192)
            var total = 0
            while (true) {
                val n = s.read(buf)
                if (n <= 0) break
                total += n
                if (total > maxBytes) return@use null
                out.write(buf, 0, n)
            }
            out.toByteArray()
        }
    }

    private fun resolvedTheme(): String {
        val pref = store.getReaderTheme()
        if (pref != "system") return pref
        val night = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES
        return if (night) "dark" else "light"
    }

    private fun themeBgColor(): Int = when (resolvedTheme()) {
        "light" -> Color.WHITE
        "sepia" -> Color.parseColor("#F5EEDC")
        else -> Color.parseColor("#0D1117")
    }

    private fun pushPrefsToWeb() {
        val prefs = JSONObject()
            .put("theme", resolvedTheme())
            .put("fontSize", store.getReaderFontSize())
            .put("lineHeight", store.getReaderLineHeight().toDouble())
            .put("focus", focusMode)
            .put("txtMono", store.isTxtMono())
        webView?.setBackgroundColor(themeBgColor())
        evalJs("window.LumeRead?.applyPrefs($prefs);")
    }

    private fun showTocOrZipPicker() {
        val opts = ArrayList<GlassDialogs.Option>()
        if (zipDocEntries.size > 1) {
            opts.add(GlassDialogs.Option("Switch file in ZIP (${zipDocEntries.size})") {
                GlassDialogs.list(
                    this,
                    "Files in ZIP",
                    zipDocEntries.map { path ->
                        GlassDialogs.Option(path, isSelected = path == activeZipEntry) {
                            loadDocument(preferredZipEntry = path)
                        }
                    }
                )
            })
        }
        if (tocItems.isNotEmpty()) {
            for (h in tocItems) {
                val indent = "  ".repeat((h.depth - 1).coerceAtLeast(0))
                opts.add(GlassDialogs.Option("$indent${h.text}") {
                    evalJs("window.LumeRead?.scrollToAnchor(${JSONObject.quote(h.id)});")
                })
            }
        }
        if (opts.isEmpty()) {
            toast("No headings found in this document")
            return
        }
        GlassDialogs.list(this, "Contents", opts)
    }

    private fun showSettingsDialog() {
        val isTxt = docType == DocType.TXT ||
            activeZipEntry?.let { DocType.fromFileName(it) == DocType.TXT } == true
        val options = buildList {
            add(GlassDialogs.Option("Theme: Dark", store.getReaderTheme() == "dark") {
                store.setReaderTheme("dark"); pushPrefsToWeb()
            })
            add(GlassDialogs.Option("Theme: Light", store.getReaderTheme() == "light") {
                store.setReaderTheme("light"); pushPrefsToWeb()
            })
            add(GlassDialogs.Option("Theme: Sepia", store.getReaderTheme() == "sepia") {
                store.setReaderTheme("sepia"); pushPrefsToWeb()
            })
            add(GlassDialogs.Option("Font Size + (now ${store.getReaderFontSize()}px)") {
                store.setReaderFontSize(store.getReaderFontSize() + 1); pushPrefsToWeb()
            })
            add(GlassDialogs.Option("Font Size − (now ${store.getReaderFontSize()}px)") {
                store.setReaderFontSize(store.getReaderFontSize() - 1); pushPrefsToWeb()
            })
            add(GlassDialogs.Option("Line Spacing: Compact (1.5)", store.getReaderLineHeight() <= 1.55f) {
                store.setReaderLineHeight(1.5f); pushPrefsToWeb()
            })
            add(GlassDialogs.Option("Line Spacing: Comfort (1.7)", store.getReaderLineHeight() in 1.56f..1.8f) {
                store.setReaderLineHeight(1.7f); pushPrefsToWeb()
            })
            add(GlassDialogs.Option("Line Spacing: Spacious (1.9)", store.getReaderLineHeight() > 1.8f) {
                store.setReaderLineHeight(1.9f); pushPrefsToWeb()
            })
            if (isTxt) {
                val mono = store.isTxtMono()
                add(GlassDialogs.Option("Plain-Text Monospace", isSelected = mono) {
                    store.setTxtMono(!mono); pushPrefsToWeb()
                })
            }
            add(GlassDialogs.Option(if (focusMode) "Exit Focus Mode" else "Enter Focus Mode") {
                setFocusMode(!focusMode)
            })
            add(GlassDialogs.Option("Share File") {
                ShareHelper.shareDocument(
                    context = this@TextDocReaderActivity,
                    uriString = docUri?.toString(),
                    filePath = docFilePath,
                    title = binding.tvTitle.text?.toString().orEmpty().ifBlank { "Document" },
                    type = docType
                )
            })
        }
        GlassDialogs.list(this, "Reading Settings", options)
    }

    private fun toggleSearch(open: Boolean) {
        searchOpen = open
        binding.searchBar.visibility = if (open) View.VISIBLE else View.GONE
        if (open) {
            binding.etFind.requestFocus()
        } else {
            binding.etFind.text?.clear()
            binding.tvMatchCount.text = ""
            evalJs("window.LumeRead?.clearSearch();")
        }
    }

    private fun setFocusMode(enabled: Boolean) {
        focusMode = enabled
        binding.topBar.visibility = if (enabled) View.GONE else View.VISIBLE
        if (enabled && searchOpen) toggleSearch(false)
        pushPrefsToWeb()
    }

    private fun confirmExternalLink(rawUrl: String) {
        val safe = SafeUrlValidator.sanitizeExternalUrl(rawUrl)
        if (safe == null) {
            toast("Blocked unsafe link")
            return
        }
        val display = if (safe.length > 72) safe.take(69) + "…" else safe
        GlassDialogs.confirm(this, "Open External Link?", display, "Open") {
            runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(safe))) }
                .onFailure { toast("No app available to open this link") }
        }
    }

    private fun evalJs(script: String) {
        webView?.evaluateJavascript(script, null)
    }

    private fun resolveTitle(uri: Uri?): String? {
        if (uri == null) return null
        return runCatching {
            contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getString(0) else null
            }
        }.getOrNull() ?: uri.lastPathSegment
    }

    private fun showError(msg: String) {
        binding.progressLoading.visibility = View.GONE
        binding.errorBox.visibility = View.VISIBLE
        binding.tvError.text = msg
    }

    private fun toast(msg: String) {
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
    }

    inner class NativeBridge {
        @JavascriptInterface
        fun getDocMetaJson(): String {
            val effectiveMode = if (forcedPlainDueToSize || docType == DocType.TXT ||
                activeZipEntry?.let { DocType.fromFileName(it) == DocType.TXT } == true
            ) "txt" else "md"

            val prefs = JSONObject()
                .put("theme", resolvedTheme())
                .put("fontSize", store.getReaderFontSize())
                .put("lineHeight", store.getReaderLineHeight().toDouble())
                .put("focus", focusMode)
                .put("txtMono", store.isTxtMono())

            return JSONObject()
                .put("mode", effectiveMode)
                .put("zipBaseDir", zipBaseDir ?: JSONObject.NULL)
                .put("scrollY", lastScrollY)
                .put("scrollPct", lastScrollPct)
                .put("prefs", prefs)
                .toString()
        }

        @JavascriptInterface
        fun getDocContent(): String = docContent

        @JavascriptInterface
        fun onTocReady(json: String) {
            val list = runCatching {
                val arr = JSONArray(json)
                buildList {
                    for (i in 0 until arr.length()) {
                        val o = arr.optJSONObject(i) ?: continue
                        val id = o.optString("id")
                        val text = o.optString("text")
                        val depth = o.optInt("depth", 1)
                        if (id.isNotEmpty() && text.isNotEmpty()) add(TocItem(id, text, depth))
                    }
                }
            }.getOrDefault(emptyList())
            runOnUiThread { tocItems = list }
        }

        @JavascriptInterface
        fun onSearchCount(current: Int, total: Int) {
            runOnUiThread {
                binding.tvMatchCount.text = if (total > 0) "$current/$total" else ""
            }
        }

        @JavascriptInterface
        fun onScrollProgress(pct: Int, scrollY: Int) {
            lastScrollPct = pct.coerceIn(0, 100)
            lastScrollY = scrollY.coerceAtLeast(0)
            runOnUiThread { binding.tvScrollPill.text = "$lastScrollPct%" }
        }

        @JavascriptInterface
        fun copyText(text: String) {
            runOnUiThread {
                val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                cm.setPrimaryClip(ClipData.newPlainText("code", text))
                toast("Copied to clipboard")
            }
        }

        @JavascriptInterface
        fun openExternalUrl(url: String) {
            runOnUiThread { confirmExternalLink(url) }
        }

        @JavascriptInterface
        fun onSingleTap() {
            runOnUiThread { if (!searchOpen) setFocusMode(!focusMode) }
        }
    }

    override fun onPause() {
        super.onPause()
        if (shouldPersistProgress && docKey.isNotEmpty()) {
            store.saveScrollProgress(docKey, lastScrollPct, lastScrollY)
        }
    }

    override fun onDestroy() {
        searchDebounceJob?.cancel()
        webView?.let { wv ->
            wv.removeJavascriptInterface("NativeBridge")
            binding.webViewHost.removeView(wv)
            wv.stopLoading()
            wv.loadUrl("about:blank")
            wv.clearHistory()
            wv.removeAllViews()
            wv.destroy()
        }
        webView = null
        cachedZipTempFile?.let { runCatching { it.delete() } }
        cachedZipTempFile = null
        super.onDestroy()
    }

    companion object {
        const val EXTRA_URI = "extra_uri"
        const val EXTRA_KEY = "extra_key"
        const val EXTRA_PATH = "extra_path"
        const val EXTRA_TITLE = "extra_title"
        const val EXTRA_TYPE = "extra_type"
        private const val LARGE_MD_PLAIN_THRESHOLD = 1_500_000
        private const val MAX_ZIP_TEMP_BYTES = 32L * 1024 * 1024
    }
}
