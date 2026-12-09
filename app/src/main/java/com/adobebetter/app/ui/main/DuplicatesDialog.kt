package com.adobebetter.app.ui.main

import android.graphics.Bitmap
import android.net.Uri
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.PictureAsPdf
import androidx.compose.material.icons.filled.ZoomIn
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.adobebetter.app.R
import com.adobebetter.app.data.model.DocumentFileItem
import com.adobebetter.app.data.model.DocumentType
import com.adobebetter.app.data.repository.DuplicateAnalysis
import com.adobebetter.app.data.repository.DuplicateGroup
import com.adobebetter.app.data.repository.FileDeduplicator
import com.adobebetter.app.data.repository.FileFingerprintEntry
import com.adobebetter.app.engine.thumbnail.ThumbnailEngine
import com.adobebetter.app.ui.theme.formatFileSize
import com.adobebetter.app.ui.theme.formatTimestamp
import java.io.File

@Composable
fun DuplicatesDialog(
    analysis: DuplicateAnalysis,
    thumbnailEngine: ThumbnailEngine,
    onDeleteCopy: (String) -> Unit,
    onOpenFile: (DocumentFileItem) -> Unit,
    onDismiss: () -> Unit
) {
    var enlargedItem by remember { mutableStateOf<DocumentFileItem?>(null) }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            shape = RoundedCornerShape(20.dp),
            tonalElevation = 6.dp,
            modifier = Modifier
                .fillMaxWidth(0.94f)
                .heightIn(max = 680.dp)
        ) {
            Column(modifier = Modifier.padding(16.dp)) {
                // Header with prominent Close (X) button
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = stringResource(R.string.duplicates_dialog_title),
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.weight(1f)
                    )
                    IconButton(onClick = onDismiss) {
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = stringResource(R.string.close)
                        )
                    }
                }

                if (analysis.groups.isEmpty()) {
                    Text(
                        text = stringResource(R.string.no_duplicates_found),
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.padding(vertical = 20.dp)
                    )
                } else {
                    Text(
                        text = stringResource(R.string.duplicates_dialog_subtitle),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = stringResource(R.string.preview_tap_to_enlarge),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                        fontWeight = FontWeight.Medium
                    )
                    Spacer(Modifier.height(10.dp))

                    LazyColumn(
                        modifier = Modifier
                            .weight(1f, fill = false)
                            .fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        items(analysis.groups, key = { it.sha256 }) { group ->
                            val primaryEntry = group.entries.firstOrNull { it.canonicalPath == group.primaryPath }
                                ?: group.entries.first()
                            val previewItem = remember(primaryEntry.canonicalPath, primaryEntry.lastModified) {
                                entryToPreviewItem(primaryEntry)
                            }

                            Surface(
                                shape = RoundedCornerShape(14.dp),
                                tonalElevation = 2.dp,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(modifier = Modifier.padding(10.dp)) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        DuplicatePreviewThumb(
                                            item = previewItem,
                                            thumbnailEngine = thumbnailEngine,
                                            onClick = { enlargedItem = previewItem }
                                        )
                                        Spacer(Modifier.width(12.dp))
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = primaryEntry.name,
                                                style = MaterialTheme.typography.titleSmall,
                                                fontWeight = FontWeight.Bold,
                                                maxLines = 2,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                            Spacer(Modifier.height(3.dp))
                                            Text(
                                                text = "${formatFileSize(group.sizeBytes)} · ${group.entries.size}×",
                                                style = MaterialTheme.typography.labelMedium,
                                                color = MaterialTheme.colorScheme.primary,
                                                fontWeight = FontWeight.SemiBold
                                            )
                                        }
                                    }

                                    Spacer(Modifier.height(8.dp))
                                    HorizontalDivider()
                                    Spacer(Modifier.height(6.dp))

                                    group.entries.forEach { entry ->
                                        val isPrimary = entry.canonicalPath == group.primaryPath
                                        val entryPreviewItem = remember(entry.canonicalPath, entry.lastModified) {
                                            entryToPreviewItem(entry)
                                        }
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .clickable { enlargedItem = entryPreviewItem }
                                                .padding(vertical = 4.dp)
                                        ) {
                                            Column(modifier = Modifier.weight(1f)) {
                                                if (isPrimary) {
                                                    Text(
                                                        text = stringResource(R.string.duplicate_original_tag),
                                                        style = MaterialTheme.typography.labelSmall,
                                                        color = MaterialTheme.colorScheme.primary,
                                                        fontWeight = FontWeight.Bold
                                                    )
                                                }
                                                Text(
                                                    text = entry.canonicalPath,
                                                    style = MaterialTheme.typography.bodySmall
                                                )
                                                Text(
                                                    text = formatTimestamp(entry.lastModified),
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                                )
                                            }
                                            if (!isPrimary) {
                                                IconButton(onClick = { onDeleteCopy(entry.canonicalPath) }) {
                                                    Icon(
                                                        Icons.Default.Delete,
                                                        contentDescription = stringResource(R.string.delete_copy),
                                                        tint = MaterialTheme.colorScheme.error
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                Spacer(Modifier.height(10.dp))
                Row(
                    horizontalArrangement = Arrangement.End,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Button(onClick = onDismiss) {
                        Text(stringResource(R.string.close))
                    }
                }
            }
        }
    }

    enlargedItem?.let { item ->
        DuplicateFullPreviewDialog(
            item = item,
            thumbnailEngine = thumbnailEngine,
            onOpenFile = {
                enlargedItem = null
                onOpenFile(item)
            },
            onDismiss = { enlargedItem = null }
        )
    }
}

@Composable
fun FileDuplicateDeleteDialog(
    targetItem: DocumentFileItem,
    group: DuplicateGroup,
    thumbnailEngine: ThumbnailEngine,
    onDeletePaths: (List<String>) -> Unit,
    onOpenFile: (DocumentFileItem) -> Unit,
    onDismiss: () -> Unit
) {
    val targetCanonical = FileDeduplicator.canonicalizePath(targetItem.canonicalPath)
    val otherPaths = group.entries
        .map { it.canonicalPath }
        .filter { it != targetCanonical }
    var enlargedItem by remember { mutableStateOf<DocumentFileItem?>(null) }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            shape = RoundedCornerShape(20.dp),
            tonalElevation = 6.dp,
            modifier = Modifier
                .fillMaxWidth(0.94f)
                .heightIn(max = 680.dp)
        ) {
            Column(modifier = Modifier.padding(16.dp)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = stringResource(R.string.delete_file_duplicates_title),
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.weight(1f)
                    )
                    IconButton(onClick = onDismiss) {
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = stringResource(R.string.close)
                        )
                    }
                }

                Spacer(Modifier.height(6.dp))

                // Visual file preview header
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    DuplicatePreviewThumb(
                        item = targetItem,
                        thumbnailEngine = thumbnailEngine,
                        onClick = { enlargedItem = targetItem }
                    )
                    Spacer(Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = targetItem.displayName,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                        Spacer(Modifier.height(2.dp))
                        Text(
                            text = "${formatFileSize(group.sizeBytes)} · ${group.entries.size}×",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary,
                            fontWeight = FontWeight.SemiBold
                        )
                        Spacer(Modifier.height(2.dp))
                        Text(
                            text = stringResource(R.string.preview_tap_to_enlarge),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                Spacer(Modifier.height(8.dp))
                Text(
                    text = stringResource(R.string.duplicates_dialog_subtitle),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(8.dp))

                LazyColumn(
                    modifier = Modifier
                        .weight(1f, fill = false)
                        .fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    items(group.entries, key = { it.canonicalPath }) { entry ->
                        val isCurrent = entry.canonicalPath == targetCanonical
                        val isPrimary = entry.canonicalPath == group.primaryPath
                        val entryPreviewItem = remember(entry.canonicalPath, entry.lastModified) {
                            entryToPreviewItem(entry)
                        }
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            tonalElevation = if (isCurrent) 3.dp else 1.dp,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { enlargedItem = entryPreviewItem }
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.padding(8.dp)
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                        if (isCurrent) {
                                            Text(
                                                text = stringResource(R.string.current_file_tag),
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.primary,
                                                fontWeight = FontWeight.Bold
                                            )
                                        }
                                        if (isPrimary) {
                                            Text(
                                                text = stringResource(R.string.duplicate_original_tag),
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.tertiary,
                                                fontWeight = FontWeight.SemiBold
                                            )
                                        }
                                    }
                                    Text(
                                        text = entry.canonicalPath,
                                        style = MaterialTheme.typography.bodySmall
                                    )
                                    Text(
                                        text = formatTimestamp(entry.lastModified),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                IconButton(
                                    onClick = {
                                        onDeletePaths(listOf(entry.canonicalPath))
                                        if (group.entries.size <= 2) {
                                            onDismiss()
                                        }
                                    }
                                ) {
                                    Icon(
                                        Icons.Default.Delete,
                                        contentDescription = stringResource(R.string.delete_copy),
                                        tint = MaterialTheme.colorScheme.error
                                    )
                                }
                            }
                        }
                    }
                }

                Spacer(Modifier.height(12.dp))
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    TextButton(onClick = onDismiss) {
                        Text(stringResource(R.string.close))
                    }
                    if (otherPaths.isNotEmpty()) {
                        Button(
                            onClick = {
                                onDeletePaths(otherPaths)
                                onDismiss()
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)
                        ) {
                            Text(stringResource(R.string.delete_other_copies_button, otherPaths.size))
                        }
                    }
                }
            }
        }
    }

    enlargedItem?.let { item ->
        DuplicateFullPreviewDialog(
            item = item,
            thumbnailEngine = thumbnailEngine,
            onOpenFile = {
                enlargedItem = null
                onOpenFile(item)
            },
            onDismiss = { enlargedItem = null }
        )
    }
}

@Composable
private fun DuplicatePreviewThumb(
    item: DocumentFileItem,
    thumbnailEngine: ThumbnailEngine,
    onClick: () -> Unit
) {
    var bmp by remember(item.stableKey, item.lastModified, item.sizeBytes) {
        mutableStateOf<Bitmap?>(null)
    }
    LaunchedEffect(item.stableKey, item.lastModified, item.sizeBytes) {
        bmp = thumbnailEngine.getThumbnail(item, 260)
    }

    Box(
        modifier = Modifier
            .size(width = 68.dp, height = 88.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        val current = bmp
        if (current != null && !current.isRecycled) {
            Image(
                bitmap = current.asImageBitmap(),
                contentDescription = item.displayName,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
        } else {
            Icon(
                imageVector = when (item.type) {
                    DocumentType.PDF -> Icons.Default.PictureAsPdf
                    DocumentType.IMAGE -> Icons.Default.Image
                    else -> Icons.Default.Description
                },
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(30.dp)
            )
        }

        Surface(
            shape = RoundedCornerShape(6.dp),
            color = Color.Black.copy(alpha = 0.55f),
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(4.dp)
        ) {
            Icon(
                imageVector = Icons.Default.ZoomIn,
                contentDescription = stringResource(R.string.preview_dialog_title),
                tint = Color.White,
                modifier = Modifier
                    .padding(2.dp)
                    .size(13.dp)
            )
        }
    }
}

@Composable
private fun DuplicateFullPreviewDialog(
    item: DocumentFileItem,
    thumbnailEngine: ThumbnailEngine,
    onOpenFile: () -> Unit,
    onDismiss: () -> Unit
) {
    var bmp by remember(item.stableKey, item.lastModified, item.sizeBytes) {
        mutableStateOf<Bitmap?>(null)
    }
    LaunchedEffect(item.stableKey, item.lastModified, item.sizeBytes) {
        bmp = thumbnailEngine.getThumbnail(item, 840)
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            shape = RoundedCornerShape(20.dp),
            tonalElevation = 8.dp,
            modifier = Modifier.fillMaxWidth(0.94f)
        ) {
            Column(modifier = Modifier.padding(16.dp)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = stringResource(R.string.preview_dialog_title),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                        Text(
                            text = item.displayName,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    IconButton(onClick = onDismiss) {
                        Icon(Icons.Default.Close, contentDescription = stringResource(R.string.close))
                    }
                }

                Spacer(Modifier.height(10.dp))

                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 220.dp, max = 440.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(MaterialTheme.colorScheme.surfaceVariant),
                    contentAlignment = Alignment.Center
                ) {
                    val current = bmp
                    if (current != null && !current.isRecycled) {
                        Image(
                            bitmap = current.asImageBitmap(),
                            contentDescription = item.displayName,
                            contentScale = ContentScale.Fit,
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(max = 440.dp)
                        )
                    } else {
                        Icon(
                            imageVector = when (item.type) {
                                DocumentType.PDF -> Icons.Default.PictureAsPdf
                                DocumentType.IMAGE -> Icons.Default.Image
                                else -> Icons.Default.Description
                            },
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(56.dp)
                        )
                    }
                }

                Spacer(Modifier.height(8.dp))
                Text(
                    text = item.canonicalPath,
                    style = MaterialTheme.typography.bodySmall
                )
                Text(
                    text = "${formatFileSize(item.sizeBytes)} · ${formatTimestamp(item.lastModified)}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                Spacer(Modifier.height(12.dp))
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    OutlinedButton(onClick = onOpenFile) {
                        Text(stringResource(R.string.action_open_window))
                    }
                    Button(onClick = onDismiss) {
                        Text(stringResource(R.string.close))
                    }
                }
            }
        }
    }
}

private fun entryToPreviewItem(entry: FileFingerprintEntry): DocumentFileItem {
    val file = File(entry.canonicalPath)
    return DocumentFileItem(
        canonicalPath = entry.canonicalPath,
        uriString = Uri.fromFile(file).toString(),
        name = entry.name,
        displayName = entry.name,
        parentPath = FileDeduplicator.canonicalizePath(file.parent.orEmpty()),
        isDirectory = false,
        type = DocumentType.fromFileName(entry.name),
        sizeBytes = entry.sizeBytes,
        lastModified = entry.lastModified,
        isSafUri = false
    )
}
