package com.adobebetter.app.ui.main

import android.Manifest
import android.app.Application
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import androidx.core.content.ContextCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.adobebetter.app.AdobeBetterApp
import com.adobebetter.app.BuildConfig
import com.adobebetter.app.R
import com.adobebetter.app.data.db.BookmarkedFolderEntity
import com.adobebetter.app.data.db.FileSettingsEntity
import com.adobebetter.app.data.model.AppLanguage
import com.adobebetter.app.data.model.AppThemeMode
import com.adobebetter.app.data.model.BrowserViewMode
import com.adobebetter.app.data.model.DateFilter
import com.adobebetter.app.data.model.DocumentFileItem
import com.adobebetter.app.data.model.EffectiveFileSettings
import com.adobebetter.app.data.model.FileFilterMatcher
import com.adobebetter.app.data.model.FileFilterState
import com.adobebetter.app.data.model.FilterScope
import com.adobebetter.app.data.model.NameMatchMode
import com.adobebetter.app.data.model.SizeFilter
import com.adobebetter.app.data.model.SortOrder
import com.adobebetter.app.data.model.TypeFilter
import com.adobebetter.app.data.prefs.GlobalSettings
import com.adobebetter.app.data.repository.DuplicateAnalysis
import com.adobebetter.app.data.repository.DuplicateGroup
import com.adobebetter.app.data.repository.FileDeduplicator
import com.adobebetter.app.data.repository.StorageRootShortcut
import com.adobebetter.app.updater.GitHubAsset
import com.adobebetter.app.updater.UpdateCheckResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.io.File

enum class MainTab {
    FOLDERS,
    ALL_FILES,
    FAVORITES,
    SETTINGS
}

data class UpdateDialogState(
    val isChecking: Boolean = false,
    val checkResult: UpdateCheckResult? = null,
    val isDownloading: Boolean = false,
    val downloadProgress: Float = 0f,
    val downloadedApk: File? = null,
    val errorMessage: String? = null,
    val needsInstallPermission: Boolean = false
)

class MainViewModel(application: Application) : AndroidViewModel(application) {

    private val app = application as AdobeBetterApp
    private val container = app.container
    val thumbnailEngine = container.thumbnailEngine
    val settingsRepository = container.settingsRepository
    val fileRepository = container.fileRepository
    val updateManager = container.updateManager

    val globalSettings: StateFlow<GlobalSettings> = settingsRepository.globalSettingsFlow
        .stateIn(viewModelScope, SharingStarted.Eagerly, GlobalSettings())

    private val allFileSettingsMap: StateFlow<Map<String, FileSettingsEntity>> =
        combine(settingsRepository.allFileSettingsFlow) { arr ->
            arr[0].associateBy { it.canonicalPath }
        }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyMap())

    val bookmarkedFolders: StateFlow<List<BookmarkedFolderEntity>> =
        fileRepository.bookmarkedFoldersFlow
            .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    private val _builtInRoots = MutableStateFlow(fileRepository.getBuiltInRoots())
    val builtInRoots: StateFlow<List<StorageRootShortcut>> = _builtInRoots

    private val _selectedTab = MutableStateFlow(MainTab.FOLDERS)
    val selectedTab: StateFlow<MainTab> = _selectedTab

    private val _currentFolderPath = MutableStateFlow(fileRepository.getPrimaryStoragePath())
    val currentFolderPath: StateFlow<String> = _currentFolderPath

    private val _currentFolderIsSaf = MutableStateFlow(false)
    val currentFolderIsSaf: StateFlow<Boolean> = _currentFolderIsSaf

    private val _searchQuery = MutableStateFlow("")
    val searchQuery: StateFlow<String> = _searchQuery

    private val _fileFilterState = MutableStateFlow(FileFilterState())
    val fileFilterState: StateFlow<FileFilterState> = _fileFilterState

    private val _isFolderLoading = MutableStateFlow(false)
    private val _isAllFilesLoading = MutableStateFlow(false)

    val isShowingWholeStorageFilterResults: StateFlow<Boolean> = combine(
        _selectedTab,
        _fileFilterState,
        _searchQuery
    ) { tab, filter, query ->
        tab == MainTab.FOLDERS &&
            filter.scope == FilterScope.WHOLE_STORAGE &&
            (filter.hasActiveFilters || query.isNotBlank())
    }.stateIn(viewModelScope, SharingStarted.Eagerly, false)

    val isLoading: StateFlow<Boolean> = combine(
        _selectedTab,
        _isFolderLoading,
        _isAllFilesLoading,
        isShowingWholeStorageFilterResults
    ) { tab, folderLoading, allLoading, wholeStorageActive ->
        when (tab) {
            MainTab.FOLDERS -> if (wholeStorageActive) allLoading else folderLoading
            MainTab.ALL_FILES, MainTab.FAVORITES -> allLoading
            MainTab.SETTINGS -> false
        }
    }.stateIn(viewModelScope, SharingStarted.Eagerly, false)

    val isCurrentFolderBookmarked: StateFlow<Boolean> = combine(
        _currentFolderPath,
        bookmarkedFolders
    ) { path, bookmarks ->
        val canonical = FileDeduplicator.canonicalizePath(path)
        bookmarks.any { it.uriOrPath == path || it.uriOrPath == canonical }
    }.stateIn(viewModelScope, SharingStarted.Eagerly, false)

    private val _isCheckingDuplicates = MutableStateFlow(false)
    val isCheckingDuplicates: StateFlow<Boolean> = _isCheckingDuplicates

    private val _hasAllFilesAccess = MutableStateFlow(checkStorageAccess())
    val hasAllFilesAccess: StateFlow<Boolean> = _hasAllFilesAccess

    private val _folderRawItems = MutableStateFlow<List<DocumentFileItem>>(emptyList())
    private val _allScannedItems = MutableStateFlow<List<DocumentFileItem>>(emptyList())

    private val _duplicateAnalysis = MutableStateFlow(
        DuplicateAnalysis(emptyList(), emptyMap(), emptyMap(), emptySet())
    )
    val duplicateAnalysis: StateFlow<DuplicateAnalysis> = _duplicateAnalysis

    private val _cacheSizeBytes = MutableStateFlow(0L)
    val cacheSizeBytes: StateFlow<Long> = _cacheSizeBytes

    private val _updateState = MutableStateFlow(UpdateDialogState())
    val updateState: StateFlow<UpdateDialogState> = _updateState

    private val _statusMessage = MutableStateFlow<String?>(null)
    val statusMessage: StateFlow<String?> = _statusMessage

    private var scanJob: Job? = null
    private var folderLoadJob: Job? = null

    private val filterControlsFlow = combine(
        _searchQuery,
        _fileFilterState,
        _duplicateAnalysis
    ) { query, filter, dupAnalysis ->
        Triple(query, filter, dupAnalysis)
    }

    val folderItems: StateFlow<List<DocumentFileItem>> = combine(
        _folderRawItems,
        _allScannedItems,
        allFileSettingsMap,
        globalSettings,
        filterControlsFlow
    ) { raw, allScanned, settingsMap, global, (query, filter, dupAnalysis) ->
        val useWholeStorage = filter.scope == FilterScope.WHOLE_STORAGE &&
            (filter.hasActiveFilters || query.isNotBlank())
        val source = if (useWholeStorage) {
            if (allScanned.isNotEmpty()) allScanned else raw
        } else {
            raw
        }
        applyDecorationsAndFilter(
            items = source,
            settingsMap = settingsMap,
            global = global,
            query = query,
            filter = filter,
            dupAnalysis = dupAnalysis,
            applyDuplicateHiding = global.hideDuplicates
        )
    }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    val allFilesItems: StateFlow<List<DocumentFileItem>> = combine(
        _allScannedItems,
        allFileSettingsMap,
        globalSettings,
        filterControlsFlow
    ) { raw, settingsMap, global, (query, filter, dupAnalysis) ->
        applyDecorationsAndFilter(
            items = raw,
            settingsMap = settingsMap,
            global = global,
            query = query,
            filter = filter,
            dupAnalysis = dupAnalysis,
            applyDuplicateHiding = global.hideDuplicates
        )
    }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    val favoriteItems: StateFlow<List<DocumentFileItem>> = combine(
        _allScannedItems,
        allFileSettingsMap,
        globalSettings,
        filterControlsFlow
    ) { scanned, settingsMap, global, (query, filter, dupAnalysis) ->
        val favPaths = settingsMap.values
            .filter { it.isFavorite || it.isPinned }
            .map { it.canonicalPath }
            .toSet()
        val matching = scanned.filter { it.stableKey in favPaths || it.canonicalPath in favPaths }
        applyDecorationsAndFilter(
            items = matching,
            settingsMap = settingsMap,
            global = global,
            query = query,
            filter = filter,
            dupAnalysis = dupAnalysis,
            applyDuplicateHiding = false
        )
    }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    init {
        refreshAll()
    }

    fun selectTab(tab: MainTab) {
        _selectedTab.value = tab
        if (tab == MainTab.SETTINGS) {
            refreshCacheSize()
        }
    }

    fun refreshPermissionState() {
        val granted = checkStorageAccess()
        if (granted != _hasAllFilesAccess.value) {
            _hasAllFilesAccess.value = granted
            refreshAll()
        }
    }

    fun refreshAll() {
        _builtInRoots.value = fileRepository.getBuiltInRoots()
        refreshCurrentFolder()
        refreshAllFilesScan()
        refreshCacheSize()
    }

    fun navigateToFolder(pathOrUri: String, isSafUri: Boolean = false) {
        _currentFolderPath.value = if (isSafUri) pathOrUri else FileDeduplicator.canonicalizePath(pathOrUri)
        _currentFolderIsSaf.value = isSafUri
        refreshCurrentFolder()
    }

    fun navigateUp(): Boolean {
        if (_currentFolderIsSaf.value) {
            _currentFolderPath.value = fileRepository.getPrimaryStoragePath()
            _currentFolderIsSaf.value = false
            refreshCurrentFolder()
            return true
        }
        val primary = fileRepository.getPrimaryStoragePath()
        val current = FileDeduplicator.canonicalizePath(_currentFolderPath.value)
        if (current == primary || current == "/") return false
        val parent = File(current).parentFile?.absolutePath ?: primary
        navigateToFolder(parent, isSafUri = false)
        return true
    }

    fun refreshCurrentFolder() {
        folderLoadJob?.cancel()
        val path = _currentFolderPath.value
        val isSaf = _currentFolderIsSaf.value
        if (!isSaf) {
            val cached = fileRepository.getCachedDirectory(path)
            if (cached != null) {
                _folderRawItems.value = cached
                _isFolderLoading.value = false
            } else {
                _folderRawItems.value = emptyList()
                _isFolderLoading.value = true
            }
        } else {
            _folderRawItems.value = emptyList()
            _isFolderLoading.value = true
        }
        folderLoadJob = viewModelScope.launch {
            val global = settingsRepository.globalSettingsFlow.first()
            val settingsMap = allFileSettingsMap.value
            val listed = if (isSaf) {
                fileRepository.listSafDirectory(path, settingsMap, global)
            } else {
                fileRepository.listDirectory(path, settingsMap, global)
            }
            if (_currentFolderPath.value == path && _currentFolderIsSaf.value == isSaf) {
                _folderRawItems.value = listed
                _isFolderLoading.value = false

                if (!isSaf) {
                    val subfolderPaths = listed.filter { it.isDirectory }.map { it.canonicalPath }
                    if (subfolderPaths.isNotEmpty()) {
                        val counts = fileRepository.computeSubfolderCounts(subfolderPaths)
                        if (_currentFolderPath.value == path && !_currentFolderIsSaf.value) {
                            _folderRawItems.value = _folderRawItems.value.map { item ->
                                if (item.isDirectory) {
                                    val cnt = counts[item.canonicalPath]
                                    if (cnt != null) item.copy(childCount = cnt) else item
                                } else {
                                    item
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    fun refreshAllFilesScan() {
        scanJob?.cancel()
        scanJob = viewModelScope.launch {
            _isAllFilesLoading.value = true
            val global = settingsRepository.globalSettingsFlow.first()
            val settingsMap = allFileSettingsMap.value
            // Phase 1: Fast file discovery (MediaStore + all volumes + recursive SAF)
            val discovered = fileRepository.discoverAllSupportedFiles(settingsMap, global)
            _allScannedItems.value = discovered
            _isAllFilesLoading.value = false

            // Phase 2: Asynchronous duplicate analysis (grouped by byte size, SHA-256 cached in Room)
            _isCheckingDuplicates.value = true
            val dupAnalysis = fileRepository.analyzeDuplicates(discovered)
            _duplicateAnalysis.value = dupAnalysis
            _isCheckingDuplicates.value = false
        }
    }

    fun refreshCacheSize() {
        viewModelScope.launch(Dispatchers.IO) {
            _cacheSizeBytes.value = thumbnailEngine.getCacheSizeBytes()
        }
    }

    fun setSearchQuery(query: String) {
        _searchQuery.value = query
    }

    fun setTypeFilter(filter: TypeFilter) {
        _fileFilterState.value = _fileFilterState.value.copy(typeFilter = filter)
    }

    fun setFilterScope(scope: FilterScope) {
        _fileFilterState.value = _fileFilterState.value.copy(scope = scope)
    }

    fun updateFileFilter(transform: (FileFilterState) -> FileFilterState) {
        _fileFilterState.value = transform(_fileFilterState.value)
    }

    fun clearAllFilters() {
        _fileFilterState.value = FileFilterState()
    }

    fun clearExtraFilters() {
        _fileFilterState.value = _fileFilterState.value.copy(
            dateFilter = DateFilter.ANY,
            sizeFilter = SizeFilter.ANY,
            nameFilter = "",
            nameMatchMode = NameMatchMode.CONTAINS
        )
    }

    fun updateSortOrder(order: SortOrder) {
        viewModelScope.launch {
            settingsRepository.updateGlobalSettings { it.copy(sortOrder = order) }
        }
    }

    fun toggleBrowserViewMode() {
        viewModelScope.launch {
            settingsRepository.updateGlobalSettings {
                val next = if (it.browserViewMode == BrowserViewMode.GRID) BrowserViewMode.LIST else BrowserViewMode.GRID
                it.copy(browserViewMode = next)
            }
        }
    }

    fun toggleHideDuplicates(enabled: Boolean) {
        viewModelScope.launch {
            settingsRepository.updateGlobalSettings { it.copy(hideDuplicates = enabled) }
        }
    }

    fun getDuplicateGroupForItem(item: DocumentFileItem): DuplicateGroup? {
        val analysis = _duplicateAnalysis.value
        val targetPath = FileDeduplicator.canonicalizePath(item.canonicalPath)
        return analysis.groups.firstOrNull { group ->
            group.entries.any { it.canonicalPath == targetPath }
        }
    }

    fun deleteDuplicatePaths(paths: List<String>) {
        if (paths.isEmpty()) return
        viewModelScope.launch {
            val deleted = fileRepository.deleteFilesByPaths(paths)
            if (deleted > 0) {
                paths.forEach { thumbnailEngine.invalidate(it) }
                refreshAll()
            }
        }
    }

    fun createFolder(name: String) {
        if (_currentFolderIsSaf.value) return
        viewModelScope.launch {
            val res = fileRepository.createFolder(_currentFolderPath.value, name)
            res.onSuccess { refreshCurrentFolder() }
                .onFailure { _statusMessage.value = it.localizedMessage }
        }
    }

    fun renameItem(item: DocumentFileItem, newName: String) {
        viewModelScope.launch {
            fileRepository.renameFile(item, newName)
                .onSuccess {
                    thumbnailEngine.invalidate(item.stableKey)
                    refreshAll()
                }
                .onFailure { _statusMessage.value = it.localizedMessage }
        }
    }

    fun duplicateItem(item: DocumentFileItem) {
        viewModelScope.launch {
            fileRepository.duplicateFile(item)
                .onSuccess { refreshAll() }
                .onFailure { _statusMessage.value = it.localizedMessage }
        }
    }

    fun deleteItem(item: DocumentFileItem) {
        viewModelScope.launch {
            fileRepository.deleteFile(item)
                .onSuccess {
                    thumbnailEngine.invalidate(item.stableKey)
                    refreshAll()
                }
                .onFailure { _statusMessage.value = it.localizedMessage }
        }
    }

    fun deletePathFromDuplicateManager(path: String) {
        deleteDuplicatePaths(listOf(path))
    }

    fun toggleFavorite(item: DocumentFileItem) {
        viewModelScope.launch {
            settingsRepository.toggleFavorite(item.stableKey)
        }
    }

    fun regeneratePreview(item: DocumentFileItem) {
        viewModelScope.launch {
            thumbnailEngine.invalidate(item.stableKey)
            thumbnailEngine.getThumbnail(item, 320)
            refreshCurrentFolder()
        }
    }

    fun clearAllPreviewsCache() {
        viewModelScope.launch(Dispatchers.IO) {
            thumbnailEngine.clearAllCache()
            _cacheSizeBytes.value = 0L
        }
    }

    fun getMountedStorageRoots(): List<StorageRootShortcut> = fileRepository.getAllMountedStorageRoots()

    suspend fun listSubdirectories(path: String): List<File> = fileRepository.listSubdirectoriesFast(path)

    fun addSafFolder(uri: Uri) {
        viewModelScope.launch {
            val entity = fileRepository.addBookmarkedFolder(uri)
            _statusMessage.value = getApplication<Application>().getString(
                R.string.shortcut_added_message,
                entity.displayName
            )
            navigateToFolder(entity.uriOrPath, isSafUri = true)
            refreshAllFilesScan()
        }
    }

    fun addLocalFolderShortcut(folderPath: String, navigateAfterAdd: Boolean = true) {
        viewModelScope.launch {
            val entity = fileRepository.addLocalFolderBookmark(folderPath)
            _statusMessage.value = getApplication<Application>().getString(
                R.string.shortcut_added_message,
                entity.displayName
            )
            if (navigateAfterAdd) {
                navigateToFolder(entity.uriOrPath, isSafUri = false)
            }
        }
    }

    fun toggleCurrentFolderShortcut() {
        val path = _currentFolderPath.value
        val isSaf = _currentFolderIsSaf.value
        val canonical = if (isSaf) path else FileDeduplicator.canonicalizePath(path)
        val existing = bookmarkedFolders.value.firstOrNull {
            it.uriOrPath == path || it.uriOrPath == canonical
        }
        viewModelScope.launch {
            if (existing != null) {
                fileRepository.removeBookmarkedFolder(existing.uriOrPath)
                _statusMessage.value = getApplication<Application>().getString(
                    R.string.shortcut_removed_message,
                    existing.displayName
                )
            } else if (!isSaf) {
                val entity = fileRepository.addLocalFolderBookmark(canonical)
                _statusMessage.value = getApplication<Application>().getString(
                    R.string.shortcut_added_message,
                    entity.displayName
                )
            }
        }
    }

    fun toggleFolderItemShortcut(item: DocumentFileItem) {
        if (!item.isDirectory || item.isSafUri) return
        val canonical = FileDeduplicator.canonicalizePath(item.canonicalPath)
        val existing = bookmarkedFolders.value.firstOrNull { it.uriOrPath == canonical }
        viewModelScope.launch {
            if (existing != null) {
                fileRepository.removeBookmarkedFolder(existing.uriOrPath)
                _statusMessage.value = getApplication<Application>().getString(
                    R.string.shortcut_removed_message,
                    existing.displayName
                )
            } else {
                val entity = fileRepository.addLocalFolderBookmark(canonical)
                _statusMessage.value = getApplication<Application>().getString(
                    R.string.shortcut_added_message,
                    entity.displayName
                )
            }
        }
    }

    fun removeBookmarkedFolder(uriOrPath: String) {
        viewModelScope.launch {
            val removed = bookmarkedFolders.value.firstOrNull { it.uriOrPath == uriOrPath }
            fileRepository.removeBookmarkedFolder(uriOrPath)
            if (removed != null) {
                _statusMessage.value = getApplication<Application>().getString(
                    R.string.shortcut_removed_message,
                    removed.displayName
                )
            }
            if (_currentFolderIsSaf.value && _currentFolderPath.value == uriOrPath) {
                navigateToFolder(fileRepository.getPrimaryStoragePath(), isSafUri = false)
            }
        }
    }

    suspend fun resolveItemForUri(uri: Uri): DocumentFileItem? {
        return fileRepository.resolveItemFromUri(uri, allFileSettingsMap.value, globalSettings.value)
    }

    fun setLanguage(language: AppLanguage) {
        viewModelScope.launch {
            settingsRepository.updateGlobalSettings { it.copy(language = language) }
        }
    }

    fun setThemeMode(mode: AppThemeMode) {
        viewModelScope.launch {
            settingsRepository.updateGlobalSettings { it.copy(themeMode = mode) }
        }
    }

    fun updateGlobalSettings(transform: (GlobalSettings) -> GlobalSettings) {
        viewModelScope.launch {
            settingsRepository.updateGlobalSettings(transform)
        }
    }

    fun checkForUpdates() {
        viewModelScope.launch {
            _updateState.value = UpdateDialogState(isChecking = true)
            val repo = globalSettings.value.githubRepo
            val result = updateManager.checkForUpdate(
                repoSlug = repo,
                currentVersion = BuildConfig.VERSION_NAME
            )
            settingsRepository.updateGlobalSettings {
                it.copy(lastUpdateCheckTime = System.currentTimeMillis())
            }
            _updateState.value = UpdateDialogState(
                isChecking = false,
                checkResult = result
            )
        }
    }

    fun downloadUpdateApk(asset: GitHubAsset) {
        viewModelScope.launch {
            _updateState.updateState {
                it.copy(isDownloading = true, downloadProgress = 0f, errorMessage = null)
            }
            val result = updateManager.downloadApk(asset) { progress, _, _ ->
                _updateState.value = _updateState.value.copy(
                    isDownloading = true,
                    downloadProgress = progress.coerceAtLeast(0f)
                )
            }
            result.onSuccess { file ->
                _updateState.value = _updateState.value.copy(
                    isDownloading = false,
                    downloadProgress = 1f,
                    downloadedApk = file,
                    needsInstallPermission = !updateManager.canRequestPackageInstalls()
                )
            }.onFailure { err ->
                _updateState.value = _updateState.value.copy(
                    isDownloading = false,
                    errorMessage = err.localizedMessage ?: "Download failed"
                )
            }
        }
    }

    fun dismissUpdateDialog() {
        _updateState.value = UpdateDialogState()
    }

    fun refreshInstallPermissionFlag() {
        val state = _updateState.value
        if (state.downloadedApk != null) {
            _updateState.value = state.copy(
                needsInstallPermission = !updateManager.canRequestPackageInstalls()
            )
        }
    }

    fun clearStatusMessage() {
        _statusMessage.value = null
    }

    private fun MutableStateFlow<UpdateDialogState>.updateState(transform: (UpdateDialogState) -> UpdateDialogState) {
        value = transform(value)
    }

    private fun checkStorageAccess(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            Environment.isExternalStorageManager()
        } else {
            ContextCompat.checkSelfPermission(
                getApplication(),
                Manifest.permission.READ_EXTERNAL_STORAGE
            ) == PackageManager.PERMISSION_GRANTED
        }
    }

    private fun applyDecorationsAndFilter(
        items: List<DocumentFileItem>,
        settingsMap: Map<String, FileSettingsEntity>,
        global: GlobalSettings,
        query: String,
        filter: FileFilterState,
        dupAnalysis: DuplicateAnalysis,
        applyDuplicateHiding: Boolean
    ): List<DocumentFileItem> {
        val q = query.trim().lowercase()
        val nowMillis = System.currentTimeMillis()

        val decorated = items.mapNotNull { item ->
            if (item.isDirectory) {
                if (q.isNotEmpty() && !item.name.lowercase().contains(q)) return@mapNotNull null
                if (!FileFilterMatcher.matches(item, filter, nowMillis)) return@mapNotNull null
                return@mapNotNull item
            }

            val entity = settingsMap[item.canonicalPath] ?: settingsMap[item.uriString]
            val effective = EffectiveFileSettings.resolve(global, entity)
            val displayName = effective.displayNameOverride ?: item.name
            val isHiddenDup = item.canonicalPath in dupAnalysis.hiddenPaths
            if (applyDuplicateHiding && isHiddenDup) return@mapNotNull null

            val decoratedItem = item.copy(
                displayName = displayName,
                contentHash = dupAnalysis.hashByPath[item.canonicalPath] ?: item.contentHash,
                hasCustomSettings = effective.hasCustomOverrides,
                isFavorite = effective.isFavorite,
                isPinned = effective.isPinned,
                tags = effective.tags,
                duplicateGroupSize = dupAnalysis.groupSizeByPath[item.canonicalPath] ?: item.duplicateGroupSize,
                isDuplicateHidden = isHiddenDup
            )

            if (!FileFilterMatcher.matches(decoratedItem, filter, nowMillis)) return@mapNotNull null

            if (q.isNotEmpty()) {
                val matched = displayName.lowercase().contains(q) ||
                    item.name.lowercase().contains(q) ||
                    effective.tags.lowercase().contains(q)
                if (!matched) return@mapNotNull null
            }

            decoratedItem
        }

        val comparator = when (global.sortOrder) {
            SortOrder.NAME_ASC -> compareBy<DocumentFileItem> { !it.isDirectory }
                .thenByDescending { it.isPinned }
                .thenBy { it.displayName.lowercase() }
            SortOrder.NAME_DESC -> compareBy<DocumentFileItem> { !it.isDirectory }
                .thenByDescending { it.isPinned }
                .thenByDescending { it.displayName.lowercase() }
            SortOrder.DATE_DESC -> compareBy<DocumentFileItem> { !it.isDirectory }
                .thenByDescending { it.isPinned }
                .thenByDescending { it.lastModified }
            SortOrder.DATE_ASC -> compareBy<DocumentFileItem> { !it.isDirectory }
                .thenByDescending { it.isPinned }
                .thenBy { it.lastModified }
            SortOrder.SIZE_DESC -> compareBy<DocumentFileItem> { !it.isDirectory }
                .thenByDescending { it.isPinned }
                .thenByDescending { it.sizeBytes }
            SortOrder.SIZE_ASC -> compareBy<DocumentFileItem> { !it.isDirectory }
                .thenByDescending { it.isPinned }
                .thenBy { it.sizeBytes }
            SortOrder.TYPE_ASC -> compareBy<DocumentFileItem> { !it.isDirectory }
                .thenByDescending { it.isPinned }
                .thenBy { it.type.name }
                .thenBy { it.displayName.lowercase() }
        }
        return decorated.sortedWith(comparator)
    }
}
