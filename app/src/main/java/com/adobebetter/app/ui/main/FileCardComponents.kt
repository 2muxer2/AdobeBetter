package com.adobebetter.app.ui.main

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.BookmarkAdd
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.DriveFileRenameOutline
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PictureAsPdf
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.outlined.StarBorder
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.adobebetter.app.R
import com.adobebetter.app.data.model.DocumentFileItem
import com.adobebetter.app.data.model.DocumentType
import com.adobebetter.app.engine.thumbnail.ThumbnailEngine
import com.adobebetter.app.ui.theme.formatFileSize
import com.adobebetter.app.ui.theme.formatTimestamp

@Composable
fun FileGridCard(
    item: DocumentFileItem,
    thumbnailEngine: ThumbnailEngine,
    onClick: () -> Unit,
    onOpenSeparateWindow: () -> Unit,
    onOpenSettings: () -> Unit,
    onToggleFavorite: () -> Unit,
    onRegeneratePreview: () -> Unit,
    onRename: () -> Unit,
    onDuplicate: () -> Unit,
    onShare: () -> Unit,
    onInfo: () -> Unit,
    onDelete: () -> Unit,
    onDeleteDuplicates: () -> Unit,
    isBookmarked: Boolean = false,
    onToggleFolderShortcut: () -> Unit = {}
) {
    var menuExpanded by remember { mutableStateOf(false) }

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)
    ) {
        Column {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(0.82f)
                    .background(MaterialTheme.colorScheme.surfaceVariant)
            ) {
                if (item.isDirectory) {
                    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Default.Folder,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(60.dp)
                        )
                    }
                } else {
                    ThumbnailPreviewBox(
                        item = item,
                        thumbnailEngine = thumbnailEngine,
                        targetWidthPx = 320,
                        modifier = Modifier.fillMaxSize()
                    )
                }

                // Top-left badges: type, duplicate count, custom settings gear
                Row(
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(6.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    if (!item.isDirectory) {
                        SmallPillBadge(
                            text = item.name.substringAfterLast('.', item.type.name).uppercase().take(4),
                            bgColor = when (item.type) {
                                DocumentType.PDF -> Color(0xFFB71C1C)
                                DocumentType.IMAGE -> Color(0xFF1565C0)
                                DocumentType.TEXT -> Color(0xFF2E7D32)
                                DocumentType.UNKNOWN -> Color(0xFF546E7A)
                            }
                        )
                    }
                    if (item.duplicateGroupSize > 1) {
                        SmallPillBadge(
                            text = stringResource(R.string.duplicate_badge, item.duplicateGroupSize),
                            bgColor = Color(0xFFE65100)
                        )
                    }
                    if (item.hasCustomSettings) {
                        Surface(
                            shape = RoundedCornerShape(6.dp),
                            color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.94f)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Settings,
                                contentDescription = stringResource(R.string.custom_settings_badge),
                                tint = MaterialTheme.colorScheme.onSecondaryContainer,
                                modifier = Modifier
                                    .padding(3.dp)
                                    .size(12.dp)
                            )
                        }
                    }
                }

                if (!item.isDirectory) {
                    IconButton(
                        onClick = onToggleFavorite,
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(2.dp)
                            .size(32.dp)
                    ) {
                        Icon(
                            imageVector = if (item.isFavorite) Icons.Filled.Star else Icons.Outlined.StarBorder,
                            contentDescription = stringResource(R.string.action_favorite),
                            tint = if (item.isFavorite) Color(0xFFFFB300) else Color.White,
                            modifier = Modifier
                                .background(Color.Black.copy(alpha = 0.35f), RoundedCornerShape(16.dp))
                                .padding(4.dp)
                                .size(18.dp)
                        )
                    }
                }
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 10.dp, end = 2.dp, top = 8.dp, bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (item.isPinned) {
                            Icon(
                                imageVector = Icons.Default.PushPin,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier
                                    .padding(end = 3.dp)
                                    .size(13.dp)
                            )
                        }
                        Text(
                            text = item.displayName,
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = if (item.isDirectory) {
                            if (item.childCount >= 0) {
                                stringResource(R.string.folder_items_count, item.childCount)
                            } else {
                                stringResource(R.string.folder_label)
                            }
                        } else {
                            formatFileSize(item.sizeBytes)
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1
                    )
                }

                Box {
                    IconButton(onClick = { menuExpanded = true }) {
                        Icon(
                            imageVector = Icons.Default.MoreVert,
                            contentDescription = null,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                    FileActionsDropdown(
                        expanded = menuExpanded,
                        item = item,
                        isBookmarked = isBookmarked,
                        onDismiss = { menuExpanded = false },
                        onOpenSeparateWindow = onOpenSeparateWindow,
                        onOpenSettings = onOpenSettings,
                        onRegeneratePreview = onRegeneratePreview,
                        onRename = onRename,
                        onDuplicate = onDuplicate,
                        onShare = onShare,
                        onInfo = onInfo,
                        onDelete = onDelete,
                        onDeleteDuplicates = onDeleteDuplicates,
                        onToggleFolderShortcut = onToggleFolderShortcut
                    )
                }
            }
        }
    }
}

@Composable
fun FileListRow(
    item: DocumentFileItem,
    thumbnailEngine: ThumbnailEngine,
    onClick: () -> Unit,
    onOpenSeparateWindow: () -> Unit,
    onOpenSettings: () -> Unit,
    onToggleFavorite: () -> Unit,
    onRegeneratePreview: () -> Unit,
    onRename: () -> Unit,
    onDuplicate: () -> Unit,
    onShare: () -> Unit,
    onInfo: () -> Unit,
    onDelete: () -> Unit,
    onDeleteDuplicates: () -> Unit,
    isBookmarked: Boolean = false,
    onToggleFolderShortcut: () -> Unit = {}
) {
    var menuExpanded by remember { mutableStateOf(false) }

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surface,
        tonalElevation = 1.dp
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(54.dp, 68.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant),
                contentAlignment = Alignment.Center
            ) {
                if (item.isDirectory) {
                    Icon(
                        imageVector = Icons.Default.Folder,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(34.dp)
                    )
                } else {
                    ThumbnailPreviewBox(
                        item = item,
                        thumbnailEngine = thumbnailEngine,
                        targetWidthPx = 180,
                        modifier = Modifier.fillMaxSize()
                    )
                }
            }

            Spacer(Modifier.width(12.dp))

            Column(modifier = Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (item.isPinned) {
                        Icon(
                            imageVector = Icons.Default.PushPin,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier
                                .padding(end = 4.dp)
                                .size(14.dp)
                        )
                    }
                    Text(
                        text = item.displayName,
                        style = MaterialTheme.typography.bodyLarge,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                }
                Spacer(Modifier.height(3.dp))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = if (item.isDirectory) {
                            if (item.childCount >= 0) {
                                stringResource(R.string.folder_items_count, item.childCount)
                            } else {
                                stringResource(R.string.folder_label)
                            }
                        } else {
                            "${formatFileSize(item.sizeBytes)} · ${formatTimestamp(item.lastModified)}"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                    if (item.duplicateGroupSize > 1) {
                        SmallPillBadge(
                            text = stringResource(R.string.duplicate_badge, item.duplicateGroupSize),
                            bgColor = Color(0xFFE65100)
                        )
                    }
                    if (item.hasCustomSettings) {
                        SmallPillBadge(
                            text = stringResource(R.string.custom_settings_badge),
                            bgColor = MaterialTheme.colorScheme.secondary
                        )
                    }
                }
            }

            if (!item.isDirectory) {
                IconButton(onClick = onToggleFavorite) {
                    Icon(
                        imageVector = if (item.isFavorite) Icons.Filled.Star else Icons.Outlined.StarBorder,
                        contentDescription = stringResource(R.string.action_favorite),
                        tint = if (item.isFavorite) Color(0xFFFFB300) else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            Box {
                IconButton(onClick = { menuExpanded = true }) {
                    Icon(imageVector = Icons.Default.MoreVert, contentDescription = null)
                }
                FileActionsDropdown(
                    expanded = menuExpanded,
                    item = item,
                    isBookmarked = isBookmarked,
                    onDismiss = { menuExpanded = false },
                    onOpenSeparateWindow = onOpenSeparateWindow,
                    onOpenSettings = onOpenSettings,
                    onRegeneratePreview = onRegeneratePreview,
                    onRename = onRename,
                    onDuplicate = onDuplicate,
                    onShare = onShare,
                    onInfo = onInfo,
                    onDelete = onDelete,
                    onDeleteDuplicates = onDeleteDuplicates,
                    onToggleFolderShortcut = onToggleFolderShortcut
                )
            }
        }
    }
}

@Composable
private fun ThumbnailPreviewBox(
    item: DocumentFileItem,
    thumbnailEngine: ThumbnailEngine,
    targetWidthPx: Int,
    modifier: Modifier = Modifier
) {
    var bmp by remember(item.stableKey, item.lastModified, item.sizeBytes) {
        mutableStateOf<Bitmap?>(null)
    }
    LaunchedEffect(item.stableKey, item.lastModified, item.sizeBytes, targetWidthPx) {
        bmp = thumbnailEngine.getThumbnail(item, targetWidthPx)
    }

    val currentBmp = bmp
    if (currentBmp != null && !currentBmp.isRecycled) {
        Image(
            bitmap = currentBmp.asImageBitmap(),
            contentDescription = item.displayName,
            contentScale = ContentScale.Crop,
            modifier = modifier
        )
    } else {
        Box(modifier = modifier, contentAlignment = Alignment.Center) {
            Icon(
                imageVector = when (item.type) {
                    DocumentType.PDF -> Icons.Default.PictureAsPdf
                    DocumentType.IMAGE -> Icons.Default.Image
                    else -> Icons.Default.Description
                },
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f),
                modifier = Modifier.size(34.dp)
            )
        }
    }
}

@Composable
private fun SmallPillBadge(text: String, bgColor: Color) {
    Surface(
        shape = RoundedCornerShape(6.dp),
        color = bgColor
    ) {
        Text(
            text = text,
            color = Color.White,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp)
        )
    }
}

@Composable
private fun FileActionsDropdown(
    expanded: Boolean,
    item: DocumentFileItem,
    isBookmarked: Boolean,
    onDismiss: () -> Unit,
    onOpenSeparateWindow: () -> Unit,
    onOpenSettings: () -> Unit,
    onRegeneratePreview: () -> Unit,
    onRename: () -> Unit,
    onDuplicate: () -> Unit,
    onShare: () -> Unit,
    onInfo: () -> Unit,
    onDelete: () -> Unit,
    onDeleteDuplicates: () -> Unit,
    onToggleFolderShortcut: () -> Unit
) {
    DropdownMenu(expanded = expanded, onDismissRequest = onDismiss) {
        if (item.isDirectory) {
            if (!item.isSafUri) {
                DropdownMenuItem(
                    text = {
                        Text(
                            stringResource(
                                if (isBookmarked) {
                                    R.string.remove_folder_shortcut
                                } else {
                                    R.string.add_folder_shortcut_title
                                }
                            )
                        )
                    },
                    leadingIcon = {
                        Icon(
                            imageVector = if (isBookmarked) Icons.Default.Bookmark else Icons.Default.BookmarkAdd,
                            contentDescription = null,
                            tint = if (isBookmarked) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
                        )
                    },
                    onClick = {
                        onDismiss()
                        onToggleFolderShortcut()
                    }
                )
            }
            DropdownMenuItem(
                text = { Text(stringResource(R.string.action_rename)) },
                leadingIcon = { Icon(Icons.Default.DriveFileRenameOutline, null) },
                onClick = { onDismiss(); onRename() }
            )
            DropdownMenuItem(
                text = { Text(stringResource(R.string.action_delete), color = MaterialTheme.colorScheme.error) },
                leadingIcon = { Icon(Icons.Default.Delete, null, tint = MaterialTheme.colorScheme.error) },
                onClick = { onDismiss(); onDelete() }
            )
            return@DropdownMenu
        }
        DropdownMenuItem(
            text = { Text(stringResource(R.string.action_open_window)) },
            leadingIcon = { Icon(Icons.AutoMirrored.Filled.OpenInNew, null) },
            onClick = { onDismiss(); onOpenSeparateWindow() }
        )
        DropdownMenuItem(
            text = { Text(stringResource(R.string.action_file_settings)) },
            leadingIcon = { Icon(Icons.Default.Settings, null) },
            onClick = { onDismiss(); onOpenSettings() }
        )
        if (item.duplicateGroupSize > 1) {
            DropdownMenuItem(
                text = {
                    Text(
                        text = stringResource(R.string.action_delete_duplicates, item.duplicateGroupSize - 1),
                        color = MaterialTheme.colorScheme.error,
                        fontWeight = FontWeight.SemiBold
                    )
                },
                leadingIcon = {
                    Icon(Icons.Default.DeleteSweep, null, tint = MaterialTheme.colorScheme.error)
                },
                onClick = { onDismiss(); onDeleteDuplicates() }
            )
        }
        DropdownMenuItem(
            text = { Text(stringResource(R.string.action_regenerate_preview)) },
            leadingIcon = { Icon(Icons.Default.Refresh, null) },
            onClick = { onDismiss(); onRegeneratePreview() }
        )
        DropdownMenuItem(
            text = { Text(stringResource(R.string.action_rename)) },
            leadingIcon = { Icon(Icons.Default.DriveFileRenameOutline, null) },
            onClick = { onDismiss(); onRename() }
        )
        if (!item.isSafUri) {
            DropdownMenuItem(
                text = { Text(stringResource(R.string.action_duplicate_file)) },
                leadingIcon = { Icon(Icons.Default.ContentCopy, null) },
                onClick = { onDismiss(); onDuplicate() }
            )
        }
        DropdownMenuItem(
            text = { Text(stringResource(R.string.action_share)) },
            leadingIcon = { Icon(Icons.Default.Share, null) },
            onClick = { onDismiss(); onShare() }
        )
        DropdownMenuItem(
            text = { Text(stringResource(R.string.action_info)) },
            leadingIcon = { Icon(Icons.Default.Info, null) },
            onClick = { onDismiss(); onInfo() }
        )
        DropdownMenuItem(
            text = { Text(stringResource(R.string.action_delete), color = MaterialTheme.colorScheme.error) },
            leadingIcon = { Icon(Icons.Default.Delete, null, tint = MaterialTheme.colorScheme.error) },
            onClick = { onDismiss(); onDelete() }
        )
    }
}

@Composable
fun RenameFileDialog(
    item: DocumentFileItem,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit
) {
    var name by remember { mutableStateOf(item.name) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.rename_dialog_title)) },
        text = {
            OutlinedTextField(
                value = name,
                onValueChange = { name = it },
                label = { Text(stringResource(R.string.new_name_hint)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
        },
        confirmButton = {
            TextButton(
                onClick = { onConfirm(name) },
                enabled = name.isNotBlank() && name != item.name
            ) {
                Text(stringResource(R.string.apply))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) }
        }
    )
}

@Composable
fun DeleteConfirmDialog(
    item: DocumentFileItem,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.delete_confirm_title)) },
        text = { Text(stringResource(R.string.delete_confirm_message, item.displayName)) },
        confirmButton = {
            TextButton(onClick = onConfirm) {
                Text(stringResource(R.string.action_delete), color = MaterialTheme.colorScheme.error)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) }
        }
    )
}

@Composable
fun FileInfoDialog(
    item: DocumentFileItem,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.file_info_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                InfoRow(stringResource(R.string.file_info_path), item.canonicalPath)
                InfoRow(stringResource(R.string.file_info_size), formatFileSize(item.sizeBytes))
                InfoRow(stringResource(R.string.file_info_type), item.type.name)
                InfoRow(stringResource(R.string.file_info_modified), formatTimestamp(item.lastModified))
                if (!item.contentHash.isNullOrBlank()) {
                    InfoRow(stringResource(R.string.file_info_hash), item.contentHash)
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.close)) }
        }
    )
}

@Composable
private fun InfoRow(label: String, value: String) {
    Column {
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
        Text(value, style = MaterialTheme.typography.bodySmall)
    }
}
