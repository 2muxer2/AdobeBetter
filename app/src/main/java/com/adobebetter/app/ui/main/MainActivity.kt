package com.adobebetter.app.ui.main

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.adobebetter.app.BuildConfig
import com.adobebetter.app.R
import com.adobebetter.app.data.model.DocumentFileItem
import com.adobebetter.app.data.repository.FileDeduplicator
import com.adobebetter.app.ui.document.OpenWindowsBar
import com.adobebetter.app.ui.theme.AdobeBetterTheme
import com.adobebetter.app.windows.OpenWindowsRegistry
import kotlinx.coroutines.launch
import java.io.File

class MainActivity : AppCompatActivity() {

    private val viewModel: MainViewModel by viewModels()

    @OptIn(ExperimentalMaterial3Api::class)
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        setContent {
            val globalSettings by viewModel.globalSettings.collectAsStateWithLifecycle()
            val selectedTab by viewModel.selectedTab.collectAsStateWithLifecycle()
            val folderItems by viewModel.folderItems.collectAsStateWithLifecycle()
            val allFilesItems by viewModel.allFilesItems.collectAsStateWithLifecycle()
            val favoriteItems by viewModel.favoriteItems.collectAsStateWithLifecycle()
            val currentFolderPath by viewModel.currentFolderPath.collectAsStateWithLifecycle()
            val currentFolderIsSaf by viewModel.currentFolderIsSaf.collectAsStateWithLifecycle()
            val builtInRoots by viewModel.builtInRoots.collectAsStateWithLifecycle()
            val bookmarkedFolders by viewModel.bookmarkedFolders.collectAsStateWithLifecycle()
            val searchQuery by viewModel.searchQuery.collectAsStateWithLifecycle()
            val fileFilterState by viewModel.fileFilterState.collectAsStateWithLifecycle()
            val isShowingWholeStorageFilterResults by viewModel.isShowingWholeStorageFilterResults.collectAsStateWithLifecycle()
            val isCurrentFolderBookmarked by viewModel.isCurrentFolderBookmarked.collectAsStateWithLifecycle()
            val isLoading by viewModel.isLoading.collectAsStateWithLifecycle()
            val isCheckingDuplicates by viewModel.isCheckingDuplicates.collectAsStateWithLifecycle()
            val hasAllFilesAccess by viewModel.hasAllFilesAccess.collectAsStateWithLifecycle()
            val duplicateAnalysis by viewModel.duplicateAnalysis.collectAsStateWithLifecycle()
            val cacheSizeBytes by viewModel.cacheSizeBytes.collectAsStateWithLifecycle()
            val updateState by viewModel.updateState.collectAsStateWithLifecycle()
            val openWindows by OpenWindowsRegistry.openWindows.collectAsStateWithLifecycle()
            val statusMessage by viewModel.statusMessage.collectAsStateWithLifecycle()

            var fileSettingsTarget by remember { mutableStateOf<DocumentFileItem?>(null) }
            var showDuplicatesDialog by remember { mutableStateOf(false) }
            var showFilterSheet by remember { mutableStateOf(false) }
            var showFolderShortcutDialog by remember { mutableStateOf(false) }
            var fileDuplicateTargetItem by remember { mutableStateOf<DocumentFileItem?>(null) }
            val snackbarHostState = remember { SnackbarHostState() }
            val scope = rememberCoroutineScope()

            val topAppBarScrollBehavior = TopAppBarDefaults.enterAlwaysScrollBehavior()

            val safFileLauncher = rememberLauncherForActivityResult(
                ActivityResultContracts.OpenDocument()
            ) { uri: Uri? ->
                if (uri != null) {
                    runCatching {
                        contentResolver.takePersistableUriPermission(
                            uri,
                            Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                        )
                    }
                    scope.launch {
                        val item = viewModel.resolveItemForUri(uri)
                        if (item != null) {
                            OpenWindowsRegistry.launchDocumentWindow(
                                this@MainActivity,
                                item,
                                openInSeparateWindow = globalSettings.openInSeparateWindow
                            )
                        }
                    }
                }
            }

            val safFolderLauncher = rememberLauncherForActivityResult(
                ActivityResultContracts.OpenDocumentTree()
            ) { uri: Uri? ->
                if (uri != null) {
                    viewModel.addSafFolder(uri)
                }
            }

            val legacyPermissionLauncher = rememberLauncherForActivityResult(
                ActivityResultContracts.RequestMultiplePermissions()
            ) {
                viewModel.refreshPermissionState()
                viewModel.refreshAll()
            }

            val cacheClearedText = stringResource(R.string.cache_cleared_message)

            LaunchedEffect(statusMessage) {
                val msg = statusMessage
                if (!msg.isNullOrBlank()) {
                    snackbarHostState.showSnackbar(msg)
                    viewModel.clearStatusMessage()
                }
            }

            BackHandler(enabled = selectedTab == MainTab.FOLDERS) {
                if (!viewModel.navigateUp()) {
                    finish()
                }
            }

            AdobeBetterTheme(themeMode = globalSettings.themeMode) {
                Scaffold(
                    modifier = if (selectedTab != MainTab.SETTINGS) {
                        Modifier.nestedScroll(topAppBarScrollBehavior.nestedScrollConnection)
                    } else Modifier,
                    snackbarHost = { SnackbarHost(snackbarHostState) },
                    topBar = {
                        TopAppBar(
                            scrollBehavior = if (selectedTab != MainTab.SETTINGS) topAppBarScrollBehavior else null,
                            title = {
                                Text(
                                    text = stringResource(R.string.app_name),
                                    fontWeight = FontWeight.Bold
                                )
                            },
                            actions = {
                                if (selectedTab != MainTab.SETTINGS) {
                                    IconButton(onClick = { viewModel.refreshAll() }) {
                                        Icon(
                                            Icons.Default.Refresh,
                                            contentDescription = stringResource(R.string.refresh)
                                        )
                                    }
                                }
                            }
                        )
                    },
                    bottomBar = {
                        NavigationBar {
                            NavigationBarItem(
                                selected = selectedTab == MainTab.FOLDERS,
                                onClick = { viewModel.selectTab(MainTab.FOLDERS) },
                                icon = { Icon(Icons.Default.Folder, null) },
                                label = { Text(stringResource(R.string.tab_folders)) }
                            )
                            NavigationBarItem(
                                selected = selectedTab == MainTab.ALL_FILES,
                                onClick = { viewModel.selectTab(MainTab.ALL_FILES) },
                                icon = { Icon(Icons.Default.Description, null) },
                                label = { Text(stringResource(R.string.tab_all_files)) }
                            )
                            NavigationBarItem(
                                selected = selectedTab == MainTab.FAVORITES,
                                onClick = { viewModel.selectTab(MainTab.FAVORITES) },
                                icon = { Icon(Icons.Default.Star, null) },
                                label = { Text(stringResource(R.string.tab_favorites)) }
                            )
                            NavigationBarItem(
                                selected = selectedTab == MainTab.SETTINGS,
                                onClick = { viewModel.selectTab(MainTab.SETTINGS) },
                                icon = { Icon(Icons.Default.Settings, null) },
                                label = { Text(stringResource(R.string.tab_settings)) }
                            )
                        }
                    }
                ) { padding ->
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(padding)
                    ) {
                        OpenWindowsBar(windows = openWindows)

                        if (selectedTab == MainTab.SETTINGS) {
                            SettingsScreen(
                                globalSettings = globalSettings,
                                cacheSizeBytes = cacheSizeBytes,
                                updateState = updateState,
                                onSelectLanguage = viewModel::setLanguage,
                                onSelectTheme = viewModel::setThemeMode,
                                onUpdateGlobalSettings = viewModel::updateGlobalSettings,
                                onClearPreviewCache = {
                                    viewModel.clearAllPreviewsCache()
                                    scope.launch { snackbarHostState.showSnackbar(cacheClearedText) }
                                },
                                onCheckUpdates = viewModel::checkForUpdates
                            )
                        } else {
                            val activeItems = when (selectedTab) {
                                MainTab.FOLDERS -> folderItems
                                MainTab.ALL_FILES -> allFilesItems
                                MainTab.FAVORITES -> favoriteItems
                                MainTab.SETTINGS -> emptyList()
                            }
                            BrowserScreen(
                                selectedTab = selectedTab,
                                items = activeItems,
                                currentFolderPath = currentFolderPath,
                                currentFolderIsSaf = currentFolderIsSaf,
                                builtInRoots = builtInRoots,
                                bookmarkedFolders = bookmarkedFolders,
                                globalSettings = globalSettings,
                                searchQuery = searchQuery,
                                fileFilterState = fileFilterState,
                                isShowingWholeStorageFilterResults = isShowingWholeStorageFilterResults,
                                isCurrentFolderBookmarked = isCurrentFolderBookmarked,
                                isLoading = isLoading,
                                isCheckingDuplicates = isCheckingDuplicates,
                                hasAllFilesAccess = hasAllFilesAccess,
                                duplicateAnalysis = duplicateAnalysis,
                                thumbnailEngine = viewModel.thumbnailEngine,
                                onSearchChange = viewModel::setSearchQuery,
                                onTypeFilterChange = viewModel::setTypeFilter,
                                onSetFilterScope = viewModel::setFilterScope,
                                onUpdateFileFilter = viewModel::updateFileFilter,
                                onClearExtraFilters = viewModel::clearExtraFilters,
                                onOpenFilterSheet = { showFilterSheet = true },
                                onSortChange = viewModel::updateSortOrder,
                                onToggleViewMode = viewModel::toggleBrowserViewMode,
                                onToggleHideDuplicates = viewModel::toggleHideDuplicates,
                                onSelectRoot = { pathOrUri, isSaf ->
                                    viewModel.navigateToFolder(pathOrUri, isSaf)
                                },
                                onNavigateUp = { viewModel.navigateUp() },
                                onCreateFolder = viewModel::createFolder,
                                onAddFolderShortcut = { showFolderShortcutDialog = true },
                                onToggleCurrentFolderShortcut = viewModel::toggleCurrentFolderShortcut,
                                onToggleFolderItemShortcut = viewModel::toggleFolderItemShortcut,
                                onRemoveBookmarkedFolder = viewModel::removeBookmarkedFolder,
                                onOpenSafFile = {
                                    safFileLauncher.launch(arrayOf("application/pdf", "image/*", "text/*"))
                                },
                                onGrantStorageAccess = {
                                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                                        val intent = Intent(
                                            Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                                            Uri.parse("package:$packageName")
                                        )
                                        runCatching { startActivity(intent) }.onFailure {
                                            startActivity(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION))
                                        }
                                    } else {
                                        legacyPermissionLauncher.launch(
                                            arrayOf(
                                                Manifest.permission.READ_EXTERNAL_STORAGE,
                                                Manifest.permission.WRITE_EXTERNAL_STORAGE
                                            )
                                        )
                                    }
                                },
                                onOpenDuplicatesDialog = { showDuplicatesDialog = true },
                                onItemClick = { item ->
                                    if (item.isDirectory) {
                                        viewModel.navigateToFolder(item.canonicalPath, item.isSafUri)
                                    } else {
                                        OpenWindowsRegistry.launchDocumentWindow(
                                            this@MainActivity,
                                            item,
                                            openInSeparateWindow = globalSettings.openInSeparateWindow
                                        )
                                    }
                                },
                                onOpenSeparateWindow = { item ->
                                    OpenWindowsRegistry.launchDocumentWindow(
                                        this@MainActivity,
                                        item,
                                        openInSeparateWindow = true
                                    )
                                },
                                onOpenFileSettings = { item -> fileSettingsTarget = item },
                                onToggleFavorite = viewModel::toggleFavorite,
                                onRegeneratePreview = viewModel::regeneratePreview,
                                onRenameItem = viewModel::renameItem,
                                onDuplicateItem = viewModel::duplicateItem,
                                onShareItem = { item -> shareItem(item) },
                                onDeleteItem = viewModel::deleteItem,
                                onDeleteItemDuplicates = { item ->
                                    val group = viewModel.getDuplicateGroupForItem(item)
                                    if (group != null) {
                                        fileDuplicateTargetItem = item
                                    } else {
                                        showDuplicatesDialog = true
                                    }
                                }
                            )
                        }
                    }
                }

                fileSettingsTarget?.let { target ->
                    FileSettingsSheet(
                        canonicalPath = target.stableKey,
                        fileName = target.name,
                        settingsRepository = viewModel.settingsRepository,
                        onDismiss = { fileSettingsTarget = null },
                        onSaved = { viewModel.refreshCurrentFolder() }
                    )
                }

                if (showFilterSheet) {
                    FileFilterSheet(
                        currentState = fileFilterState,
                        onApply = { updated -> viewModel.updateFileFilter { updated } },
                        onClear = viewModel::clearAllFilters,
                        onDismiss = { showFilterSheet = false }
                    )
                }

                if (showFolderShortcutDialog) {
                    val bookmarkedSet = remember(bookmarkedFolders) {
                        bookmarkedFolders.map { FileDeduplicator.canonicalizePath(it.uriOrPath) }.toSet()
                    }
                    FolderShortcutDialog(
                        initialFolderPath = currentFolderPath,
                        storageRoots = remember { viewModel.getMountedStorageRoots() },
                        bookmarkedPaths = bookmarkedSet,
                        listSubdirectories = viewModel::listSubdirectories,
                        onAddShortcut = { path -> viewModel.addLocalFolderShortcut(path, navigateAfterAdd = true) },
                        onRemoveShortcut = viewModel::removeBookmarkedFolder,
                        onPickExternalSystem = { safFolderLauncher.launch(null) },
                        onDismiss = { showFolderShortcutDialog = false }
                    )
                }

                if (showDuplicatesDialog) {
                    DuplicatesDialog(
                        analysis = duplicateAnalysis,
                        thumbnailEngine = viewModel.thumbnailEngine,
                        onDeleteCopy = viewModel::deletePathFromDuplicateManager,
                        onOpenFile = { item ->
                            OpenWindowsRegistry.launchDocumentWindow(
                                this@MainActivity,
                                item,
                                openInSeparateWindow = globalSettings.openInSeparateWindow
                            )
                        },
                        onDismiss = { showDuplicatesDialog = false }
                    )
                }

                fileDuplicateTargetItem?.let { item ->
                    val targetCanonical = FileDeduplicator.canonicalizePath(item.canonicalPath)
                    val liveGroup = duplicateAnalysis.groups.firstOrNull { grp ->
                        grp.entries.any { it.canonicalPath == targetCanonical }
                    }
                    if (liveGroup == null) {
                        fileDuplicateTargetItem = null
                    } else {
                        FileDuplicateDeleteDialog(
                            targetItem = item,
                            group = liveGroup,
                            thumbnailEngine = viewModel.thumbnailEngine,
                            onDeletePaths = viewModel::deleteDuplicatePaths,
                            onOpenFile = { previewItem ->
                                OpenWindowsRegistry.launchDocumentWindow(
                                    this@MainActivity,
                                    previewItem,
                                    openInSeparateWindow = globalSettings.openInSeparateWindow
                                )
                            },
                            onDismiss = { fileDuplicateTargetItem = null }
                        )
                    }
                }

                if (updateState.checkResult != null) {
                    UpdateDialog(
                        state = updateState,
                        updateManager = viewModel.updateManager,
                        onDownloadApk = viewModel::downloadUpdateApk,
                        onDismiss = viewModel::dismissUpdateDialog
                    )
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        viewModel.refreshPermissionState()
        viewModel.refreshInstallPermissionFlag()
    }

    private fun shareItem(item: DocumentFileItem) {
        val shareUri = if (item.isSafUri) {
            Uri.parse(item.uriString)
        } else {
            FileProvider.getUriForFile(
                this,
                "${BuildConfig.APPLICATION_ID}.fileprovider",
                File(item.canonicalPath)
            )
        }
        val mime = when (item.type) {
            com.adobebetter.app.data.model.DocumentType.PDF -> "application/pdf"
            com.adobebetter.app.data.model.DocumentType.IMAGE -> "image/*"
            com.adobebetter.app.data.model.DocumentType.TEXT -> "text/plain"
            else -> "*/*"
        }
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = mime
            putExtra(Intent.EXTRA_STREAM, shareUri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        startActivity(Intent.createChooser(intent, item.displayName))
    }
}
