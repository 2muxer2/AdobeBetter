package com.adobebetter.app.ui.document

import android.graphics.Bitmap
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.RotateLeft
import androidx.compose.material.icons.automirrored.filled.RotateRight
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.SaveAlt
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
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
import androidx.compose.ui.unit.dp
import com.adobebetter.app.R
import com.adobebetter.app.data.model.ExtractedPdfImage
import com.adobebetter.app.data.model.ImageEditState
import com.adobebetter.app.data.model.PdfPageDescriptor
import com.adobebetter.app.data.model.PdfTextEditItem
import com.adobebetter.app.engine.image.ImageEditEngine
import kotlin.math.roundToInt

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PdfTextEditDialog(
    initialEdit: PdfTextEditItem,
    isNewBox: Boolean,
    onDismiss: () -> Unit,
    onApply: (PdfTextEditItem) -> Unit,
    onRemove: (() -> Unit)? = null
) {
    var text by remember { mutableStateOf(initialEdit.text) }
    var fontSize by remember { mutableFloatStateOf(initialEdit.fontSizePt) }
    var colorArgb by remember { mutableIntStateOf(initialEdit.colorArgb) }
    var bgColorArgb by remember { mutableStateOf(initialEdit.bgColorArgb) }
    var isBold by remember { mutableStateOf(initialEdit.isBold) }
    var isItalic by remember { mutableStateOf(initialEdit.isItalic) }

    val colorChoices = listOf(
        0xFF111111.toInt(),
        0xFFB71C1C.toInt(),
        0xFF1565C0.toInt(),
        0xFF2E7D32.toInt(),
        0xFFFFFFFF.toInt()
    )

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                if (isNewBox) stringResource(R.string.add_text_dialog_title)
                else stringResource(R.string.edit_text_dialog_title)
            )
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it },
                    label = { Text(stringResource(R.string.text_content_label)) },
                    minLines = 3,
                    maxLines = 8,
                    modifier = Modifier.fillMaxWidth()
                )

                Text(stringResource(R.string.font_size_label, fontSize.roundToInt()))
                Slider(
                    value = fontSize,
                    onValueChange = { fontSize = it },
                    valueRange = 8f..42f
                )

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = isBold,
                        onClick = { isBold = !isBold },
                        label = { Text(stringResource(R.string.bold_label)) }
                    )
                    FilterChip(
                        selected = isItalic,
                        onClick = { isItalic = !isItalic },
                        label = { Text(stringResource(R.string.italic_label)) }
                    )
                }

                Text(stringResource(R.string.text_color_label), style = MaterialTheme.typography.labelLarge)
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    colorChoices.forEach { c ->
                        Box(
                            modifier = Modifier
                                .size(30.dp)
                                .clip(CircleShape)
                                .background(Color(c))
                                .border(
                                    width = if (colorArgb == c) 3.dp else 1.dp,
                                    color = if (colorArgb == c) MaterialTheme.colorScheme.primary else Color.Gray,
                                    shape = CircleShape
                                )
                                .clickable { colorArgb = c }
                        )
                    }
                }

                Text(stringResource(R.string.background_fill_label), style = MaterialTheme.typography.labelLarge)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = bgColorArgb == null,
                        onClick = { bgColorArgb = null },
                        label = { Text(stringResource(R.string.bg_none)) }
                    )
                    FilterChip(
                        selected = bgColorArgb == 0xFFFFFFFF.toInt(),
                        onClick = { bgColorArgb = 0xFFFFFFFF.toInt() },
                        label = { Text(stringResource(R.string.bg_white)) }
                    )
                    FilterChip(
                        selected = bgColorArgb == 0xFFFFF8E1.toInt(),
                        onClick = { bgColorArgb = 0xFFFFF8E1.toInt() },
                        label = { Text(stringResource(R.string.bg_cream)) }
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    onApply(
                        initialEdit.copy(
                            text = text,
                            fontSizePt = fontSize,
                            colorArgb = colorArgb,
                            bgColorArgb = bgColorArgb,
                            isBold = isBold,
                            isItalic = isItalic
                        )
                    )
                }
            ) {
                Text(stringResource(R.string.apply))
            }
        },
        dismissButton = {
            Row {
                if (onRemove != null) {
                    TextButton(onClick = onRemove) {
                        Text(stringResource(R.string.remove_edit), color = MaterialTheme.colorScheme.error)
                    }
                }
                TextButton(onClick = onDismiss) {
                    Text(stringResource(R.string.cancel))
                }
            }
        }
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PdfImagesSheet(
    currentPageIndex: Int,
    pageImages: List<ExtractedPdfImage>,
    allImages: List<ExtractedPdfImage>,
    onInsertNewImage: () -> Unit,
    onSaveImageSeparately: (ExtractedPdfImage, Bitmap.CompressFormat) -> Unit,
    onSaveAllImagesSeparately: () -> Unit,
    onEditEmbeddedImage: (ExtractedPdfImage) -> Unit,
    onReplaceImage: (ExtractedPdfImage) -> Unit,
    onRemoveImage: (ExtractedPdfImage) -> Unit,
    onDismiss: () -> Unit
) {
    var showAllPages by remember { mutableStateOf(false) }
    val displayList = if (showAllPages) allImages else pageImages

    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = stringResource(R.string.images_panel_title),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f)
                )
                Button(onClick = onInsertNewImage) {
                    Icon(Icons.Default.Add, null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text(stringResource(R.string.insert_image))
                }
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = !showAllPages,
                        onClick = { showAllPages = false },
                        label = { Text(stringResource(R.string.page_indicator, currentPageIndex + 1, currentPageIndex + 1).substringBefore(" of").substringBefore(" z").substringBefore(" из")) }
                    )
                    FilterChip(
                        selected = showAllPages,
                        onClick = { showAllPages = true },
                        label = { Text("${stringResource(R.string.filter_all)} (${allImages.size})") }
                    )
                }

                if (allImages.isNotEmpty()) {
                    OutlinedButton(onClick = onSaveAllImagesSeparately) {
                        Icon(Icons.Default.SaveAlt, null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text(stringResource(R.string.save_all_images, allImages.size))
                    }
                }
            }

            if (displayList.isEmpty()) {
                Text(
                    text = stringResource(R.string.no_images_in_pdf),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(vertical = 18.dp)
                )
            } else {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 380.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    items(displayList, key = { it.id }) { img ->
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            tonalElevation = 2.dp,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(modifier = Modifier.padding(10.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Image(
                                        bitmap = img.previewBitmap.asImageBitmap(),
                                        contentDescription = img.xObjectName,
                                        contentScale = ContentScale.Crop,
                                        modifier = Modifier
                                            .size(64.dp)
                                            .clip(RoundedCornerShape(8.dp))
                                            .background(Color.White)
                                    )
                                    Spacer(Modifier.width(12.dp))
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = "${img.xObjectName} (p.${img.pageIndex + 1})",
                                            style = MaterialTheme.typography.titleSmall,
                                            fontWeight = FontWeight.SemiBold
                                        )
                                        Text(
                                            text = "${img.widthPx} × ${img.heightPx} px",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }
                                Spacer(Modifier.height(8.dp))
                                Row(
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    OutlinedButton(
                                        onClick = { onSaveImageSeparately(img, Bitmap.CompressFormat.PNG) },
                                        modifier = Modifier.weight(1f)
                                    ) {
                                        Text("PNG", maxLines = 1)
                                    }
                                    OutlinedButton(
                                        onClick = { onSaveImageSeparately(img, Bitmap.CompressFormat.JPEG) },
                                        modifier = Modifier.weight(1f)
                                    ) {
                                        Text("JPG", maxLines = 1)
                                    }
                                    OutlinedButton(
                                        onClick = { onEditEmbeddedImage(img) },
                                        modifier = Modifier.weight(1.2f)
                                    ) {
                                        Icon(Icons.Default.Edit, null, modifier = Modifier.size(15.dp))
                                        Spacer(Modifier.width(4.dp))
                                        Text(stringResource(R.string.edit_image_in_pdf), maxLines = 1)
                                    }
                                }
                                Row(
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    TextButton(onClick = { onReplaceImage(img) }) {
                                        Icon(Icons.Default.SwapHoriz, null, modifier = Modifier.size(16.dp))
                                        Spacer(Modifier.width(4.dp))
                                        Text(stringResource(R.string.replace_image))
                                    }
                                    TextButton(onClick = { onRemoveImage(img) }) {
                                        Icon(
                                            Icons.Default.Delete,
                                            null,
                                            tint = MaterialTheme.colorScheme.error,
                                            modifier = Modifier.size(16.dp)
                                        )
                                        Spacer(Modifier.width(4.dp))
                                        Text(
                                            stringResource(R.string.remove_image),
                                            color = MaterialTheme.colorScheme.error
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
            Spacer(Modifier.height(14.dp))
        }
    }
}

@Composable
fun EmbeddedPdfImageEditorDialog(
    sourceBitmap: Bitmap,
    imageEditEngine: ImageEditEngine,
    onSaveSeparately: (Bitmap, Bitmap.CompressFormat) -> Unit,
    onApplyIntoPdf: (Bitmap) -> Unit,
    onDismiss: () -> Unit
) {
    var editState by remember { mutableStateOf(ImageEditState()) }
    var preview by remember(sourceBitmap) { mutableStateOf(sourceBitmap) }
    LaunchedEffect(sourceBitmap, editState) {
        preview = if (!editState.isDirty) {
            sourceBitmap
        } else {
            if (preview !== sourceBitmap) kotlinx.coroutines.delay(35)
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
                imageEditEngine.renderEditedBitmap(sourceBitmap, editState)
            }
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.edit_image_in_pdf)) },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(210.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(Color.Black.copy(alpha = 0.08f)),
                    contentAlignment = Alignment.Center
                ) {
                    Image(
                        bitmap = preview.asImageBitmap(),
                        contentDescription = null,
                        contentScale = ContentScale.Fit
                    )
                }

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = {
                        editState = editState.copy(rotationDegrees = (editState.rotationDegrees + 90) % 360)
                    }) {
                        Text(stringResource(R.string.image_rotate))
                    }
                    OutlinedButton(onClick = {
                        editState = editState.copy(flipHorizontal = !editState.flipHorizontal)
                    }) {
                        Text(stringResource(R.string.image_flip_h))
                    }
                }

                Text(stringResource(R.string.image_brightness))
                Slider(
                    value = editState.brightness,
                    onValueChange = { editState = editState.copy(brightness = it) },
                    valueRange = -80f..80f
                )
                Text(stringResource(R.string.image_contrast))
                Slider(
                    value = editState.contrast,
                    onValueChange = { editState = editState.copy(contrast = it) },
                    valueRange = 0.5f..2.0f
                )
                Text(stringResource(R.string.image_saturation))
                Slider(
                    value = editState.saturation,
                    onValueChange = { editState = editState.copy(saturation = it) },
                    valueRange = 0f..2.0f
                )

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = { onSaveSeparately(preview, Bitmap.CompressFormat.PNG) },
                        modifier = Modifier.weight(1f)
                    ) {
                        Text(stringResource(R.string.save_as_png))
                    }
                    OutlinedButton(
                        onClick = { onSaveSeparately(preview, Bitmap.CompressFormat.JPEG) },
                        modifier = Modifier.weight(1f)
                    ) {
                        Text(stringResource(R.string.save_as_jpeg))
                    }
                }
            }
        },
        confirmButton = {
            Button(onClick = { onApplyIntoPdf(preview) }) {
                Text(stringResource(R.string.apply))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.cancel))
            }
        }
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PdfPageManagerSheet(
    pages: List<PdfPageDescriptor>,
    currentPageIndex: Int,
    onSelectPage: (Int) -> Unit,
    onRotatePage: (Int, Int) -> Unit,
    onMovePage: (Int, Int) -> Unit,
    onInsertBlankAfter: (Int) -> Unit,
    onDeletePage: (Int) -> Unit,
    onExtractSelectedPages: (List<Int>) -> Unit,
    onExportPagePng: (Int) -> Unit,
    onDismiss: () -> Unit
) {
    val selectedForExtract = remember(pages.size) { mutableStateListOf<Int>().apply { add(currentPageIndex) } }

    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = stringResource(R.string.page_manager_title),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f)
                )
                OutlinedButton(onClick = { onInsertBlankAfter(currentPageIndex) }) {
                    Icon(Icons.Default.Add, null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text(stringResource(R.string.insert_blank_page))
                }
            }

            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 360.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                itemsIndexed(pages, key = { _, p -> p.id }) { idx, desc ->
                    val checked = idx in selectedForExtract
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        tonalElevation = if (idx == currentPageIndex) 4.dp else 1.dp,
                        border = if (idx == currentPageIndex) {
                            BorderStroke(1.dp, MaterialTheme.colorScheme.primary)
                        } else null,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onSelectPage(idx) }
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp)
                        ) {
                            Checkbox(
                                checked = checked,
                                onCheckedChange = { isChecked ->
                                    if (isChecked) selectedForExtract.add(idx)
                                    else selectedForExtract.remove(idx)
                                }
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = stringResource(R.string.page_indicator, idx + 1, pages.size),
                                    fontWeight = FontWeight.SemiBold
                                )
                                if (desc.extraRotationDegrees != 0) {
                                    Text(
                                        text = "+${desc.extraRotationDegrees}°",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.primary
                                    )
                                }
                            }
                            IconButton(onClick = { onRotatePage(idx, -90) }) {
                                Icon(Icons.AutoMirrored.Filled.RotateLeft, stringResource(R.string.rotate_left))
                            }
                            IconButton(onClick = { onRotatePage(idx, 90) }) {
                                Icon(Icons.AutoMirrored.Filled.RotateRight, stringResource(R.string.rotate_right))
                            }
                            IconButton(
                                onClick = { onMovePage(idx, idx - 1) },
                                enabled = idx > 0
                            ) {
                                Icon(Icons.Default.ArrowUpward, stringResource(R.string.move_page_up))
                            }
                            IconButton(
                                onClick = { onMovePage(idx, idx + 1) },
                                enabled = idx < pages.lastIndex
                            ) {
                                Icon(Icons.Default.ArrowDownward, stringResource(R.string.move_page_down))
                            }
                            IconButton(
                                onClick = { onDeletePage(idx) },
                                enabled = pages.size > 1
                            ) {
                                Icon(
                                    Icons.Default.Delete,
                                    stringResource(R.string.delete_page),
                                    tint = if (pages.size > 1) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.outline
                                )
                            }
                        }
                    }
                }
            }

            HorizontalDivider()
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 14.dp)
            ) {
                Button(
                    onClick = { onExtractSelectedPages(selectedForExtract.sorted()) },
                    enabled = selectedForExtract.isNotEmpty(),
                    modifier = Modifier.weight(1f)
                ) {
                    Text(stringResource(R.string.extract_selected_pages_pdf), maxLines = 2)
                }
                OutlinedButton(
                    onClick = { onExportPagePng(currentPageIndex) },
                    modifier = Modifier.weight(1f)
                ) {
                    Text(stringResource(R.string.export_page_as_png), maxLines = 2)
                }
            }
        }
    }
}

@Composable
fun PdfPasswordDialog(
    wrongPassword: Boolean,
    onUnlock: (String) -> Unit,
    onCancel: () -> Unit
) {
    var pwd by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onCancel,
        title = { Text(stringResource(R.string.pdf_password_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = pwd,
                    onValueChange = { pwd = it },
                    label = { Text(stringResource(R.string.pdf_password_hint)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                if (wrongPassword) {
                    Text(
                        text = stringResource(R.string.wrong_password),
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall
                    )
                }
            }
        },
        confirmButton = {
            Button(onClick = { onUnlock(pwd) }, enabled = pwd.isNotEmpty()) {
                Text(stringResource(R.string.unlock))
            }
        },
        dismissButton = {
            TextButton(onClick = onCancel) { Text(stringResource(R.string.cancel)) }
        }
    )
}
