package com.adobebetter.app.ui.document

import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Redo
import androidx.compose.material.icons.automirrored.filled.RotateRight
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.Crop
import androidx.compose.material.icons.filled.Draw
import androidx.compose.material.icons.filled.Flip
import androidx.compose.material.icons.filled.TextFields
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.ZoomIn
import androidx.compose.material.icons.filled.ZoomOut
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.adobebetter.app.R
import com.adobebetter.app.data.model.ImageEditState
import com.adobebetter.app.data.model.ImageTextOverlay
import com.adobebetter.app.data.model.NormalizedPoint
import com.adobebetter.app.data.model.NormalizedRect
import com.adobebetter.app.engine.image.ImageEditEngine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.roundToInt

private enum class ImageEditorTab {
    NONE,
    CROP,
    ADJUST,
    DRAW
}

@Composable
fun ImageEditorWorkspace(
    sourceBitmap: Bitmap?,
    editState: ImageEditState,
    imageEditEngine: ImageEditEngine,
    drawColorArgb: Int,
    canUndo: Boolean,
    canRedo: Boolean,
    onDrawColorChange: (Int) -> Unit,
    onUpdateEdit: ((ImageEditState) -> ImageEditState) -> Unit,
    onAddTextOverlay: (ImageTextOverlay) -> Unit,
    onMoveTextOverlay: (String, Float, Float) -> Unit,
    onAddStroke: (List<NormalizedPoint>) -> Unit,
    onUndo: () -> Unit,
    onRedo: () -> Unit
) {
    var activeTab by remember { mutableStateOf(ImageEditorTab.NONE) }
    var showAddTextDialog by remember { mutableStateOf(false) }
    val livePoints = remember { mutableStateListOf<NormalizedPoint>() }

    var previewBitmap by remember(sourceBitmap) { mutableStateOf<Bitmap?>(sourceBitmap) }
    LaunchedEffect(sourceBitmap, editState) {
        if (sourceBitmap != null && !sourceBitmap.isRecycled) {
            val rendered = withContext(Dispatchers.Default) {
                imageEditEngine.renderEditedBitmap(sourceBitmap, editState)
            }
            previewBitmap = rendered
        } else {
            previewBitmap = null
        }
    }

    var localZoom by remember { mutableFloatStateOf(1.0f) }
    var panOffset by remember { mutableStateOf(Offset.Zero) }
    var viewportSize by remember { mutableStateOf(IntSize.Zero) }

    val latestActiveTab by rememberUpdatedState(activeTab)
    val latestViewportSize by rememberUpdatedState(viewportSize)

    Column(modifier = Modifier.fillMaxSize()) {
        // Preview Canvas with smooth 60fps GPU pinch/pan/double-tap zoom
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f))
                .clipToBounds()
                .onSizeChanged { viewportSize = it }
                .pointerInput(Unit) {
                    detectTapGestures(
                        onDoubleTap = {
                            if (latestActiveTab != ImageEditorTab.DRAW) {
                                if (localZoom > 1.15f) {
                                    localZoom = 1.0f
                                    panOffset = Offset.Zero
                                } else {
                                    localZoom = 2.4f
                                }
                            }
                        }
                    )
                }
                .pointerInput(Unit) {
                    awaitEachGesture {
                        awaitFirstDown(requireUnconsumed = false)
                        var wasPinching = false
                        do {
                            val event = awaitPointerEvent()
                            if (latestActiveTab == ImageEditorTab.DRAW) continue
                            val pressedCount = event.changes.count { it.pressed }
                            if (pressedCount >= 2) {
                                wasPinching = true
                                val zoomChange = event.calculateZoom()
                                val panChange = event.calculatePan()
                                val nextZoom = (localZoom * zoomChange).coerceIn(1.0f, 5.0f)
                                localZoom = nextZoom
                                panOffset = clampImagePan(panOffset + panChange, nextZoom, latestViewportSize)
                                event.changes.forEach { if (it.positionChanged()) it.consume() }
                            } else if (!wasPinching && pressedCount == 1 && localZoom > 1.02f) {
                                val change = event.changes.first()
                                val drag = change.position - change.previousPosition
                                if (drag != Offset.Zero) {
                                    val next = clampImagePan(panOffset + drag, localZoom, latestViewportSize)
                                    if (abs(next.x - panOffset.x) > 0.25f || abs(next.y - panOffset.y) > 0.25f) {
                                        panOffset = next
                                        change.consume()
                                    }
                                }
                            }
                        } while (event.changes.any { it.pressed })
                    }
                }
                .padding(12.dp),
            contentAlignment = Alignment.Center
        ) {
            val bmp = previewBitmap
            if (bmp != null && !bmp.isRecycled) {
                val aspect = bmp.width.toFloat() / bmp.height.coerceAtLeast(1).toFloat()
                BoxWithConstraints(
                    modifier = Modifier
                        .fillMaxWidth()
                        .aspectRatio(aspect.coerceIn(0.35f, 2.5f))
                        .graphicsLayer {
                            scaleX = localZoom
                            scaleY = localZoom
                            translationX = panOffset.x
                            translationY = panOffset.y
                        }
                        .then(
                            if (activeTab == ImageEditorTab.DRAW) {
                                Modifier.pointerInput(Unit) {
                                    detectDragGestures(
                                        onDragStart = { start ->
                                            livePoints.clear()
                                            livePoints.add(
                                                NormalizedPoint(
                                                    (start.x / size.width).coerceIn(0f, 1f),
                                                    (start.y / size.height).coerceIn(0f, 1f)
                                                )
                                            )
                                        },
                                        onDrag = { change, _ ->
                                            change.consume()
                                            livePoints.add(
                                                NormalizedPoint(
                                                    (change.position.x / size.width).coerceIn(0f, 1f),
                                                    (change.position.y / size.height).coerceIn(0f, 1f)
                                                )
                                            )
                                        },
                                        onDragEnd = {
                                            if (livePoints.size >= 2) {
                                                onAddStroke(livePoints.toList())
                                            }
                                            livePoints.clear()
                                        },
                                        onDragCancel = { livePoints.clear() }
                                    )
                                }
                            } else Modifier
                        )
                ) {
                    val boxW = constraints.maxWidth.toFloat().coerceAtLeast(1f)
                    val boxH = constraints.maxHeight.toFloat().coerceAtLeast(1f)

                    Image(
                        bitmap = bmp.asImageBitmap(),
                        contentDescription = null,
                        contentScale = ContentScale.FillBounds,
                        modifier = Modifier.fillMaxSize()
                    )

                    // Invisible drag handles on existing text overlays so user can reposition them
                    editState.textOverlays.forEach { overlay ->
                        Box(
                            modifier = Modifier
                                .offset {
                                    IntOffset(
                                        (overlay.xNorm * boxW - 44f).roundToInt(),
                                        (overlay.yNorm * boxH - 22f).roundToInt()
                                    )
                                }
                                .size(88.dp, 44.dp)
                                .border(1.dp, Color.White.copy(alpha = 0.35f), RoundedCornerShape(6.dp))
                                .pointerInput(overlay.id) {
                                    detectDragGestures { change, drag ->
                                        change.consume()
                                        onMoveTextOverlay(overlay.id, drag.x / boxW, drag.y / boxH)
                                    }
                                }
                        )
                    }

                    if (livePoints.size >= 2) {
                        Canvas(modifier = Modifier.fillMaxSize()) {
                            val path = Path().apply {
                                moveTo(livePoints[0].x * size.width, livePoints[0].y * size.height)
                                for (i in 1 until livePoints.size) {
                                    lineTo(livePoints[i].x * size.width, livePoints[i].y * size.height)
                                }
                            }
                            drawPath(
                                path = path,
                                color = Color(drawColorArgb),
                                style = Stroke(width = 8f, cap = StrokeCap.Round, join = StrokeJoin.Round)
                            )
                        }
                    }
                }
            }

            // Compact zoom pill
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = MaterialTheme.colorScheme.surface.copy(alpha = 0.9f),
                tonalElevation = 4.dp,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = 4.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                ) {
                    IconButton(
                        onClick = {
                            localZoom = (localZoom - 0.25f).coerceIn(1.0f, 5.0f)
                            panOffset = clampImagePan(panOffset, localZoom, viewportSize)
                        },
                        modifier = Modifier.size(28.dp)
                    ) {
                        Icon(Icons.Default.ZoomOut, null, modifier = Modifier.size(16.dp))
                    }
                    Text(
                        text = stringResource(R.string.zoom_percent, (localZoom * 100).roundToInt()),
                        style = MaterialTheme.typography.labelSmall,
                        modifier = Modifier.clickable {
                            localZoom = 1.0f
                            panOffset = Offset.Zero
                        }
                    )
                    IconButton(
                        onClick = {
                            localZoom = (localZoom + 0.25f).coerceIn(1.0f, 5.0f)
                            panOffset = clampImagePan(panOffset, localZoom, viewportSize)
                        },
                        modifier = Modifier.size(28.dp)
                    ) {
                        Icon(Icons.Default.ZoomIn, null, modifier = Modifier.size(16.dp))
                    }
                }
            }
        }

        // Contextual adjustment / crop / draw panel
        when (activeTab) {
            ImageEditorTab.CROP -> {
                Surface(tonalElevation = 2.dp, modifier = Modifier.fillMaxWidth()) {
                    LazyRow(
                        contentPadding = PaddingValues(10.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        item {
                            FilterChip(
                                selected = editState.cropRect == NormalizedRect(0f, 0f, 1f, 1f),
                                onClick = { onUpdateEdit { it.copy(cropRect = NormalizedRect(0f, 0f, 1f, 1f)) } },
                                label = { Text(stringResource(R.string.crop_full)) }
                            )
                        }
                        item {
                            FilterChip(
                                selected = false,
                                onClick = {
                                    onUpdateEdit { it.copy(cropRect = NormalizedRect(0.15f, 0.15f, 0.85f, 0.85f)) }
                                },
                                label = { Text(stringResource(R.string.crop_margin_trim)) }
                            )
                        }
                        item {
                            FilterChip(
                                selected = false,
                                onClick = {
                                    val w = previewBitmap?.width?.toFloat() ?: 1f
                                    val h = previewBitmap?.height?.toFloat() ?: 1f
                                    val minSide = minOf(w, h)
                                    val nw = (minSide / w) * 0.5f
                                    val nh = (minSide / h) * 0.5f
                                    onUpdateEdit {
                                        it.copy(cropRect = NormalizedRect(0.5f - nw, 0.5f - nh, 0.5f + nw, 0.5f + nh))
                                    }
                                },
                                label = { Text(stringResource(R.string.crop_square)) }
                            )
                        }
                        item {
                            FilterChip(
                                selected = false,
                                onClick = {
                                    onUpdateEdit { it.copy(cropRect = NormalizedRect(0.05f, 0.12f, 0.95f, 0.88f)) }
                                },
                                label = { Text(stringResource(R.string.crop_4_3)) }
                            )
                        }
                        item {
                            FilterChip(
                                selected = false,
                                onClick = {
                                    onUpdateEdit { it.copy(cropRect = NormalizedRect(0.02f, 0.22f, 0.98f, 0.78f)) }
                                },
                                label = { Text(stringResource(R.string.crop_16_9)) }
                            )
                        }
                    }
                }
            }
            ImageEditorTab.ADJUST -> {
                Surface(tonalElevation = 2.dp, modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp)) {
                        Text(stringResource(R.string.image_brightness), style = MaterialTheme.typography.labelMedium)
                        Slider(
                            value = editState.brightness,
                            onValueChange = { b -> onUpdateEdit { it.copy(brightness = b) } },
                            valueRange = -80f..80f
                        )
                        Text(stringResource(R.string.image_contrast), style = MaterialTheme.typography.labelMedium)
                        Slider(
                            value = editState.contrast,
                            onValueChange = { c -> onUpdateEdit { it.copy(contrast = c) } },
                            valueRange = 0.5f..2.0f
                        )
                        Text(stringResource(R.string.image_saturation), style = MaterialTheme.typography.labelMedium)
                        Slider(
                            value = editState.saturation,
                            onValueChange = { s -> onUpdateEdit { it.copy(saturation = s) } },
                            valueRange = 0f..2.0f
                        )
                        TextButton(onClick = {
                            onUpdateEdit { it.copy(brightness = 0f, contrast = 1f, saturation = 1f) }
                        }) {
                            Text(stringResource(R.string.image_reset_adjustments))
                        }
                    }
                }
            }
            ImageEditorTab.DRAW -> {
                Surface(tonalElevation = 2.dp, modifier = Modifier.fillMaxWidth()) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp)
                    ) {
                        listOf(
                            0xFFD32F2F.toInt(),
                            0xFF1565C0.toInt(),
                            0xFF2E7D32.toInt(),
                            0xFFFFEB3B.toInt(),
                            0xFFFFFFFF.toInt(),
                            0xFF111111.toInt()
                        ).forEach { c ->
                            Box(
                                modifier = Modifier
                                    .size(28.dp)
                                    .clip(CircleShape)
                                    .background(Color(c))
                                    .border(
                                        width = if (drawColorArgb == c) 3.dp else 1.dp,
                                        color = if (drawColorArgb == c) MaterialTheme.colorScheme.primary else Color.Gray,
                                        shape = CircleShape
                                    )
                                    .clickable { onDrawColorChange(c) }
                            )
                        }
                    }
                }
            }
            ImageEditorTab.NONE -> Unit
        }

        // Bottom Toolbar
        Surface(tonalElevation = 4.dp, modifier = Modifier.fillMaxWidth()) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                IconButton(onClick = onUndo, enabled = canUndo) {
                    Icon(Icons.AutoMirrored.Filled.Undo, stringResource(R.string.undo))
                }
                IconButton(onClick = onRedo, enabled = canRedo) {
                    Icon(Icons.AutoMirrored.Filled.Redo, stringResource(R.string.redo))
                }
                LazyRow(
                    modifier = Modifier.weight(1f),
                    contentPadding = PaddingValues(horizontal = 6.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    item {
                        OutlinedButton(onClick = {
                            onUpdateEdit { it.copy(rotationDegrees = (it.rotationDegrees + 90) % 360) }
                        }) {
                            Icon(Icons.AutoMirrored.Filled.RotateRight, null, Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text(stringResource(R.string.image_rotate))
                        }
                    }
                    item {
                        OutlinedButton(onClick = {
                            onUpdateEdit { it.copy(flipHorizontal = !it.flipHorizontal) }
                        }) {
                            Icon(Icons.Default.Flip, null, Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text(stringResource(R.string.image_flip_h))
                        }
                    }
                    item {
                        FilterChip(
                            selected = activeTab == ImageEditorTab.CROP,
                            onClick = {
                                activeTab = if (activeTab == ImageEditorTab.CROP) ImageEditorTab.NONE else ImageEditorTab.CROP
                            },
                            leadingIcon = { Icon(Icons.Default.Crop, null, Modifier.size(16.dp)) },
                            label = { Text(stringResource(R.string.image_crop)) }
                        )
                    }
                    item {
                        FilterChip(
                            selected = activeTab == ImageEditorTab.ADJUST,
                            onClick = {
                                activeTab = if (activeTab == ImageEditorTab.ADJUST) ImageEditorTab.NONE else ImageEditorTab.ADJUST
                            },
                            leadingIcon = { Icon(Icons.Default.Tune, null, Modifier.size(16.dp)) },
                            label = { Text(stringResource(R.string.image_adjust)) }
                        )
                    }
                    item {
                        OutlinedButton(onClick = { showAddTextDialog = true }) {
                            Icon(Icons.Default.TextFields, null, Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text(stringResource(R.string.tool_add_text))
                        }
                    }
                    item {
                        FilterChip(
                            selected = activeTab == ImageEditorTab.DRAW,
                            onClick = {
                                activeTab = if (activeTab == ImageEditorTab.DRAW) ImageEditorTab.NONE else ImageEditorTab.DRAW
                            },
                            leadingIcon = { Icon(Icons.Default.Draw, null, Modifier.size(16.dp)) },
                            label = { Text(stringResource(R.string.tool_draw)) }
                        )
                    }
                }
            }
        }
    }

    if (showAddTextDialog) {
        var text by remember { mutableStateOf("") }
        var colorArgb by remember { mutableStateOf(0xFFFFFFFF.toInt()) }
        AlertDialog(
            onDismissRequest = { showAddTextDialog = false },
            title = { Text(stringResource(R.string.add_text_dialog_title)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = text,
                        onValueChange = { text = it },
                        label = { Text(stringResource(R.string.text_content_label)) },
                        minLines = 2,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(0xFFFFFFFF.toInt(), 0xFF111111.toInt(), 0xFFB71C1C.toInt(), 0xFFFFEB3B.toInt()).forEach { c ->
                            Box(
                                modifier = Modifier
                                    .size(26.dp)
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
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        if (text.isNotBlank()) {
                            onAddTextOverlay(ImageTextOverlay(text = text, colorArgb = colorArgb))
                        }
                        showAddTextDialog = false
                    },
                    enabled = text.isNotBlank()
                ) {
                    Text(stringResource(R.string.apply))
                }
            },
            dismissButton = {
                TextButton(onClick = { showAddTextDialog = false }) {
                    Text(stringResource(R.string.cancel))
                }
            }
        )
    }
}

private fun clampImagePan(raw: Offset, zoom: Float, viewport: IntSize): Offset {
    if (zoom <= 1.02f || viewport.width <= 0 || viewport.height <= 0) return Offset.Zero
    val maxPanX = (viewport.width * (zoom - 1f) / 2f).coerceAtLeast(0f)
    val maxPanY = (viewport.height * (zoom - 1f) / 2f).coerceAtLeast(0f)
    return Offset(
        x = raw.x.coerceIn(-maxPanX, maxPanX),
        y = raw.y.coerceIn(-maxPanY, maxPanY)
    )
}
