package com.adobebetter.app.ui.document

import android.app.Application
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaScannerConnection
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.adobebetter.app.AdobeBetterApp
import com.adobebetter.app.R
import com.adobebetter.app.data.model.DocumentFileItem
import com.adobebetter.app.data.model.DocumentType
import com.adobebetter.app.data.model.EffectiveFileSettings
import com.adobebetter.app.data.model.ExtractedPdfImage
import com.adobebetter.app.data.model.ExtractedTextBlock
import com.adobebetter.app.data.model.ImageEditState
import com.adobebetter.app.data.model.ImageStroke
import com.adobebetter.app.data.model.ImageTextOverlay
import com.adobebetter.app.data.model.NormalizedPoint
import com.adobebetter.app.data.model.NormalizedRect
import com.adobebetter.app.data.model.PdfEditorTool
import com.adobebetter.app.data.model.PdfImageEditItem
import com.adobebetter.app.data.model.PdfPageDescriptor
import com.adobebetter.app.data.model.PdfStrokePath
import com.adobebetter.app.data.model.PdfTextEditItem
import com.adobebetter.app.data.model.PendingPdfEdits
import com.adobebetter.app.data.model.SaveBehavior
import com.adobebetter.app.engine.pdf.PdfOpenResult
import com.adobebetter.app.engine.pdf.PdfRenderEngine
import com.adobebetter.app.engine.pdf.PdfSearchMatch
import com.adobebetter.app.engine.translate.AbbreviationProcessor
import com.adobebetter.app.engine.translate.DetectedLanguageInfo
import com.adobebetter.app.engine.translate.DocumentTranslationSummary
import com.adobebetter.app.engine.translate.PdfTranslationScope
import com.adobebetter.app.engine.translate.TranslationLanguage
import com.adobebetter.app.engine.translate.TranslationProgressState
import com.adobebetter.app.windows.OpenDocumentWindow
import com.adobebetter.app.windows.OpenWindowsRegistry
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream

sealed interface PendingSafExport {
    data object SavePdfCopy : PendingSafExport
    data class ExtractPdfPages(val pageIndices: List<Int>) : PendingSafExport
    data class ExportPdfPagePng(val pageIndex: Int) : PendingSafExport
    data object ExtractPdfText : PendingSafExport
    data class SaveEmbeddedImage(
        val image: ExtractedPdfImage,
        val format: Bitmap.CompressFormat,
        val customBitmap: Bitmap? = null
    ) : PendingSafExport
    data class SaveImageCopy(val format: Bitmap.CompressFormat) : PendingSafExport
    data object ExportBitmapAsPdf : PendingSafExport
    data object SaveTextCopy : PendingSafExport
    data object ExportTextAsPdf : PendingSafExport
}

@OptIn(ExperimentalCoroutinesApi::class)
class DocumentViewModel(application: Application) : AndroidViewModel(application) {

    private val app = application as AdobeBetterApp
    private val container = app.container
    val settingsRepository = container.settingsRepository
    val fileRepository = container.fileRepository
    val thumbnailEngine = container.thumbnailEngine
    val pdfRenderEngine = PdfRenderEngine(application)
    val pdfTextExtractor = container.pdfTextExtractor
    val pdfImageExtractor = container.pdfImageExtractor
    val pdfEditEngine = container.pdfEditEngine
    val imageEditEngine = container.imageEditEngine
    val exportEngine = container.documentExportEngine
    val translationEngine = container.translationEngine

    private val _documentItem = MutableStateFlow<DocumentFileItem?>(null)
    val documentItem: StateFlow<DocumentFileItem?> = _documentItem

    val effectiveSettings: StateFlow<EffectiveFileSettings> = _documentItem
        .filterNotNull()
        .flatMapLatest { item -> settingsRepository.observeEffectiveSettings(item.stableKey) }
        .stateIn(
            viewModelScope,
            SharingStarted.Eagerly,
            EffectiveFileSettings.resolve(com.adobebetter.app.data.prefs.GlobalSettings(), null)
        )

    private val _isLoading = MutableStateFlow(true)
    val isLoading: StateFlow<Boolean> = _isLoading

    private val _errorMessage = MutableStateFlow<String?>(null)
    val errorMessage: StateFlow<String?> = _errorMessage

    private val _statusMessage = MutableStateFlow<String?>(null)
    val statusMessage: StateFlow<String?> = _statusMessage

    // Translation State
    private val _detectedLanguage = MutableStateFlow<DetectedLanguageInfo?>(null)
    val detectedLanguage: StateFlow<DetectedLanguageInfo?> = _detectedLanguage

    private val _isDetectingLanguage = MutableStateFlow(false)
    val isDetectingLanguage: StateFlow<Boolean> = _isDetectingLanguage

    private val _translationProgress = MutableStateFlow(TranslationProgressState())
    val translationProgress: StateFlow<TranslationProgressState> = _translationProgress

    private val _hasPendingTranslation = MutableStateFlow(false)
    val hasPendingTranslation: StateFlow<Boolean> = _hasPendingTranslation

    private val _lastTranslationSummary = MutableStateFlow<DocumentTranslationSummary?>(null)
    val lastTranslationSummary: StateFlow<DocumentTranslationSummary?> = _lastTranslationSummary

    private var translationJob: Job? = null
    private var untranslatedTextSnapshot: String? = null

    // PDF State
    private val _pdfPasswordRequired = MutableStateFlow(false)
    val pdfPasswordRequired: StateFlow<Boolean> = _pdfPasswordRequired

    private val _pdfWrongPassword = MutableStateFlow(false)
    val pdfWrongPassword: StateFlow<Boolean> = _pdfWrongPassword

    private val _pdfPassword = MutableStateFlow("")
    private val _pdfPageCount = MutableStateFlow(0)
    val pdfPageCount: StateFlow<Int> = _pdfPageCount

    private val _currentPageIndex = MutableStateFlow(0)
    val currentPageIndex: StateFlow<Int> = _currentPageIndex

    private val _zoomFactor = MutableStateFlow(1.0f)
    val zoomFactor: StateFlow<Float> = _zoomFactor

    private val _pdfTool = MutableStateFlow(PdfEditorTool.VIEW)
    val pdfTool: StateFlow<PdfEditorTool> = _pdfTool

    private val _drawColorArgb = MutableStateFlow(0xFFD32F2F.toInt())
    val drawColorArgb: StateFlow<Int> = _drawColorArgb

    private val _highlightColorArgb = MutableStateFlow(0xFFFFEB3B.toInt())
    val highlightColorArgb: StateFlow<Int> = _highlightColorArgb

    private val _strokeWidthNorm = MutableStateFlow(0.006f)
    val strokeWidthNorm: StateFlow<Float> = _strokeWidthNorm

    private val _pendingPdfEdits = MutableStateFlow(PendingPdfEdits())
    val pendingPdfEdits: StateFlow<PendingPdfEdits> = _pendingPdfEdits

    private val pdfUndoStack = mutableListOf<PendingPdfEdits>()
    private val pdfRedoStack = mutableListOf<PendingPdfEdits>()

    private val _extractedTextBlocks = MutableStateFlow<Map<Int, List<ExtractedTextBlock>>>(emptyMap())
    val extractedTextBlocks: StateFlow<Map<Int, List<ExtractedTextBlock>>> = _extractedTextBlocks

    private val _pageImages = MutableStateFlow<List<ExtractedPdfImage>>(emptyList())
    val pageImages: StateFlow<List<ExtractedPdfImage>> = _pageImages

    private val _allPdfImages = MutableStateFlow<List<ExtractedPdfImage>>(emptyList())
    val allPdfImages: StateFlow<List<ExtractedPdfImage>> = _allPdfImages

    private val _searchMatches = MutableStateFlow<List<PdfSearchMatch>>(emptyList())
    val searchMatches: StateFlow<List<PdfSearchMatch>> = _searchMatches

    // Image State
    private val _originalImageBitmap = MutableStateFlow<Bitmap?>(null)
    val originalImageBitmap: StateFlow<Bitmap?> = _originalImageBitmap

    private val _imageEditState = MutableStateFlow(ImageEditState())
    val imageEditState: StateFlow<ImageEditState> = _imageEditState
    private val imageUndoStack = mutableListOf<ImageEditState>()
    private val imageRedoStack = mutableListOf<ImageEditState>()

    // Text State
    private val _originalText = MutableStateFlow("")
    private val _textContent = MutableStateFlow("")
    val textContent: StateFlow<String> = _textContent
    private val textUndoStack = mutableListOf<String>()
    private val textRedoStack = mutableListOf<String>()

    private val _canUndo = MutableStateFlow(false)
    val canUndo: StateFlow<Boolean> = _canUndo

    private val _canRedo = MutableStateFlow(false)
    val canRedo: StateFlow<Boolean> = _canRedo

    private val _hasUnsavedChanges = MutableStateFlow(false)
    val hasUnsavedChanges: StateFlow<Boolean> = _hasUnsavedChanges

    private val _renderEpoch = MutableStateFlow(0)
    val renderEpoch: StateFlow<Int> = _renderEpoch

    private var windowId: String = ""

    fun initialize(
        windowId: String,
        canonicalPath: String?,
        uriString: String?,
        displayName: String?,
        typeHint: DocumentType?,
        isSafHint: Boolean
    ) {
        if (this.windowId == windowId && _documentItem.value != null) return
        this.windowId = windowId

        viewModelScope.launch {
            _isLoading.value = true
            _errorMessage.value = null

            val resolvedItem = resolveDocumentItem(canonicalPath, uriString, displayName, typeHint, isSafHint)
            if (resolvedItem == null) {
                _errorMessage.value = "Unable to access the selected file."
                _isLoading.value = false
                return@launch
            }
            _documentItem.value = resolvedItem
            val eff = settingsRepository.getEffectiveSettings(resolvedItem.stableKey)

            when (resolvedItem.type) {
                DocumentType.PDF -> openPdfDocument(resolvedItem, password = null, eff = eff)
                DocumentType.IMAGE -> openImageDocument(resolvedItem)
                DocumentType.TEXT, DocumentType.UNKNOWN -> openTextDocument(resolvedItem)
            }
            publishWindowState()
        }
    }

    private suspend fun resolveDocumentItem(
        canonicalPath: String?,
        uriString: String?,
        displayName: String?,
        typeHint: DocumentType?,
        isSafHint: Boolean
    ): DocumentFileItem? {
        val global = settingsRepository.globalSettingsFlow.first()
        val settingsMap = settingsRepository.allFileSettingsFlow.first().associateBy { it.canonicalPath }

        if (!isSafHint && !canonicalPath.isNullOrBlank() && canonicalPath.startsWith("/")) {
            val file = File(canonicalPath)
            if (file.exists()) {
                return fileRepository.resolveItemFromUri(Uri.fromFile(file), settingsMap, global)
            }
        }
        if (!uriString.isNullOrBlank()) {
            val uri = Uri.parse(uriString)
            val resolved = fileRepository.resolveItemFromUri(uri, settingsMap, global)
            if (resolved != null) {
                return if (typeHint != null && typeHint != DocumentType.UNKNOWN && resolved.type == DocumentType.UNKNOWN) {
                    resolved.copy(type = typeHint)
                } else resolved
            }
        }
        return if (!canonicalPath.isNullOrBlank()) {
            DocumentFileItem(
                canonicalPath = canonicalPath,
                uriString = uriString ?: canonicalPath,
                name = displayName ?: File(canonicalPath).name,
                displayName = displayName ?: File(canonicalPath).name,
                parentPath = "",
                isDirectory = false,
                type = typeHint ?: DocumentType.fromFileName(canonicalPath),
                sizeBytes = 0L,
                lastModified = System.currentTimeMillis(),
                isSafUri = isSafHint
            )
        } else null
    }

    private suspend fun openPdfDocument(
        item: DocumentFileItem,
        password: String?,
        eff: EffectiveFileSettings
    ) {
        when (val res = pdfRenderEngine.open(item, password)) {
            is PdfOpenResult.Success -> {
                _pdfPasswordRequired.value = false
                _pdfWrongPassword.value = false
                _pdfPassword.value = password.orEmpty()
                _pdfPageCount.value = res.pageCount
                _pendingPdfEdits.value = PendingPdfEdits(
                    pageDescriptors = (0 until res.pageCount).map {
                        PdfPageDescriptor(originalPageIndex = it, extraRotationDegrees = 0)
                    }
                )
                pdfUndoStack.clear()
                pdfRedoStack.clear()
                if (eff.rememberPosition && eff.lastPageIndex in 0 until res.pageCount) {
                    _currentPageIndex.value = eff.lastPageIndex
                    _zoomFactor.value = eff.lastZoomFactor.takeIf { it.isFinite() }?.coerceIn(0.6f, 4.5f) ?: 1.0f
                } else {
                    _currentPageIndex.value = 0
                    _zoomFactor.value = if (eff.zoomMode == com.adobebetter.app.data.model.ZoomMode.CUSTOM) {
                        eff.customZoomFactor.coerceIn(0.6f, 4.5f)
                    } else 1.0f
                }
                _isLoading.value = false
                _renderEpoch.value++
                loadPageMetadata(_currentPageIndex.value)
                refreshAllPdfImages()
                recomputeDirtyAndUndoFlags()
            }
            PdfOpenResult.PasswordRequired -> {
                _pdfPasswordRequired.value = true
                _pdfWrongPassword.value = false
                _isLoading.value = false
            }
            PdfOpenResult.WrongPassword -> {
                _pdfPasswordRequired.value = true
                _pdfWrongPassword.value = true
                _isLoading.value = false
            }
            is PdfOpenResult.Error -> {
                _errorMessage.value = res.message
                _isLoading.value = false
            }
        }
    }

    fun submitPdfPassword(password: String) {
        val item = _documentItem.value ?: return
        viewModelScope.launch {
            _isLoading.value = true
            val eff = effectiveSettings.value
            openPdfDocument(item, password, eff)
        }
    }

    private suspend fun openImageDocument(item: DocumentFileItem) {
        val bmp = imageEditEngine.loadFullBitmap(item)
        if (bmp == null) {
            _errorMessage.value = "Could not decode image"
        } else {
            _originalImageBitmap.value?.recycle()
            _originalImageBitmap.value = bmp
            _imageEditState.value = ImageEditState()
            imageUndoStack.clear()
            imageRedoStack.clear()
            recomputeDirtyAndUndoFlags()
        }
        _isLoading.value = false
    }

    private suspend fun openTextDocument(item: DocumentFileItem) {
        val text = withContext(Dispatchers.IO) {
            runCatching {
                if (!item.isSafUri && item.canonicalPath.startsWith("/")) {
                    File(item.canonicalPath).readText(Charsets.UTF_8)
                } else {
                    getApplication<Application>().contentResolver
                        .openInputStream(Uri.parse(item.uriString))
                        ?.bufferedReader(Charsets.UTF_8)
                        ?.use { it.readText() }
                        .orEmpty()
                }
            }.getOrElse { err ->
                _errorMessage.value = err.localizedMessage
                ""
            }
        }
        _originalText.value = text
        _textContent.value = text
        textUndoStack.clear()
        textRedoStack.clear()
        recomputeDirtyAndUndoFlags()
        _isLoading.value = false
    }

    fun setCurrentPage(pageIndex: Int) {
        val total = displayedPdfPageCount()
        if (total <= 0) return
        val clamped = pageIndex.coerceIn(0, total - 1)
        if (_currentPageIndex.value != clamped) {
            _currentPageIndex.value = clamped
            persistReadingProgress()
            publishWindowState()
            loadPageMetadata(clamped)
        }
    }

    fun setZoomFactor(zoom: Float) {
        val safe = if (zoom.isFinite()) zoom.coerceIn(0.6f, 4.5f) else 1.0f
        _zoomFactor.value = safe
    }

    fun setPdfTool(tool: PdfEditorTool) {
        _pdfTool.value = tool
        if (tool == PdfEditorTool.EDIT_TEXT) {
            loadPageMetadata(_currentPageIndex.value)
        } else if (tool == PdfEditorTool.IMAGES) {
            loadPageMetadata(_currentPageIndex.value)
            refreshAllPdfImages()
        }
    }

    fun setDrawColor(argb: Int) {
        _drawColorArgb.value = argb
    }

    fun setHighlightColor(argb: Int) {
        _highlightColorArgb.value = argb
    }

    fun setStrokeWidthNorm(width: Float) {
        _strokeWidthNorm.value = width.coerceIn(0.002f, 0.03f)
    }

    fun loadPageMetadata(displayPageIndex: Int) {
        val item = _documentItem.value ?: return
        if (item.type != DocumentType.PDF) return
        val desc = _pendingPdfEdits.value.pageDescriptors?.getOrNull(displayPageIndex)
        val originalIdx = desc?.originalPageIndex ?: displayPageIndex

        viewModelScope.launch {
            if (!_extractedTextBlocks.value.containsKey(displayPageIndex)) {
                val blocks = pdfTextExtractor.extractTextBlocksForPage(item, originalIdx, _pdfPassword.value)
                _extractedTextBlocks.value = _extractedTextBlocks.value + (displayPageIndex to blocks)
            }
            val imgs = pdfImageExtractor.extractImagesForPage(item, originalIdx, _pdfPassword.value)
            _pageImages.value = imgs
        }
    }

    fun refreshAllPdfImages() {
        val item = _documentItem.value ?: return
        if (item.type != DocumentType.PDF) return
        viewModelScope.launch {
            _allPdfImages.value = pdfImageExtractor.extractAllImages(item, _pdfPassword.value)
        }
    }

    fun searchPdf(query: String) {
        val item = _documentItem.value ?: return
        viewModelScope.launch {
            _searchMatches.value = pdfTextExtractor.searchInDocument(item, query, _pdfPassword.value)
        }
    }

    // --- PDF Edits with Undo/Redo ---

    private fun pushPdfEdit(newEdits: PendingPdfEdits) {
        pdfUndoStack.add(_pendingPdfEdits.value)
        pdfRedoStack.clear()
        _pendingPdfEdits.value = newEdits
        recomputeDirtyAndUndoFlags()
    }

    fun addOrUpdatePdfTextEdit(edit: PdfTextEditItem) {
        val current = _pendingPdfEdits.value
        val updatedList = current.textEdits.filterNot { it.id == edit.id } + edit
        pushPdfEdit(current.copy(textEdits = updatedList))
    }

    fun removePdfTextEdit(editId: String) {
        val current = _pendingPdfEdits.value
        pushPdfEdit(current.copy(textEdits = current.textEdits.filterNot { it.id == editId }))
    }

    fun movePdfTextEdit(editId: String, dx: Float, dy: Float) {
        val current = _pendingPdfEdits.value
        val updated = current.textEdits.map {
            if (it.id == editId) it.copy(rect = it.rect.movedBy(dx, dy)) else it
        }
        _pendingPdfEdits.value = current.copy(textEdits = updated)
        recomputeDirtyAndUndoFlags()
    }

    fun insertImageIntoPdfFromUri(uri: Uri, pageIndex: Int) {
        viewModelScope.launch(Dispatchers.IO) {
            val bmp = runCatching {
                getApplication<Application>().contentResolver.openInputStream(uri)?.use {
                    BitmapFactory.decodeStream(it)
                }
            }.getOrNull() ?: return@launch

            val aspect = bmp.height.toFloat() / bmp.width.coerceAtLeast(1).toFloat()
            val w = 0.45f
            val h = (w * aspect).coerceIn(0.12f, 0.65f)
            val rect = NormalizedRect(0.25f, 0.25f, 0.25f + w, (0.25f + h).coerceAtMost(0.95f))
            val item = PdfImageEditItem(pageIndex = pageIndex, bitmap = bmp, rect = rect)
            withContext(Dispatchers.Main) {
                val current = _pendingPdfEdits.value
                pushPdfEdit(current.copy(imageEdits = current.imageEdits + item))
            }
        }
    }

    fun replaceEmbeddedPdfImageFromUri(target: ExtractedPdfImage, uri: Uri) {
        viewModelScope.launch(Dispatchers.IO) {
            val bmp = runCatching {
                getApplication<Application>().contentResolver.openInputStream(uri)?.use {
                    BitmapFactory.decodeStream(it)
                }
            }.getOrNull() ?: return@launch

            replaceEmbeddedPdfImageWithBitmap(target, bmp)
        }
    }

    fun replaceEmbeddedPdfImageWithBitmap(target: ExtractedPdfImage, editedBitmap: Bitmap) {
        val current = _pendingPdfEdits.value
        val filtered = current.imageEdits.filterNot { it.replacesXObjectName == target.xObjectName }
        val replacement = PdfImageEditItem(
            pageIndex = _currentPageIndex.value,
            bitmap = editedBitmap,
            rect = target.normalizedRect ?: NormalizedRect(0.15f, 0.15f, 0.85f, 0.65f),
            replacesXObjectName = target.xObjectName
        )
        pushPdfEdit(current.copy(imageEdits = filtered + replacement))
        _statusMessage.value = "Image queued for replacement in PDF"
    }

    fun removeEmbeddedPdfImage(target: ExtractedPdfImage) {
        val current = _pendingPdfEdits.value
        val filtered = current.imageEdits.filterNot { it.replacesXObjectName == target.xObjectName }
        val blank = Bitmap.createBitmap(2, 2, Bitmap.Config.ARGB_8888)
        val removal = PdfImageEditItem(
            pageIndex = _currentPageIndex.value,
            bitmap = blank,
            rect = target.normalizedRect ?: NormalizedRect(0f, 0f, 0.1f, 0.1f),
            replacesXObjectName = target.xObjectName,
            removeOriginalOnly = true
        )
        pushPdfEdit(current.copy(imageEdits = filtered + removal))
    }

    fun movePdfImageEdit(editId: String, dx: Float, dy: Float) {
        val current = _pendingPdfEdits.value
        val updated = current.imageEdits.map {
            if (it.id == editId) it.copy(rect = it.rect.movedBy(dx, dy)) else it
        }
        _pendingPdfEdits.value = current.copy(imageEdits = updated)
        recomputeDirtyAndUndoFlags()
    }

    fun resizePdfImageEdit(editId: String, scaleDelta: Float) {
        val current = _pendingPdfEdits.value
        val updated = current.imageEdits.map {
            if (it.id == editId) {
                val cx = (it.rect.left + it.rect.right) / 2f
                val cy = (it.rect.top + it.rect.bottom) / 2f
                val nw = (it.rect.width * scaleDelta).coerceIn(0.08f, 0.95f)
                val nh = (it.rect.height * scaleDelta).coerceIn(0.08f, 0.95f)
                it.copy(
                    rect = NormalizedRect(
                        left = (cx - nw / 2f).coerceIn(0f, 1f - nw),
                        top = (cy - nh / 2f).coerceIn(0f, 1f - nh),
                        right = (cx + nw / 2f).coerceAtMost(1f),
                        bottom = (cy + nh / 2f).coerceAtMost(1f)
                    ).clamped()
                )
            } else it
        }
        _pendingPdfEdits.value = current.copy(imageEdits = updated)
        recomputeDirtyAndUndoFlags()
    }

    fun resizePdfImageCorner(editId: String, dRightNorm: Float, dBottomNorm: Float) {
        if (!dRightNorm.isFinite() || !dBottomNorm.isFinite()) return
        val current = _pendingPdfEdits.value
        val updated = current.imageEdits.map { edit ->
            if (edit.id == editId) {
                val origW = edit.rect.width.coerceAtLeast(0.05f)
                val origH = edit.rect.height.coerceAtLeast(0.05f)
                val ratio = (origH / origW).coerceIn(0.15f, 6.0f)
                val avgDeltaW = (dRightNorm + dBottomNorm / ratio) * 0.5f
                val maxAvailW = (1f - edit.rect.left).coerceAtLeast(0.08f)
                val maxAvailH = (1f - edit.rect.top).coerceAtLeast(0.08f)
                var newW = (origW + avgDeltaW).coerceIn(0.08f, maxAvailW)
                var newH = newW * ratio
                if (newH > maxAvailH) {
                    newH = maxAvailH
                    newW = (newH / ratio).coerceIn(0.08f, maxAvailW)
                }
                edit.copy(
                    rect = NormalizedRect(
                        left = edit.rect.left,
                        top = edit.rect.top,
                        right = (edit.rect.left + newW).coerceAtMost(1f),
                        bottom = (edit.rect.top + newH).coerceAtMost(1f)
                    ).clamped()
                )
            } else edit
        }
        _pendingPdfEdits.value = current.copy(imageEdits = updated)
        recomputeDirtyAndUndoFlags()
    }

    // --- Document Translation ---

    fun detectDocumentLanguage() {
        val item = _documentItem.value ?: return
        if (_isDetectingLanguage.value) return
        viewModelScope.launch {
            _isDetectingLanguage.value = true
            try {
                val sample = when (item.type) {
                    DocumentType.PDF -> {
                        val pageIdx = _currentPageIndex.value
                        val desc = _pendingPdfEdits.value.pageDescriptors?.getOrNull(pageIdx)
                        val origIdx = desc?.originalPageIndex ?: pageIdx
                        val pageBlocks = _extractedTextBlocks.value[pageIdx]
                            ?: pdfTextExtractor.extractTextBlocksForPage(item, origIdx, _pdfPassword.value)
                        val pageSample = pageBlocks.filterNot { it.isMarkerOnly }.joinToString(" ") { it.text }.trim()
                        if (pageSample.length >= 25) pageSample else pdfTextExtractor.extractAllText(item, _pdfPassword.value)
                    }
                    DocumentType.TEXT, DocumentType.UNKNOWN -> {
                        untranslatedTextSnapshot ?: _textContent.value
                    }
                    DocumentType.IMAGE -> ""
                }
                if (sample.isNotBlank()) {
                    _detectedLanguage.value = translationEngine.detectLanguage(sample)
                }
            } finally {
                _isDetectingLanguage.value = false
            }
        }
    }

    fun cancelTranslation() {
        translationJob?.cancel()
        translationJob = null
        _translationProgress.value = TranslationProgressState()
    }

    fun revertTranslation() {
        val item = _documentItem.value ?: return
        when (item.type) {
            DocumentType.PDF -> {
                val current = _pendingPdfEdits.value
                val remaining = current.textEdits.filterNot { it.isTranslationOverlay }
                if (remaining.size != current.textEdits.size) {
                    pushPdfEdit(current.copy(textEdits = remaining))
                }
            }
            DocumentType.TEXT, DocumentType.UNKNOWN -> {
                val snapshot = untranslatedTextSnapshot
                if (snapshot != null) {
                    updateTextContent(snapshot)
                }
            }
            DocumentType.IMAGE -> Unit
        }
        _hasPendingTranslation.value = false
        _lastTranslationSummary.value = null
    }

    fun translateDocument(
        sourceOverride: TranslationLanguage?,
        targetLanguage: TranslationLanguage,
        scope: PdfTranslationScope,
        onCompleted: (() -> Unit)? = null
    ) {
        val item = _documentItem.value ?: return
        translationJob?.cancel()
        translationJob = viewModelScope.launch {
            try {
                _translationProgress.value = TranslationProgressState(
                    isRunning = true,
                    currentStep = 0,
                    totalSteps = 0,
                    detail = app.getString(R.string.translate_preparing),
                    detectedSourceCode = sourceOverride?.code ?: _detectedLanguage.value?.code,
                    targetLanguage = targetLanguage
                )

                when (item.type) {
                    DocumentType.PDF -> {
                        val currentEdits = _pendingPdfEdits.value
                        val descriptors = currentEdits.pageDescriptors ?: (0 until _pdfPageCount.value).map {
                            PdfPageDescriptor(originalPageIndex = it)
                        }
                        val targetDisplayIndices = if (scope == PdfTranslationScope.CURRENT_PAGE) {
                            listOf(_currentPageIndex.value.coerceIn(0, descriptors.lastIndex.coerceAtLeast(0)))
                        } else {
                            descriptors.indices.toList()
                        }

                        val pagePairs = targetDisplayIndices.mapNotNull { dispIdx ->
                            descriptors.getOrNull(dispIdx)?.originalPageIndex?.let { dispIdx to it }
                        }
                        val origIndices = pagePairs.map { it.second }.distinct()

                        val imageRectsByOrig = HashMap<Int, List<NormalizedRect>>(origIndices.size)
                        for (origIdx in origIndices) {
                            val imgs = pdfImageExtractor.extractImagesForPage(item, origIdx, _pdfPassword.value)
                            imageRectsByOrig[origIdx] = imgs.mapNotNull { it.normalizedRect }
                        }

                        val extractedByOrig = pdfTextExtractor.extractLayoutBlocksForPages(
                            item = item,
                            pageIndices = origIndices,
                            imageRectsByPage = imageRectsByOrig,
                            password = _pdfPassword.value
                        )

                        data class SegmentRef(val blockIdx: Int, val lineIdx: Int)
                        val blockMeta = mutableListOf<Triple<Int, Int, ExtractedTextBlock>>()
                        val preparedBlocks = mutableListOf<com.adobebetter.app.engine.translate.PreparedBlock>()
                        val flatSegments = mutableListOf<String>()
                        val segmentRefs = mutableListOf<SegmentRef>()

                        val cachedMapUpdate = _extractedTextBlocks.value.toMutableMap()
                        for ((dispIdx, origIdx) in pagePairs) {
                            val blocks = extractedByOrig[origIdx].orEmpty()
                            cachedMapUpdate[dispIdx] = blocks.filterNot { it.isMarkerOnly }
                            for (blk in blocks) {
                                if (blk.isMarkerOnly) continue
                                val blkIndex = blockMeta.size
                                blockMeta.add(Triple(dispIdx, origIdx, blk))
                                val prep = AbbreviationProcessor.preparePdfBlock(blk.text)
                                preparedBlocks.add(prep)
                                prep.lines.forEachIndexed { lineIdx, seg ->
                                    if (AbbreviationProcessor.isTranslatableText(seg.coreText)) {
                                        flatSegments.add(seg.coreText)
                                        segmentRefs.add(SegmentRef(blkIndex, lineIdx))
                                    }
                                }
                            }
                        }
                        _extractedTextBlocks.value = cachedMapUpdate

                        if (flatSegments.isEmpty()) {
                            _errorMessage.value = app.getString(R.string.translate_no_text_found)
                            _translationProgress.value = TranslationProgressState()
                            return@launch
                        }

                        val (translatedFlat, metaPair) = translationEngine.translateBatch(
                            segments = flatSegments,
                            sourceLangCode = sourceOverride?.code,
                            targetLang = targetLanguage,
                            onProgress = { done, total ->
                                _translationProgress.value = TranslationProgressState(
                                    isRunning = true,
                                    currentStep = done,
                                    totalSteps = total,
                                    detail = app.getString(R.string.translate_progress_segments, done, total),
                                    detectedSourceCode = sourceOverride?.code,
                                    targetLanguage = targetLanguage
                                )
                            }
                        )
                        val (detectedSrc, engineUsed) = metaPair

                        val translatedLinesPerBlock = Array(blockMeta.size) { blkIdx ->
                            preparedBlocks[blkIdx].lines.map { seg -> seg.coreText }.toMutableList()
                        }
                        segmentRefs.forEachIndexed { idx, ref ->
                            translatedLinesPerBlock[ref.blockIdx][ref.lineIdx] = translatedFlat[idx]
                        }

                        val pageBitmapsByOrig = HashMap<Int, Bitmap?>(origIndices.size)
                        val pageHeightPtByOrig = HashMap<Int, Float>(origIndices.size)
                        for (origIdx in origIndices) {
                            pageBitmapsByOrig[origIdx] = pdfRenderEngine.renderPage(origIdx, 1080)
                            pageHeightPtByOrig[origIdx] = pdfRenderEngine.getPageDimensions(origIdx).heightPt.toFloat()
                        }

                        val newEdits = mutableListOf<PdfTextEditItem>()
                        for (blkIdx in blockMeta.indices) {
                            val (dispIdx, origIdx, block) = blockMeta[blkIdx]
                            val prep = preparedBlocks[blkIdx]
                            val hasTranslatedLine = segmentRefs.any { it.blockIdx == blkIdx }
                            if (!hasTranslatedLine) continue

                            val rebuiltText = prep.lines.mapIndexed { lIdx, seg ->
                                val coreOut = translatedLinesPerBlock[blkIdx][lIdx]
                                "${seg.prefix}$coreOut${seg.suffix}"
                            }.joinToString("\n")

                            val pageBitmap = pageBitmapsByOrig[origIdx]
                            val (bgColor, fgColor) = pdfTextExtractor.sampleBlockColors(
                                pageBitmap = pageBitmap,
                                rect = block.rect,
                                preferredFgArgb = block.textColorArgb
                            )
                            val nonBgImages = imageRectsByOrig[origIdx].orEmpty().filter { it.width * it.height < 0.70f }
                            val (coverRect, layoutRect) = pdfTextExtractor.computeSafeBlockRectsWithBitmap(
                                block = block,
                                allPageBlocks = extractedByOrig[origIdx].orEmpty(),
                                nonBgImages = nonBgImages,
                                pageBitmap = pageBitmap,
                                bgColorArgb = bgColor,
                                pageHeightPt = pageHeightPtByOrig[origIdx] ?: 842f
                            )

                            newEdits.add(
                                PdfTextEditItem(
                                    pageIndex = dispIdx,
                                    targetBlockId = block.id,
                                    originalRect = coverRect,
                                    rect = layoutRect,
                                    text = rebuiltText,
                                    fontSizePt = block.estimatedFontSizePt,
                                    colorArgb = fgColor,
                                    bgColorArgb = bgColor,
                                    isBold = block.isBold,
                                    isItalic = block.isItalic,
                                    autoFitToBounds = true,
                                    horizontalAlign = block.horizontalAlign,
                                    isTranslationOverlay = true,
                                    fontFamily = block.fontFamily
                                )
                            )
                        }

                        val keptEdits = currentEdits.textEdits.filterNot { it.isTranslationOverlay }
                        pushPdfEdit(currentEdits.copy(textEdits = keptEdits + newEdits))
                        _pdfTool.value = PdfEditorTool.VIEW
                        _hasPendingTranslation.value = newEdits.isNotEmpty()
                        _lastTranslationSummary.value = DocumentTranslationSummary(
                            sourceCode = detectedSrc,
                            targetLanguage = targetLanguage,
                            translatedBlocksCount = newEdits.size,
                            engineUsed = engineUsed
                        )
                    }
                    DocumentType.TEXT, DocumentType.UNKNOWN -> {
                        val sourceText = untranslatedTextSnapshot ?: _textContent.value
                        val prep = AbbreviationProcessor.preparePlainTextDocument(sourceText)
                        if (prep.segmentsToTranslate.isEmpty()) {
                            _errorMessage.value = app.getString(R.string.translate_no_text_found)
                            _translationProgress.value = TranslationProgressState()
                            return@launch
                        }

                        val (translatedSegs, metaPair) = translationEngine.translateBatch(
                            segments = prep.segmentsToTranslate,
                            sourceLangCode = sourceOverride?.code,
                            targetLang = targetLanguage,
                            onProgress = { done, total ->
                                _translationProgress.value = TranslationProgressState(
                                    isRunning = true,
                                    currentStep = done,
                                    totalSteps = total,
                                    detail = app.getString(R.string.translate_progress_segments, done, total),
                                    detectedSourceCode = sourceOverride?.code,
                                    targetLanguage = targetLanguage
                                )
                            }
                        )
                        val (detectedSrc, engineUsed) = metaPair
                        if (untranslatedTextSnapshot == null) {
                            untranslatedTextSnapshot = _textContent.value
                        }
                        val reconstructed = prep.reconstruct(translatedSegs)
                        updateTextContent(reconstructed)
                        _hasPendingTranslation.value = true
                        _lastTranslationSummary.value = DocumentTranslationSummary(
                            sourceCode = detectedSrc,
                            targetLanguage = targetLanguage,
                            translatedBlocksCount = prep.segmentsToTranslate.size,
                            engineUsed = engineUsed
                        )
                    }
                    DocumentType.IMAGE -> Unit
                }

                _translationProgress.value = TranslationProgressState()
                onCompleted?.invoke()
            } catch (_: CancellationException) {
                _translationProgress.value = TranslationProgressState()
            } catch (t: Throwable) {
                _translationProgress.value = TranslationProgressState()
                _errorMessage.value = t.localizedMessage ?: "Translation failed"
            }
        }
    }

    fun rotatePdfImageEdit(editId: String, deltaDegrees: Float) {
        val current = _pendingPdfEdits.value
        val updated = current.imageEdits.map {
            if (it.id == editId) it.copy(rotationDegrees = (it.rotationDegrees + deltaDegrees) % 360f) else it
        }
        pushPdfEdit(current.copy(imageEdits = updated))
    }

    fun removePdfImageEdit(editId: String) {
        val current = _pendingPdfEdits.value
        pushPdfEdit(current.copy(imageEdits = current.imageEdits.filterNot { it.id == editId }))
    }

    fun addPdfStroke(pageIndex: Int, points: List<NormalizedPoint>, isHighlighter: Boolean) {
        if (points.size < 2) return
        val stroke = PdfStrokePath(
            pageIndex = pageIndex,
            points = points,
            colorArgb = if (isHighlighter) _highlightColorArgb.value else _drawColorArgb.value,
            widthNorm = if (isHighlighter) (_strokeWidthNorm.value * 3.5f).coerceAtLeast(0.018f) else _strokeWidthNorm.value,
            isHighlighter = isHighlighter
        )
        val current = _pendingPdfEdits.value
        pushPdfEdit(current.copy(strokes = current.strokes + stroke))
    }

    fun clearPdfStrokesOnPage(pageIndex: Int) {
        val current = _pendingPdfEdits.value
        val remaining = current.strokes.filterNot { it.pageIndex == pageIndex }
        if (remaining.size != current.strokes.size) {
            pushPdfEdit(current.copy(strokes = remaining))
        }
    }

    fun rotatePdfPage(displayPageIndex: Int, deltaDegrees: Int) {
        val current = _pendingPdfEdits.value
        val list = current.pageDescriptors ?: return
        if (displayPageIndex !in list.indices) return
        val updated = list.toMutableList()
        val item = updated[displayPageIndex]
        updated[displayPageIndex] = item.copy(
            extraRotationDegrees = ((item.extraRotationDegrees + deltaDegrees) % 360 + 360) % 360
        )
        pushPdfEdit(current.copy(pageDescriptors = updated))
    }

    fun insertBlankPdfPageAfter(displayPageIndex: Int) {
        val current = _pendingPdfEdits.value
        val list = current.pageDescriptors?.toMutableList() ?: return
        val insertIdx = (displayPageIndex + 1).coerceIn(0, list.size)
        list.add(insertIdx, PdfPageDescriptor(originalPageIndex = null, extraRotationDegrees = 0))
        pushPdfEdit(current.copy(pageDescriptors = list))
    }

    fun deletePdfPage(displayPageIndex: Int) {
        val current = _pendingPdfEdits.value
        val list = current.pageDescriptors?.toMutableList() ?: return
        if (list.size <= 1 || displayPageIndex !in list.indices) return
        list.removeAt(displayPageIndex)
        pushPdfEdit(current.copy(pageDescriptors = list))
        if (_currentPageIndex.value >= list.size) {
            _currentPageIndex.value = list.lastIndex
        }
    }

    fun movePdfPage(fromIndex: Int, toIndex: Int) {
        val current = _pendingPdfEdits.value
        val list = current.pageDescriptors?.toMutableList() ?: return
        if (fromIndex !in list.indices || toIndex !in list.indices || fromIndex == toIndex) return
        val item = list.removeAt(fromIndex)
        list.add(toIndex, item)
        pushPdfEdit(current.copy(pageDescriptors = list))
    }

    // --- Image Edits with Undo/Redo ---

    fun updateImageEdit(transform: (ImageEditState) -> ImageEditState) {
        val current = _imageEditState.value
        val updated = transform(current)
        if (updated != current) {
            imageUndoStack.add(current)
            imageRedoStack.clear()
            _imageEditState.value = updated
            recomputeDirtyAndUndoFlags()
        }
    }

    fun addImageTextOverlay(overlay: ImageTextOverlay) {
        updateImageEdit { it.copy(textOverlays = it.textOverlays + overlay) }
    }

    fun moveImageTextOverlay(id: String, dxNorm: Float, dyNorm: Float) {
        _imageEditState.value = _imageEditState.value.copy(
            textOverlays = _imageEditState.value.textOverlays.map {
                if (it.id == id) {
                    it.copy(
                        xNorm = (it.xNorm + dxNorm).coerceIn(0.05f, 0.95f),
                        yNorm = (it.yNorm + dyNorm).coerceIn(0.05f, 0.95f)
                    )
                } else it
            }
        )
        recomputeDirtyAndUndoFlags()
    }

    fun addImageStroke(points: List<NormalizedPoint>) {
        if (points.size < 2) return
        val stroke = ImageStroke(
            points = points,
            colorArgb = _drawColorArgb.value,
            widthNorm = _strokeWidthNorm.value
        )
        updateImageEdit { it.copy(strokes = it.strokes + stroke) }
    }

    // --- Text Edits with Undo/Redo ---

    fun updateTextContent(newText: String) {
        val current = _textContent.value
        if (newText != current) {
            textUndoStack.add(current)
            textRedoStack.clear()
            _textContent.value = newText
            recomputeDirtyAndUndoFlags()
        }
    }

    fun replaceAllInText(find: String, replacement: String) {
        if (find.isEmpty()) return
        val current = _textContent.value
        val updated = current.replace(find, replacement, ignoreCase = false)
        if (updated != current) {
            updateTextContent(updated)
        }
    }

    // --- Undo / Redo ---

    fun undo() {
        val item = _documentItem.value ?: return
        when (item.type) {
            DocumentType.PDF -> {
                if (pdfUndoStack.isNotEmpty()) {
                    pdfRedoStack.add(_pendingPdfEdits.value)
                    _pendingPdfEdits.value = pdfUndoStack.removeAt(pdfUndoStack.lastIndex)
                }
            }
            DocumentType.IMAGE -> {
                if (imageUndoStack.isNotEmpty()) {
                    imageRedoStack.add(_imageEditState.value)
                    _imageEditState.value = imageUndoStack.removeAt(imageUndoStack.lastIndex)
                }
            }
            DocumentType.TEXT, DocumentType.UNKNOWN -> {
                if (textUndoStack.isNotEmpty()) {
                    textRedoStack.add(_textContent.value)
                    _textContent.value = textUndoStack.removeAt(textUndoStack.lastIndex)
                }
            }
        }
        recomputeDirtyAndUndoFlags()
    }

    fun redo() {
        val item = _documentItem.value ?: return
        when (item.type) {
            DocumentType.PDF -> {
                if (pdfRedoStack.isNotEmpty()) {
                    pdfUndoStack.add(_pendingPdfEdits.value)
                    _pendingPdfEdits.value = pdfRedoStack.removeAt(pdfRedoStack.lastIndex)
                }
            }
            DocumentType.IMAGE -> {
                if (imageRedoStack.isNotEmpty()) {
                    imageUndoStack.add(_imageEditState.value)
                    _imageEditState.value = imageRedoStack.removeAt(imageRedoStack.lastIndex)
                }
            }
            DocumentType.TEXT, DocumentType.UNKNOWN -> {
                if (textRedoStack.isNotEmpty()) {
                    textUndoStack.add(_textContent.value)
                    _textContent.value = textRedoStack.removeAt(textRedoStack.lastIndex)
                }
            }
        }
        recomputeDirtyAndUndoFlags()
    }

    // --- Save & Separate Export Operations ---

    fun resolvePreferredSaveAction(): SaveBehavior = effectiveSettings.value.defaultSaveBehavior

    fun saveOverwrite(onFinished: ((Boolean) -> Unit)? = null) {
        val item = _documentItem.value ?: return
        viewModelScope.launch {
            _isLoading.value = true
            val result: Result<String> = when (item.type) {
                DocumentType.PDF -> {
                    val res = pdfEditEngine.saveEditsOverwrite(item, _pendingPdfEdits.value, _pdfPassword.value)
                    if (res.isSuccess) {
                        thumbnailEngine.invalidate(item.stableKey)
                        pdfRenderEngine.invalidatePageCache()
                        _extractedTextBlocks.value = emptyMap()
                        openPdfDocument(item, _pdfPassword.value.ifEmpty { null }, effectiveSettings.value)
                    }
                    res
                }
                DocumentType.IMAGE -> {
                    val src = _originalImageBitmap.value
                    if (src == null) Result.failure(IllegalStateException("No image loaded"))
                    else {
                        val rendered = withContext(Dispatchers.Default) {
                            imageEditEngine.renderEditedBitmap(src, _imageEditState.value)
                        }
                        val format = formatFromFileName(item.name)
                        val saveRes = withContext(Dispatchers.IO) {
                            runCatching {
                                if (!item.isSafUri && item.canonicalPath.startsWith("/")) {
                                    val dest = File(item.canonicalPath)
                                    FileOutputStream(dest).use { out ->
                                        rendered.compress(format, 94, out)
                                    }
                                    MediaScannerConnection.scanFile(
                                        getApplication(),
                                        arrayOf(dest.absolutePath),
                                        null,
                                        null
                                    )
                                    dest.absolutePath
                                } else {
                                    val uri = Uri.parse(item.uriString)
                                    val out = getApplication<Application>().contentResolver.openOutputStream(uri, "wt")
                                        ?: error("Cannot write URI")
                                    out.use { rendered.compress(format, 94, it) }
                                    item.uriString
                                }
                            }
                        }
                        if (saveRes.isSuccess) {
                            thumbnailEngine.invalidate(item.stableKey)
                            _originalImageBitmap.value?.recycle()
                            _originalImageBitmap.value = rendered
                            _imageEditState.value = ImageEditState()
                            imageUndoStack.clear()
                            imageRedoStack.clear()
                        } else {
                            rendered.recycle()
                        }
                        saveRes
                    }
                }
                DocumentType.TEXT, DocumentType.UNKNOWN -> {
                    val text = _textContent.value
                    withContext(Dispatchers.IO) {
                        runCatching {
                            if (!item.isSafUri && item.canonicalPath.startsWith("/")) {
                                val dest = File(item.canonicalPath)
                                dest.writeText(text, Charsets.UTF_8)
                                MediaScannerConnection.scanFile(
                                    getApplication(),
                                    arrayOf(dest.absolutePath),
                                    arrayOf("text/plain"),
                                    null
                                )
                                dest.absolutePath
                            } else {
                                val uri = Uri.parse(item.uriString)
                                val out = getApplication<Application>().contentResolver.openOutputStream(uri, "wt")
                                    ?: error("Cannot write URI")
                                out.bufferedWriter(Charsets.UTF_8).use { it.write(text) }
                                item.uriString
                            }
                        }
                    }.also { res ->
                        if (res.isSuccess) {
                            thumbnailEngine.invalidate(item.stableKey)
                            _originalText.value = text
                            textUndoStack.clear()
                            textRedoStack.clear()
                        }
                    }
                }
            }

            if (result.isSuccess) {
                _hasPendingTranslation.value = false
                _lastTranslationSummary.value = null
                untranslatedTextSnapshot = null
            }

            _isLoading.value = false
            recomputeDirtyAndUndoFlags()
            result.onSuccess { path ->
                _statusMessage.value = path
                onFinished?.invoke(true)
            }.onFailure { err ->
                _errorMessage.value = err.localizedMessage
                onFinished?.invoke(false)
            }
        }
    }

    fun saveCopyToDefaultFolder(
        formatOverride: Bitmap.CompressFormat? = null,
        fileSuffixOverride: String? = null,
        onFinished: ((Boolean) -> Unit)? = null
    ) {
        val item = _documentItem.value ?: return
        val dir = exportEngine.getDefaultExportDirectory(item)
        val base = item.name.substringBeforeLast('.')
        viewModelScope.launch {
            _isLoading.value = true
            val res: Result<String> = when (item.type) {
                DocumentType.PDF -> {
                    val suffix = fileSuffixOverride ?: "edited"
                    val dest = exportEngine.generateUniqueFile(dir, "${base}_$suffix", "pdf")
                    exportEngine.writeToNewLocalFile(dest, "application/pdf") { out ->
                        pdfEditEngine.saveEditsToOutputStream(item, _pendingPdfEdits.value, out, _pdfPassword.value)
                    }
                }
                DocumentType.IMAGE -> {
                    val fmt = formatOverride ?: formatFromFileName(item.name)
                    val ext = extForCompressFormat(fmt)
                    val src = _originalImageBitmap.value
                    if (src == null) Result.failure(IllegalStateException("No image"))
                    else {
                        val rendered = withContext(Dispatchers.Default) {
                            imageEditEngine.renderEditedBitmap(src, _imageEditState.value)
                        }
                        val suffix = fileSuffixOverride ?: "edited"
                        val dest = exportEngine.generateUniqueFile(dir, "${base}_$suffix", ext)
                        exportEngine.writeToNewLocalFile(dest, "image/$ext") { out ->
                            imageEditEngine.saveBitmapToStream(rendered, out, fmt)
                        }.also { rendered.recycle() }
                    }
                }
                DocumentType.TEXT, DocumentType.UNKNOWN -> {
                    val ext = item.name.substringAfterLast('.', "txt")
                    val suffix = fileSuffixOverride ?: "copy"
                    val dest = exportEngine.generateUniqueFile(dir, "${base}_$suffix", ext)
                    exportEngine.writeToNewLocalFile(dest, "text/plain") { out ->
                        runCatching { out.bufferedWriter(Charsets.UTF_8).use { it.write(_textContent.value) } }
                    }
                }
            }
            if (res.isSuccess && fileSuffixOverride != null) {
                _hasPendingTranslation.value = false
                _lastTranslationSummary.value = null
            }
            _isLoading.value = false
            res.onSuccess {
                _statusMessage.value = it
                onFinished?.invoke(true)
            }.onFailure {
                _errorMessage.value = it.localizedMessage
                onFinished?.invoke(false)
            }
        }
    }

    fun saveEmbeddedPdfImageSeparately(
        image: ExtractedPdfImage,
        format: Bitmap.CompressFormat,
        customBitmap: Bitmap? = null
    ) {
        val item = _documentItem.value ?: return
        val dir = exportEngine.getDefaultExportDirectory(item)
        val ext = extForCompressFormat(format)
        val docBase = item.name.substringBeforeLast('.')
        val targetFile = exportEngine.generateUniqueFile(
            dir,
            "${docBase}_p${image.pageIndex + 1}_${image.xObjectName}",
            ext
        )
        viewModelScope.launch {
            _isLoading.value = true
            val res = exportEngine.writeToNewLocalFile(targetFile, "image/$ext") { out ->
                if (customBitmap != null) {
                    imageEditEngine.saveBitmapToStream(customBitmap, out, format)
                } else {
                    pdfImageExtractor.saveOriginalImageToStream(
                        item = item,
                        pageIndex = image.pageIndex,
                        xObjectName = image.xObjectName,
                        outputStream = out,
                        format = format,
                        password = _pdfPassword.value
                    )
                }
            }
            _isLoading.value = false
            res.onSuccess { _statusMessage.value = it }
                .onFailure { _errorMessage.value = it.localizedMessage }
        }
    }

    fun saveAllEmbeddedPdfImagesSeparately(format: Bitmap.CompressFormat = Bitmap.CompressFormat.PNG) {
        val item = _documentItem.value ?: return
        val images = _allPdfImages.value
        if (images.isEmpty()) return
        val rootDir = exportEngine.getDefaultExportDirectory(item)
        val subDir = File(rootDir, "${item.name.substringBeforeLast('.')}_images").apply { mkdirs() }
        val ext = extForCompressFormat(format)

        viewModelScope.launch {
            _isLoading.value = true
            var savedCount = 0
            for (img in images) {
                val dest = exportEngine.generateUniqueFile(
                    subDir,
                    "p${img.pageIndex + 1}_${img.xObjectName}",
                    ext
                )
                val res = exportEngine.writeToNewLocalFile(dest, "image/$ext") { out ->
                    pdfImageExtractor.saveOriginalImageToStream(
                        item = item,
                        pageIndex = img.pageIndex,
                        xObjectName = img.xObjectName,
                        outputStream = out,
                        format = format,
                        password = _pdfPassword.value
                    )
                }
                if (res.isSuccess) savedCount++
            }
            _isLoading.value = false
            _statusMessage.value = "${subDir.absolutePath} ($savedCount)"
        }
    }

    fun extractPdfTextToDefaultFile() {
        val item = _documentItem.value ?: return
        val dir = exportEngine.getDefaultExportDirectory(item)
        val dest = exportEngine.generateUniqueFile(dir, "${item.name.substringBeforeLast('.')}_text", "txt")
        viewModelScope.launch {
            _isLoading.value = true
            val text = pdfTextExtractor.extractAllText(item, _pdfPassword.value)
            val res = exportEngine.writeToNewLocalFile(dest, "text/plain") { out ->
                runCatching { out.bufferedWriter(Charsets.UTF_8).use { it.write(text) } }
            }
            _isLoading.value = false
            res.onSuccess { _statusMessage.value = it }
                .onFailure { _errorMessage.value = it.localizedMessage }
        }
    }

    fun exportSelectedPagesAsPdf(pageIndices: List<Int>) {
        val item = _documentItem.value ?: return
        val dir = exportEngine.getDefaultExportDirectory(item)
        val dest = exportEngine.generateUniqueFile(dir, "${item.name.substringBeforeLast('.')}_pages", "pdf")
        viewModelScope.launch {
            _isLoading.value = true
            val origIndices = pageIndices.mapNotNull { displayIdx ->
                _pendingPdfEdits.value.pageDescriptors?.getOrNull(displayIdx)?.originalPageIndex ?: displayIdx
            }
            val res = exportEngine.writeToNewLocalFile(dest, "application/pdf") { out ->
                pdfEditEngine.exportPagesAsSeparatePdf(item, origIndices, out, _pdfPassword.value)
            }
            _isLoading.value = false
            res.onSuccess { _statusMessage.value = it }
                .onFailure { _errorMessage.value = it.localizedMessage }
        }
    }

    fun exportCurrentPdfPageAsPng(displayPageIndex: Int) {
        val item = _documentItem.value ?: return
        val dir = exportEngine.getDefaultExportDirectory(item)
        val dest = exportEngine.generateUniqueFile(
            dir,
            "${item.name.substringBeforeLast('.')}_page_${displayPageIndex + 1}",
            "png"
        )
        viewModelScope.launch {
            _isLoading.value = true
            val origIdx = _pendingPdfEdits.value.pageDescriptors?.getOrNull(displayPageIndex)?.originalPageIndex
                ?: displayPageIndex
            val bmp = pdfRenderEngine.renderPageHighResForExport(origIdx)
            val res = if (bmp != null) {
                exportEngine.writeToNewLocalFile(dest, "image/png") { out ->
                    imageEditEngine.saveBitmapToStream(bmp, out, Bitmap.CompressFormat.PNG)
                }
            } else {
                Result.failure(IllegalStateException("Could not render page"))
            }
            _isLoading.value = false
            res.onSuccess { _statusMessage.value = it }
                .onFailure { _errorMessage.value = it.localizedMessage }
        }
    }

    fun exportImageOrTextAsPdf() {
        val item = _documentItem.value ?: return
        val dir = exportEngine.getDefaultExportDirectory(item)
        val dest = exportEngine.generateUniqueFile(dir, item.name.substringBeforeLast('.'), "pdf")
        viewModelScope.launch {
            _isLoading.value = true
            val res = when (item.type) {
                DocumentType.IMAGE -> {
                    val src = _originalImageBitmap.value
                    if (src == null) Result.failure(IllegalStateException("No image"))
                    else {
                        val rendered = withContext(Dispatchers.Default) {
                            imageEditEngine.renderEditedBitmap(src, _imageEditState.value)
                        }
                        exportEngine.writeToNewLocalFile(dest, "application/pdf") { out ->
                            pdfEditEngine.exportBitmapToPdf(rendered, out)
                        }.also { rendered.recycle() }
                    }
                }
                else -> {
                    exportEngine.writeToNewLocalFile(dest, "application/pdf") { out ->
                        pdfEditEngine.exportTextToPdf(_textContent.value, out)
                    }
                }
            }
            _isLoading.value = false
            res.onSuccess { _statusMessage.value = it }
                .onFailure { _errorMessage.value = it.localizedMessage }
        }
    }

    fun executeSafExport(uri: Uri, pending: PendingSafExport) {
        val item = _documentItem.value ?: return
        viewModelScope.launch {
            _isLoading.value = true
            val res = exportEngine.writeToSafUri(uri) { out ->
                when (pending) {
                    PendingSafExport.SavePdfCopy ->
                        pdfEditEngine.saveEditsToOutputStream(item, _pendingPdfEdits.value, out, _pdfPassword.value)
                    is PendingSafExport.ExtractPdfPages -> {
                        val orig = pending.pageIndices.mapNotNull {
                            _pendingPdfEdits.value.pageDescriptors?.getOrNull(it)?.originalPageIndex ?: it
                        }
                        pdfEditEngine.exportPagesAsSeparatePdf(item, orig, out, _pdfPassword.value)
                    }
                    is PendingSafExport.ExportPdfPagePng -> {
                        val orig = _pendingPdfEdits.value.pageDescriptors?.getOrNull(pending.pageIndex)?.originalPageIndex
                            ?: pending.pageIndex
                        val bmp = pdfRenderEngine.renderPageHighResForExport(orig)
                        if (bmp == null) Result.failure(IllegalStateException("Render failed"))
                        else imageEditEngine.saveBitmapToStream(bmp, out, Bitmap.CompressFormat.PNG)
                    }
                    PendingSafExport.ExtractPdfText -> {
                        val txt = pdfTextExtractor.extractAllText(item, _pdfPassword.value)
                        runCatching { out.bufferedWriter(Charsets.UTF_8).use { it.write(txt) } }
                    }
                    is PendingSafExport.SaveEmbeddedImage -> {
                        if (pending.customBitmap != null) {
                            imageEditEngine.saveBitmapToStream(pending.customBitmap, out, pending.format)
                        } else {
                            pdfImageExtractor.saveOriginalImageToStream(
                                item, pending.image.pageIndex, pending.image.xObjectName, out, pending.format, password = _pdfPassword.value
                            )
                        }
                    }
                    is PendingSafExport.SaveImageCopy -> {
                        val src = _originalImageBitmap.value
                        if (src == null) Result.failure(IllegalStateException("No image"))
                        else {
                            val rendered = withContext(Dispatchers.Default) {
                                imageEditEngine.renderEditedBitmap(src, _imageEditState.value)
                            }
                            imageEditEngine.saveBitmapToStream(rendered, out, pending.format).also {
                                rendered.recycle()
                            }
                        }
                    }
                    PendingSafExport.ExportBitmapAsPdf -> {
                        val src = _originalImageBitmap.value
                        if (src == null) Result.failure(IllegalStateException("No image"))
                        else {
                            val rendered = withContext(Dispatchers.Default) {
                                imageEditEngine.renderEditedBitmap(src, _imageEditState.value)
                            }
                            pdfEditEngine.exportBitmapToPdf(rendered, out).also { rendered.recycle() }
                        }
                    }
                    PendingSafExport.SaveTextCopy ->
                        runCatching { out.bufferedWriter(Charsets.UTF_8).use { it.write(_textContent.value) } }
                    PendingSafExport.ExportTextAsPdf ->
                        pdfEditEngine.exportTextToPdf(_textContent.value, out)
                }
            }
            _isLoading.value = false
            res.onSuccess { _statusMessage.value = it }
                .onFailure { _errorMessage.value = it.localizedMessage }
        }
    }

    suspend fun loadFullEmbeddedImage(image: ExtractedPdfImage): Bitmap? {
        val item = _documentItem.value ?: return null
        return pdfImageExtractor.loadFullImageBitmap(item, image.pageIndex, image.xObjectName, _pdfPassword.value)
    }

    fun persistReadingProgress() {
        val item = _documentItem.value ?: return
        if (!effectiveSettings.value.rememberPosition) return
        viewModelScope.launch {
            settingsRepository.updateReadingProgress(
                canonicalPath = item.stableKey,
                pageIndex = _currentPageIndex.value,
                scrollOffsetY = 0f,
                zoomFactor = _zoomFactor.value
            )
        }
    }

    fun clearMessages() {
        _statusMessage.value = null
        _errorMessage.value = null
    }

    fun displayedPdfPageCount(): Int {
        return _pendingPdfEdits.value.pageDescriptors?.size ?: _pdfPageCount.value
    }

    private fun recomputeDirtyAndUndoFlags() {
        val item = _documentItem.value ?: return
        when (item.type) {
            DocumentType.PDF -> {
                _hasUnsavedChanges.value = _pendingPdfEdits.value.isDirty(_pdfPageCount.value)
                _canUndo.value = pdfUndoStack.isNotEmpty()
                _canRedo.value = pdfRedoStack.isNotEmpty()
                _hasPendingTranslation.value = _pendingPdfEdits.value.textEdits.any { it.isTranslationOverlay }
            }
            DocumentType.IMAGE -> {
                _hasUnsavedChanges.value = _imageEditState.value.isDirty
                _canUndo.value = imageUndoStack.isNotEmpty()
                _canRedo.value = imageRedoStack.isNotEmpty()
            }
            DocumentType.TEXT, DocumentType.UNKNOWN -> {
                _hasUnsavedChanges.value = _textContent.value != _originalText.value
                _canUndo.value = textUndoStack.isNotEmpty()
                _canRedo.value = textRedoStack.isNotEmpty()
                val snap = untranslatedTextSnapshot
                if (snap != null && _textContent.value == snap) {
                    _hasPendingTranslation.value = false
                }
            }
        }
        publishWindowState()
    }

    fun publishWindowState(onCloseCallback: (() -> Unit)? = null) {
        val item = _documentItem.value ?: return
        val effName = effectiveSettings.value.displayNameOverride ?: item.displayName
        OpenWindowsRegistry.registerOrUpdate(
            window = OpenDocumentWindow(
                windowId = windowId,
                documentKey = item.stableKey,
                uriString = item.uriString,
                canonicalPath = item.canonicalPath,
                displayName = effName,
                type = item.type,
                hasUnsavedChanges = _hasUnsavedChanges.value,
                currentPage = _currentPageIndex.value + 1,
                totalPages = displayedPdfPageCount().coerceAtLeast(1)
            ),
            onCloseRequested = onCloseCallback
        )
    }

    private fun formatFromFileName(name: String): Bitmap.CompressFormat {
        return when (name.substringAfterLast('.', "").lowercase()) {
            "png" -> Bitmap.CompressFormat.PNG
            "webp" -> webpCompressFormat()
            else -> Bitmap.CompressFormat.JPEG
        }
    }

    private fun extForCompressFormat(format: Bitmap.CompressFormat): String {
        return when (format) {
            Bitmap.CompressFormat.PNG -> "png"
            Bitmap.CompressFormat.JPEG -> "jpg"
            else -> "webp"
        }
    }

    override fun onCleared() {
        super.onCleared()
        pdfRenderEngine.close()
        _originalImageBitmap.value?.recycle()
        if (windowId.isNotEmpty()) {
            OpenWindowsRegistry.unregister(windowId)
        }
    }

    companion object {
        fun webpCompressFormat(): Bitmap.CompressFormat {
            return if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.R) {
                Bitmap.CompressFormat.WEBP_LOSSY
            } else {
                @Suppress("DEPRECATION")
                Bitmap.CompressFormat.WEBP
            }
        }
    }
}
