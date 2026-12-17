package com.adobebetter.app.ui.document

import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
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
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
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
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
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
        if (sourceBitmap == null || sourceBitmap.isRecycled) {
            previewBitmap = null
        } else if (!editState.isDirty) {
            previewBitmap = sourceBitmap
        } else {
            if (previewBitmap !== sourceBitmap) {
                delay(35)
            }
            val rendered = withContext(Dispatchers.Default) {
                imageEditEngine.renderEditedBitmap(sourceBitmap, editState)
            }
            previewBitmap = rendered
        }
    }

    var localZoom by remember { mutableFloatStateOf(1.0f) }
    var panOffset by remember { mutableStateOf(Offset.Zero) }
    var viewportSize by remember { mutableStateOf(IntSize.Zero) }
    var contentFitSize by remember { mutableStateOf(IntSize.Zero) }

    val latestActiveTab by rememberUpdatedState(activeTab)
    val latestViewportSize by rememberUpdatedState(viewportSize)
    val latestContentSize by rememberUpdatedState(contentFitSize)

    Column(modifier = Modifier.fillMaxSize()) {
        // Preview Canvas with smooth 60fps GPU focal-point pinch, pan, and double-tap zoom
        BoxWithConstraints(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f))
                .clipToBounds()
                .padding(12.dp)
                .onSizeChanged {
                    viewportSize = it
                    panOffset = ZoomMath.clampZoomPan(panOffset, localZoom, it, contentFitSize)
                }
                .pointerInput(Unit) {
                    var lastTapTimeMs = 0L
                    var lastTapPos = Offset.Zero
                    val touchSlop = viewConfiguration.touchSlop

                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                        var wasPinching = false
                        var didDrag = false
                        var totalMove = Offset.Zero
                        var upPos = down.position

                        do {
                            val event = awaitPointerEvent(PointerEventPass.Initial)
                            if (latestActiveTab == ImageEditorTab.DRAW) continue

                            val pressed = event.changes.filter { it.pressed }
                            if (pressed.size >= 2) {
                                wasPinching = true
                                val zoomChange = event.calculateZoom()
                                val panChange = event.calculatePan()
                                val centroid = event.calculateCentroid(useCurrent = true)
                                val (nextZoom, nextPan) = ZoomMath.applyFocalPinchStep(
                                    currentZoom = localZoom,
                                    currentPan = panOffset,
                                    zoomChange = zoomChange,
                                    panChange = panChange,
                                    centroid = centroid,
                                    viewport = latestViewportSize,
                                    minZoom = ZoomMath.MIN_IMAGE_ZOOM,
                                    maxZoom = ZoomMath.MAX_IMAGE_ZOOM,
                                    contentSize = latestContentSize
                                )
                                localZoom = nextZoom
                                panOffset = nextPan
                                event.changes.forEach { if (it.positionChanged()) it.consume() }
                            } else if (!wasPinching && pressed.size == 1) {
                                val active = pressed[0]
                                upPos = active.position
                                val drag = active.position - active.previousPosition
                                if (!ZoomMath.isFiniteOffset(drag)) continue
                                totalMove += drag
                                if (!didDrag && totalMove.getDistance() > touchSlop) {
                                    didDrag = true
                                }
                                if (didDrag && localZoom > 1.02f && drag != Offset.Zero) {
                                    panOffset = ZoomMath.clampZoomPan(
                                        rawPan = panOffset + drag,
                                        zoom = localZoom,
                                        viewport = latestViewportSize,
                                        contentSize = latestContentSize
                                    )
                                    active.consume()
                                }
                            } else {
                                event.changes.firstOrNull()?.let { upPos = it.position }
                            }
                        } while (event.changes.any { it.pressed })

                        if (!wasPinching && !didDrag && latestActiveTab != ImageEditorTab.DRAW) {
                            val now = android.os.SystemClock.uptimeMillis()
                            val dist = (upPos - lastTapPos).getDistance()
                            if (now - lastTapTimeMs <= 300L && dist <= touchSlop * 4.5f) {
                                val (nextZoom, nextPan) = ZoomMath.applyDoubleTapZoom(
                                    currentZoom = localZoom,
                                    currentPan = panOffset,
                                    tapPosition = upPos,
                                    viewport = latestViewportSize,
                                    targetZoom = 2.5f,
                                    contentSize = latestContentSize
                                )
                                localZoom = nextZoom
                                panOffset = nextPan
                                lastTapTimeMs = 0L
                            } else {
                                lastTapTimeMs = now
                                lastTapPos = upPos
                            }
                        }
                    }
                },
            contentAlignment = Alignment.Center
        ) {
            val bmp = previewBitmap
            val density = LocalDensity.current
            if (bmp != null && !bmp.isRecycled) {
                val fitted = remember(bmp.width, bmp.height, constraints.maxWidth, constraints.maxHeight) {
                    ZoomMath.fitBitmapSizePx(
                        bitmapW = bmp.width,
                        bitmapH = bmp.height,
                        maxW = constraints.maxWidth.toFloat(),
                        maxH = constraints.maxHeight.toFloat()
                    )
                }
                contentFitSize = fitted
                val boxW = fitted.width.toFloat().coerceAtLeast(1f)
                val boxH = fitted.height.toFloat().coerceAtLeast(1f)
                val boxWDp = with(density) { fitted.width.toDp() }
                val boxHDp = with(density) { fitted.height.toDp() }

                Box(
                    modifier = Modifier
                        .size(boxWDp, boxHDp)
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
                            localZoom = (localZoom - 0.25f).coerceIn(ZoomMath.MIN_IMAGE_ZOOM, ZoomMath.MAX_IMAGE_ZOOM)
                            panOffset = ZoomMath.clampZoomPan(panOffset, localZoom, viewportSize, contentFitSize)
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
                            localZoom = (localZoom + 0.25f).coerceIn(ZoomMath.MIN_IMAGE_ZOOM, ZoomMath.MAX_IMAGE_ZOOM)
                            panOffset = ZoomMath.clampZoomPan(panOffset, localZoom, viewportSize, contentFitSize)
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
