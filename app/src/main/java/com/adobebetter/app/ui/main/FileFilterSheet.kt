package com.adobebetter.app.ui.main

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.adobebetter.app.R
import com.adobebetter.app.data.model.DateFilter
import com.adobebetter.app.data.model.FileFilterState
import com.adobebetter.app.data.model.FilterScope
import com.adobebetter.app.data.model.NameMatchMode
import com.adobebetter.app.data.model.SizeFilter
import com.adobebetter.app.data.model.TypeFilter

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun FileFilterSheet(
    currentState: FileFilterState,
    onApply: (FileFilterState) -> Unit,
    onClear: () -> Unit,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var draft by remember(currentState) { mutableStateOf(currentState) }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                text = stringResource(R.string.filter_sheet_title),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold
            )

            // Name filter
            Text(
                text = stringResource(R.string.filter_by_name),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.primary,
                fontWeight = FontWeight.SemiBold
            )
            OutlinedTextField(
                value = draft.nameFilter,
                onValueChange = { draft = draft.copy(nameFilter = it) },
                placeholder = { Text(stringResource(R.string.filter_by_name_hint)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                NameMatchMode.entries.forEach { mode ->
                    FilterChip(
                        selected = draft.nameMatchMode == mode,
                        onClick = { draft = draft.copy(nameMatchMode = mode) },
                        label = { Text(nameMatchLabel(mode)) }
                    )
                }
            }

            // Date filter
            Text(
                text = stringResource(R.string.filter_by_date),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.primary,
                fontWeight = FontWeight.SemiBold
            )
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                DateFilter.entries.forEach { df ->
                    FilterChip(
                        selected = draft.dateFilter == df,
                        onClick = { draft = draft.copy(dateFilter = df) },
                        label = { Text(dateFilterLabel(df)) }
                    )
                }
            }

            // Size filter
            Text(
                text = stringResource(R.string.filter_by_size),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.primary,
                fontWeight = FontWeight.SemiBold
            )
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SizeFilter.entries.forEach { sf ->
                    FilterChip(
                        selected = draft.sizeFilter == sf,
                        onClick = { draft = draft.copy(sizeFilter = sf) },
                        label = { Text(sizeFilterLabel(sf)) }
                    )
                }
            }

            // File type filter
            Text(
                text = stringResource(R.string.file_info_type),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.primary,
                fontWeight = FontWeight.SemiBold
            )
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TypeFilter.entries.forEach { tf ->
                    FilterChip(
                        selected = draft.typeFilter == tf,
                        onClick = { draft = draft.copy(typeFilter = tf) },
                        label = {
                            Text(
                                when (tf) {
                                    TypeFilter.ALL -> stringResource(R.string.filter_all)
                                    TypeFilter.PDF -> stringResource(R.string.filter_pdf)
                                    TypeFilter.IMAGE -> stringResource(R.string.filter_images)
                                    TypeFilter.TEXT -> stringResource(R.string.filter_text)
                                }
                            )
                        }
                    )
                }
            }

            // Filter scope (Whole Storage vs This Folder)
            Text(
                text = stringResource(R.string.filter_scope_label),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.primary,
                fontWeight = FontWeight.SemiBold
            )
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(
                    selected = draft.scope == FilterScope.WHOLE_STORAGE,
                    onClick = { draft = draft.copy(scope = FilterScope.WHOLE_STORAGE) },
                    label = { Text(stringResource(R.string.scope_whole_storage)) }
                )
                FilterChip(
                    selected = draft.scope == FilterScope.CURRENT_FOLDER,
                    onClick = { draft = draft.copy(scope = FilterScope.CURRENT_FOLDER) },
                    label = { Text(stringResource(R.string.scope_current_folder)) }
                )
            }

            HorizontalDivider()

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedButton(
                    onClick = {
                        onClear()
                        onDismiss()
                    },
                    modifier = Modifier.weight(1f)
                ) {
                    Text(stringResource(R.string.clear_filters))
                }
                TextButton(onClick = onDismiss) {
                    Text(stringResource(R.string.cancel))
                }
                Button(
                    onClick = {
                        onApply(draft)
                        onDismiss()
                    },
                    modifier = Modifier.weight(1f)
                ) {
                    Text(stringResource(R.string.apply))
                }
            }
        }
    }
}

@Composable
fun nameMatchLabel(mode: NameMatchMode): String = when (mode) {
    NameMatchMode.CONTAINS -> stringResource(R.string.name_match_contains)
    NameMatchMode.STARTS_WITH -> stringResource(R.string.name_match_starts_with)
    NameMatchMode.ENDS_WITH -> stringResource(R.string.name_match_ends_with)
    NameMatchMode.EXACT -> stringResource(R.string.name_match_exact)
}

@Composable
fun dateFilterLabel(df: DateFilter): String = when (df) {
    DateFilter.ANY -> stringResource(R.string.date_any)
    DateFilter.TODAY -> stringResource(R.string.date_today)
    DateFilter.LAST_7_DAYS -> stringResource(R.string.date_last_7_days)
    DateFilter.LAST_30_DAYS -> stringResource(R.string.date_last_30_days)
    DateFilter.THIS_YEAR -> stringResource(R.string.date_this_year)
    DateFilter.OLDER_THAN_YEAR -> stringResource(R.string.date_older_than_year)
}

@Composable
fun sizeFilterLabel(sf: SizeFilter): String = when (sf) {
    SizeFilter.ANY -> stringResource(R.string.size_any)
    SizeFilter.UNDER_1_MB -> stringResource(R.string.size_under_1mb)
    SizeFilter.MB_1_TO_10 -> stringResource(R.string.size_1_to_10mb)
    SizeFilter.MB_10_TO_50 -> stringResource(R.string.size_10_to_50mb)
    SizeFilter.OVER_50_MB -> stringResource(R.string.size_over_50mb)
}
