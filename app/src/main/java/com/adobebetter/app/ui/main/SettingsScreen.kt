package com.adobebetter.app.ui.main

import android.content.Intent
import android.net.Uri
import androidx.appcompat.app.AppCompatDelegate
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Cached
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.SystemUpdate
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.os.LocaleListCompat
import com.adobebetter.app.BuildConfig
import com.adobebetter.app.R
import com.adobebetter.app.data.model.AppLanguage
import com.adobebetter.app.data.model.AppThemeMode
import com.adobebetter.app.data.model.OrientationLock
import com.adobebetter.app.data.model.PageColorFilter
import com.adobebetter.app.data.model.ReadingMode
import com.adobebetter.app.data.model.SaveBehavior
import com.adobebetter.app.data.model.ZoomMode
import com.adobebetter.app.data.prefs.GlobalSettings
import com.adobebetter.app.ui.theme.formatFileSize
import com.adobebetter.app.ui.theme.formatTimestamp

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SettingsScreen(
    globalSettings: GlobalSettings,
    cacheSizeBytes: Long,
    updateState: UpdateDialogState,
    onSelectLanguage: (AppLanguage) -> Unit,
    onSelectTheme: (AppThemeMode) -> Unit,
    onUpdateGlobalSettings: ((GlobalSettings) -> GlobalSettings) -> Unit,
    onClearPreviewCache: () -> Unit,
    onCheckUpdates: () -> Unit
) {
    val context = LocalContext.current
    val currentLocales = AppCompatDelegate.getApplicationLocales()
    val activeLanguage = remember(currentLocales, globalSettings.language) {
        val tag = if (currentLocales.isEmpty) "" else currentLocales.toLanguageTags()
        if (tag.isNotEmpty()) AppLanguage.fromTag(tag) else globalSettings.language
    }

    var repoDraft by remember(globalSettings.githubRepo) { mutableStateOf(globalSettings.githubRepo) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // Language Section
        SettingsCard(title = stringResource(R.string.settings_section_language)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Default.Language, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                Spacer(Modifier.width(8.dp))
                Text(stringResource(R.string.language_label), style = MaterialTheme.typography.titleSmall)
            }
            Spacer(Modifier.height(8.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                AppLanguage.entries.forEach { lang ->
                    FilterChip(
                        selected = activeLanguage == lang,
                        onClick = {
                            onSelectLanguage(lang)
                            val localeList = if (lang == AppLanguage.SYSTEM) {
                                LocaleListCompat.getEmptyLocaleList()
                            } else {
                                LocaleListCompat.forLanguageTags(lang.tag)
                            }
                            AppCompatDelegate.setApplicationLocales(localeList)
                        },
                        label = {
                            Text(
                                when (lang) {
                                    AppLanguage.SYSTEM -> stringResource(R.string.lang_system)
                                    AppLanguage.ENGLISH -> stringResource(R.string.lang_english)
                                    AppLanguage.CZECH -> stringResource(R.string.lang_czech)
                                    AppLanguage.RUSSIAN -> stringResource(R.string.lang_russian)
                                }
                            )
                        }
                    )
                }
            }
        }

        // Updates (GitHub) Section
        SettingsCard(title = stringResource(R.string.settings_section_updates)) {
            Text(
                text = stringResource(R.string.current_version_label, "v${BuildConfig.VERSION_NAME}"),
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.SemiBold
            )
            Text(
                text = stringResource(
                    R.string.last_checked_label,
                    if (globalSettings.lastUpdateCheckTime > 0L) {
                        formatTimestamp(globalSettings.lastUpdateCheckTime)
                    } else {
                        stringResource(R.string.never_checked)
                    }
                ),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(
                value = repoDraft,
                onValueChange = {
                    repoDraft = it
                    onUpdateGlobalSettings { s -> s.copy(githubRepo = it) }
                },
                label = { Text(stringResource(R.string.github_repo_label)) },
                placeholder = { Text(stringResource(R.string.github_repo_hint)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(10.dp))
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Button(
                    onClick = onCheckUpdates,
                    enabled = !updateState.isChecking
                ) {
                    if (updateState.isChecking) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            strokeWidth = 2.dp,
                            color = MaterialTheme.colorScheme.onPrimary
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = stringResource(R.string.checking_updates),
                            maxLines = 1,
                            softWrap = false
                        )
                    } else {
                        Icon(Icons.Default.SystemUpdate, null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = stringResource(R.string.check_for_updates),
                            maxLines = 1,
                            softWrap = false
                        )
                    }
                }
                OutlinedButton(
                    onClick = {
                        val slug = repoDraft.trim().ifEmpty { BuildConfig.GITHUB_REPO }
                        runCatching {
                            context.startActivity(
                                Intent(Intent.ACTION_VIEW, Uri.parse("https://github.com/$slug/releases"))
                            )
                        }
                    }
                ) {
                    Text(
                        text = stringResource(R.string.open_on_github),
                        maxLines = 1,
                        softWrap = false
                    )
                }
            }
        }

        // Appearance & Browser Section
        SettingsCard(title = stringResource(R.string.settings_section_appearance)) {
            Text(stringResource(R.string.theme_label), style = MaterialTheme.typography.labelLarge)
            Spacer(Modifier.height(4.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                AppThemeMode.entries.forEach { mode ->
                    FilterChip(
                        selected = globalSettings.themeMode == mode,
                        onClick = { onSelectTheme(mode) },
                        label = {
                            Text(
                                when (mode) {
                                    AppThemeMode.SYSTEM -> stringResource(R.string.theme_system)
                                    AppThemeMode.LIGHT -> stringResource(R.string.theme_light)
                                    AppThemeMode.DARK -> stringResource(R.string.theme_dark)
                                }
                            )
                        }
                    )
                }
            }

            Spacer(Modifier.height(10.dp))
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        stringResource(R.string.open_separate_window_default),
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Medium
                    )
                    Text(
                        stringResource(R.string.open_separate_window_desc),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Spacer(Modifier.width(8.dp))
                Switch(
                    checked = globalSettings.openInSeparateWindow,
                    onCheckedChange = { enabled ->
                        onUpdateGlobalSettings { it.copy(openInSeparateWindow = enabled) }
                    }
                )
            }

            Spacer(Modifier.height(6.dp))
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                Text(
                    stringResource(R.string.hide_duplicates_toggle),
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.weight(1f)
                )
                Switch(
                    checked = globalSettings.hideDuplicates,
                    onCheckedChange = { enabled ->
                        onUpdateGlobalSettings { it.copy(hideDuplicates = enabled) }
                    }
                )
            }
        }

        // Default Document Settings Section
        SettingsCard(title = stringResource(R.string.settings_section_reading_defaults)) {
            Text(stringResource(R.string.reading_mode_label), style = MaterialTheme.typography.labelLarge)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(
                    ReadingMode.CONTINUOUS_VERTICAL,
                    ReadingMode.SINGLE_PAGE_HORIZONTAL,
                    ReadingMode.SINGLE_PAGE_VERTICAL
                ).forEach { mode ->
                    FilterChip(
                        selected = globalSettings.defaultReadingMode == mode,
                        onClick = { onUpdateGlobalSettings { it.copy(defaultReadingMode = mode) } },
                        label = { Text(readingModeLabel(mode)) }
                    )
                }
            }

            Spacer(Modifier.height(8.dp))
            Text(stringResource(R.string.color_filter_label), style = MaterialTheme.typography.labelLarge)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(
                    PageColorFilter.ORIGINAL,
                    PageColorFilter.DARK_INVERT,
                    PageColorFilter.SEPIA,
                    PageColorFilter.HIGH_CONTRAST
                ).forEach { filter ->
                    FilterChip(
                        selected = globalSettings.defaultColorFilter == filter,
                        onClick = { onUpdateGlobalSettings { it.copy(defaultColorFilter = filter) } },
                        label = { Text(colorFilterLabel(filter)) }
                    )
                }
            }

            Spacer(Modifier.height(8.dp))
            Text(stringResource(R.string.zoom_mode_label), style = MaterialTheme.typography.labelLarge)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(ZoomMode.FIT_WIDTH, ZoomMode.FIT_PAGE).forEach { zm ->
                    FilterChip(
                        selected = globalSettings.defaultZoomMode == zm,
                        onClick = { onUpdateGlobalSettings { it.copy(defaultZoomMode = zm) } },
                        label = {
                            Text(
                                if (zm == ZoomMode.FIT_WIDTH) {
                                    stringResource(R.string.zoom_mode_fit_width)
                                } else {
                                    stringResource(R.string.zoom_mode_fit_page)
                                }
                            )
                        }
                    )
                }
            }

            Spacer(Modifier.height(8.dp))
            Text(stringResource(R.string.orientation_lock_label), style = MaterialTheme.typography.labelLarge)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(
                    OrientationLock.AUTO,
                    OrientationLock.PORTRAIT,
                    OrientationLock.LANDSCAPE
                ).forEach { lock ->
                    FilterChip(
                        selected = globalSettings.defaultOrientationLock == lock,
                        onClick = { onUpdateGlobalSettings { it.copy(defaultOrientationLock = lock) } },
                        label = { Text(orientationLabel(lock)) }
                    )
                }
            }

            Spacer(Modifier.height(8.dp))
            Text(stringResource(R.string.save_behavior_label), style = MaterialTheme.typography.labelLarge)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(
                    SaveBehavior.ASK,
                    SaveBehavior.SAVE_COPY,
                    SaveBehavior.OVERWRITE
                ).forEach { sb ->
                    FilterChip(
                        selected = globalSettings.defaultSaveBehavior == sb,
                        onClick = { onUpdateGlobalSettings { it.copy(defaultSaveBehavior = sb) } },
                        label = { Text(saveBehaviorLabel(sb)) }
                    )
                }
            }

            Spacer(Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.keep_screen_on_label), modifier = Modifier.weight(1f))
                Switch(
                    checked = globalSettings.defaultKeepScreenOn,
                    onCheckedChange = { v -> onUpdateGlobalSettings { it.copy(defaultKeepScreenOn = v) } }
                )
            }
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.remember_position_label), modifier = Modifier.weight(1f))
                Switch(
                    checked = globalSettings.defaultRememberPosition,
                    onCheckedChange = { v -> onUpdateGlobalSettings { it.copy(defaultRememberPosition = v) } }
                )
            }
        }

        // Previews & Cache Section
        SettingsCard(title = stringResource(R.string.settings_section_cache)) {
            Text(
                text = stringResource(R.string.thumbnail_cache_size, formatFileSize(cacheSizeBytes)),
                style = MaterialTheme.typography.bodyMedium
            )
            Spacer(Modifier.height(8.dp))
            OutlinedButton(onClick = onClearPreviewCache) {
                Icon(Icons.Default.Cached, null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text(stringResource(R.string.rebuild_all_previews))
            }
        }
    }
}

@Composable
private fun SettingsCard(
    title: String,
    content: @Composable () -> Unit
) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(14.dp)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.primary,
                fontWeight = FontWeight.Bold
            )
            Spacer(Modifier.height(8.dp))
            content()
        }
    }
}
