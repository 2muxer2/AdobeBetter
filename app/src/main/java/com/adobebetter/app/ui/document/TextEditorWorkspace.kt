package com.adobebetter.app.ui.document

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Redo
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.FindReplace
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.Translate
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.adobebetter.app.R

@Composable
fun TextEditorWorkspace(
    textContent: String,
    canUndo: Boolean,
    canRedo: Boolean,
    onTextChange: (String) -> Unit,
    onReplaceAll: (String, String) -> Unit,
    onOpenTranslateDialog: () -> Unit = {},
    onUndo: () -> Unit,
    onRedo: () -> Unit
) {
    var fontSizeSp by remember { mutableFloatStateOf(15f) }
    var useMonospace by remember { mutableStateOf(false) }
    var wordWrap by remember { mutableStateOf(true) }
    var showFindReplace by remember { mutableStateOf(false) }
    var findQuery by remember { mutableStateOf("") }
    var replaceWith by remember { mutableStateOf("") }

    Column(modifier = Modifier.fillMaxSize()) {
        if (showFindReplace) {
            Surface(tonalElevation = 2.dp, modifier = Modifier.fillMaxWidth()) {
                Column(
                    modifier = Modifier.padding(10.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = findQuery,
                            onValueChange = { findQuery = it },
                            placeholder = { Text(stringResource(R.string.search_in_document_hint)) },
                            singleLine = true,
                            modifier = Modifier.weight(1f)
                        )
                        OutlinedTextField(
                            value = replaceWith,
                            onValueChange = { replaceWith = it },
                            placeholder = { Text(stringResource(R.string.text_replace_hint)) },
                            singleLine = true,
                            modifier = Modifier.weight(1f)
                        )
                    }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.End,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Button(
                            onClick = { onReplaceAll(findQuery, replaceWith) },
                            enabled = findQuery.isNotEmpty()
                        ) {
                            Text(stringResource(R.string.replace_all))
                        }
                    }
                }
            }
        }

        val verticalScroll = rememberScrollState()
        val horizontalScroll = rememberScrollState()

        BasicTextField(
            value = textContent,
            onValueChange = onTextChange,
            textStyle = TextStyle(
                color = MaterialTheme.colorScheme.onBackground,
                fontSize = fontSizeSp.sp,
                lineHeight = (fontSizeSp * 1.4f).sp,
                fontFamily = if (useMonospace) FontFamily.Monospace else FontFamily.SansSerif
            ),
            cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .padding(14.dp)
                .verticalScroll(verticalScroll)
                .then(if (!wordWrap) Modifier.horizontalScroll(horizontalScroll) else Modifier)
        )

        Surface(tonalElevation = 4.dp, modifier = Modifier.fillMaxWidth()) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 6.dp, vertical = 4.dp)
            ) {
                IconButton(onClick = onUndo, enabled = canUndo) {
                    Icon(Icons.AutoMirrored.Filled.Undo, stringResource(R.string.undo))
                }
                IconButton(onClick = onRedo, enabled = canRedo) {
                    Icon(Icons.AutoMirrored.Filled.Redo, stringResource(R.string.redo))
                }
                IconButton(onClick = { showFindReplace = !showFindReplace }) {
                    Icon(Icons.Default.FindReplace, stringResource(R.string.search))
                }
                IconButton(onClick = onOpenTranslateDialog) {
                    Icon(Icons.Default.Translate, stringResource(R.string.translate_action))
                }
                IconButton(onClick = { fontSizeSp = (fontSizeSp - 1.5f).coerceAtLeast(10f) }) {
                    Icon(Icons.Default.Remove, null)
                }
                IconButton(onClick = { fontSizeSp = (fontSizeSp + 1.5f).coerceAtMost(28f) }) {
                    Icon(Icons.Default.Add, null)
                }
                Spacer(Modifier.width(4.dp))
                FilterChip(
                    selected = useMonospace,
                    onClick = { useMonospace = !useMonospace },
                    label = { Text(stringResource(R.string.monospace_font)) }
                )
                Spacer(Modifier.width(6.dp))
                FilterChip(
                    selected = wordWrap,
                    onClick = { wordWrap = !wordWrap },
                    label = { Text(stringResource(R.string.word_wrap)) }
                )
                Spacer(Modifier.weight(1f))
                Text(
                    text = stringResource(
                        R.string.text_stats,
                        textContent.lines().size,
                        textContent.length
                    ),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(end = 6.dp)
                )
            }
        }
    }
}
