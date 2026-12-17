package com.adobebetter.app.ui.document

import android.app.ActivityManager
import android.content.Intent
import android.content.pm.ActivityInfo
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Translate
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.adobebetter.app.R
import com.adobebetter.app.data.model.DocumentType
import com.adobebetter.app.data.model.ExtractedPdfImage
import com.adobebetter.app.data.model.OrientationLock
import com.adobebetter.app.data.model.PdfTextEditItem
import com.adobebetter.app.data.model.SaveBehavior
import com.adobebetter.app.engine.translate.TranslationLanguage
import com.adobebetter.app.ui.main.FileSettingsSheet
import com.adobebetter.app.ui.theme.AdobeBetterTheme
import com.adobebetter.app.windows.OpenWindowsRegistry
import kotlinx.coroutines.launch
import java.util.UUID

class DocumentWindowActivity : AppCompatActivity() {

    private val viewModel: DocumentViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        initFromIntent(intent)
        setupComposeContent()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        initFromIntent(intent)
    }

    private fun initFromIntent(intent: Intent?) {
        val canonicalPath = intent?.getStringExtra(OpenWindowsRegistry.EXTRA_CANONICAL_PATH)
            ?: intent?.data?.takeIf { it.scheme == "file" }?.path
        val uriString = intent?.getStringExtra(OpenWindowsRegistry.EXTRA_URI_STRING)
            ?: intent?.data?.toString()
        val displayName = intent?.getStringExtra(OpenWindowsRegistry.EXTRA_DISPLAY_NAME)
        val typeHint = intent?.getStringExtra(OpenWindowsRegistry.EXTRA_DOC_TYPE)?.let {
            runCatching { DocumentType.valueOf(it) }.getOrNull()
        }
        val isSaf = intent?.getBooleanExtra(OpenWindowsRegistry.EXTRA_IS_SAF, false)
            ?: (intent?.data?.scheme == "content")
        val windowId = intent?.getStringExtra(OpenWindowsRegistry.EXTRA_WINDOW_ID)
            ?: canonicalPath
            ?: uriString
            ?: UUID.randomUUID().toString()

        viewModel.initialize(
            windowId = windowId,
            canonicalPath = canonicalPath,
            uriString = uriString,
            displayName = displayName,
            typeHint = typeHint,
            isSafHint = isSaf
        )
    }

    @OptIn(ExperimentalMaterial3Api::class)
    private fun setupComposeContent() {
        setContent {
            val globalSettings by viewModel.settingsRepository.globalSettingsFlow.collectAsStateWithLifecycle(
                com.adobebetter.app.data.prefs.GlobalSettings()
            )
            val documentItem by viewModel.documentItem.collectAsStateWithLifecycle()
            val effectiveSettings by viewModel.effectiveSettings.collectAsStateWithLifecycle()
            val isLoading by viewModel.isLoading.collectAsStateWithLifecycle()
            val errorMessage by viewModel.errorMessage.collectAsStateWithLifecycle()
            val statusMessage by viewModel.statusMessage.collectAsStateWithLifecycle()
            val hasUnsavedChanges by viewModel.hasUnsavedChanges.collectAsStateWithLifecycle()
            val canUndo by viewModel.canUndo.collectAsStateWithLifecycle()
            val canRedo by viewModel.canRedo.collectAsStateWithLifecycle()
            val openWindows by OpenWindowsRegistry.openWindows.collectAsStateWithLifecycle()

            // Translation states
            val detectedLanguage by viewModel.detectedLanguage.collectAsStateWithLifecycle()
            val isDetectingLanguage by viewModel.isDetectingLanguage.collectAsStateWithLifecycle()
            val translationProgress by viewModel.translationProgress.collectAsStateWithLifecycle()
            val hasPendingTranslation by viewModel.hasPendingTranslation.collectAsStateWithLifecycle()
            val lastTranslationSummary by viewModel.lastTranslationSummary.collectAsStateWithLifecycle()

            // PDF states
            val passwordRequired by viewModel.pdfPasswordRequired.collectAsStateWithLifecycle()
            val wrongPassword by viewModel.pdfWrongPassword.collectAsStateWithLifecycle()
            val currentPageIndex by viewModel.currentPageIndex.collectAsStateWithLifecycle()
            val zoomFactor by viewModel.zoomFactor.collectAsStateWithLifecycle()
            val pdfTool by viewModel.pdfTool.collectAsStateWithLifecycle()
            val pendingEdits by viewModel.pendingPdfEdits.collectAsStateWithLifecycle()
            val renderEpoch by viewModel.renderEpoch.collectAsStateWithLifecycle()
            val extractedTextBlocks by viewModel.extractedTextBlocks.collectAsStateWithLifecycle()
            val pageImages by viewModel.pageImages.collectAsStateWithLifecycle()
            val allPdfImages by viewModel.allPdfImages.collectAsStateWithLifecycle()
            val drawColorArgb by viewModel.drawColorArgb.collectAsStateWithLifecycle()
            val highlightColorArgb by viewModel.highlightColorArgb.collectAsStateWithLifecycle()
            val strokeWidthNorm by viewModel.strokeWidthNorm.collectAsStateWithLifecycle()
            val searchMatches by viewModel.searchMatches.collectAsStateWithLifecycle()

            // Image & Text states
            val originalImageBitmap by viewModel.originalImageBitmap.collectAsStateWithLifecycle()
            val imageEditState by viewModel.imageEditState.collectAsStateWithLifecycle()
            val textContent by viewModel.textContent.collectAsStateWithLifecycle()

            var showFileSettingsSheet by remember { mutableStateOf(false) }
            var showSaveExportMenu by remember { mutableStateOf(false) }
            var showUnsavedDialog by remember { mutableStateOf(false) }
            var showTranslateDialog by remember { mutableStateOf(false) }
            var showSaveTranslatedDialog by remember { mutableStateOf(false) }
            var savePromptFromClose by remember { mutableStateOf(false) }
            var editingTextItem by remember { mutableStateOf<Pair<PdfTextEditItem, Boolean>?>(null) }
            var showImagesSheet by remember { mutableStateOf(false) }
            var showPageManagerSheet by remember { mutableStateOf(false) }
            var replacingTargetImage by remember { mutableStateOf<ExtractedPdfImage?>(null) }
            var editingEmbeddedImage by remember { mutableStateOf<Pair<ExtractedPdfImage, Bitmap>?>(null) }
            var pendingSafExport by remember { mutableStateOf<PendingSafExport?>(null) }

            val snackbarHostState = remember { SnackbarHostState() }
            val scope = rememberCoroutineScope()

            val insertImageLauncher = rememberLauncherForActivityResult(
                ActivityResultContracts.GetContent()
            ) { uri: Uri? ->
                if (uri != null) {
                    viewModel.insertImageIntoPdfFromUri(uri, currentPageIndex)
                }
            }

            val replaceImageLauncher = rememberLauncherForActivityResult(
                ActivityResultContracts.GetContent()
            ) { uri: Uri? ->
                val target = replacingTargetImage
                replacingTargetImage = null
                if (uri != null && target != null) {
                    viewModel.replaceEmbeddedPdfImageFromUri(target, uri)
                }
            }

            val createExportDocumentLauncher = rememberLauncherForActivityResult(
                ActivityResultContracts.CreateDocument("*/*")
            ) { uri: Uri? ->
                val pending = pendingSafExport
                pendingSafExport = null
                if (uri != null && pending != null) {
                    viewModel.executeSafExport(uri, pending)
                }
            }

            // Apply per-file window settings (orientation lock, keepScreenOn, Recents task title)
            val displayTitle = effectiveSettings.displayNameOverride
                ?: documentItem?.displayName
                ?: getString(R.string.app_name)

            LaunchedEffect(displayTitle) {
                @Suppress("DEPRECATION")
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    setTaskDescription(ActivityManager.TaskDescription.Builder().setLabel(displayTitle).build())
                } else {
                    setTaskDescription(ActivityManager.TaskDescription(displayTitle))
                }
                viewModel.publishWindowState {
                    when {
                        hasPendingTranslation -> {
                            savePromptFromClose = true
                            showSaveTranslatedDialog = true
                        }
                        hasUnsavedChanges -> showUnsavedDialog = true
                        else -> finishAndRemoveTask()
                    }
                }
            }

            LaunchedEffect(effectiveSettings.orientationLock) {
                requestedOrientation = when (effectiveSettings.orientationLock) {
                    OrientationLock.PORTRAIT -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
                    OrientationLock.LANDSCAPE -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
                    OrientationLock.AUTO, OrientationLock.FOLLOW_DEFAULT -> ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
                }
            }

            LaunchedEffect(effectiveSettings.keepScreenOn) {
                if (effectiveSettings.keepScreenOn) {
                    window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                } else {
                    window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                }
            }

            val savedPrefix = stringResource(R.string.saved_successfully, "%s")
            val errorPrefix = stringResource(R.string.error_generic, "%s")

            LaunchedEffect(statusMessage, errorMessage) {
                statusMessage?.let { msg ->
                    snackbarHostState.showSnackbar(savedPrefix.replace("%s", msg))
                    viewModel.clearMessages()
                }
                errorMessage?.let { err ->
                    snackbarHostState.showSnackbar(errorPrefix.replace("%s", err))
                    viewModel.clearMessages()
                }
            }

            fun requestCloseWindow() {
                when {
                    hasPendingTranslation -> {
                        savePromptFromClose = true
                        showSaveTranslatedDialog = true
                    }
                    hasUnsavedChanges -> showUnsavedDialog = true
                    else -> {
                        viewModel.persistReadingProgress()
                        finish()
                    }
                }
            }

            BackHandler {
                requestCloseWindow()
            }

            AdobeBetterTheme(themeMode = globalSettings.themeMode) {
                Scaffold(
                    snackbarHost = { SnackbarHost(snackbarHostState) },
                    topBar = {
                        TopAppBar(
                            navigationIcon = {
                                IconButton(onClick = { requestCloseWindow() }) {
                                    Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.close))
                                }
                            },
                            title = {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(
                                        text = displayTitle,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f, fill = false)
                                    )
                                    if (hasUnsavedChanges) {
                                        Spacer(Modifier.width(6.dp))
                                        Text(
                                            text = "•",
                                            color = MaterialTheme.colorScheme.primary,
                                            fontWeight = FontWeight.Bold
                                        )
                                    }
                                }
                            },
                            actions = {
                                val docType = documentItem?.type
                                if (docType == DocumentType.PDF ||
                                    docType == DocumentType.TEXT ||
                                    docType == DocumentType.UNKNOWN
                                ) {
                                    IconButton(onClick = {
                                        viewModel.detectDocumentLanguage()
                                        showTranslateDialog = true
                                    }) {
                                        Icon(Icons.Default.Translate, stringResource(R.string.translate_action))
                                    }
                                }
                                IconButton(onClick = { showFileSettingsSheet = true }) {
                                    Icon(Icons.Default.Settings, stringResource(R.string.action_file_settings))
                                }
                                Box {
                                    IconButton(onClick = {
                                        if (hasPendingTranslation) {
                                            savePromptFromClose = false
                                            showSaveTranslatedDialog = true
                                        } else if (hasUnsavedChanges &&
                                            viewModel.resolvePreferredSaveAction() == SaveBehavior.OVERWRITE
                                        ) {
                                            viewModel.saveOverwrite()
                                        } else {
                                            showSaveExportMenu = true
                                        }
                                    }) {
                                        Icon(Icons.Default.Save, stringResource(R.string.export_menu))
                                    }
                                    DropdownMenu(
                                        expanded = showSaveExportMenu,
                                        onDismissRequest = { showSaveExportMenu = false }
                                    ) {
                                        DropdownMenuItem(
                                            text = { Text(stringResource(R.string.overwrite_original)) },
                                            onClick = {
                                                showSaveExportMenu = false
                                                viewModel.saveOverwrite()
                                            }
                                        )
                                        DropdownMenuItem(
                                            text = { Text(stringResource(R.string.save_copy)) },
                                            onClick = {
                                                showSaveExportMenu = false
                                                viewModel.saveCopyToDefaultFolder()
                                            }
                                        )
                                        val item = documentItem
                                        if (item != null) {
                                            HorizontalDivider()
                                            when (item.type) {
                                                DocumentType.PDF -> {
                                                    DropdownMenuItem(
                                                        text = { Text(stringResource(R.string.save_all_images, allPdfImages.size)) },
                                                        enabled = allPdfImages.isNotEmpty(),
                                                        onClick = {
                                                            showSaveExportMenu = false
                                                            viewModel.saveAllEmbeddedPdfImagesSeparately()
                                                        }
                                                    )
                                                    DropdownMenuItem(
                                                        text = { Text(stringResource(R.string.extract_text_as_txt)) },
                                                        onClick = {
                                                            showSaveExportMenu = false
                                                            viewModel.extractPdfTextToDefaultFile()
                                                        }
                                                    )
                                                    DropdownMenuItem(
                                                        text = { Text(stringResource(R.string.export_page_as_png)) },
                                                        onClick = {
                                                            showSaveExportMenu = false
                                                            viewModel.exportCurrentPdfPageAsPng(currentPageIndex)
                                                        }
                                                    )
                                                    DropdownMenuItem(
                                                        text = { Text(stringResource(R.string.save_copy) + " (SAF…)") },
                                                        onClick = {
                                                            showSaveExportMenu = false
                                                            pendingSafExport = PendingSafExport.SavePdfCopy
                                                            createExportDocumentLauncher.launch("${item.name.substringBeforeLast('.')}_edited.pdf")
                                                        }
                                                    )
                                                }
                                                DocumentType.IMAGE -> {
                                                    DropdownMenuItem(
                                                        text = { Text(stringResource(R.string.save_as_png)) },
                                                        onClick = {
                                                            showSaveExportMenu = false
                                                            viewModel.saveCopyToDefaultFolder(Bitmap.CompressFormat.PNG)
                                                        }
                                                    )
                                                    DropdownMenuItem(
                                                        text = { Text(stringResource(R.string.save_as_jpeg)) },
                                                        onClick = {
                                                            showSaveExportMenu = false
                                                            viewModel.saveCopyToDefaultFolder(Bitmap.CompressFormat.JPEG)
                                                        }
                                                    )
                                                    DropdownMenuItem(
                                                        text = { Text(stringResource(R.string.save_as_webp)) },
                                                        onClick = {
                                                            showSaveExportMenu = false
                                                            viewModel.saveCopyToDefaultFolder(DocumentViewModel.webpCompressFormat())
                                                        }
                                                    )
                                                    DropdownMenuItem(
                                                        text = { Text(stringResource(R.string.export_as_pdf)) },
                                                        onClick = {
                                                            showSaveExportMenu = false
                                                            viewModel.exportImageOrTextAsPdf()
                                                        }
                                                    )
                                                }
                                                DocumentType.TEXT, DocumentType.UNKNOWN -> {
                                                    DropdownMenuItem(
                                                        text = { Text(stringResource(R.string.export_as_pdf)) },
                                                        onClick = {
                                                            showSaveExportMenu = false
                                                            viewModel.exportImageOrTextAsPdf()
                                                        }
                                                    )
                                                    DropdownMenuItem(
                                                        text = { Text(stringResource(R.string.save_copy) + " (SAF…)") },
                                                        onClick = {
                                                            showSaveExportMenu = false
                                                            pendingSafExport = PendingSafExport.SaveTextCopy
                                                            createExportDocumentLauncher.launch("${item.name.substringBeforeLast('.')}_copy.txt")
                                                        }
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        )
                    }
                ) { padding ->
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(padding)
                    ) {
                        OpenWindowsBar(
                            windows = openWindows,
                            currentWindowId = documentItem?.stableKey
                        )

                        val summary = lastTranslationSummary
                        if (hasPendingTranslation && summary != null) {
                            Surface(
                                color = MaterialTheme.colorScheme.primaryContainer,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Translate,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.onPrimaryContainer,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Spacer(Modifier.width(8.dp))
                                    Text(
                                        text = stringResource(
                                            R.string.translate_banner_done,
                                            translationLanguageLabel(summary.targetLanguage)
                                        ),
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                                        modifier = Modifier.weight(1f)
                                    )
                                    TextButton(onClick = {
                                        savePromptFromClose = false
                                        showSaveTranslatedDialog = true
                                    }) {
                                        Text(stringResource(R.string.action_save))
                                    }
                                    TextButton(onClick = viewModel::revertTranslation) {
                                        Text(stringResource(R.string.undo))
                                    }
                                }
                            }
                        }

                        val item = documentItem
                        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                            if (item != null) {
                                when (item.type) {
                                    DocumentType.PDF -> {
                                        PdfEditorWorkspace(
                                            effectiveSettings = effectiveSettings,
                                            pdfRenderEngine = viewModel.pdfRenderEngine,
                                            renderEpoch = renderEpoch,
                                            pageDescriptors = pendingEdits.pageDescriptors.orEmpty(),
                                            currentPageIndex = currentPageIndex,
                                            zoomFactor = zoomFactor,
                                            activeTool = pdfTool,
                                            pendingEdits = pendingEdits,
                                            extractedTextBlocks = extractedTextBlocks,
                                            pageImages = pageImages,
                                            allPdfImages = allPdfImages,
                                            drawColorArgb = drawColorArgb,
                                            highlightColorArgb = highlightColorArgb,
                                            strokeWidthNorm = strokeWidthNorm,
                                            canUndo = canUndo,
                                            canRedo = canRedo,
                                            searchMatches = searchMatches,
                                            onPageChanged = viewModel::setCurrentPage,
                                            onZoomChange = viewModel::setZoomFactor,
                                            onToolChange = viewModel::setPdfTool,
                                            onDrawColorChange = viewModel::setDrawColor,
                                            onHighlightColorChange = viewModel::setHighlightColor,
                                            onStrokeWidthChange = viewModel::setStrokeWidthNorm,
                                            onUndo = viewModel::undo,
                                            onRedo = viewModel::redo,
                                            onEditTextRequest = { edit, isNew -> editingTextItem = edit to isNew },
                                            onMoveTextEdit = viewModel::movePdfTextEdit,
                                            onAddStroke = viewModel::addPdfStroke,
                                            onClearPageStrokes = viewModel::clearPdfStrokesOnPage,
                                            onMoveImageEdit = viewModel::movePdfImageEdit,
                                            onResizeImageEdit = viewModel::resizePdfImageEdit,
                                            onResizeImageCorner = viewModel::resizePdfImageCorner,
                                            onRotateImageEdit = viewModel::rotatePdfImageEdit,
                                            onRemoveImageEdit = viewModel::removePdfImageEdit,
                                            onOpenImagesSheet = {
                                                viewModel.loadPageMetadata(currentPageIndex)
                                                viewModel.refreshAllPdfImages()
                                                showImagesSheet = true
                                            },
                                            onOpenPageManager = { showPageManagerSheet = true },
                                            onOpenTranslateDialog = {
                                                viewModel.detectDocumentLanguage()
                                                showTranslateDialog = true
                                            },
                                            onSearchQuery = viewModel::searchPdf
                                        )
                                    }
                                    DocumentType.IMAGE -> {
                                        ImageEditorWorkspace(
                                            sourceBitmap = originalImageBitmap,
                                            editState = imageEditState,
                                            imageEditEngine = viewModel.imageEditEngine,
                                            drawColorArgb = drawColorArgb,
                                            canUndo = canUndo,
                                            canRedo = canRedo,
                                            onDrawColorChange = viewModel::setDrawColor,
                                            onUpdateEdit = viewModel::updateImageEdit,
                                            onAddTextOverlay = viewModel::addImageTextOverlay,
                                            onMoveTextOverlay = viewModel::moveImageTextOverlay,
                                            onAddStroke = viewModel::addImageStroke,
                                            onUndo = viewModel::undo,
                                            onRedo = viewModel::redo
                                        )
                                    }
                                    DocumentType.TEXT, DocumentType.UNKNOWN -> {
                                        TextEditorWorkspace(
                                            textContent = textContent,
                                            canUndo = canUndo,
                                            canRedo = canRedo,
                                            onTextChange = viewModel::updateTextContent,
                                            onReplaceAll = viewModel::replaceAllInText,
                                            onOpenTranslateDialog = {
                                                viewModel.detectDocumentLanguage()
                                                showTranslateDialog = true
                                            },
                                            onUndo = viewModel::undo,
                                            onRedo = viewModel::redo
                                        )
                                    }
                                }
                            }

                            if (isLoading) {
                                Box(
                                    modifier = Modifier.fillMaxSize(),
                                    contentAlignment = Alignment.Center
                                ) {
                                    CircularProgressIndicator(modifier = Modifier.size(44.dp))
                                }
                            }
                        }
                    }
                }

                // Dialogs & Sheets
                if (passwordRequired) {
                    PdfPasswordDialog(
                        wrongPassword = wrongPassword,
                        onUnlock = viewModel::submitPdfPassword,
                        onCancel = { finish() }
                    )
                }

                editingTextItem?.let { (editItem, isNew) ->
                    PdfTextEditDialog(
                        initialEdit = editItem,
                        isNewBox = isNew,
                        onDismiss = { editingTextItem = null },
                        onApply = { updated ->
                            viewModel.addOrUpdatePdfTextEdit(updated)
                            editingTextItem = null
                        },
                        onRemove = if (pendingEdits.textEdits.any { it.id == editItem.id }) {
                            {
                                viewModel.removePdfTextEdit(editItem.id)
                                editingTextItem = null
                            }
                        } else null
                    )
                }

                if (showImagesSheet) {
                    PdfImagesSheet(
                        currentPageIndex = currentPageIndex,
                        pageImages = pageImages,
                        allImages = allPdfImages,
                        onInsertNewImage = {
                            showImagesSheet = false
                            insertImageLauncher.launch("image/*")
                        },
                        onSaveImageSeparately = { img, fmt ->
                            viewModel.saveEmbeddedPdfImageSeparately(img, fmt)
                        },
                        onSaveAllImagesSeparately = {
                            viewModel.saveAllEmbeddedPdfImagesSeparately()
                        },
                        onEditEmbeddedImage = { img ->
                            scope.launch {
                                val fullBmp = viewModel.loadFullEmbeddedImage(img) ?: img.previewBitmap
                                editingEmbeddedImage = img to fullBmp
                            }
                        },
                        onReplaceImage = { img ->
                            replacingTargetImage = img
                            replaceImageLauncher.launch("image/*")
                        },
                        onRemoveImage = { img ->
                            viewModel.removeEmbeddedPdfImage(img)
                        },
                        onDismiss = { showImagesSheet = false }
                    )
                }

                editingEmbeddedImage?.let { (targetImg, fullBmp) ->
                    EmbeddedPdfImageEditorDialog(
                        sourceBitmap = fullBmp,
                        imageEditEngine = viewModel.imageEditEngine,
                        onSaveSeparately = { editedBmp, fmt ->
                            viewModel.saveEmbeddedPdfImageSeparately(targetImg, fmt, customBitmap = editedBmp)
                            editingEmbeddedImage = null
                        },
                        onApplyIntoPdf = { editedBmp ->
                            viewModel.replaceEmbeddedPdfImageWithBitmap(targetImg, editedBmp)
                            editingEmbeddedImage = null
                        },
                        onDismiss = { editingEmbeddedImage = null }
                    )
                }

                if (showPageManagerSheet) {
                    PdfPageManagerSheet(
                        pages = pendingEdits.pageDescriptors.orEmpty(),
                        currentPageIndex = currentPageIndex,
                        onSelectPage = { idx ->
                            viewModel.setCurrentPage(idx)
                            showPageManagerSheet = false
                        },
                        onRotatePage = viewModel::rotatePdfPage,
                        onMovePage = viewModel::movePdfPage,
                        onInsertBlankAfter = viewModel::insertBlankPdfPageAfter,
                        onDeletePage = viewModel::deletePdfPage,
                        onExtractSelectedPages = { indices ->
                            showPageManagerSheet = false
                            viewModel.exportSelectedPagesAsPdf(indices)
                        },
                        onExportPagePng = { idx ->
                            showPageManagerSheet = false
                            viewModel.exportCurrentPdfPageAsPng(idx)
                        },
                        onDismiss = { showPageManagerSheet = false }
                    )
                }

                if (showFileSettingsSheet && documentItem != null) {
                    FileSettingsSheet(
                        canonicalPath = documentItem!!.stableKey,
                        fileName = documentItem!!.name,
                        settingsRepository = viewModel.settingsRepository,
                        onDismiss = { showFileSettingsSheet = false }
                    )
                }

                if (showTranslateDialog && documentItem != null) {
                    val docType = documentItem!!.type
                    DocumentTranslateDialog(
                        isPdf = docType == DocumentType.PDF,
                        currentPageOneBased = currentPageIndex + 1,
                        pageCount = viewModel.displayedPdfPageCount().coerceAtLeast(1),
                        detectedLanguage = detectedLanguage,
                        isDetectingLanguage = isDetectingLanguage,
                        progress = translationProgress,
                        hasPendingTranslation = hasPendingTranslation,
                        onTranslate = { srcOverride, targetLang, scope ->
                            viewModel.translateDocument(srcOverride, targetLang, scope) {
                                showTranslateDialog = false
                            }
                        },
                        onCancelTranslation = viewModel::cancelTranslation,
                        onRevertTranslation = viewModel::revertTranslation,
                        onDismiss = { showTranslateDialog = false }
                    )
                }

                if (showSaveTranslatedDialog) {
                    val targetLang = lastTranslationSummary?.targetLanguage ?: TranslationLanguage.ENGLISH
                    SaveTranslatedDocumentDialog(
                        targetLanguage = targetLang,
                        isClosing = savePromptFromClose,
                        onSaveCopy = {
                            showSaveTranslatedDialog = false
                            viewModel.saveCopyToDefaultFolder(fileSuffixOverride = targetLang.code) { ok ->
                                if (ok && savePromptFromClose) {
                                    finish()
                                }
                            }
                        },
                        onSaveOriginal = {
                            showSaveTranslatedDialog = false
                            viewModel.saveOverwrite { ok ->
                                if (ok && savePromptFromClose) {
                                    finish()
                                }
                            }
                        },
                        onDiscardAndClose = if (savePromptFromClose) {
                            {
                                showSaveTranslatedDialog = false
                                finish()
                            }
                        } else null,
                        onMoreExportOptions = if (!savePromptFromClose) {
                            {
                                showSaveTranslatedDialog = false
                                showSaveExportMenu = true
                            }
                        } else null,
                        onDismiss = { showSaveTranslatedDialog = false }
                    )
                }

                if (showUnsavedDialog) {
                    AlertDialog(
                        onDismissRequest = { showUnsavedDialog = false },
                        title = { Text(stringResource(R.string.unsaved_changes_title)) },
                        text = { Text(stringResource(R.string.unsaved_changes_message, displayTitle)) },
                        confirmButton = {
                            Button(onClick = {
                                showUnsavedDialog = false
                                viewModel.saveOverwrite { success ->
                                    if (success) finish()
                                }
                            }) {
                                Text(stringResource(R.string.save_and_close))
                            }
                        },
                        dismissButton = {
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                TextButton(onClick = {
                                    showUnsavedDialog = false
                                    finish()
                                }) {
                                    Text(stringResource(R.string.discard_changes), color = MaterialTheme.colorScheme.error)
                                }
                                TextButton(onClick = { showUnsavedDialog = false }) {
                                    Text(stringResource(R.string.cancel))
                                }
                            }
                        }
                    )
                }
            }
        }
    }

    override fun onPause() {
        super.onPause()
        viewModel.persistReadingProgress()
    }
}
