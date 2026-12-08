package com.adobebetter.app.ui.document

import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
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
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.VerticalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Redo
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.BorderColor
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Draw
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.TextFields
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.ZoomIn
import androidx.compose.material.icons.filled.ZoomOut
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
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.adobebetter.app.R
import com.adobebetter.app.data.model.EffectiveFileSettings
import com.adobebetter.app.data.model.ExtractedPdfImage
import com.adobebetter.app.data.model.ExtractedTextBlock
import com.adobebetter.app.data.model.NormalizedPoint
import com.adobebetter.app.data.model.NormalizedRect
import com.adobebetter.app.data.model.PageColorFilter
import com.adobebetter.app.data.model.PdfEditorTool
import com.adobebetter.app.data.model.PdfImageEditItem
import com.adobebetter.app.data.model.PdfPageDescriptor
import com.adobebetter.app.data.model.PdfStrokePath
import com.adobebetter.app.data.model.PdfTextEditItem
import com.adobebetter.app.data.model.PendingPdfEdits
import com.adobebetter.app.data.model.ReadingMode
import com.adobebetter.app.engine.pdf.PageDimensions
import com.adobebetter.app.engine.pdf.PdfRenderEngine
import com.adobebetter.app.engine.pdf.PdfSearchMatch
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

@Composable
fun PdfEditorWorkspace(
    effectiveSettings: EffectiveFileSettings,
    pdfRenderEngine: PdfRenderEngine,
    renderEpoch: Int,
    pageDescriptors: List<PdfPageDescriptor>,
    currentPageIndex: Int,
    zoomFactor: Float,
    activeTool: PdfEditorTool,
    pendingEdits: PendingPdfEdits,
    extractedTextBlocks: Map<Int, List<ExtractedTextBlock>>,
    pageImages: List<ExtractedPdfImage>,
    allPdfImages: List<ExtractedPdfImage>,
    drawColorArgb: Int,
    highlightColorArgb: Int,
    strokeWidthNorm: Float,
    canUndo: Boolean,
    canRedo: Boolean,
    searchMatches: List<PdfSearchMatch>,
    onPageChanged: (Int) -> Unit,
    onZoomChange: (Float) -> Unit,
    onToolChange: (PdfEditorTool) -> Unit,
    onDrawColorChange: (Int) -> Unit,
    onHighlightColorChange: (Int) -> Unit,
    onStrokeWidthChange: (Float) -> Unit,
    onUndo: () -> Unit,
    onRedo: () -> Unit,
    onEditTextRequest: (PdfTextEditItem, Boolean) -> Unit,
    onMoveTextEdit: (String, Float, Float) -> Unit,
    onAddStroke: (Int, List<NormalizedPoint>, Boolean) -> Unit,
    onClearPageStrokes: (Int) -> Unit,
    onMoveImageEdit: (String, Float, Float) -> Unit,
    onResizeImageEdit: (String, Float) -> Unit,
    onRotateImageEdit: (String, Float) -> Unit,
    onRemoveImageEdit: (String) -> Unit,
    onOpenImagesSheet: () -> Unit,
    onOpenPageManager: () -> Unit,
    onSearchQuery: (String) -> Unit
) {
    var showSearchBar by remember { mutableStateOf(false) }
    var searchQueryText by remember { mutableStateOf("") }
    var panOffset by remember { mutableStateOf(Offset.Zero) }
    val scope = rememberCoroutineScope()

    LaunchedEffect(zoomFactor) {
        if (zoomFactor <= 1.02f) {
            panOffset = Offset.Zero
        }
    }

    val colorFilter = remember(effectiveSettings.colorFilter) {
        buildComposeColorFilter(effectiveSettings.colorFilter)
    }

    Column(modifier = Modifier.fillMaxSize()) {
        // Optional search bar
        if (showSearchBar) {
            Surface(tonalElevation = 2.dp, modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        OutlinedTextField(
                            value = searchQueryText,
                            onValueChange = {
                                searchQueryText = it
                                onSearchQuery(it)
                            },
                            placeholder = { Text(stringResource(R.string.search_in_document_hint)) },
                            singleLine = true,
                            modifier = Modifier.weight(1f)
                        )
                        IconButton(onClick = { showSearchBar = false; searchQueryText = ""; onSearchQuery("") }) {
                            Icon(Icons.Default.Close, contentDescription = stringResource(R.string.close))
                        }
                    }
                    if (searchMatches.isNotEmpty()) {
                        LazyRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            modifier = Modifier.padding(top = 6.dp)
                        ) {
                            items(searchMatches) { m ->
                                FilterChip(
                                    selected = m.pageIndex == currentPageIndex,
                                    onClick = { onPageChanged(m.pageIndex) },
                                    label = {
                                        Text(
                                            "p.${m.pageIndex + 1} (${m.matchCountOnPage}): ${m.snippet.take(20)}",
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                )
                            }
                        }
                    }
                }
            }
        }

        // Contextual hint/controls bar for active tool
        PdfToolHintBar(
            activeTool = activeTool,
            currentPageIndex = currentPageIndex,
            drawColorArgb = drawColorArgb,
            highlightColorArgb = highlightColorArgb,
            strokeWidthNorm = strokeWidthNorm,
            onDrawColorChange = onDrawColorChange,
            onHighlightColorChange = onHighlightColorChange,
            onStrokeWidthChange = onStrokeWidthChange,
            onClearPageStrokes = { onClearPageStrokes(currentPageIndex) },
            onOpenImagesSheet = onOpenImagesSheet
        )

        // Page Viewport
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f))
                .clipToBounds()
                .then(
                    if (activeTool == PdfEditorTool.VIEW) {
                        Modifier.pointerInput(zoomFactor) {
                            detectTransformGestures { _, pan, zoom, _ ->
                                val nextZoom = (zoomFactor * zoom).coerceIn(0.6f, 4.0f)
                                onZoomChange(nextZoom)
                                if (nextZoom > 1.02f) {
                                    panOffset += pan
                                } else {
                                    panOffset = Offset.Zero
                                }
                            }
                        }
                    } else Modifier
                )
        ) {
            if (pageDescriptors.isNotEmpty()) {
                val readingMode = effectiveSettings.readingMode
                val isDrawingTool = activeTool == PdfEditorTool.DRAW || activeTool == PdfEditorTool.HIGHLIGHT

                when (readingMode) {
                    ReadingMode.SINGLE_PAGE_HORIZONTAL -> {
                        val pagerState = rememberPagerState(
                            initialPage = currentPageIndex.coerceIn(0, pageDescriptors.lastIndex),
                            pageCount = { pageDescriptors.size }
                        )
                        LaunchedEffect(currentPageIndex) {
                            if (pagerState.currentPage != currentPageIndex &&
                                currentPageIndex in pageDescriptors.indices
                            ) {
                                pagerState.animateScrollToPage(currentPageIndex)
                            }
                        }
                        LaunchedEffect(pagerState) {
                            snapshotFlow { pagerState.currentPage }.collect { page ->
                                onPageChanged(page)
                            }
                        }
                        HorizontalPager(
                            state = pagerState,
                            userScrollEnabled = !isDrawingTool && zoomFactor <= 1.08f,
                            modifier = Modifier.fillMaxSize()
                        ) { pageIdx ->
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .padding(10.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                PdfSinglePageSurface(
                                    displayPageIndex = pageIdx,
                                    descriptor = pageDescriptors[pageIdx],
                                    extraGlobalRotation = effectiveSettings.pageRotationOverride,
                                    pdfRenderEngine = pdfRenderEngine,
                                    renderEpoch = renderEpoch,
                                    zoomFactor = zoomFactor,
                                    panOffset = panOffset,
                                    colorFilter = colorFilter,
                                    activeTool = activeTool,
                                    extractedBlocks = extractedTextBlocks[pageIdx].orEmpty(),
                                    pageImages = if (pageIdx == currentPageIndex) pageImages else emptyList(),
                                    textEdits = pendingEdits.textEdits.filter { it.pageIndex == pageIdx },
                                    imageEdits = pendingEdits.imageEdits.filter { it.pageIndex == pageIdx && !it.removeOriginalOnly },
                                    strokes = pendingEdits.strokes.filter { it.pageIndex == pageIdx },
                                    liveStrokeColor = if (activeTool == PdfEditorTool.HIGHLIGHT) highlightColorArgb else drawColorArgb,
                                    liveStrokeWidthNorm = strokeWidthNorm,
                                    onSelectPage = { onPageChanged(pageIdx) },
                                    onEditTextRequest = onEditTextRequest,
                                    onMoveTextEdit = onMoveTextEdit,
                                    onAddStroke = { pts -> onAddStroke(pageIdx, pts, activeTool == PdfEditorTool.HIGHLIGHT) },
                                    onMoveImageEdit = onMoveImageEdit,
                                    onResizeImageEdit = onResizeImageEdit,
                                    onRotateImageEdit = onRotateImageEdit,
                                    onRemoveImageEdit = onRemoveImageEdit,
                                    onOpenImagesSheet = onOpenImagesSheet
                                )
                            }
                        }
                    }

                    ReadingMode.SINGLE_PAGE_VERTICAL -> {
                        val pagerState = rememberPagerState(
                            initialPage = currentPageIndex.coerceIn(0, pageDescriptors.lastIndex),
                            pageCount = { pageDescriptors.size }
                        )
                        LaunchedEffect(currentPageIndex) {
                            if (pagerState.currentPage != currentPageIndex &&
                                currentPageIndex in pageDescriptors.indices
                            ) {
                                pagerState.animateScrollToPage(currentPageIndex)
                            }
                        }
                        LaunchedEffect(pagerState) {
                            snapshotFlow { pagerState.currentPage }.collect { page ->
                                onPageChanged(page)
                            }
                        }
                        VerticalPager(
                            state = pagerState,
                            userScrollEnabled = !isDrawingTool && zoomFactor <= 1.08f,
                            modifier = Modifier.fillMaxSize()
                        ) { pageIdx ->
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .padding(10.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                PdfSinglePageSurface(
                                    displayPageIndex = pageIdx,
                                    descriptor = pageDescriptors[pageIdx],
                                    extraGlobalRotation = effectiveSettings.pageRotationOverride,
                                    pdfRenderEngine = pdfRenderEngine,
                                    renderEpoch = renderEpoch,
                                    zoomFactor = zoomFactor,
                                    panOffset = panOffset,
                                    colorFilter = colorFilter,
                                    activeTool = activeTool,
                                    extractedBlocks = extractedTextBlocks[pageIdx].orEmpty(),
                                    pageImages = if (pageIdx == currentPageIndex) pageImages else emptyList(),
                                    textEdits = pendingEdits.textEdits.filter { it.pageIndex == pageIdx },
                                    imageEdits = pendingEdits.imageEdits.filter { it.pageIndex == pageIdx && !it.removeOriginalOnly },
                                    strokes = pendingEdits.strokes.filter { it.pageIndex == pageIdx },
                                    liveStrokeColor = if (activeTool == PdfEditorTool.HIGHLIGHT) highlightColorArgb else drawColorArgb,
                                    liveStrokeWidthNorm = strokeWidthNorm,
                                    onSelectPage = { onPageChanged(pageIdx) },
                                    onEditTextRequest = onEditTextRequest,
                                    onMoveTextEdit = onMoveTextEdit,
                                    onAddStroke = { pts -> onAddStroke(pageIdx, pts, activeTool == PdfEditorTool.HIGHLIGHT) },
                                    onMoveImageEdit = onMoveImageEdit,
                                    onResizeImageEdit = onResizeImageEdit,
                                    onRotateImageEdit = onRotateImageEdit,
                                    onRemoveImageEdit = onRemoveImageEdit,
                                    onOpenImagesSheet = onOpenImagesSheet
                                )
                            }
                        }
                    }

                    ReadingMode.CONTINUOUS_VERTICAL, ReadingMode.FOLLOW_DEFAULT -> {
                        val listState = rememberLazyListState(
                            initialFirstVisibleItemIndex = currentPageIndex.coerceIn(0, pageDescriptors.lastIndex)
                        )
                        LaunchedEffect(listState) {
                            snapshotFlow { listState.firstVisibleItemIndex }.collect { idx ->
                                onPageChanged(idx)
                            }
                        }
                        LaunchedEffect(currentPageIndex) {
                            if (currentPageIndex in pageDescriptors.indices &&
                                listState.firstVisibleItemIndex != currentPageIndex &&
                                !listState.isScrollInProgress
                            ) {
                                scope.launch { listState.scrollToItem(currentPageIndex) }
                            }
                        }
                        LazyColumn(
                            state = listState,
                            userScrollEnabled = !isDrawingTool,
                            contentPadding = PaddingValues(10.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                            modifier = Modifier.fillMaxSize()
                        ) {
                            items(pageDescriptors.size, key = { idx -> pageDescriptors[idx].id }) { pageIdx ->
                                PdfSinglePageSurface(
                                    displayPageIndex = pageIdx,
                                    descriptor = pageDescriptors[pageIdx],
                                    extraGlobalRotation = effectiveSettings.pageRotationOverride,
                                    pdfRenderEngine = pdfRenderEngine,
                                    renderEpoch = renderEpoch,
                                    zoomFactor = zoomFactor,
                                    panOffset = if (pageIdx == currentPageIndex) panOffset else Offset.Zero,
                                    colorFilter = colorFilter,
                                    activeTool = activeTool,
                                    extractedBlocks = extractedTextBlocks[pageIdx].orEmpty(),
                                    pageImages = if (pageIdx == currentPageIndex) pageImages else emptyList(),
                                    textEdits = pendingEdits.textEdits.filter { it.pageIndex == pageIdx },
                                    imageEdits = pendingEdits.imageEdits.filter { it.pageIndex == pageIdx && !it.removeOriginalOnly },
                                    strokes = pendingEdits.strokes.filter { it.pageIndex == pageIdx },
                                    liveStrokeColor = if (activeTool == PdfEditorTool.HIGHLIGHT) highlightColorArgb else drawColorArgb,
                                    liveStrokeWidthNorm = strokeWidthNorm,
                                    onSelectPage = { onPageChanged(pageIdx) },
                                    onEditTextRequest = onEditTextRequest,
                                    onMoveTextEdit = onMoveTextEdit,
                                    onAddStroke = { pts -> onAddStroke(pageIdx, pts, activeTool == PdfEditorTool.HIGHLIGHT) },
                                    onMoveImageEdit = onMoveImageEdit,
                                    onResizeImageEdit = onResizeImageEdit,
                                    onRotateImageEdit = onRotateImageEdit,
                                    onRemoveImageEdit = onRemoveImageEdit,
                                    onOpenImagesSheet = onOpenImagesSheet
                                )
                            }
                        }
                    }
                }
            }

            // Floating Page + Zoom Status Pill
            Surface(
                shape = RoundedCornerShape(20.dp),
                color = MaterialTheme.colorScheme.surface.copy(alpha = 0.92f),
                tonalElevation = 4.dp,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = 10.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                ) {
                    Text(
                        text = stringResource(
                            R.string.page_indicator,
                            currentPageIndex + 1,
                            pageDescriptors.size.coerceAtLeast(1)
                        ),
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(horizontal = 6.dp)
                    )
                    IconButton(
                        onClick = { onZoomChange(zoomFactor - 0.2f) },
                        modifier = Modifier.size(30.dp)
                    ) {
                        Icon(Icons.Default.ZoomOut, null, modifier = Modifier.size(16.dp))
                    }
                    Text(
                        text = stringResource(R.string.zoom_percent, (zoomFactor * 100).roundToInt()),
                        style = MaterialTheme.typography.labelSmall,
                        modifier = Modifier.clickable { onZoomChange(1.0f); panOffset = Offset.Zero }
                    )
                    IconButton(
                        onClick = { onZoomChange(zoomFactor + 0.2f) },
                        modifier = Modifier.size(30.dp)
                    ) {
                        Icon(Icons.Default.ZoomIn, null, modifier = Modifier.size(16.dp))
                    }
                    IconButton(
                        onClick = { showSearchBar = !showSearchBar },
                        modifier = Modifier.size(30.dp)
                    ) {
                        Icon(Icons.Default.Search, stringResource(R.string.search), modifier = Modifier.size(16.dp))
                    }
                }
            }
        }

        // Bottom PDF Editor Toolbar
        Surface(tonalElevation = 4.dp, modifier = Modifier.fillMaxWidth()) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth()
            ) {
                IconButton(onClick = onUndo, enabled = canUndo) {
                    Icon(Icons.AutoMirrored.Filled.Undo, stringResource(R.string.undo))
                }
                IconButton(onClick = onRedo, enabled = canRedo) {
                    Icon(Icons.AutoMirrored.Filled.Redo, stringResource(R.string.redo))
                }
                LazyRow(
                    modifier = Modifier.weight(1f),
                    contentPadding = PaddingValues(horizontal = 4.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    item {
                        FilterChip(
                            selected = activeTool == PdfEditorTool.VIEW,
                            onClick = { onToolChange(PdfEditorTool.VIEW) },
                            leadingIcon = { Icon(Icons.Default.Visibility, null, Modifier.size(16.dp)) },
                            label = { Text(stringResource(R.string.tool_view)) }
                        )
                    }
                    item {
                        FilterChip(
                            selected = activeTool == PdfEditorTool.EDIT_TEXT,
                            onClick = { onToolChange(PdfEditorTool.EDIT_TEXT) },
                            leadingIcon = { Icon(Icons.Default.Edit, null, Modifier.size(16.dp)) },
                            label = { Text(stringResource(R.string.tool_edit_text)) }
                        )
                    }
                    item {
                        FilterChip(
                            selected = activeTool == PdfEditorTool.ADD_TEXT,
                            onClick = { onToolChange(PdfEditorTool.ADD_TEXT) },
                            leadingIcon = { Icon(Icons.Default.TextFields, null, Modifier.size(16.dp)) },
                            label = { Text(stringResource(R.string.tool_add_text)) }
                        )
                    }
                    item {
                        FilterChip(
                            selected = activeTool == PdfEditorTool.IMAGES,
                            onClick = {
                                onToolChange(PdfEditorTool.IMAGES)
                                onOpenImagesSheet()
                            },
                            leadingIcon = { Icon(Icons.Default.Image, null, Modifier.size(16.dp)) },
                            label = { Text(stringResource(R.string.tool_images)) }
                        )
                    }
                    item {
                        FilterChip(
                            selected = activeTool == PdfEditorTool.DRAW,
                            onClick = { onToolChange(PdfEditorTool.DRAW) },
                            leadingIcon = { Icon(Icons.Default.Draw, null, Modifier.size(16.dp)) },
                            label = { Text(stringResource(R.string.tool_draw)) }
                        )
                    }
                    item {
                        FilterChip(
                            selected = activeTool == PdfEditorTool.HIGHLIGHT,
                            onClick = { onToolChange(PdfEditorTool.HIGHLIGHT) },
                            leadingIcon = { Icon(Icons.Default.BorderColor, null, Modifier.size(16.dp)) },
                            label = { Text(stringResource(R.string.tool_highlight)) }
                        )
                    }
                    item {
                        OutlinedButton(onClick = onOpenPageManager) {
                            Icon(Icons.Default.Layers, null, Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text(stringResource(R.string.tool_pages))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PdfToolHintBar(
    activeTool: PdfEditorTool,
    currentPageIndex: Int,
    drawColorArgb: Int,
    highlightColorArgb: Int,
    strokeWidthNorm: Float,
    onDrawColorChange: (Int) -> Unit,
    onHighlightColorChange: (Int) -> Unit,
    onStrokeWidthChange: (Float) -> Unit,
    onClearPageStrokes: () -> Unit,
    onOpenImagesSheet: () -> Unit
) {
    when (activeTool) {
        PdfEditorTool.EDIT_TEXT -> {
            Surface(color = MaterialTheme.colorScheme.secondaryContainer, modifier = Modifier.fillMaxWidth()) {
                Text(
                    text = stringResource(R.string.tap_text_to_edit_hint),
                    style = MaterialTheme.typography.labelMedium,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                )
            }
        }
        PdfEditorTool.ADD_TEXT -> {
            Surface(color = MaterialTheme.colorScheme.secondaryContainer, modifier = Modifier.fillMaxWidth()) {
                Text(
                    text = stringResource(R.string.tap_page_to_add_text_hint),
                    style = MaterialTheme.typography.labelMedium,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                )
            }
        }
        PdfEditorTool.IMAGES -> {
            Surface(color = MaterialTheme.colorScheme.secondaryContainer, modifier = Modifier.fillMaxWidth()) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp)
                ) {
                    Text(
                        text = stringResource(R.string.images_panel_title),
                        style = MaterialTheme.typography.labelMedium
                    )
                    TextButton(onClick = onOpenImagesSheet) {
                        Text(stringResource(R.string.tool_images))
                    }
                }
            }
        }
        PdfEditorTool.DRAW, PdfEditorTool.HIGHLIGHT -> {
            val isHighlighter = activeTool == PdfEditorTool.HIGHLIGHT
            val palette = if (isHighlighter) {
                listOf(0xFFFFEB3B.toInt(), 0xFF80DEEA.toInt(), 0xFFA5D6A7.toInt(), 0xFFFFAB91.toInt())
            } else {
                listOf(0xFFD32F2F.toInt(), 0xFF1565C0.toInt(), 0xFF111111.toInt(), 0xFF2E7D32.toInt())
            }
            val activeColor = if (isHighlighter) highlightColorArgb else drawColorArgb

            Surface(color = MaterialTheme.colorScheme.secondaryContainer, modifier = Modifier.fillMaxWidth()) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                ) {
                    palette.forEach { c ->
                        Box(
                            modifier = Modifier
                                .size(24.dp)
                                .clip(CircleShape)
                                .background(Color(c))
                                .border(
                                    width = if (activeColor == c) 2.5.dp else 1.dp,
                                    color = if (activeColor == c) MaterialTheme.colorScheme.primary else Color.DarkGray,
                                    shape = CircleShape
                                )
                                .clickable {
                                    if (isHighlighter) onHighlightColorChange(c) else onDrawColorChange(c)
                                }
                        )
                    }
                    Slider(
                        value = strokeWidthNorm,
                        onValueChange = onStrokeWidthChange,
                        valueRange = 0.002f..0.02f,
                        modifier = Modifier.weight(1f)
                    )
                    IconButton(onClick = onClearPageStrokes) {
                        Icon(
                            Icons.Default.Delete,
                            contentDescription = stringResource(R.string.clear_page_strokes),
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }
        }
        PdfEditorTool.VIEW -> Unit
    }
}

@Composable
private fun PdfSinglePageSurface(
    displayPageIndex: Int,
    descriptor: PdfPageDescriptor,
    extraGlobalRotation: Int,
    pdfRenderEngine: PdfRenderEngine,
    renderEpoch: Int,
    zoomFactor: Float,
    panOffset: Offset,
    colorFilter: ColorFilter?,
    activeTool: PdfEditorTool,
    extractedBlocks: List<ExtractedTextBlock>,
    pageImages: List<ExtractedPdfImage>,
    textEdits: List<PdfTextEditItem>,
    imageEdits: List<PdfImageEditItem>,
    strokes: List<PdfStrokePath>,
    liveStrokeColor: Int,
    liveStrokeWidthNorm: Float,
    onSelectPage: () -> Unit,
    onEditTextRequest: (PdfTextEditItem, Boolean) -> Unit,
    onMoveTextEdit: (String, Float, Float) -> Unit,
    onAddStroke: (List<NormalizedPoint>) -> Unit,
    onMoveImageEdit: (String, Float, Float) -> Unit,
    onResizeImageEdit: (String, Float) -> Unit,
    onRotateImageEdit: (String, Float) -> Unit,
    onRemoveImageEdit: (String) -> Unit,
    onOpenImagesSheet: () -> Unit
) {
    val totalRotation = ((descriptor.extraRotationDegrees + extraGlobalRotation) % 360 + 360) % 360
    val origIdx = descriptor.originalPageIndex

    var dims by remember(origIdx, renderEpoch) {
        mutableStateOf(PageDimensions(595, 842))
    }
    LaunchedEffect(origIdx, renderEpoch) {
        dims = if (origIdx != null) pdfRenderEngine.getPageDimensions(origIdx) else PageDimensions(595, 842)
    }

    val renderWidthPx = (920 * zoomFactor).roundToInt().coerceIn(700, 2000)
    var pageBitmap by remember(origIdx, renderEpoch) {
        mutableStateOf<Bitmap?>(null)
    }
    LaunchedEffect(origIdx, renderWidthPx, renderEpoch) {
        pageBitmap = if (origIdx != null) pdfRenderEngine.renderPage(origIdx, renderWidthPx) else null
    }

    val aspect = if (totalRotation == 90 || totalRotation == 270) {
        dims.heightPt.toFloat() / dims.widthPt.coerceAtLeast(1).toFloat()
    } else {
        dims.widthPt.toFloat() / dims.heightPt.coerceAtLeast(1).toFloat()
    }

    val livePoints = remember { mutableStateListOf<NormalizedPoint>() }

    Surface(
        shape = RoundedCornerShape(4.dp),
        shadowElevation = 4.dp,
        color = Color.White,
        modifier = Modifier
            .fillMaxWidth()
            .aspectRatio(aspect.coerceIn(0.45f, 2.2f))
            .graphicsLayer {
                scaleX = zoomFactor
                scaleY = zoomFactor
                translationX = panOffset.x
                translationY = panOffset.y
                rotationZ = totalRotation.toFloat()
            }
    ) {
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .then(
                    when (activeTool) {
                        PdfEditorTool.ADD_TEXT -> {
                            Modifier.pointerInput(displayPageIndex) {
                                detectTapGestures { pos ->
                                    onSelectPage()
                                    val nx = (pos.x / size.width).coerceIn(0.02f, 0.72f)
                                    val ny = (pos.y / size.height).coerceIn(0.02f, 0.85f)
                                    val rect = NormalizedRect(nx, ny, (nx + 0.36f).coerceAtMost(0.96f), (ny + 0.10f).coerceAtMost(0.96f))
                                    onEditTextRequest(
                                        PdfTextEditItem(pageIndex = displayPageIndex, rect = rect, text = ""),
                                        true
                                    )
                                }
                            }
                        }
                        PdfEditorTool.DRAW, PdfEditorTool.HIGHLIGHT -> {
                            Modifier.pointerInput(displayPageIndex, activeTool) {
                                detectDragGestures(
                                    onDragStart = { start ->
                                        onSelectPage()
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
                        }
                        else -> Modifier
                    }
                )
        ) {
            val pageW = constraints.maxWidth.toFloat().coerceAtLeast(1f)
            val pageH = constraints.maxHeight.toFloat().coerceAtLeast(1f)
            val density = LocalDensity.current

            val bmp = pageBitmap
            if (bmp != null && !bmp.isRecycled) {
                Image(
                    bitmap = bmp.asImageBitmap(),
                    contentDescription = null,
                    contentScale = ContentScale.FillBounds,
                    colorFilter = colorFilter,
                    modifier = Modifier.fillMaxSize()
                )
            } else {
                Box(modifier = Modifier.fillMaxSize().background(Color.White))
            }

            // Render extracted clickable text blocks when in EDIT_TEXT tool
            if (activeTool == PdfEditorTool.EDIT_TEXT) {
                extractedBlocks.forEach { block ->
                    val alreadyEdited = textEdits.any { it.targetBlockId == block.id }
                    if (!alreadyEdited) {
                        val bx = (block.rect.left * pageW).roundToInt()
                        val by = (block.rect.top * pageH).roundToInt()
                        val bwDp = with(density) { (block.rect.width * pageW).toDp() }
                        val bhDp = with(density) { (block.rect.height * pageH).toDp() }

                        Box(
                            modifier = Modifier
                                .offset { IntOffset(bx, by) }
                                .size(bwDp.coerceAtLeast(24.dp), bhDp.coerceAtLeast(18.dp))
                                .background(Color(0x261565C0), RoundedCornerShape(3.dp))
                                .border(1.dp, Color(0xAA1565C0), RoundedCornerShape(3.dp))
                                .clickable {
                                    onSelectPage()
                                    onEditTextRequest(
                                        PdfTextEditItem(
                                            pageIndex = displayPageIndex,
                                            targetBlockId = block.id,
                                            originalRect = block.rect,
                                            rect = block.rect,
                                            text = block.text,
                                            fontSizePt = block.estimatedFontSizePt,
                                            isBold = block.isBold,
                                            isItalic = block.isItalic
                                        ),
                                        false
                                    )
                                }
                        )
                    }
                }
            }

            // Highlight embedded images when IMAGES tool is active
            if (activeTool == PdfEditorTool.IMAGES) {
                pageImages.forEach { img ->
                    val rect = img.normalizedRect ?: return@forEach
                    val ix = (rect.left * pageW).roundToInt()
                    val iy = (rect.top * pageH).roundToInt()
                    val iw = with(density) { (rect.width * pageW).toDp() }
                    val ih = with(density) { (rect.height * pageH).toDp() }
                    Box(
                        modifier = Modifier
                            .offset { IntOffset(ix, iy) }
                            .size(iw.coerceAtLeast(28.dp), ih.coerceAtLeast(28.dp))
                            .border(2.dp, Color(0xFFE65100), RoundedCornerShape(4.dp))
                            .background(Color(0x18E65100))
                            .clickable { onOpenImagesSheet() }
                    )
                }
            }

            // Render user's pending text edits (tappable & draggable)
            textEdits.forEach { edit ->
                val tx = (edit.rect.left * pageW).roundToInt()
                val ty = (edit.rect.top * pageH).roundToInt()
                val tw = with(density) { (edit.rect.width * pageW).toDp() }
                val th = with(density) { (edit.rect.height * pageH).toDp() }

                Box(
                    modifier = Modifier
                        .offset { IntOffset(tx, ty) }
                        .size(tw.coerceAtLeast(48.dp), th.coerceAtLeast(24.dp))
                        .background(
                            edit.bgColorArgb?.let { Color(it) } ?: Color.Transparent,
                            RoundedCornerShape(3.dp)
                        )
                        .border(
                            width = if (activeTool == PdfEditorTool.EDIT_TEXT || activeTool == PdfEditorTool.ADD_TEXT) 1.dp else 0.dp,
                            color = if (activeTool == PdfEditorTool.EDIT_TEXT || activeTool == PdfEditorTool.ADD_TEXT) {
                                MaterialTheme.colorScheme.primary
                            } else Color.Transparent,
                            shape = RoundedCornerShape(3.dp)
                        )
                        .pointerInput(edit.id) {
                            detectDragGestures { change, dragAmount ->
                                change.consume()
                                onMoveTextEdit(edit.id, dragAmount.x / pageW, dragAmount.y / pageH)
                            }
                        }
                        .clickable { onEditTextRequest(edit, false) }
                        .padding(2.dp)
                ) {
                    Text(
                        text = edit.text,
                        color = Color(edit.colorArgb),
                        fontSize = (edit.fontSizePt * (pageW / 595f)).coerceIn(8f, 32f).sp,
                        fontWeight = if (edit.isBold) FontWeight.Bold else FontWeight.Normal,
                        fontStyle = if (edit.isItalic) FontStyle.Italic else FontStyle.Normal,
                        lineHeight = (edit.fontSizePt * 1.2f * (pageW / 595f)).coerceIn(10f, 38f).sp
                    )
                }
            }

            // Render newly inserted images with drag/resize/rotate controls
            imageEdits.filter { it.replacesXObjectName == null }.forEach { imgEdit ->
                val ix = (imgEdit.rect.left * pageW).roundToInt()
                val iy = (imgEdit.rect.top * pageH).roundToInt()
                val iw = with(density) { (imgEdit.rect.width * pageW).toDp() }
                val ih = with(density) { (imgEdit.rect.height * pageH).toDp() }

                Box(
                    modifier = Modifier
                        .offset { IntOffset(ix, iy) }
                        .size(iw.coerceAtLeast(48.dp), ih.coerceAtLeast(48.dp))
                        .border(
                            width = if (activeTool == PdfEditorTool.IMAGES) 1.5.dp else 0.dp,
                            color = if (activeTool == PdfEditorTool.IMAGES) MaterialTheme.colorScheme.primary else Color.Transparent
                        )
                        .pointerInput(imgEdit.id) {
                            detectDragGestures { change, dragAmount ->
                                change.consume()
                                onMoveImageEdit(imgEdit.id, dragAmount.x / pageW, dragAmount.y / pageH)
                            }
                        }
                ) {
                    Image(
                        bitmap = imgEdit.bitmap.asImageBitmap(),
                        contentDescription = null,
                        contentScale = ContentScale.FillBounds,
                        modifier = Modifier
                            .fillMaxSize()
                            .graphicsLayer {
                                rotationZ = imgEdit.rotationDegrees
                                alpha = imgEdit.opacity
                            }
                    )
                    if (activeTool == PdfEditorTool.IMAGES) {
                        Row(
                            modifier = Modifier
                                .align(Alignment.TopEnd)
                                .background(Color.Black.copy(alpha = 0.6f), RoundedCornerShape(6.dp))
                        ) {
                            IconButton(
                                onClick = { onResizeImageEdit(imgEdit.id, 0.85f) },
                                modifier = Modifier.size(24.dp)
                            ) {
                                Icon(Icons.Default.Remove, null, tint = Color.White, modifier = Modifier.size(14.dp))
                            }
                            IconButton(
                                onClick = { onResizeImageEdit(imgEdit.id, 1.15f) },
                                modifier = Modifier.size(24.dp)
                            ) {
                                Icon(Icons.Default.Add, null, tint = Color.White, modifier = Modifier.size(14.dp))
                            }
                            IconButton(
                                onClick = { onRotateImageEdit(imgEdit.id, 90f) },
                                modifier = Modifier.size(24.dp)
                            ) {
                                Text("90°", color = Color.White, fontSize = 9.sp)
                            }
                            IconButton(
                                onClick = { onRemoveImageEdit(imgEdit.id) },
                                modifier = Modifier.size(24.dp)
                            ) {
                                Icon(Icons.Default.Close, null, tint = Color.White, modifier = Modifier.size(14.dp))
                            }
                        }
                    }
                }
            }

            // Render committed + live strokes
            Canvas(modifier = Modifier.fillMaxSize()) {
                val w = size.width
                val h = size.height
                for (stroke in strokes) {
                    if (stroke.points.size < 2) continue
                    val path = Path().apply {
                        moveTo(stroke.points[0].x * w, stroke.points[0].y * h)
                        for (i in 1 until stroke.points.size) {
                            lineTo(stroke.points[i].x * w, stroke.points[i].y * h)
                        }
                    }
                    drawPath(
                        path = path,
                        color = Color(stroke.colorArgb).copy(alpha = if (stroke.isHighlighter) 0.36f else 1f),
                        style = Stroke(
                            width = (stroke.widthNorm * w).coerceAtLeast(2f),
                            cap = StrokeCap.Round,
                            join = StrokeJoin.Round
                        )
                    )
                }
                if (livePoints.size >= 2) {
                    val path = Path().apply {
                        moveTo(livePoints[0].x * w, livePoints[0].y * h)
                        for (i in 1 until livePoints.size) {
                            lineTo(livePoints[i].x * w, livePoints[i].y * h)
                        }
                    }
                    val isHi = activeTool == PdfEditorTool.HIGHLIGHT
                    val strokeW = if (isHi) (liveStrokeWidthNorm * 3.5f).coerceAtLeast(0.018f) else liveStrokeWidthNorm
                    drawPath(
                        path = path,
                        color = Color(liveStrokeColor).copy(alpha = if (isHi) 0.36f else 1f),
                        style = Stroke(
                            width = (strokeW * w).coerceAtLeast(2f),
                            cap = StrokeCap.Round,
                            join = StrokeJoin.Round
                        )
                    )
                }
            }
        }
    }
}

private fun buildComposeColorFilter(filter: PageColorFilter): ColorFilter? {
    return when (filter) {
        PageColorFilter.ORIGINAL, PageColorFilter.FOLLOW_DEFAULT -> null
        PageColorFilter.DARK_INVERT -> ColorFilter.colorMatrix(
            ColorMatrix(
                floatArrayOf(
                    -1f, 0f, 0f, 0f, 255f,
                    0f, -1f, 0f, 0f, 255f,
                    0f, 0f, -1f, 0f, 255f,
                    0f, 0f, 0f, 1f, 0f
                )
            )
        )
        PageColorFilter.SEPIA -> ColorFilter.colorMatrix(
            ColorMatrix(
                floatArrayOf(
                    0.393f, 0.769f, 0.189f, 0f, 0f,
                    0.349f, 0.686f, 0.168f, 0f, 0f,
                    0.272f, 0.534f, 0.131f, 0f, 0f,
                    0f, 0f, 0f, 1f, 0f
                )
            )
        )
        PageColorFilter.HIGH_CONTRAST -> ColorFilter.colorMatrix(
            ColorMatrix(
                floatArrayOf(
                    2.0f, 0f, 0f, 0f, -128f,
                    0f, 2.0f, 0f, 0f, -128f,
                    0f, 0f, 2.0f, 0f, -128f,
                    0f, 0f, 0f, 1f, 0f
                )
            )
        )
    }
}
