package com.lumeread.app

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.Settings
import android.text.Editable
import android.text.TextWatcher
import android.view.View
import android.view.animation.LinearInterpolator
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updatePadding
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import com.lumeread.app.data.DocScanner
import com.lumeread.app.data.DocStore
import com.lumeread.app.data.LibraryFilterEngine
import com.lumeread.app.data.ShareHelper
import java.io.File
import com.lumeread.app.databinding.ActivityMainBinding
import com.lumeread.app.model.CategoryChip
import com.lumeread.app.model.DocItem
import com.lumeread.app.model.DocType
import com.lumeread.app.model.LibraryActionPolicy
import com.lumeread.app.model.SortOrder
import com.lumeread.app.model.TypeFilterChip
import com.lumeread.app.ui.CategoryChipAdapter
import com.lumeread.app.ui.DocListAdapter
import com.lumeread.app.ui.GlassDialogs
import com.lumeread.app.ui.TypeChipAdapter
import com.lumeread.app.ui.UpdateDialog
import com.lumeread.app.update.GitHubUpdater
import com.lumeread.app.update.RemoteVersionInfo
import com.lumeread.app.update.UpdateCheckResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private lateinit var store: DocStore
    private lateinit var updater: GitHubUpdater

    private var availableUpdate: RemoteVersionInfo? = null
    private var promptedUpdateCode: Int = -1
    private var updateCheckJob: Job? = null

    private lateinit var typeAdapter: TypeChipAdapter
    private lateinit var categoryAdapter: CategoryChipAdapter
    private lateinit var docAdapter: DocListAdapter

    private var allDocs: List<DocItem> = emptyList()
    private var selectedType: DocType? = null
    private var selectedCategory: String = LibraryFilterEngine.CATEGORY_ALL
    private var searchQuery: String = ""
    private var sortOrder: SortOrder = SortOrder.DATE_DESC

    private var selectionMode = false
    private val selectedKeys = mutableSetOf<String>()
    private var scanJob: Job? = null
    private var searchDebounceJob: Job? = null
    private var pendingImportCategory: String? = null
    private var hadStorageAccess: Boolean = false
    private lateinit var backCallback: OnBackPressedCallback

    private val openDocPicker = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        val assignCategory = pendingImportCategory
        pendingImportCategory = null
        if (uri == null) return@registerForActivityResult
        lifecycleScope.launch {
            val item = withContext(Dispatchers.IO) { DocScanner.fromPickedUri(this@MainActivity, uri) }
            if (item == null) {
                toast("Unsupported file type. Pick PDF, MD, TXT, or ZIP.")
                return@launch
            }
            store.addImportedDoc(item)
            if (!assignCategory.isNullOrBlank()) {
                store.setCategory(item.key, assignCategory)
                toast("Added to $assignCategory")
            }
            mergeAndRender(scanned = store.getCachedScannedDocs())
            openDocument(item)
        }
    }

    private val legacyPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) {
        if (!handlePermissionStateChange()) {
            updatePermissionBanner()
            refreshLibrary(forceFullScan = true, userTriggered = false)
        }
    }

    private val manageFilesLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) {
        handlePermissionStateChange()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        store = DocStore(this)
        updater = GitHubUpdater(this, store)
        pendingImportCategory = savedInstanceState?.getString(STATE_PENDING_IMPORT_CAT)
        promptedUpdateCode = savedInstanceState?.getInt(STATE_PROMPTED_UPDATE_CODE, -1) ?: -1
        val nowHasAccess = hasStorageAccess()
        hadStorageAccess = savedInstanceState?.getBoolean(STATE_HAD_STORAGE_ACCESS, nowHasAccess) ?: nowHasAccess
        selectedCategory = store.getSelectedCategory()
        sortOrder = store.getSortOrder()

        applyInsets()
        setupBackNavigation()
        setupAdapters()
        setupControls()

        // Show cached update pill immediately if a newer version was already discovered
        updater.getCachedUpdate()?.let { applyAvailableUpdate(it, autoPopup = false) }

        // Instant cached render so cold start feels zero-latency
        mergeAndRender(scanned = store.getCachedScannedDocs())
        updatePermissionBanner()

        // Background refresh when cache is empty, stale (> 15 min), or permission isn't full yet
        val stale = (System.currentTimeMillis() - store.getLastScanMillis()) > SCAN_STALE_MS
        if (!nowHasAccess || allDocs.isEmpty() || stale) {
            refreshLibrary(forceFullScan = false, userTriggered = false)
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString(STATE_PENDING_IMPORT_CAT, pendingImportCategory)
        outState.putInt(STATE_PROMPTED_UPDATE_CODE, promptedUpdateCode)
        outState.putBoolean(STATE_HAD_STORAGE_ACCESS, hadStorageAccess)
    }

    override fun onResume() {
        super.onResume()
        val triggeredAutoScan = handlePermissionStateChange()
        if (!triggeredAutoScan) {
            pruneMissingLocalDocs()
        }
        checkForAppUpdate(force = false)
    }

    /**
     * Detects OFF -> ON storage permission transition (including Android 11+ Settings return)
     * and immediately runs a single full scan so files appear without restarting or refreshing.
     */
    private fun handlePermissionStateChange(): Boolean {
        val nowGranted = hasStorageAccess()
        val justGranted = !hadStorageAccess && nowGranted
        hadStorageAccess = nowGranted
        updatePermissionBanner()
        if (justGranted) {
            refreshLibrary(forceFullScan = true, userTriggered = false, showFoundToast = true)
            return true
        }
        return false
    }

    private fun setupBackNavigation() {
        backCallback = object : OnBackPressedCallback(false) {
            override fun handleOnBackPressed() {
                when {
                    selectionMode -> finishSelection()
                    searchQuery.isNotEmpty() -> binding.etSearch.text?.clear()
                }
            }
        }
        onBackPressedDispatcher.addCallback(this, backCallback)
    }

    private fun pruneMissingLocalDocs() {
        val cached = store.getCachedScannedDocs()
        if (cached.isEmpty()) {
            if (allDocs.isNotEmpty()) renderLibrary()
            return
        }
        lifecycleScope.launch {
            val pruned = withContext(Dispatchers.IO) {
                cached.filter { doc ->
                    val path = doc.filePath
                    path.isNullOrBlank() || File(path).exists()
                }
            }
            if (pruned.size != cached.size) {
                store.saveCachedScannedDocs(pruned)
                mergeAndRender(pruned)
            } else if (allDocs.isNotEmpty()) {
                renderLibrary()
            }
        }
    }

    private fun applyInsets() {
        ViewCompat.setOnApplyWindowInsetsListener(binding.rootContainer) { view, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            view.updatePadding(
                left = bars.left,
                top = bars.top,
                right = bars.right,
                bottom = bars.bottom
            )
            insets
        }
    }

    private fun setupAdapters() {
        typeAdapter = TypeChipAdapter { type ->
            selectedType = if (selectedType == type) null else type
            renderLibrary()
        }
        binding.rvTypeChips.layoutManager =
            LinearLayoutManager(this, LinearLayoutManager.HORIZONTAL, false)
        binding.rvTypeChips.adapter = typeAdapter

        categoryAdapter = CategoryChipAdapter(
            onSelect = { name ->
                selectedCategory = name
                store.setSelectedCategory(name)
                renderLibrary()
            },
            onLongClick = { name ->
                if (name != LibraryFilterEngine.CATEGORY_ALL && name != LibraryFilterEngine.CATEGORY_OTHER) {
                    showCategoryOptions(name)
                }
            },
            onAddNew = { showAddCategoryDialog() }
        )
        binding.rvCategories.layoutManager =
            LinearLayoutManager(this, LinearLayoutManager.HORIZONTAL, false)
        binding.rvCategories.adapter = categoryAdapter

        docAdapter = DocListAdapter(
            onOpenDoc = { openDocument(it) },
            onMoreClick = { showDocOptions(it) },
            onEnterSelection = { item ->
                selectionMode = true
                selectedKeys.clear()
                selectedKeys.add(item.key)
                updateSelectionUI()
            },
            onToggleSelect = { item ->
                if (selectedKeys.contains(item.key)) selectedKeys.remove(item.key) else selectedKeys.add(item.key)
                if (selectedKeys.isEmpty()) selectionMode = false
                updateSelectionUI()
            }
        )
        binding.rvDocs.layoutManager = LinearLayoutManager(this)
        binding.rvDocs.adapter = docAdapter
    }

    private fun setupControls() {
        binding.btnRefresh.setOnClickListener {
            refreshLibrary(forceFullScan = true, userTriggered = true)
        }
        binding.btnSort.setOnClickListener { showSortDialog() }
        binding.tvUpdatePill.setOnClickListener {
            availableUpdate?.let { UpdateDialog.show(this, lifecycleScope, updater, it) }
        }
        binding.fabAdd.setOnClickListener { handlePrimaryAddClick() }
        binding.btnEmptyAction.setOnClickListener { handlePrimaryAddClick() }
        binding.btnGrantPermission.setOnClickListener { requestStorageAccess() }

        binding.etSearch.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                searchQuery = s?.toString().orEmpty()
                binding.btnClearSearch.visibility = if (searchQuery.isEmpty()) View.GONE else View.VISIBLE
                searchDebounceJob?.cancel()
                if (searchQuery.isEmpty()) {
                    renderLibrary()
                } else {
                    searchDebounceJob = lifecycleScope.launch {
                        delay(120L)
                        renderLibrary()
                    }
                }
            }
            override fun afterTextChanged(s: Editable?) = Unit
        })
        binding.btnClearSearch.setOnClickListener {
            binding.etSearch.text?.clear()
        }

        binding.btnSelCategory.setOnClickListener {
            showAssignCategoryDialog(selectedKeys.toList())
        }
        binding.btnSelDelete.setOnClickListener {
            confirmBatchDelete()
        }
        binding.btnSelClose.setOnClickListener {
            finishSelection()
        }
    }

    private fun refreshLibrary(
        forceFullScan: Boolean,
        userTriggered: Boolean,
        showFoundToast: Boolean = false
    ) {
        if (scanJob?.isActive == true && !forceFullScan) return
        scanJob?.cancel()
        startRefreshSpin()

        scanJob = lifecycleScope.launch {
            val scanned = withContext(Dispatchers.IO) { DocScanner.scanDevice(this@MainActivity) }
            store.saveCachedScannedDocs(scanned)
            mergeAndRender(scanned)
            stopRefreshSpin()
            when {
                userTriggered -> toast("Library refreshed (${allDocs.size} files)")
                showFoundToast -> toast("Found ${allDocs.size} file${if (allDocs.size == 1) "" else "s"}")
            }
        }
    }

    private fun mergeAndRender(scanned: List<DocItem>) {
        val customTitles = store.getCustomTitles()
        val pinned = store.getPinnedKeys()
        val map = LinkedHashMap<String, DocItem>()
        for (doc in store.getImportedDocs()) map[doc.key] = doc
        for (doc in scanned) map.putIfAbsent(doc.key, doc)

        allDocs = map.values.map { doc ->
            doc.copy(
                customTitle = customTitles[doc.key],
                isPinned = pinned.contains(doc.key)
            )
        }
        renderLibrary()
    }

    private fun renderLibrary() {
        val assignments = store.getAssignments()
        val progress = store.getAllProgress()
        val categories = store.getCategories()

        val validCategories = buildSet {
            add(LibraryFilterEngine.CATEGORY_ALL)
            add(LibraryFilterEngine.CATEGORY_OTHER)
            addAll(categories)
        }
        if (selectedCategory !in validCategories) {
            selectedCategory = LibraryFilterEngine.CATEGORY_ALL
            store.setSelectedCategory(selectedCategory)
        }

        val typeCounts = LibraryFilterEngine.countByType(allDocs)
        val typeChips = buildList {
            add(TypeFilterChip(null, "All", allDocs.size, selectedType == null))
            DocType.entries.forEach { t ->
                add(TypeFilterChip(t, t.label, typeCounts[t] ?: 0, selectedType == t))
            }
        }
        typeAdapter.submitList(typeChips)

        val catCounts = LibraryFilterEngine.countByCategory(allDocs, assignments, categories, selectedType)
        val catChips = buildList<CategoryChip> {
            add(
                CategoryChip.Filter(
                    LibraryFilterEngine.CATEGORY_ALL,
                    selectedCategory == LibraryFilterEngine.CATEGORY_ALL,
                    catCounts[LibraryFilterEngine.CATEGORY_ALL] ?: 0
                )
            )
            categories.forEach { cat ->
                add(CategoryChip.Filter(cat, selectedCategory == cat, catCounts[cat] ?: 0))
            }
            val otherCount = catCounts[LibraryFilterEngine.CATEGORY_OTHER] ?: 0
            if (otherCount > 0 || selectedCategory == LibraryFilterEngine.CATEGORY_OTHER) {
                add(
                    CategoryChip.Filter(
                        LibraryFilterEngine.CATEGORY_OTHER,
                        selectedCategory == LibraryFilterEngine.CATEGORY_OTHER,
                        otherCount
                    )
                )
            }
            add(CategoryChip.AddNew)
        }
        categoryAdapter.submitList(catChips)

        val rows = LibraryFilterEngine.buildRows(
            items = allDocs,
            assignments = assignments,
            progressMap = progress,
            selectedType = selectedType,
            selectedCategory = selectedCategory,
            query = searchQuery,
            sortOrder = sortOrder
        )
        docAdapter.submitList(rows)

        val hasItems = rows.isNotEmpty()
        updateEmptyState(isEmpty = !hasItems)
        updateFloatingControls()
        binding.tvSubtitle.text = "${allDocs.size} files • ${sortOrder.label}"
    }

    private fun updateEmptyState(isEmpty: Boolean) {
        if (!isEmpty) {
            binding.emptyState.visibility = View.GONE
            return
        }
        val spec = LibraryActionPolicy.resolveEmptyState(selectedCategory, selectedType, searchQuery)
        binding.emptyState.visibility = View.VISIBLE
        binding.tvEmptyTitle.text = spec.title
        binding.tvEmptySub.text = spec.subtitle
        if (spec.actionLabel != null) {
            binding.btnEmptyAction.visibility = View.VISIBLE
            binding.btnEmptyAction.text = spec.actionLabel
        } else {
            binding.btnEmptyAction.visibility = View.GONE
        }
    }

    private fun updateFloatingControls() {
        if (::backCallback.isInitialized) {
            backCallback.isEnabled = selectionMode || searchQuery.isNotEmpty()
        }
        if (selectionMode) {
            binding.fabAdd.visibility = View.GONE
        } else {
            binding.fabAdd.visibility = View.VISIBLE
            binding.tvFabLabel.text = LibraryActionPolicy.resolveAddLabel(selectedCategory, selectedType)
        }
    }

    private fun handlePrimaryAddClick() {
        if (LibraryActionPolicy.isSpecificCategory(selectedCategory)) {
            if (allDocs.isEmpty()) {
                launchFilePicker(assignToCategory = selectedCategory)
            } else {
                openCategoryMultiPick(selectedCategory)
            }
        } else {
            launchFilePicker(assignToCategory = null)
        }
    }

    private fun launchFilePicker(assignToCategory: String?) {
        pendingImportCategory = assignToCategory
        openDocPicker.launch(LibraryActionPolicy.resolvePickerMimeTypes(selectedType))
    }

    private fun openCategoryMultiPick(categoryName: String) {
        val assignments = store.getAssignments()
        val preselected = assignments.filter { it.value.equals(categoryName, true) }.keys
        GlassDialogs.multiPick(
            context = this,
            title = "Add to $categoryName",
            docs = allDocs,
            preselectedKeys = preselected,
            doneText = "Save",
            secondaryActionText = "Import",
            onSecondaryAction = { launchFilePicker(assignToCategory = categoryName) }
        ) { picked ->
            val removed = preselected - picked
            store.setCategoryBatch(removed, null)
            store.setCategoryBatch(picked, categoryName)
            renderLibrary()
        }
    }

    private fun updateSelectionUI() {
        binding.selectionBar.visibility = if (selectionMode) View.VISIBLE else View.GONE
        binding.tvSelectionCount.text = "${selectedKeys.size} selected"
        docAdapter.updateSelection(selectionMode, selectedKeys.toSet())
        updateFloatingControls()
    }

    private fun showSortDialog() {
        val sortOptions = SortOrder.entries.map { order ->
            GlassDialogs.Option(
                label = order.label,
                isSelected = order == sortOrder
            ) {
                sortOrder = order
                store.setSortOrder(order)
                renderLibrary()
            }
        }
        val updateOptionLabel = availableUpdate?.let {
            "Update available (v${it.versionName})"
        } ?: "Check for updates (v${BuildConfig.VERSION_NAME})"
        val options = sortOptions + GlassDialogs.Option(
            label = updateOptionLabel,
            isSelected = availableUpdate != null
        ) {
            val existing = availableUpdate
            if (existing != null) {
                UpdateDialog.show(this, lifecycleScope, updater, existing)
            } else {
                checkForAppUpdate(force = true)
            }
        }
        GlassDialogs.list(
            context = this,
            title = "Sort & App",
            options = options
        )
    }

    private fun checkForAppUpdate(force: Boolean) {
        if (updateCheckJob?.isActive == true && !force) return
        updateCheckJob?.cancel()
        if (force) toast("Checking for updates…")
        updateCheckJob = lifecycleScope.launch {
            when (val res = updater.checkForUpdate(force = force)) {
                is UpdateCheckResult.Available -> {
                    applyAvailableUpdate(res.info, autoPopup = !force)
                    if (force) {
                        UpdateDialog.show(this@MainActivity, lifecycleScope, updater, res.info)
                    }
                }
                UpdateCheckResult.UpToDate -> {
                    availableUpdate = null
                    binding.tvUpdatePill.visibility = View.GONE
                    if (force) toast("LumeRead is up to date (v${BuildConfig.VERSION_NAME})")
                }
                UpdateCheckResult.Offline -> {
                    if (force) toast("No internet connection")
                }
                is UpdateCheckResult.Error -> {
                    if (force) toast(res.message)
                }
                UpdateCheckResult.SkippedCooldown -> Unit
            }
        }
    }

    private fun applyAvailableUpdate(info: RemoteVersionInfo, autoPopup: Boolean) {
        availableUpdate = info
        binding.tvUpdatePill.text = "Update v${info.versionName}"
        binding.tvUpdatePill.visibility = View.VISIBLE
        if (autoPopup && promptedUpdateCode != info.versionCode && !isFinishing && !isDestroyed) {
            promptedUpdateCode = info.versionCode
            UpdateDialog.show(this, lifecycleScope, updater, info)
        }
    }

    private fun showAddCategoryDialog() {
        GlassDialogs.input(
            context = this,
            title = "New Category",
            hint = "e.g., Projects, Exam, Receipts",
            saveText = "Create"
        ) { name ->
            if (store.addCategory(name)) {
                selectedCategory = name
                store.setSelectedCategory(name)
                renderLibrary()
                toast("Category \"$name\" created")
            } else {
                toast("Category name already exists or is invalid")
            }
        }
    }

    private fun showCategoryOptions(categoryName: String) {
        GlassDialogs.list(
            context = this,
            title = categoryName,
            options = listOf(
                GlassDialogs.Option("Add documents to $categoryName") {
                    openCategoryMultiPick(categoryName)
                },
                GlassDialogs.Option("Rename category") {
                    GlassDialogs.input(
                        context = this,
                        title = "Rename Category",
                        hint = "Category name",
                        initialText = categoryName
                    ) { newName ->
                        if (store.renameCategory(categoryName, newName)) {
                            if (selectedCategory == categoryName) {
                                selectedCategory = newName
                                store.setSelectedCategory(newName)
                            }
                            renderLibrary()
                        } else {
                            toast("Could not rename category")
                        }
                    }
                },
                GlassDialogs.Option("Delete category", isDestructive = true) {
                    GlassDialogs.confirm(
                        context = this,
                        title = "Delete \"$categoryName\"?",
                        message = "Documents stay safe on your device — only the category label is removed.",
                        confirmText = "Delete",
                        isDestructive = true
                    ) {
                        store.deleteCategory(categoryName)
                        if (selectedCategory == categoryName) {
                            selectedCategory = LibraryFilterEngine.CATEGORY_ALL
                            store.setSelectedCategory(selectedCategory)
                        }
                        renderLibrary()
                    }
                }
            )
        )
    }

    private fun confirmBatchDelete() {
        val targets = allDocs.filter { selectedKeys.contains(it.key) }
        if (targets.isEmpty()) return
        GlassDialogs.confirm(
            context = this,
            title = "Delete ${targets.size} file${if (targets.size == 1) "" else "s"}?",
            message = "Selected files will be removed from your device/library.",
            confirmText = "Delete",
            isDestructive = true
        ) {
            lifecycleScope.launch {
                val removedKeys = withContext(Dispatchers.IO) {
                    buildSet {
                        for (doc in targets) {
                            if (DocScanner.deleteDocument(this@MainActivity, doc)) add(doc.key)
                        }
                    }
                }
                if (removedKeys.isNotEmpty()) {
                    removedKeys.forEach { store.removeDocMetadata(it) }
                    val updated = store.getCachedScannedDocs().filterNot { it.key in removedKeys }
                    store.saveCachedScannedDocs(updated)
                    mergeAndRender(updated)
                    toast("Deleted ${removedKeys.size} file${if (removedKeys.size == 1) "" else "s"}")
                } else {
                    toast("Could not delete selected files")
                }
                finishSelection()
            }
        }
    }

    private fun showDocOptions(item: DocItem) {
        val pinLabel = if (item.isPinned) "Unpin" else "Pin to top"
        GlassDialogs.list(
            context = this,
            title = item.displayName,
            options = listOf(
                GlassDialogs.Option("Open") { openDocument(item) },
                GlassDialogs.Option("Share") {
                    ShareHelper.shareDocument(this, item.uriString, item.filePath, item.displayName, item.type)
                },
                GlassDialogs.Option(pinLabel) {
                    store.togglePinned(item.key)
                    mergeAndRender(store.getCachedScannedDocs())
                },
                GlassDialogs.Option("Move to category") { showAssignCategoryDialog(listOf(item.key)) },
                GlassDialogs.Option("Rename label") {
                    GlassDialogs.input(
                        context = this,
                        title = "Rename Label",
                        hint = "Display name",
                        initialText = item.displayName
                    ) { newName ->
                        store.setCustomTitle(item.key, newName)
                        mergeAndRender(store.getCachedScannedDocs())
                    }
                },
                GlassDialogs.Option("Delete", isDestructive = true) {
                    GlassDialogs.confirm(
                        context = this,
                        title = "Delete \"${item.displayName}\"?",
                        message = "This removes the file from your device/library.",
                        confirmText = "Delete",
                        isDestructive = true
                    ) {
                        lifecycleScope.launch {
                            val ok = withContext(Dispatchers.IO) { DocScanner.deleteDocument(this@MainActivity, item) }
                            if (ok) {
                                store.removeDocMetadata(item.key)
                                val updated = store.getCachedScannedDocs().filterNot { it.key == item.key }
                                store.saveCachedScannedDocs(updated)
                                mergeAndRender(updated)
                                toast("Deleted")
                            } else {
                                toast("Could not delete file")
                            }
                        }
                    }
                }
            )
        )
    }

    private fun showAssignCategoryDialog(keys: List<String>) {
        if (keys.isEmpty()) return
        val cats = store.getCategories()
        val options = buildList {
            add(GlassDialogs.Option("None (Uncategorized)") {
                store.setCategoryBatch(keys, null)
                finishSelection()
            })
            cats.forEach { cat ->
                add(GlassDialogs.Option(cat) {
                    store.setCategoryBatch(keys, cat)
                    finishSelection()
                })
            }
            add(GlassDialogs.Option("+ New Category") {
                showAddCategoryDialog()
            })
        }
        GlassDialogs.list(this, "Move to Category", options)
    }

    private fun finishSelection() {
        selectionMode = false
        selectedKeys.clear()
        updateSelectionUI()
        renderLibrary()
    }

    private fun openDocument(item: DocItem) {
        if (item.type == DocType.PDF) {
            val intent = Intent(this, PdfReaderActivity::class.java).apply {
                putExtra(PdfReaderActivity.EXTRA_URI, item.uriString)
                putExtra(PdfReaderActivity.EXTRA_KEY, item.key)
                putExtra(PdfReaderActivity.EXTRA_PATH, item.filePath)
                putExtra(PdfReaderActivity.EXTRA_TITLE, item.displayName)
            }
            startActivity(intent)
        } else {
            val intent = Intent(this, TextDocReaderActivity::class.java).apply {
                putExtra(TextDocReaderActivity.EXTRA_URI, item.uriString)
                putExtra(TextDocReaderActivity.EXTRA_KEY, item.key)
                putExtra(TextDocReaderActivity.EXTRA_PATH, item.filePath)
                putExtra(TextDocReaderActivity.EXTRA_TITLE, item.displayName)
                putExtra(TextDocReaderActivity.EXTRA_TYPE, item.type.name)
            }
            startActivity(intent)
        }
    }

    private fun hasStorageAccess(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            Environment.isExternalStorageManager()
        } else {
            ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.READ_EXTERNAL_STORAGE
            ) == PackageManager.PERMISSION_GRANTED
        }
    }

    private fun updatePermissionBanner() {
        binding.permissionBanner.visibility = if (hasStorageAccess()) View.GONE else View.VISIBLE
    }

    private fun requestStorageAccess() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val intent = Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION).apply {
                data = Uri.parse("package:$packageName")
            }
            runCatching { manageFilesLauncher.launch(intent) }.onFailure {
                runCatching {
                    manageFilesLauncher.launch(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION))
                }.onFailure {
                    toast("Could not open storage settings")
                }
            }
        } else {
            legacyPermissionLauncher.launch(
                arrayOf(
                    Manifest.permission.READ_EXTERNAL_STORAGE,
                    Manifest.permission.WRITE_EXTERNAL_STORAGE
                )
            )
        }
    }

    private fun startRefreshSpin() {
        binding.btnRefresh.animate().cancel()
        binding.btnRefresh.rotation = 0f
        binding.btnRefresh.animate()
            .rotationBy(720f)
            .setDuration(900L)
            .setInterpolator(LinearInterpolator())
            .start()
    }

    private fun stopRefreshSpin() {
        binding.btnRefresh.animate().cancel()
        binding.btnRefresh.rotation = 0f
    }

    private fun toast(msg: String) {
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
    }

    override fun onDestroy() {
        searchDebounceJob?.cancel()
        scanJob?.cancel()
        updateCheckJob?.cancel()
        super.onDestroy()
    }

    companion object {
        private const val SCAN_STALE_MS = 15L * 60 * 1000
        private const val STATE_PENDING_IMPORT_CAT = "state_pending_import_cat"
        private const val STATE_PROMPTED_UPDATE_CODE = "state_prompted_update_code"
        private const val STATE_HAD_STORAGE_ACCESS = "state_had_storage_access"
    }
}
