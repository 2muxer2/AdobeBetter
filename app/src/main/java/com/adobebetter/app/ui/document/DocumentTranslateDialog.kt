package com.adobebetter.app.ui.document

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Translate
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.adobebetter.app.R
import com.adobebetter.app.engine.translate.DetectedLanguageInfo
import com.adobebetter.app.engine.translate.PdfTranslationScope
import com.adobebetter.app.engine.translate.TranslationLanguage
import com.adobebetter.app.engine.translate.TranslationProgressState

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DocumentTranslateDialog(
    isPdf: Boolean,
    currentPageOneBased: Int,
    pageCount: Int,
    detectedLanguage: DetectedLanguageInfo?,
    isDetectingLanguage: Boolean,
    progress: TranslationProgressState,
    hasPendingTranslation: Boolean,
    onTranslate: (sourceOverride: TranslationLanguage?, target: TranslationLanguage, scope: PdfTranslationScope) -> Unit,
    onCancelTranslation: () -> Unit,
    onRevertTranslation: () -> Unit,
    onDismiss: () -> Unit
) {
    var sourceOverride by remember { mutableStateOf<TranslationLanguage?>(null) }
    var targetLang by remember(detectedLanguage?.knownLanguage) {
        mutableStateOf(
            when (detectedLanguage?.knownLanguage) {
                TranslationLanguage.ENGLISH -> TranslationLanguage.CZECH
                TranslationLanguage.CZECH, TranslationLanguage.RUSSIAN -> TranslationLanguage.ENGLISH
                null -> TranslationLanguage.ENGLISH
            }
        )
    }
    var scope by remember { mutableStateOf(PdfTranslationScope.ALL_PAGES) }

    AlertDialog(
        onDismissRequest = { if (!progress.isRunning) onDismiss() },
        title = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Default.Translate, null, tint = MaterialTheme.colorScheme.primary)
                Spacer(Modifier.width(8.dp))
                Text(stringResource(R.string.translate_dialog_title))
            }
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Surface(
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f),
                    shape = MaterialTheme.shapes.small,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp)
                    ) {
                        Text(
                            text = stringResource(R.string.translate_detected_label),
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold
                        )
                        Spacer(Modifier.width(6.dp))
                        if (isDetectingLanguage) {
                            CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp)
                        } else {
                            val detectedText = when (detectedLanguage?.knownLanguage) {
                                TranslationLanguage.ENGLISH -> stringResource(R.string.lang_english)
                                TranslationLanguage.CZECH -> stringResource(R.string.lang_czech)
                                TranslationLanguage.RUSSIAN -> stringResource(R.string.lang_russian)
                                null -> {
                                    val code = detectedLanguage?.code
                                    if (!code.isNullOrBlank() && code != "und") code.uppercase()
                                    else stringResource(R.string.translate_auto_detect)
                                }
                            }
                            Text(
                                text = detectedText,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.primary,
                                fontWeight = FontWeight.Medium
                            )
                        }
                    }
                }

                Text(
                    text = stringResource(R.string.translate_source_label),
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold
                )
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = sourceOverride == null,
                        enabled = !progress.isRunning,
                        onClick = { sourceOverride = null },
                        label = { Text(stringResource(R.string.translate_auto_detect)) }
                    )
                    TranslationLanguage.entries.forEach { lang ->
                        FilterChip(
                            selected = sourceOverride == lang,
                            enabled = !progress.isRunning,
                            onClick = { sourceOverride = lang },
                            label = { Text(translationLanguageLabel(lang)) }
                        )
                    }
                }

                Text(
                    text = stringResource(R.string.translate_target_label),
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold
                )
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TranslationLanguage.entries.forEach { lang ->
                        FilterChip(
                            selected = targetLang == lang,
                            enabled = !progress.isRunning,
                            onClick = { targetLang = lang },
                            label = { Text(translationLanguageLabel(lang)) }
                        )
                    }
                }

                if (isPdf && pageCount > 1) {
                    Text(
                        text = stringResource(R.string.translate_scope_label),
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold
                    )
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(
                            selected = scope == PdfTranslationScope.ALL_PAGES,
                            enabled = !progress.isRunning,
                            onClick = { scope = PdfTranslationScope.ALL_PAGES },
                            label = { Text(stringResource(R.string.translate_scope_all_pages, pageCount)) }
                        )
                        FilterChip(
                            selected = scope == PdfTranslationScope.CURRENT_PAGE,
                            enabled = !progress.isRunning,
                            onClick = { scope = PdfTranslationScope.CURRENT_PAGE },
                            label = { Text(stringResource(R.string.translate_scope_current_page, currentPageOneBased)) }
                        )
                    }
                }

                Text(
                    text = stringResource(R.string.translate_preserves_layout_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                if (progress.isRunning) {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        if (progress.totalSteps > 0) {
                            LinearProgressIndicator(
                                progress = { (progress.currentStep.toFloat() / progress.totalSteps).coerceIn(0f, 1f) },
                                modifier = Modifier.fillMaxWidth()
                            )
                        } else {
                            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                        }
                        if (progress.detail.isNotBlank()) {
                            Text(
                                text = progress.detail,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(
                enabled = !progress.isRunning,
                onClick = {
                    onTranslate(sourceOverride, targetLang, scope)
                }
            ) {
                Text(stringResource(R.string.translate_start_button))
            }
        },
        dismissButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                if (progress.isRunning) {
                    TextButton(onClick = onCancelTranslation) {
                        Text(stringResource(R.string.cancel), color = MaterialTheme.colorScheme.error)
                    }
                } else {
                    if (hasPendingTranslation) {
                        TextButton(onClick = {
                            onRevertTranslation()
                            onDismiss()
                        }) {
                            Text(stringResource(R.string.translate_revert_original))
                        }
                    }
                    TextButton(onClick = onDismiss) {
                        Text(stringResource(R.string.close))
                    }
                }
            }
        }
    )
}

@Composable
fun SaveTranslatedDocumentDialog(
    targetLanguage: TranslationLanguage,
    isClosing: Boolean,
    onSaveCopy: () -> Unit,
    onSaveOriginal: () -> Unit,
    onDiscardAndClose: (() -> Unit)? = null,
    onMoreExportOptions: (() -> Unit)? = null,
    onDismiss: () -> Unit
) {
    val langLabel = translationLanguageLabel(targetLanguage)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.save_translated_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = stringResource(R.string.save_translated_message, langLabel),
                    style = MaterialTheme.typography.bodyMedium
                )
                Button(
                    onClick = onSaveCopy,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(Icons.Default.ContentCopy, null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(stringResource(R.string.save_as_copy_button))
                }
                OutlinedButton(
                    onClick = onSaveOriginal,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(Icons.Default.Save, null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(stringResource(R.string.save_as_original_button))
                }
                if (onMoreExportOptions != null) {
                    TextButton(
                        onClick = onMoreExportOptions,
                        modifier = Modifier.align(Alignment.End)
                    ) {
                        Text(stringResource(R.string.more_export_options))
                    }
                }
                if (isClosing && onDiscardAndClose != null) {
                    TextButton(
                        onClick = onDiscardAndClose,
                        modifier = Modifier.align(Alignment.End)
                    ) {
                        Text(stringResource(R.string.discard_changes), color = MaterialTheme.colorScheme.error)
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.cancel))
            }
        }
    )
}

@Composable
fun translationLanguageLabel(lang: TranslationLanguage): String = when (lang) {
    TranslationLanguage.ENGLISH -> stringResource(R.string.lang_english)
    TranslationLanguage.CZECH -> stringResource(R.string.lang_czech)
    TranslationLanguage.RUSSIAN -> stringResource(R.string.lang_russian)
}
