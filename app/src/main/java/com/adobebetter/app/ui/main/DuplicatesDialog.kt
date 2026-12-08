package com.adobebetter.app.ui.main

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.adobebetter.app.R
import com.adobebetter.app.data.model.DocumentFileItem
import com.adobebetter.app.data.repository.DuplicateAnalysis
import com.adobebetter.app.data.repository.DuplicateGroup
import com.adobebetter.app.data.repository.FileDeduplicator
import com.adobebetter.app.ui.theme.formatFileSize
import com.adobebetter.app.ui.theme.formatTimestamp

@Composable
fun DuplicatesDialog(
    analysis: DuplicateAnalysis,
    onDeleteCopy: (String) -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.duplicates_dialog_title)) },
        text = {
            if (analysis.groups.isEmpty()) {
                Text(stringResource(R.string.no_duplicates_found))
            } else {
                Column {
                    Text(
                        text = stringResource(R.string.duplicates_dialog_subtitle),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(Modifier.height(10.dp))
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 380.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        items(analysis.groups, key = { it.sha256 }) { group ->
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                tonalElevation = 2.dp,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(modifier = Modifier.padding(10.dp)) {
                                    Text(
                                        text = "${group.entries.first().name} · ${formatFileSize(group.sizeBytes)} (${group.entries.size}×)",
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.Bold
                                    )
                                    Spacer(Modifier.height(6.dp))
                                    group.entries.forEach { entry ->
                                        val isPrimary = entry.canonicalPath == group.primaryPath
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(vertical = 3.dp)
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
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.close))
            }
        }
    )
}

@Composable
fun FileDuplicateDeleteDialog(
    targetItem: DocumentFileItem,
    group: DuplicateGroup,
    onDeletePaths: (List<String>) -> Unit,
    onDismiss: () -> Unit
) {
    val targetCanonical = FileDeduplicator.canonicalizePath(targetItem.canonicalPath)
    val otherPaths = group.entries
        .map { it.canonicalPath }
        .filter { it != targetCanonical }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.delete_file_duplicates_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "${targetItem.displayName} · ${formatFileSize(group.sizeBytes)}",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = stringResource(R.string.duplicates_dialog_subtitle),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 300.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    items(group.entries, key = { it.canonicalPath }) { entry ->
                        val isCurrent = entry.canonicalPath == targetCanonical
                        val isPrimary = entry.canonicalPath == group.primaryPath
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            tonalElevation = if (isCurrent) 3.dp else 1.dp,
                            modifier = Modifier.fillMaxWidth()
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
            }
        },
        confirmButton = {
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
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.close))
            }
        }
    )
}
