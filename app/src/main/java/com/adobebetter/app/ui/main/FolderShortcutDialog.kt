package com.adobebetter.app.ui.main

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.BookmarkAdd
import androidx.compose.material.icons.filled.BookmarkBorder
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.adobebetter.app.R
import com.adobebetter.app.data.repository.FileDeduplicator
import com.adobebetter.app.data.repository.StorageRootShortcut
import java.io.File

@Composable
fun FolderShortcutDialog(
    initialFolderPath: String,
    storageRoots: List<StorageRootShortcut>,
    bookmarkedPaths: Set<String>,
    listSubdirectories: suspend (String) -> List<File>,
    onAddShortcut: (String) -> Unit,
    onRemoveShortcut: (String) -> Unit,
    onPickExternalSystem: () -> Unit,
    onDismiss: () -> Unit
) {
    val defaultRootPath = remember(storageRoots) {
        storageRoots.firstOrNull()?.pathOrUri ?: "/storage/emulated/0"
    }
    val initialCanonical = remember(initialFolderPath, defaultRootPath) {
        val candidate = FileDeduplicator.canonicalizePath(initialFolderPath)
        val matchesRoot = storageRoots.any { candidate.startsWith(FileDeduplicator.canonicalizePath(it.pathOrUri)) }
        if (matchesRoot && File(candidate).isDirectory) candidate else defaultRootPath
    }

    var browsingPath by remember { mutableStateOf(initialCanonical) }
    var subfolders by remember { mutableStateOf<List<File>>(emptyList()) }
    var isLoading by remember { mutableStateOf(true) }

    val activeRoot = remember(browsingPath, storageRoots) {
        storageRoots
            .filter { browsingPath.startsWith(FileDeduplicator.canonicalizePath(it.pathOrUri)) }
            .maxByOrNull { it.pathOrUri.length }
            ?: storageRoots.firstOrNull()
    }
    val canGoUp = remember(browsingPath, activeRoot) {
        val rootPath = activeRoot?.pathOrUri?.let { FileDeduplicator.canonicalizePath(it) } ?: "/"
        FileDeduplicator.canonicalizePath(browsingPath) != rootPath
    }
    val isCurrentBookmarked = FileDeduplicator.canonicalizePath(browsingPath) in bookmarkedPaths

    LaunchedEffect(browsingPath) {
        isLoading = true
        subfolders = listSubdirectories(browsingPath)
        isLoading = false
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth(0.94f)
                .heightIn(min = 380.dp, max = 580.dp),
            shape = RoundedCornerShape(20.dp),
            color = MaterialTheme.colorScheme.surface,
            tonalElevation = 6.dp
        ) {
            Column(modifier = Modifier.fillMaxSize()) {
                // Header
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 16.dp, end = 8.dp, top = 12.dp, bottom = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Default.BookmarkAdd,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary
                    )
                    Spacer(Modifier.width(10.dp))
                    Text(
                        text = stringResource(R.string.add_folder_shortcut_title),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.weight(1f)
                    )
                    IconButton(onClick = onDismiss) {
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = stringResource(R.string.close)
                        )
                    }
                }

                // Storage roots selector (Internal Storage / SD Cards)
                if (storageRoots.size > 1) {
                    LazyRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 4.dp)
                    ) {
                        items(storageRoots, key = { it.id }) { root ->
                            val label = if (root.id == "storage") {
                                stringResource(R.string.root_internal_storage)
                            } else {
                                root.customLabel ?: stringResource(R.string.root_sd_card)
                            }
                            FilterChip(
                                selected = activeRoot?.pathOrUri == root.pathOrUri,
                                onClick = {
                                    browsingPath = FileDeduplicator.canonicalizePath(root.pathOrUri)
                                },
                                label = { Text(label) }
                            )
                        }
                    }
                }

                // Breadcrumb + Up button
                Surface(
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 6.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 4.dp)
                    ) {
                        IconButton(
                            onClick = {
                                val parent = File(browsingPath).parentFile?.absolutePath
                                if (parent != null) {
                                    browsingPath = FileDeduplicator.canonicalizePath(parent)
                                }
                            },
                            enabled = canGoUp,
                            modifier = Modifier.size(34.dp)
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                                contentDescription = stringResource(R.string.folder_up),
                                modifier = Modifier.size(18.dp)
                            )
                        }
                        Text(
                            text = browsingPath.replace(
                                "/storage/emulated/0",
                                stringResource(R.string.root_internal_storage)
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }

                HorizontalDivider()

                // Subfolders list (tap folder to open any depth, even if it has subfolders)
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                ) {
                    if (isLoading) {
                        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            CircularProgressIndicator(modifier = Modifier.size(32.dp))
                        }
                    } else if (subfolders.isEmpty()) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(20.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = stringResource(R.string.no_subfolders_label),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    } else {
                        LazyColumn(modifier = Modifier.fillMaxSize()) {
                            items(subfolders, key = { it.absolutePath }) { folder ->
                                val folderCanonical = FileDeduplicator.canonicalizePath(folder.absolutePath)
                                val bookmarked = folderCanonical in bookmarkedPaths
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable { browsingPath = folderCanonical }
                                        .padding(horizontal = 14.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Folder,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(28.dp)
                                    )
                                    Spacer(Modifier.width(12.dp))
                                    Text(
                                        text = folder.name,
                                        style = MaterialTheme.typography.bodyLarge,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f)
                                    )
                                    IconButton(
                                        onClick = {
                                            if (bookmarked) {
                                                onRemoveShortcut(folderCanonical)
                                            } else {
                                                onAddShortcut(folderCanonical)
                                            }
                                        },
                                        modifier = Modifier.size(36.dp)
                                    ) {
                                        Icon(
                                            imageVector = if (bookmarked) {
                                                Icons.Default.Bookmark
                                            } else {
                                                Icons.Default.BookmarkBorder
                                            },
                                            contentDescription = if (bookmarked) {
                                                stringResource(R.string.remove_folder_shortcut)
                                            } else {
                                                stringResource(R.string.add_current_folder_shortcut)
                                            },
                                            tint = if (bookmarked) {
                                                MaterialTheme.colorScheme.primary
                                            } else {
                                                MaterialTheme.colorScheme.onSurfaceVariant
                                            }
                                        )
                                    }
                                    Icon(
                                        imageVector = Icons.Default.ChevronRight,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                HorizontalDivider(thickness = 0.5.dp)
                            }
                        }
                    }
                }

                HorizontalDivider()

                // Action footer: Add Current Folder + System SAF Picker fallback
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Button(
                        onClick = {
                            if (isCurrentBookmarked) {
                                onRemoveShortcut(FileDeduplicator.canonicalizePath(browsingPath))
                            } else {
                                onAddShortcut(FileDeduplicator.canonicalizePath(browsingPath))
                                onDismiss()
                            }
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(
                            imageVector = if (isCurrentBookmarked) Icons.Default.Bookmark else Icons.Default.BookmarkAdd,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = if (isCurrentBookmarked) {
                                stringResource(R.string.remove_folder_shortcut)
                            } else {
                                stringResource(R.string.add_current_folder_shortcut)
                            }
                        )
                    }
                    OutlinedButton(
                        onClick = {
                            onDismiss()
                            onPickExternalSystem()
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(
                            imageVector = Icons.Default.FolderOpen,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(stringResource(R.string.pick_external_folder_system))
                    }
                }
            }
        }
    }
}
