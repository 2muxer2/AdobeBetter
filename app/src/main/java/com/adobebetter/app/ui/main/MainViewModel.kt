package com.adobebetter.app.ui.main

import android.app.Application
import android.net.Uri
import android.os.Build
import android.os.Environment
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.adobebetter.app.AdobeBetterApp
import com.adobebetter.app.BuildConfig
import com.adobebetter.app.data.db.BookmarkedFolderEntity
import com.adobebetter.app.data.db.FileSettingsEntity
import com.adobebetter.app.data.model.AppLanguage
import com.adobebetter.app.data.model.AppThemeMode
import com.adobebetter.app.data.model.BrowserViewMode
import com.adobebetter.app.data.model.DocumentFileItem
import com.adobebetter.app.data.model.DocumentType
import com.adobebetter.app.data.model.SortOrder
import com.adobebetter.app.data.model.TypeFilter
import com.adobebetter.app.data.prefs.GlobalSettings
import com.adobebetter.app.data.repository.DuplicateAnalysis
import com.adobebetter.app.data.repository.FileDeduplicator
import com.adobebetter.app.data.repository.StorageRootShortcut
import com.adobebetter.app.updater.GitHubAsset
import com.adobebetter.app.updater.UpdateCheckResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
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

    val builtInRoots: List<StorageRootShortcut> = fileRepository.getBuiltInRoots()

    private val _selectedTab = MutableStateFlow(MainTab.FOLDERS)
    val selectedTab: StateFlow<MainTab> = _selectedTab

    private val _currentFolderPath = MutableStateFlow(fileRepository.getPrimaryStoragePath())
    val currentFolderPath: StateFlow<String> = _currentFolderPath

    private val _currentFolderIsSaf = MutableStateFlow(false)
    val currentFolderIsSaf: StateFlow<Boolean> = _currentFolderIsSaf

    private val _searchQuery = MutableStateFlow("")
    val searchQuery: StateFlow<String> = _searchQuery

    private val _typeFilter = MutableStateFlow(TypeFilter.ALL)
    val typeFilter: StateFlow<TypeFilter> = _typeFilter

    private val _isLoading = MutableStateFlow(false)
    val isLoading: StateFlow<Boolean> = _isLoading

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

    val folderItems: StateFlow<List<DocumentFileItem>> = combine(
        _folderRawItems,
        allFileSettingsMap,
        globalSettings,
        _searchQuery,
        _typeFilter
    ) { raw, settingsMap, global, query, filter ->
        applyDecorationsAndFilter(
            items = raw,
            settingsMap = settingsMap,
            global = global,
            query = query,
            filter = filter,
            applyDuplicateHiding = global.hideDuplicates
        )
    }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    val allFilesItems: StateFlow<List<DocumentFileItem>> = combine(
        _allScannedItems,
        allFileSettingsMap,
        globalSettings,
        _searchQuery,
        _typeFilter
    ) { raw, settingsMap, global, query, filter ->
        applyDecorationsAndFilter(
            items = raw,
            settingsMap = settingsMap,
            global = global,
            query = query,
            filter = filter,
            applyDuplicateHiding = global.hideDuplicates
        )
    }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    val favoriteItems: StateFlow<List<DocumentFileItem>> = combine(
        _allScannedItems,
        allFileSettingsMap,
        globalSettings,
        _searchQuery,
        _typeFilter
    ) { scanned, settingsMap, global, query, filter ->
        val favPaths = settingsMap.values.filter { it.isFavorite || it.isPinned }.map { it.canonicalPath }.toSet()
        val matching = scanned.filter { it.canonicalPath in favPaths }
        applyDecorationsAndFilter(
            items = matching,
            settingsMap = settingsMap,
            global = global,
            query = query,
            filter = filter,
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
        viewModelScope.launch {
            _isLoading.value = true
            val path = _currentFolderPath.value
            val isSaf = _currentFolderIsSaf.value
            val global = settingsRepository.globalSettingsFlow.first()
            val settingsMap = allFileSettingsMap.value
            val listed = if (isSaf) {
                fileRepository.listSafDirectory(path, settingsMap, global)
            } else {
                fileRepository.listDirectory(path, settingsMap, global)
            }
            _folderRawItems.value = listed
            _isLoading.value = false
        }
    }

    fun refreshAllFilesScan() {
        viewModelScope.launch {
            _isLoading.value = true
            val global = settingsRepository.globalSettingsFlow.first()
            val settingsMap = allFileSettingsMap.value
            val scan = fileRepository.scanAllSupportedFiles(settingsMap, global)
            _allScannedItems.value = scan.items
            _duplicateAnalysis.value = scan.duplicateAnalysis
            _isLoading.value = false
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
        _typeFilter.value = filter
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
        viewModelScope.launch {
            val file = File(path)
            val deleted = withContext(Dispatchers.IO) { file.exists() && file.delete() }
            if (deleted) {
                thumbnailEngine.invalidate(path)
                refreshAll()
            }
        }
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

    fun addSafFolder(uri: Uri) {
        viewModelScope.launch {
            val entity = fileRepository.addBookmarkedFolder(uri)
            navigateToFolder(entity.uriOrPath, isSafUri = true)
            refreshAllFilesScan()
        }
    }

    fun removeBookmarkedFolder(uriOrPath: String) {
        viewModelScope.launch {
            fileRepository.removeBookmarkedFolder(uriOrPath)
            if (_currentFolderPath.value == uriOrPath) {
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
            true
        }
    }

    private fun applyDecorationsAndFilter(
        items: List<DocumentFileItem>,
        settingsMap: Map<String, FileSettingsEntity>,
        global: GlobalSettings,
        query: String,
        filter: TypeFilter,
        applyDuplicateHiding: Boolean
    ): List<DocumentFileItem> {
        val dupAnalysis = _duplicateAnalysis.value
        val q = query.trim().lowercase()

        val decorated = items.mapNotNull { item ->
            if (item.isDirectory) {
                if (q.isNotEmpty() && !item.name.lowercase().contains(q)) return@mapNotNull null
                return@mapNotNull item
            }

            val matchesFilter = when (filter) {
                TypeFilter.ALL -> true
                TypeFilter.PDF -> item.type == DocumentType.PDF
                TypeFilter.IMAGE -> item.type == DocumentType.IMAGE
                TypeFilter.TEXT -> item.type == DocumentType.TEXT
            }
            if (!matchesFilter) return@mapNotNull null

            val entity = settingsMap[item.canonicalPath] ?: settingsMap[item.uriString]
            val effective = com.adobebetter.app.data.model.EffectiveFileSettings.resolve(global, entity)
            val displayName = effective.displayNameOverride ?: item.name
            val isHiddenDup = item.canonicalPath in dupAnalysis.hiddenPaths
            if (applyDuplicateHiding && isHiddenDup) return@mapNotNull null

            if (q.isNotEmpty()) {
                val matched = displayName.lowercase().contains(q) ||
                    item.name.lowercase().contains(q) ||
                    effective.tags.lowercase().contains(q)
                if (!matched) return@mapNotNull null
            }

            item.copy(
                displayName = displayName,
                hasCustomSettings = effective.hasCustomOverrides,
                isFavorite = effective.isFavorite,
                isPinned = effective.isPinned,
                tags = effective.tags,
                duplicateGroupSize = dupAnalysis.groupSizeByPath[item.canonicalPath] ?: item.duplicateGroupSize,
                isDuplicateHidden = isHiddenDup
            )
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
