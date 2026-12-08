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
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.adobebetter.app.R
import com.adobebetter.app.data.db.FileSettingsEntity
import com.adobebetter.app.data.model.OrientationLock
import com.adobebetter.app.data.model.PageColorFilter
import com.adobebetter.app.data.model.ReadingMode
import com.adobebetter.app.data.model.SaveBehavior
import com.adobebetter.app.data.model.ZoomMode
import com.adobebetter.app.data.repository.SettingsRepository
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun FileSettingsSheet(
    canonicalPath: String,
    fileName: String,
    settingsRepository: SettingsRepository,
    onDismiss: () -> Unit,
    onSaved: () -> Unit = {}
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val scope = rememberCoroutineScope()

    var loaded by remember { mutableStateOf<FileSettingsEntity?>(null) }
    var displayNameOverride by remember { mutableStateOf("") }
    var readingMode by remember { mutableStateOf(ReadingMode.FOLLOW_DEFAULT) }
    var colorFilter by remember { mutableStateOf(PageColorFilter.FOLLOW_DEFAULT) }
    var zoomMode by remember { mutableStateOf(ZoomMode.FOLLOW_DEFAULT) }
    var customZoom by remember { mutableFloatStateOf(1.25f) }
    var orientationLock by remember { mutableStateOf(OrientationLock.FOLLOW_DEFAULT) }
    var keepScreenOn by remember { mutableStateOf<Boolean?>(null) }
    var rememberPosition by remember { mutableStateOf<Boolean?>(null) }
    var rotationOverride by remember { mutableIntStateOf(0) }
    var isFavorite by remember { mutableStateOf(false) }
    var isPinned by remember { mutableStateOf(false) }
    var tags by remember { mutableStateOf("") }
    var notes by remember { mutableStateOf("") }
    var saveBehavior by remember { mutableStateOf(SaveBehavior.FOLLOW_DEFAULT) }

    LaunchedEffect(canonicalPath) {
        val entity = settingsRepository.getFileSettingsEntity(canonicalPath)
        loaded = entity
        if (entity != null) {
            displayNameOverride = entity.displayNameOverride.orEmpty()
            readingMode = entity.readingMode
            colorFilter = entity.colorFilter
            zoomMode = entity.defaultZoomMode
            customZoom = entity.customZoomFactor ?: 1.25f
            orientationLock = entity.orientationLock
            keepScreenOn = entity.keepScreenOn
            rememberPosition = entity.rememberPosition
            rotationOverride = entity.pageRotationOverride
            isFavorite = entity.isFavorite
            isPinned = entity.isPinned
            tags = entity.tags
            notes = entity.notes
            saveBehavior = entity.defaultSaveBehavior
        }
    }

    fun buildEntity(): FileSettingsEntity {
        val base = loaded ?: FileSettingsEntity(canonicalPath = canonicalPath)
        return base.copy(
            canonicalPath = canonicalPath,
            displayNameOverride = displayNameOverride.trim().ifEmpty { null },
            readingMode = readingMode,
            colorFilter = colorFilter,
            defaultZoomMode = zoomMode,
            customZoomFactor = if (zoomMode == ZoomMode.CUSTOM) customZoom else null,
            orientationLock = orientationLock,
            keepScreenOn = keepScreenOn,
            rememberPosition = rememberPosition,
            pageRotationOverride = rotationOverride,
            isFavorite = isFavorite,
            isPinned = isPinned,
            tags = tags.trim(),
            notes = notes,
            defaultSaveBehavior = saveBehavior
        )
    }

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
                text = "${stringResource(R.string.file_settings_title)}: $fileName",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold
            )

            OutlinedTextField(
                value = displayNameOverride,
                onValueChange = { displayNameOverride = it },
                label = { Text(stringResource(R.string.display_name_override)) },
                placeholder = { Text(stringResource(R.string.display_name_override_hint)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )

            // Reading Mode
            SectionTitle(stringResource(R.string.reading_mode_label))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ReadingMode.entries.forEach { mode ->
                    FilterChip(
                        selected = readingMode == mode,
                        onClick = { readingMode = mode },
                        label = { Text(readingModeLabel(mode)) }
                    )
                }
            }

            // Color Filter
            SectionTitle(stringResource(R.string.color_filter_label))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PageColorFilter.entries.forEach { filter ->
                    FilterChip(
                        selected = colorFilter == filter,
                        onClick = { colorFilter = filter },
                        label = { Text(colorFilterLabel(filter)) }
                    )
                }
            }

            // Zoom Mode
            SectionTitle(stringResource(R.string.zoom_mode_label))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ZoomMode.entries.forEach { zm ->
                    FilterChip(
                        selected = zoomMode == zm,
                        onClick = { zoomMode = zm },
                        label = {
                            Text(
                                when (zm) {
                                    ZoomMode.FOLLOW_DEFAULT -> stringResource(R.string.zoom_mode_follow_default)
                                    ZoomMode.FIT_WIDTH -> stringResource(R.string.zoom_mode_fit_width)
                                    ZoomMode.FIT_PAGE -> stringResource(R.string.zoom_mode_fit_page)
                                    ZoomMode.CUSTOM -> stringResource(R.string.zoom_mode_custom, (customZoom * 100).roundToInt())
                                }
                            )
                        }
                    )
                }
            }
            if (zoomMode == ZoomMode.CUSTOM) {
                Slider(
                    value = customZoom,
                    onValueChange = { customZoom = it },
                    valueRange = 0.5f..3.0f
                )
            }

            // Orientation Lock
            SectionTitle(stringResource(R.string.orientation_lock_label))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OrientationLock.entries.forEach { lock ->
                    FilterChip(
                        selected = orientationLock == lock,
                        onClick = { orientationLock = lock },
                        label = { Text(orientationLabel(lock)) }
                    )
                }
            }

            // Extra Rotation
            SectionTitle(stringResource(R.string.page_rotation_label))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(0, 90, 180, 270).forEach { deg ->
                    FilterChip(
                        selected = rotationOverride == deg,
                        onClick = { rotationOverride = deg },
                        label = { Text(stringResource(R.string.degrees_value, deg)) }
                    )
                }
            }

            // Tri-state toggles
            TriStateOverrideRow(
                label = stringResource(R.string.keep_screen_on_label),
                value = keepScreenOn,
                onChange = { keepScreenOn = it }
            )
            TriStateOverrideRow(
                label = stringResource(R.string.remember_position_label),
                value = rememberPosition,
                onChange = { rememberPosition = it }
            )

            // Favorite / Pin
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(stringResource(R.string.is_favorite_label), modifier = Modifier.weight(1f))
                Switch(checked = isFavorite, onCheckedChange = { isFavorite = it })
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(stringResource(R.string.is_pinned_label), modifier = Modifier.weight(1f))
                Switch(checked = isPinned, onCheckedChange = { isPinned = it })
            }

            // Save Behavior
            SectionTitle(stringResource(R.string.save_behavior_label))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SaveBehavior.entries.forEach { sb ->
                    FilterChip(
                        selected = saveBehavior == sb,
                        onClick = { saveBehavior = sb },
                        label = { Text(saveBehaviorLabel(sb)) }
                    )
                }
            }

            OutlinedTextField(
                value = tags,
                onValueChange = { tags = it },
                label = { Text(stringResource(R.string.tags_label)) },
                placeholder = { Text(stringResource(R.string.tags_hint)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )

            OutlinedTextField(
                value = notes,
                onValueChange = { notes = it },
                label = { Text(stringResource(R.string.notes_label)) },
                placeholder = { Text(stringResource(R.string.notes_hint)) },
                minLines = 2,
                maxLines = 4,
                modifier = Modifier.fillMaxWidth()
            )

            HorizontalDivider()

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedButton(
                    onClick = {
                        scope.launch {
                            settingsRepository.resetFileToDefaults(canonicalPath)
                            onSaved()
                            onDismiss()
                        }
                    },
                    modifier = Modifier.weight(1f)
                ) {
                    Text(stringResource(R.string.reset_to_global_defaults))
                }
                OutlinedButton(
                    onClick = {
                        scope.launch {
                            val entity = buildEntity()
                            settingsRepository.saveFileSettings(entity)
                            settingsRepository.applyFileSettingsAsGlobalDefaults(entity)
                            onSaved()
                            onDismiss()
                        }
                    },
                    modifier = Modifier.weight(1f)
                ) {
                    Text(stringResource(R.string.apply_as_global_defaults))
                }
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 16.dp),
                horizontalArrangement = Arrangement.End
            ) {
                TextButton(onClick = onDismiss) {
                    Text(stringResource(R.string.cancel))
                }
                Button(
                    onClick = {
                        scope.launch {
                            settingsRepository.saveFileSettings(buildEntity())
                            onSaved()
                            onDismiss()
                        }
                    }
                ) {
                    Text(stringResource(R.string.save))
                }
            }
        }
    }
}

@Composable
private fun SectionTitle(title: String) {
    Text(
        text = title,
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.primary,
        fontWeight = FontWeight.SemiBold
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TriStateOverrideRow(
    label: String,
    value: Boolean?,
    onChange: (Boolean?) -> Unit
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Text(label, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
        Spacer(Modifier.height(4.dp))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(
                selected = value == null,
                onClick = { onChange(null) },
                label = { Text(stringResource(R.string.use_global_default)) }
            )
            FilterChip(
                selected = value == true,
                onClick = { onChange(true) },
                label = { Text(stringResource(R.string.enabled_override)) }
            )
            FilterChip(
                selected = value == false,
                onClick = { onChange(false) },
                label = { Text(stringResource(R.string.disabled_override)) }
            )
        }
    }
}

@Composable
fun readingModeLabel(mode: ReadingMode): String = when (mode) {
    ReadingMode.FOLLOW_DEFAULT -> stringResource(R.string.reading_mode_follow_default)
    ReadingMode.CONTINUOUS_VERTICAL -> stringResource(R.string.reading_mode_continuous)
    ReadingMode.SINGLE_PAGE_HORIZONTAL -> stringResource(R.string.reading_mode_single_horizontal)
    ReadingMode.SINGLE_PAGE_VERTICAL -> stringResource(R.string.reading_mode_single_vertical)
}

@Composable
fun colorFilterLabel(filter: PageColorFilter): String = when (filter) {
    PageColorFilter.FOLLOW_DEFAULT -> stringResource(R.string.color_filter_follow_default)
    PageColorFilter.ORIGINAL -> stringResource(R.string.color_filter_original)
    PageColorFilter.DARK_INVERT -> stringResource(R.string.color_filter_dark_invert)
    PageColorFilter.SEPIA -> stringResource(R.string.color_filter_sepia)
    PageColorFilter.HIGH_CONTRAST -> stringResource(R.string.color_filter_high_contrast)
}

@Composable
fun orientationLabel(lock: OrientationLock): String = when (lock) {
    OrientationLock.FOLLOW_DEFAULT -> stringResource(R.string.orientation_follow_default)
    OrientationLock.AUTO -> stringResource(R.string.orientation_auto)
    OrientationLock.PORTRAIT -> stringResource(R.string.orientation_portrait)
    OrientationLock.LANDSCAPE -> stringResource(R.string.orientation_landscape)
}

@Composable
fun saveBehaviorLabel(behavior: SaveBehavior): String = when (behavior) {
    SaveBehavior.FOLLOW_DEFAULT -> stringResource(R.string.save_behavior_follow_default)
    SaveBehavior.ASK -> stringResource(R.string.save_behavior_ask)
    SaveBehavior.SAVE_COPY -> stringResource(R.string.save_behavior_copy)
    SaveBehavior.OVERWRITE -> stringResource(R.string.save_behavior_overwrite)
}
