package com.lumeread.app.data

import android.content.Context
import android.content.SharedPreferences
import com.lumeread.app.model.DocItem
import com.lumeread.app.model.DocProgress
import com.lumeread.app.model.DocSource
import com.lumeread.app.model.DocType
import com.lumeread.app.model.SortOrder
import org.json.JSONArray
import org.json.JSONObject

/**
 * Ultra-lightweight SharedPreferences + org.json store for:
 * - custom categories & document assignments
 * - pinned documents & custom display titles
 * - imported SAF document entries
 * - reading progress (PDF page + MD/TXT/ZIP scroll offset)
 * - incremental scan cache (avoids heavy full rescans on every cold start)
 * - reader preferences (theme, font size, line height, plain-text monospace)
 */
class DocStore(context: Context) {

    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    // In-memory caches avoid re-parsing JSON on every scroll/filter/render cycle
    private var assignmentsCache: MutableMap<String, String>? = null
    private var progressCache: MutableMap<String, DocProgress>? = null
    private var pinnedCache: MutableSet<String>? = null
    private var customTitlesCache: MutableMap<String, String>? = null

    // --- Categories ---

    fun getCategories(): List<String> {
        val raw = prefs.getString(KEY_CATEGORIES, null)
        if (raw.isNullOrBlank()) {
            val defaults = DEFAULT_CATEGORIES
            saveCategories(defaults)
            return defaults
        }
        return runCatching {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    val value = arr.optString(i).trim()
                    if (value.isNotEmpty()) add(value)
                }
            }
        }.getOrElse { DEFAULT_CATEGORIES }
    }

    fun addCategory(name: String): Boolean {
        val clean = name.trim()
        if (clean.isEmpty() || clean.length > 32) return false
        if (clean.equals(LibraryFilterEngine.CATEGORY_ALL, ignoreCase = true) ||
            clean.equals(LibraryFilterEngine.CATEGORY_OTHER, ignoreCase = true) ||
            clean.equals("Uncategorized", ignoreCase = true)
        ) return false
        val current = getCategories().toMutableList()
        if (current.any { it.equals(clean, ignoreCase = true) }) return false
        current.add(clean)
        saveCategories(current)
        return true
    }

    fun renameCategory(oldName: String, newName: String): Boolean {
        val clean = newName.trim()
        if (clean.isEmpty() || clean.length > 32) return false
        if (clean.equals(LibraryFilterEngine.CATEGORY_ALL, ignoreCase = true) ||
            clean.equals(LibraryFilterEngine.CATEGORY_OTHER, ignoreCase = true)
        ) return false
        val current = getCategories().toMutableList()
        val idx = current.indexOfFirst { it.equals(oldName, ignoreCase = true) }
        if (idx < 0) return false
        if (current.any { it.equals(clean, ignoreCase = true) && !it.equals(oldName, ignoreCase = true) }) {
            return false
        }
        val actualOld = current[idx]
        current[idx] = clean
        saveCategories(current)

        val assignments = getAssignments().toMutableMap()
        var changed = false
        for ((k, v) in assignments.entries.toList()) {
            if (v.equals(actualOld, ignoreCase = true)) {
                assignments[k] = clean
                changed = true
            }
        }
        if (changed) saveAssignments(assignments)
        return true
    }

    fun deleteCategory(name: String) {
        val current = getCategories().filterNot { it.equals(name, ignoreCase = true) }
        saveCategories(current)
        val assignments = getAssignments().toMutableMap()
        val before = assignments.size
        assignments.entries.removeAll { it.value.equals(name, ignoreCase = true) }
        if (assignments.size != before) saveAssignments(assignments)
    }

    private fun saveCategories(categories: List<String>) {
        val arr = JSONArray()
        categories.forEach { arr.put(it) }
        prefs.edit().putString(KEY_CATEGORIES, arr.toString()).apply()
    }

    // --- Category Assignments ---

    fun getAssignments(): Map<String, String> {
        val cached = assignmentsCache ?: readStringMap(KEY_ASSIGNMENTS).toMutableMap().also {
            assignmentsCache = it
        }
        return cached.toMap()
    }

    fun setCategory(docKey: String, category: String?) {
        val map = assignmentsCache ?: readStringMap(KEY_ASSIGNMENTS).toMutableMap().also {
            assignmentsCache = it
        }
        if (category.isNullOrBlank()) map.remove(docKey) else map[docKey] = category.trim()
        saveAssignments(map)
    }

    fun setCategoryBatch(docKeys: Collection<String>, category: String?) {
        if (docKeys.isEmpty()) return
        val map = assignmentsCache ?: readStringMap(KEY_ASSIGNMENTS).toMutableMap().also {
            assignmentsCache = it
        }
        val clean = category?.trim()
        for (key in docKeys) {
            if (clean.isNullOrBlank()) map.remove(key) else map[key] = clean
        }
        saveAssignments(map)
    }

    private fun saveAssignments(map: Map<String, String>) {
        assignmentsCache = map.toMutableMap()
        writeStringMap(KEY_ASSIGNMENTS, map)
    }

    // --- Pin & Rename ---

    fun getPinnedKeys(): Set<String> {
        pinnedCache?.let { return it.toSet() }
        val raw = prefs.getString(KEY_PINNED, null)
        val parsed = if (raw.isNullOrBlank()) {
            mutableSetOf()
        } else {
            runCatching {
                val arr = JSONArray(raw)
                val set = mutableSetOf<String>()
                for (i in 0 until arr.length()) {
                    val v = arr.optString(i).trim()
                    if (v.isNotEmpty()) set.add(v)
                }
                set
            }.getOrDefault(mutableSetOf())
        }
        pinnedCache = parsed
        return parsed.toSet()
    }

    fun togglePinned(docKey: String): Boolean {
        if (pinnedCache == null) getPinnedKeys()
        val set = pinnedCache ?: mutableSetOf<String>().also { pinnedCache = it }
        val nowPinned = if (set.contains(docKey)) {
            set.remove(docKey)
            false
        } else {
            set.add(docKey)
            true
        }
        val arr = JSONArray()
        set.forEach { arr.put(it) }
        prefs.edit().putString(KEY_PINNED, arr.toString()).apply()
        return nowPinned
    }

    fun getCustomTitles(): Map<String, String> {
        val cached = customTitlesCache ?: readStringMap(KEY_CUSTOM_TITLES).toMutableMap().also {
            customTitlesCache = it
        }
        return cached.toMap()
    }

    fun setCustomTitle(docKey: String, title: String?) {
        val map = customTitlesCache ?: readStringMap(KEY_CUSTOM_TITLES).toMutableMap().also {
            customTitlesCache = it
        }
        val clean = title?.trim()
        if (clean.isNullOrEmpty()) map.remove(docKey) else map[docKey] = clean
        writeStringMap(KEY_CUSTOM_TITLES, map)
    }

    // --- Reading Progress ---

    fun getAllProgress(): Map<String, DocProgress> {
        progressCache?.let { return it.toMap() }
        val raw = prefs.getString(KEY_PROGRESS, null)
        val parsed = if (raw.isNullOrBlank()) {
            mutableMapOf()
        } else {
            runCatching {
                val obj = JSONObject(raw)
                val map = mutableMapOf<String, DocProgress>()
                val keys = obj.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    val entry = obj.optJSONObject(k) ?: continue
                    map[k] = DocProgress(
                        currentPage = entry.optInt("cp", 0).coerceAtLeast(0),
                        totalPages = entry.optInt("tp", 0).coerceAtLeast(0),
                        scrollPct = entry.optInt("sp", 0).coerceIn(0, 100),
                        scrollY = entry.optInt("sy", 0).coerceAtLeast(0),
                        lastOpenedMillis = entry.optLong("lo", 0L)
                    )
                }
                map
            }.getOrDefault(mutableMapOf())
        }
        progressCache = parsed
        return parsed.toMap()
    }

    fun getProgress(docKey: String): DocProgress {
        if (progressCache == null) getAllProgress()
        return progressCache?.get(docKey) ?: DocProgress()
    }

    fun savePdfProgress(docKey: String, currentPage: Int, totalPages: Int) {
        val existing = getProgress(docKey)
        saveProgress(
            docKey,
            existing.copy(
                currentPage = currentPage.coerceAtLeast(0),
                totalPages = totalPages.coerceAtLeast(0),
                lastOpenedMillis = System.currentTimeMillis()
            )
        )
    }

    fun saveScrollProgress(docKey: String, scrollPct: Int, scrollY: Int) {
        val existing = getProgress(docKey)
        saveProgress(
            docKey,
            existing.copy(
                scrollPct = scrollPct.coerceIn(0, 100),
                scrollY = scrollY.coerceAtLeast(0),
                lastOpenedMillis = System.currentTimeMillis()
            )
        )
    }

    private fun saveProgress(docKey: String, progress: DocProgress) {
        if (progressCache == null) getAllProgress()
        val map = progressCache ?: mutableMapOf<String, DocProgress>().also { progressCache = it }
        map[docKey] = progress
        flushProgress(map)
    }

    private fun flushProgress(map: Map<String, DocProgress>) {
        val obj = JSONObject()
        for ((k, p) in map) {
            obj.put(
                k,
                JSONObject()
                    .put("cp", p.currentPage)
                    .put("tp", p.totalPages)
                    .put("sp", p.scrollPct)
                    .put("sy", p.scrollY)
                    .put("lo", p.lastOpenedMillis)
            )
        }
        prefs.edit().putString(KEY_PROGRESS, obj.toString()).apply()
    }

    fun removeDocMetadata(docKey: String) {
        val assignments = getAssignments().toMutableMap()
        if (assignments.remove(docKey) != null) saveAssignments(assignments)

        val titles = getCustomTitles().toMutableMap()
        if (titles.remove(docKey) != null) {
            customTitlesCache = titles
            writeStringMap(KEY_CUSTOM_TITLES, titles)
        }

        val pinned = getPinnedKeys().toMutableSet()
        if (pinned.remove(docKey)) {
            pinnedCache = pinned
            val arr = JSONArray()
            pinned.forEach { arr.put(it) }
            prefs.edit().putString(KEY_PINNED, arr.toString()).apply()
        }

        val progress = getAllProgress().toMutableMap()
        if (progress.remove(docKey) != null) {
            progressCache = progress
            flushProgress(progress)
        }

        removeImported(docKey)
    }

    // --- Imported SAF Documents ---

    fun getImportedDocs(): List<DocItem> = readDocList(KEY_IMPORTED)

    fun addImportedDoc(item: DocItem) {
        val current = getImportedDocs().filterNot { it.key == item.key }.toMutableList()
        current.add(0, item.copy(source = DocSource.IMPORTED))
        writeDocList(KEY_IMPORTED, current)
    }

    fun removeImported(docKey: String) {
        val current = getImportedDocs()
        val updated = current.filterNot { it.key == docKey }
        if (updated.size != current.size) writeDocList(KEY_IMPORTED, updated)
    }

    // --- Cached Auto-Scanned Index (Incremental Refresh) ---

    fun getCachedScannedDocs(): List<DocItem> = readDocList(KEY_SCAN_CACHE)

    fun saveCachedScannedDocs(items: List<DocItem>) {
        writeDocList(KEY_SCAN_CACHE, items)
        prefs.edit().putLong(KEY_LAST_SCAN_MS, System.currentTimeMillis()).apply()
    }

    fun getLastScanMillis(): Long = prefs.getLong(KEY_LAST_SCAN_MS, 0L)

    // --- UI & Reader Preferences ---

    fun getSortOrder(): SortOrder = SortOrder.fromName(prefs.getString(KEY_SORT, SortOrder.DATE_DESC.name))
    fun setSortOrder(order: SortOrder) = prefs.edit().putString(KEY_SORT, order.name).apply()

    fun getSelectedCategory(): String =
        prefs.getString(KEY_SELECTED_CAT, LibraryFilterEngine.CATEGORY_ALL)
            ?: LibraryFilterEngine.CATEGORY_ALL

    fun setSelectedCategory(category: String) = prefs.edit().putString(KEY_SELECTED_CAT, category).apply()

    fun getReaderTheme(): String = prefs.getString(KEY_READER_THEME, "system") ?: "system"
    fun setReaderTheme(theme: String) = prefs.edit().putString(KEY_READER_THEME, theme).apply()

    fun getReaderFontSize(): Int = prefs.getInt(KEY_READER_FONT_SIZE, 16).coerceIn(13, 24)
    fun setReaderFontSize(size: Int) = prefs.edit().putInt(KEY_READER_FONT_SIZE, size.coerceIn(13, 24)).apply()

    fun getReaderLineHeight(): Float = prefs.getFloat(KEY_READER_LINE_HEIGHT, 1.7f).coerceIn(1.3f, 2.1f)
    fun setReaderLineHeight(lh: Float) = prefs.edit().putFloat(KEY_READER_LINE_HEIGHT, lh.coerceIn(1.3f, 2.1f)).apply()

    fun isTxtMono(): Boolean = prefs.getBoolean(KEY_TXT_MONO, false)
    fun setTxtMono(mono: Boolean) = prefs.edit().putBoolean(KEY_TXT_MONO, mono).apply()

    fun isPdfNightMode(): Boolean = prefs.getBoolean(KEY_PDF_NIGHT, false)
    fun setPdfNightMode(enabled: Boolean) = prefs.edit().putBoolean(KEY_PDF_NIGHT, enabled).apply()

    fun isPdfCropEnabled(): Boolean = prefs.getBoolean(KEY_PDF_CROP, false)
    fun setPdfCropEnabled(enabled: Boolean) = prefs.edit().putBoolean(KEY_PDF_CROP, enabled).apply()

    fun isPdfHighlightLinks(): Boolean = prefs.getBoolean(KEY_PDF_HIGHLIGHT_LINKS, false)
    fun setPdfHighlightLinks(enabled: Boolean) = prefs.edit().putBoolean(KEY_PDF_HIGHLIGHT_LINKS, enabled).apply()

    fun isKeepScreenOn(): Boolean = prefs.getBoolean(KEY_KEEP_SCREEN_ON, false)
    fun setKeepScreenOn(enabled: Boolean) = prefs.edit().putBoolean(KEY_KEEP_SCREEN_ON, enabled).apply()

    // --- In-App Update Cache ---

    fun getCachedUpdateJson(): String? = prefs.getString(KEY_UPDATE_JSON, null)
    fun setCachedUpdateJson(json: String?) {
        if (json.isNullOrBlank()) prefs.edit().remove(KEY_UPDATE_JSON).apply()
        else prefs.edit().putString(KEY_UPDATE_JSON, json).apply()
    }

    fun getLastUpdateCheckMs(): Long = prefs.getLong(KEY_LAST_UPDATE_CHECK_MS, 0L)
    fun setLastUpdateCheckMs(ms: Long) = prefs.edit().putLong(KEY_LAST_UPDATE_CHECK_MS, ms).apply()

    // --- JSON helpers ---

    private fun readStringMap(key: String): Map<String, String> {
        val raw = prefs.getString(key, null) ?: return emptyMap()
        return runCatching {
            val obj = JSONObject(raw)
            buildMap {
                val keys = obj.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    val v = obj.optString(k)
                    if (v.isNotEmpty()) put(k, v)
                }
            }
        }.getOrDefault(emptyMap())
    }

    private fun writeStringMap(key: String, map: Map<String, String>) {
        val obj = JSONObject()
        for ((k, v) in map) obj.put(k, v)
        prefs.edit().putString(key, obj.toString()).apply()
    }

    private fun readDocList(key: String): List<DocItem> {
        val raw = prefs.getString(key, null) ?: return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val docKey = o.optString("k")
                    val name = o.optString("n")
                    val uri = o.optString("u")
                    val typeName = o.optString("t")
                    val type = DocType.entries.firstOrNull { it.name == typeName }
                        ?: DocType.fromFileName(name)
                        ?: continue
                    if (docKey.isEmpty() || uri.isEmpty()) continue
                    add(
                        DocItem(
                            key = docKey,
                            uriString = uri,
                            filePath = o.optString("p").takeIf { it.isNotEmpty() },
                            name = name,
                            sizeBytes = o.optLong("s", 0L),
                            dateModifiedMillis = o.optLong("m", 0L),
                            type = type,
                            source = if (o.optString("src") == DocSource.IMPORTED.name) {
                                DocSource.IMPORTED
                            } else {
                                DocSource.AUTO_SCANNED
                            }
                        )
                    )
                }
            }
        }.getOrDefault(emptyList())
    }

    private fun writeDocList(key: String, items: List<DocItem>) {
        val arr = JSONArray()
        for (item in items) {
            arr.put(
                JSONObject()
                    .put("k", item.key)
                    .put("u", item.uriString)
                    .put("p", item.filePath ?: "")
                    .put("n", item.name)
                    .put("s", item.sizeBytes)
                    .put("m", item.dateModifiedMillis)
                    .put("t", item.type.name)
                    .put("src", item.source.name)
            )
        }
        prefs.edit().putString(key, arr.toString()).apply()
    }

    companion object {
        private const val PREFS_NAME = "lumeread_store"
        private const val KEY_CATEGORIES = "categories"
        private const val KEY_ASSIGNMENTS = "assignments"
        private const val KEY_PINNED = "pinned"
        private const val KEY_CUSTOM_TITLES = "custom_titles"
        private const val KEY_PROGRESS = "progress"
        private const val KEY_IMPORTED = "imported_docs"
        private const val KEY_SCAN_CACHE = "scan_cache"
        private const val KEY_LAST_SCAN_MS = "last_scan_ms"
        private const val KEY_SORT = "sort_order"
        private const val KEY_SELECTED_CAT = "selected_category"
        private const val KEY_READER_THEME = "reader_theme"
        private const val KEY_READER_FONT_SIZE = "reader_font_size"
        private const val KEY_READER_LINE_HEIGHT = "reader_line_height"
        private const val KEY_TXT_MONO = "txt_mono"
        private const val KEY_PDF_NIGHT = "pdf_night"
        private const val KEY_PDF_CROP = "pdf_crop"
        private const val KEY_PDF_HIGHLIGHT_LINKS = "pdf_highlight_links"
        private const val KEY_KEEP_SCREEN_ON = "keep_screen_on"
        private const val KEY_UPDATE_JSON = "update_cached_json"
        private const val KEY_LAST_UPDATE_CHECK_MS = "update_last_check_ms"

        private val DEFAULT_CATEGORIES = listOf("Study", "Work", "Notes", "Books")
    }
}
