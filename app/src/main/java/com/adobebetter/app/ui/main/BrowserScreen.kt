package com.adobebetter.app.ui.main

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Sort
import androidx.compose.material.icons.automirrored.filled.ViewList
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.BookmarkBorder
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CreateNewFolder
import androidx.compose.material.icons.filled.FilterList
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.InputChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.layout
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.adobebetter.app.R
import com.adobebetter.app.data.db.BookmarkedFolderEntity
import com.adobebetter.app.data.model.BrowserViewMode
import com.adobebetter.app.data.model.DateFilter
import com.adobebetter.app.data.model.DocumentFileItem
import com.adobebetter.app.data.model.FileFilterState
import com.adobebetter.app.data.model.FilterScope
import com.adobebetter.app.data.model.SizeFilter
import com.adobebetter.app.data.model.SortOrder
import com.adobebetter.app.data.model.TypeFilter
import com.adobebetter.app.data.prefs.GlobalSettings
import com.adobebetter.app.data.repository.DuplicateAnalysis
import com.adobebetter.app.data.repository.FileDeduplicator
import com.adobebetter.app.data.repository.StorageRootShortcut
import com.adobebetter.app.engine.thumbnail.ThumbnailEngine
import kotlin.math.roundToInt

@Composable
fun BrowserScreen(
    selectedTab: MainTab,
    items: List<DocumentFileItem>,
    currentFolderPath: String,
    currentFolderIsSaf: Boolean,
    builtInRoots: List<StorageRootShortcut>,
    bookmarkedFolders: List<BookmarkedFolderEntity>,
    globalSettings: GlobalSettings,
    searchQuery: String,
    fileFilterState: FileFilterState,
    isShowingWholeStorageFilterResults: Boolean,
    isCurrentFolderBookmarked: Boolean,
    isLoading: Boolean,
    isCheckingDuplicates: Boolean,
    hasAllFilesAccess: Boolean,
    duplicateAnalysis: DuplicateAnalysis,
    thumbnailEngine: ThumbnailEngine,
    onSearchChange: (String) -> Unit,
    onTypeFilterChange: (TypeFilter) -> Unit,
    onSetFilterScope: (FilterScope) -> Unit,
    onUpdateFileFilter: ((FileFilterState) -> FileFilterState) -> Unit,
    onClearExtraFilters: () -> Unit,
    onOpenFilterSheet: () -> Unit,
    onSortChange: (SortOrder) -> Unit,
    onToggleViewMode: () -> Unit,
    onToggleHideDuplicates: (Boolean) -> Unit,
    onSelectRoot: (String, Boolean) -> Unit,
    onNavigateUp: () -> Unit,
    onCreateFolder: (String) -> Unit,
    onAddFolderShortcut: () -> Unit,
    onToggleCurrentFolderShortcut: () -> Unit,
    onToggleFolderItemShortcut: (DocumentFileItem) -> Unit,
    onRemoveBookmarkedFolder: (String) -> Unit,
    onOpenSafFile: () -> Unit,
    onGrantStorageAccess: () -> Unit,
    onOpenDuplicatesDialog: () -> Unit,
    onItemClick: (DocumentFileItem) -> Unit,
    onOpenSeparateWindow: (DocumentFileItem) -> Unit,
    onOpenFileSettings: (DocumentFileItem) -> Unit,
    onToggleFavorite: (DocumentFileItem) -> Unit,
    onRegeneratePreview: (DocumentFileItem) -> Unit,
    onRenameItem: (DocumentFileItem, String) -> Unit,
    onDuplicateItem: (DocumentFileItem) -> Unit,
    onShareItem: (DocumentFileItem) -> Unit,
    onDeleteItem: (DocumentFileItem) -> Unit,
    onDeleteItemDuplicates: (DocumentFileItem) -> Unit
) {
    var sortMenuOpen by remember { mutableStateOf(false) }
    var showNewFolderDialog by remember { mutableStateOf(false) }
    var renameTarget by remember { mutableStateOf<DocumentFileItem?>(null) }
    var deleteTarget by remember { mutableStateOf<DocumentFileItem?>(null) }
    var infoTarget by remember { mutableStateOf<DocumentFileItem?>(null) }

    // Collapsible header state driven by list scroll
    var headerHeightPx by remember { mutableFloatStateOf(0f) }
    var headerOffsetPx by remember { mutableFloatStateOf(0f) }

    LaunchedEffect(selectedTab, currentFolderPath, items.isEmpty(), fileFilterState.activeFilterCount) {
        headerOffsetPx = 0f
    }

    val headerNestedScroll = remember {
        object : NestedScrollConnection {
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                val dy = available.y
                if (headerHeightPx <= 0f || dy == 0f) return Offset.Zero
                val oldOffset = headerOffsetPx
                val newOffset = (oldOffset + dy).coerceIn(-headerHeightPx, 0f)
                val consumed = newOffset - oldOffset
                headerOffsetPx = newOffset
                return Offset(0f, consumed)
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .nestedScroll(headerNestedScroll)
    ) {
        // Collapsible header containing all controls above the file list
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clipToBounds()
                .layout { measurable, constraints ->
                    val placeable = measurable.measure(constraints)
                    val fullHeight = placeable.height
                    if (headerHeightPx != fullHeight.toFloat()) {
                        headerHeightPx = fullHeight.toFloat()
                        headerOffsetPx = headerOffsetPx.coerceIn(-headerHeightPx, 0f)
                    }
                    val visibleHeight = (fullHeight + headerOffsetPx.roundToInt()).coerceIn(0, fullHeight)
                    layout(placeable.width, visibleHeight) {
                        placeable.placeRelative(0, headerOffsetPx.roundToInt())
                    }
                }
        ) {
            if (!hasAllFilesAccess) {
                StoragePermissionBanner(
                    onGrantClick = onGrantStorageAccess,
                    onPickFileClick = onOpenSafFile
                )
            }

            // Search + Filter + View mode + Sort row
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                OutlinedTextField(
                    value = searchQuery,
                    onValueChange = onSearchChange,
                    placeholder = {
                        Text(
                            stringResource(R.string.search_files_hint),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    },
                    leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                    trailingIcon = {
                        if (searchQuery.isNotEmpty()) {
                            IconButton(onClick = { onSearchChange("") }) {
                                Icon(Icons.Default.Clear, contentDescription = null)
                            }
                        }
                    },
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.weight(1f)
                )

                IconButton(onClick = onOpenFilterSheet) {
                    BadgedBox(
                        badge = {
                            if (fileFilterState.activeFilterCount > 0) {
                                Badge {
                                    Text("${fileFilterState.activeFilterCount}")
                                }
                            }
                        }
                    ) {
                        Icon(
                            Icons.Default.FilterList,
                            contentDescription = stringResource(R.string.filter_button)
                        )
                    }
                }

                IconButton(onClick = onToggleViewMode) {
                    Icon(
                        imageVector = if (globalSettings.browserViewMode == BrowserViewMode.GRID) {
                            Icons.AutoMirrored.Filled.ViewList
                        } else {
                            Icons.Default.GridView
                        },
                        contentDescription = if (globalSettings.browserViewMode == BrowserViewMode.GRID) {
                            stringResource(R.string.view_list)
                        } else {
                            stringResource(R.string.view_grid)
                        }
                    )
                }

                Box {
                    IconButton(onClick = { sortMenuOpen = true }) {
                        Icon(Icons.AutoMirrored.Filled.Sort, contentDescription = stringResource(R.string.sort_by))
                    }
                    DropdownMenu(expanded = sortMenuOpen, onDismissRequest = { sortMenuOpen = false }) {
                        SortOrder.entries.forEach { order ->
                            DropdownMenuItem(
                                text = {
                                    Text(
                                        text = sortLabel(order),
                                        fontWeight = if (order == globalSettings.sortOrder) FontWeight.Bold else FontWeight.Normal
                                    )
                                },
                                onClick = {
                                    sortMenuOpen = false
                                    onSortChange(order)
                                }
                            )
                        }
                    }
                }
            }

            // Quick-jump folder roots (Folders tab only)
            if (selectedTab == MainTab.FOLDERS) {
                LazyRow(
                    contentPadding = PaddingValues(horizontal = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.padding(bottom = 4.dp)
                ) {
                    items(builtInRoots, key = { it.id }) { root ->
                        val label = when (root.id) {
                            "storage" -> stringResource(R.string.root_internal_storage)
                            "downloads" -> stringResource(R.string.root_downloads)
                            "documents" -> stringResource(R.string.root_documents)
                            "pictures" -> stringResource(R.string.root_pictures)
                            "dcim" -> stringResource(R.string.root_dcim)
                            else -> root.customLabel ?: stringResource(R.string.root_sd_card)
                        }
                        FilterChip(
                            selected = !currentFolderIsSaf && currentFolderPath == root.pathOrUri,
                            onClick = { onSelectRoot(root.pathOrUri, false) },
                            label = { Text(label) }
                        )
                    }
                    items(bookmarkedFolders, key = { it.uriOrPath }) { bookmark ->
                        FilterChip(
                            selected = currentFolderPath == bookmark.uriOrPath,
                            onClick = { onSelectRoot(bookmark.uriOrPath, bookmark.isSafUri) },
                            label = { Text(bookmark.displayName) },
                            trailingIcon = {
                                Icon(
                                    imageVector = Icons.Default.Close,
                                    contentDescription = stringResource(R.string.remove_folder_shortcut),
                                    modifier = Modifier
                                        .size(16.dp)
                                        .clickable { onRemoveBookmarkedFolder(bookmark.uriOrPath) }
                                )
                            }
                        )
                    }
                    item {
                        AssistChip(
                            onClick = onAddFolderShortcut,
                            leadingIcon = { Icon(Icons.Default.Add, null, modifier = Modifier.size(16.dp)) },
                            label = { Text(stringResource(R.string.add_folder)) }
                        )
                    }
                }

                // Current folder path bar + Up + Bookmark + New folder
                Surface(
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 2.dp),
                    shape = RoundedCornerShape(10.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                    ) {
                        IconButton(onClick = onNavigateUp, modifier = Modifier.size(34.dp)) {
                            Icon(
                                Icons.AutoMirrored.Filled.ArrowBack,
                                contentDescription = stringResource(R.string.folder_up),
                                modifier = Modifier.size(18.dp)
                            )
                        }
                        Text(
                            text = if (currentFolderIsSaf) {
                                bookmarkedFolders.firstOrNull { it.uriOrPath == currentFolderPath }?.displayName
                                    ?: currentFolderPath
                            } else {
                                currentFolderPath.replace("/storage/emulated/0", stringResource(R.string.root_internal_storage))
                            },
                            style = MaterialTheme.typography.bodySmall,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        if (!currentFolderIsSaf || isCurrentFolderBookmarked) {
                            IconButton(onClick = onToggleCurrentFolderShortcut, modifier = Modifier.size(34.dp)) {
                                Icon(
                                    imageVector = if (isCurrentFolderBookmarked) {
                                        Icons.Default.Bookmark
                                    } else {
                                        Icons.Default.BookmarkBorder
                                    },
                                    contentDescription = stringResource(
                                        if (isCurrentFolderBookmarked) {
                                            R.string.remove_folder_shortcut
                                        } else {
                                            R.string.add_folder_shortcut_title
                                        }
                                    ),
                                    tint = if (isCurrentFolderBookmarked) {
                                        MaterialTheme.colorScheme.primary
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    },
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                        if (!currentFolderIsSaf) {
                            IconButton(onClick = { showNewFolderDialog = true }, modifier = Modifier.size(34.dp)) {
                                Icon(
                                    Icons.Default.CreateNewFolder,
                                    contentDescription = stringResource(R.string.create_folder),
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                        IconButton(onClick = onOpenSafFile, modifier = Modifier.size(34.dp)) {
                            Icon(
                                Icons.Default.FolderOpen,
                                contentDescription = stringResource(R.string.open_file_picker),
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                }
            }

            // File type filters + Whole-storage scope + Active Date/Size/Name filter chips
            LazyRow(
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                item {
                    FilterChip(
                        selected = fileFilterState.typeFilter == TypeFilter.ALL,
                        onClick = { onTypeFilterChange(TypeFilter.ALL) },
                        label = { Text(stringResource(R.string.filter_all)) }
                    )
                }
                item {
                    FilterChip(
                        selected = fileFilterState.typeFilter == TypeFilter.PDF,
                        onClick = { onTypeFilterChange(TypeFilter.PDF) },
                        label = { Text(stringResource(R.string.filter_pdf)) }
                    )
                }
                item {
                    FilterChip(
                        selected = fileFilterState.typeFilter == TypeFilter.IMAGE,
                        onClick = { onTypeFilterChange(TypeFilter.IMAGE) },
                        label = { Text(stringResource(R.string.filter_images)) }
                    )
                }
                item {
                    FilterChip(
                        selected = fileFilterState.typeFilter == TypeFilter.TEXT,
                        onClick = { onTypeFilterChange(TypeFilter.TEXT) },
                        label = { Text(stringResource(R.string.filter_text)) }
                    )
                }
                if (selectedTab == MainTab.FOLDERS) {
                    item {
                        val isWhole = fileFilterState.scope == FilterScope.WHOLE_STORAGE
                        FilterChip(
                            selected = isWhole,
                            onClick = {
                                onSetFilterScope(if (isWhole) FilterScope.CURRENT_FOLDER else FilterScope.WHOLE_STORAGE)
                            },
                            leadingIcon = {
                                Icon(
                                    imageVector = if (isWhole) Icons.Default.Storage else Icons.Default.Folder,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp)
                                )
                            },
                            label = {
                                Text(
                                    stringResource(
                                        if (isWhole) R.string.scope_whole_storage else R.string.scope_current_folder
                                    )
                                )
                            }
                        )
                    }
                }
                if (fileFilterState.dateFilter != DateFilter.ANY) {
                    item {
                        InputChip(
                            selected = true,
                            onClick = { onUpdateFileFilter { it.copy(dateFilter = DateFilter.ANY) } },
                            label = { Text(dateFilterLabel(fileFilterState.dateFilter)) },
                            trailingIcon = { Icon(Icons.Default.Close, null, Modifier.size(14.dp)) }
                        )
                    }
                }
                if (fileFilterState.sizeFilter != SizeFilter.ANY) {
                    item {
                        InputChip(
                            selected = true,
                            onClick = { onUpdateFileFilter { it.copy(sizeFilter = SizeFilter.ANY) } },
                            label = { Text(sizeFilterLabel(fileFilterState.sizeFilter)) },
                            trailingIcon = { Icon(Icons.Default.Close, null, Modifier.size(14.dp)) }
                        )
                    }
                }
                if (fileFilterState.nameFilter.isNotBlank()) {
                    item {
                        InputChip(
                            selected = true,
                            onClick = { onUpdateFileFilter { it.copy(nameFilter = "") } },
                            label = {
                                Text("${nameMatchLabel(fileFilterState.nameMatchMode)}: \"${fileFilterState.nameFilter}\"")
                            },
                            trailingIcon = { Icon(Icons.Default.Close, null, Modifier.size(14.dp)) }
                        )
                    }
                }
                if (fileFilterState.activeFilterCount > 1) {
                    item {
                        AssistChip(
                            onClick = onClearExtraFilters,
                            label = { Text(stringResource(R.string.clear_filters)) }
                        )
                    }
                }
            }

            if (isShowingWholeStorageFilterResults) {
                Surface(
                    color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.65f),
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 2.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Storage,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = stringResource(R.string.showing_whole_storage_results, items.size),
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Medium,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier.weight(1f)
                        )
                        TextButton(
                            onClick = { onSetFilterScope(FilterScope.CURRENT_FOLDER) },
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)
                        ) {
                            Text(
                                text = stringResource(R.string.scope_current_folder),
                                style = MaterialTheme.typography.labelSmall
                            )
                        }
                    }
                }
            }

            // Deduplication banner + item count
            if (duplicateAnalysis.groups.isNotEmpty() || selectedTab == MainTab.ALL_FILES || isCheckingDuplicates) {
                Surface(
                    color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.55f),
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 4.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = when {
                                    isCheckingDuplicates && duplicateAnalysis.groups.isEmpty() ->
                                        stringResource(R.string.checking_duplicates_status)
                                    globalSettings.hideDuplicates && duplicateAnalysis.hiddenPaths.isNotEmpty() ->
                                        stringResource(R.string.duplicates_hidden_banner, duplicateAnalysis.hiddenPaths.size)
                                    duplicateAnalysis.groups.isNotEmpty() ->
                                        stringResource(R.string.duplicates_found_banner, duplicateAnalysis.groups.size)
                                    else ->
                                        stringResource(R.string.hide_duplicates_toggle)
                                },
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Medium
                            )
                            Text(
                                text = stringResource(R.string.files_count_label, items.count { !it.isDirectory }),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        if (duplicateAnalysis.groups.isNotEmpty()) {
                            TextButton(onClick = onOpenDuplicatesDialog) {
                                Text(stringResource(R.string.manage_duplicates))
                            }
                        }
                        Switch(
                            checked = globalSettings.hideDuplicates,
                            onCheckedChange = onToggleHideDuplicates
                        )
                    }
                }
            }
        }

        // Scrollable File List / Grid Area
        if (isLoading && items.isEmpty()) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    CircularProgressIndicator()
                    Spacer(Modifier.height(10.dp))
                    Text(stringResource(R.string.loading_files), style = MaterialTheme.typography.bodyMedium)
                }
            }
        } else if (items.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(24.dp),
                contentAlignment = Alignment.Center
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        text = when (selectedTab) {
                            MainTab.FAVORITES -> stringResource(R.string.empty_favorites_title)
                            MainTab.ALL_FILES -> stringResource(R.string.empty_all_files_title)
                            else -> stringResource(R.string.empty_folder_title)
                        },
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = if (selectedTab == MainTab.FAVORITES) {
                            stringResource(R.string.empty_favorites_subtitle)
                        } else {
                            stringResource(R.string.empty_folder_subtitle)
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(Modifier.height(14.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (fileFilterState.hasActiveFilters) {
                            OutlinedButton(onClick = {
                                onTypeFilterChange(TypeFilter.ALL)
                                onClearExtraFilters()
                            }) {
                                Text(stringResource(R.string.clear_filters))
                            }
                        }
                        OutlinedButton(onClick = onOpenSafFile) {
                            Icon(Icons.Default.FolderOpen, null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(stringResource(R.string.open_file_picker))
                        }
                    }
                }
            }
        } else {
            val bookmarkedPaths = remember(bookmarkedFolders) {
                bookmarkedFolders.map { FileDeduplicator.canonicalizePath(it.uriOrPath) }.toSet()
            }
            if (globalSettings.browserViewMode == BrowserViewMode.GRID) {
                LazyVerticalGrid(
                    columns = GridCells.Adaptive(minSize = 152.dp),
                    contentPadding = PaddingValues(12.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.fillMaxSize()
                ) {
                    items(items, key = { it.stableKey }) { item ->
                        val isFolderBookmarked = item.isDirectory &&
                            FileDeduplicator.canonicalizePath(item.canonicalPath) in bookmarkedPaths
                        FileGridCard(
                            item = item,
                            thumbnailEngine = thumbnailEngine,
                            onClick = { onItemClick(item) },
                            onOpenSeparateWindow = { onOpenSeparateWindow(item) },
                            onOpenSettings = { onOpenFileSettings(item) },
                            onToggleFavorite = { onToggleFavorite(item) },
                            onRegeneratePreview = { onRegeneratePreview(item) },
                            onRename = { renameTarget = item },
                            onDuplicate = { onDuplicateItem(item) },
                            onShare = { onShareItem(item) },
                            onInfo = { infoTarget = item },
                            onDelete = { deleteTarget = item },
                            onDeleteDuplicates = { onItemDuplicatesClick(item, onDeleteItemDuplicates) },
                            isBookmarked = isFolderBookmarked,
                            onToggleFolderShortcut = { onToggleFolderItemShortcut(item) }
                        )
                    }
                }
            } else {
                LazyColumn(
                    contentPadding = PaddingValues(12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxSize()
                ) {
                    items(items, key = { it.stableKey }) { item ->
                        val isFolderBookmarked = item.isDirectory &&
                            FileDeduplicator.canonicalizePath(item.canonicalPath) in bookmarkedPaths
                        FileListRow(
                            item = item,
                            thumbnailEngine = thumbnailEngine,
                            onClick = { onItemClick(item) },
                            onOpenSeparateWindow = { onOpenSeparateWindow(item) },
                            onOpenSettings = { onOpenFileSettings(item) },
                            onToggleFavorite = { onToggleFavorite(item) },
                            onRegeneratePreview = { onRegeneratePreview(item) },
                            onRename = { renameTarget = item },
                            onDuplicate = { onDuplicateItem(item) },
                            onShare = { onShareItem(item) },
                            onInfo = { infoTarget = item },
                            onDelete = { deleteTarget = item },
                            onDeleteDuplicates = { onItemDuplicatesClick(item, onDeleteItemDuplicates) },
                            isBookmarked = isFolderBookmarked,
                            onToggleFolderShortcut = { onToggleFolderItemShortcut(item) }
                        )
                    }
                }
            }
        }
    }

    if (showNewFolderDialog) {
        var folderName by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showNewFolderDialog = false },
            title = { Text(stringResource(R.string.create_folder)) },
            text = {
                OutlinedTextField(
                    value = folderName,
                    onValueChange = { folderName = it },
                    label = { Text(stringResource(R.string.folder_name_hint)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        onCreateFolder(folderName)
                        showNewFolderDialog = false
                    },
                    enabled = folderName.isNotBlank()
                ) {
                    Text(stringResource(R.string.create))
                }
            },
            dismissButton = {
                TextButton(onClick = { showNewFolderDialog = false }) {
                    Text(stringResource(R.string.cancel))
                }
            }
        )
    }

    renameTarget?.let { target ->
        RenameFileDialog(
            item = target,
            onDismiss = { renameTarget = null },
            onConfirm = { newName ->
                onRenameItem(target, newName)
                renameTarget = null
            }
        )
    }

    deleteTarget?.let { target ->
        DeleteConfirmDialog(
            item = target,
            onDismiss = { deleteTarget = null },
            onConfirm = {
                onDeleteItem(target)
                deleteTarget = null
            }
        )
    }

    infoTarget?.let { target ->
        FileInfoDialog(item = target, onDismiss = { infoTarget = null })
    }
}

private inline fun onItemDuplicatesClick(
    item: DocumentFileItem,
    callback: (DocumentFileItem) -> Unit
) {
    callback(item)
}

@Composable
private fun StoragePermissionBanner(
    onGrantClick: () -> Unit,
    onPickFileClick: () -> Unit
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 6.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    Icons.Default.Shield,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onPrimaryContainer
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = stringResource(R.string.storage_permission_title),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onPrimaryContainer
                )
            }
            Spacer(Modifier.height(4.dp))
            Text(
                text = stringResource(R.string.storage_permission_desc),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onPrimaryContainer
            )
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = onGrantClick) {
                    Text(stringResource(R.string.grant_storage_access))
                }
                OutlinedButton(onClick = onPickFileClick) {
                    Text(stringResource(R.string.open_file_picker))
                }
            }
        }
    }
}

@Composable
private fun sortLabel(order: SortOrder): String = when (order) {
    SortOrder.NAME_ASC -> stringResource(R.string.sort_name_asc)
    SortOrder.NAME_DESC -> stringResource(R.string.sort_name_desc)
    SortOrder.DATE_DESC -> stringResource(R.string.sort_date_desc)
    SortOrder.DATE_ASC -> stringResource(R.string.sort_date_asc)
    SortOrder.SIZE_DESC -> stringResource(R.string.sort_size_desc)
    SortOrder.SIZE_ASC -> stringResource(R.string.sort_size_asc)
    SortOrder.TYPE_ASC -> stringResource(R.string.sort_type_asc)
}
