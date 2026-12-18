package com.adobebetter.app.engine.pdf

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.media.MediaScannerConnection
import android.net.Uri
import com.adobebetter.app.data.model.DocumentFileItem
import com.adobebetter.app.data.model.NormalizedPoint
import com.adobebetter.app.data.model.PdfFontFamily
import com.adobebetter.app.data.model.PdfImageEditItem
import com.adobebetter.app.data.model.PdfPageDescriptor
import com.adobebetter.app.data.model.PdfStrokePath
import com.adobebetter.app.data.model.PdfTextEditItem
import com.adobebetter.app.data.model.PendingPdfEdits
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.io.MemoryUsageSetting
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.PDResources
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.font.PDType0Font
import com.tom_roush.pdfbox.pdmodel.graphics.form.PDFormXObject
import com.tom_roush.pdfbox.pdmodel.graphics.image.JPEGFactory
import com.tom_roush.pdfbox.pdmodel.graphics.image.LosslessFactory
import com.tom_roush.pdfbox.pdmodel.graphics.image.PDImageXObject
import com.tom_roush.pdfbox.pdmodel.graphics.state.PDExtendedGraphicsState
import com.tom_roush.pdfbox.util.Matrix
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.OutputStream
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

class PdfEditEngine(private val context: Context) {

    private class FontFaceSet(
        val regular: PDType0Font,
        val bold: PDType0Font,
        val italic: PDType0Font,
        val boldItalic: PDType0Font
    ) {
        fun pick(isBold: Boolean, isItalic: Boolean): PDType0Font = when {
            isBold && isItalic -> boldItalic
            isBold -> bold
            isItalic -> italic
            else -> regular
        }
    }

    private inner class FontBundle(
        private val doc: PDDocument,
        private val sans: FontFaceSet
    ) {
        val regular: PDType0Font get() = sans.regular
        private var serifSet: FontFaceSet? = null
        private var monoSet: FontFaceSet? = null

        fun pick(family: PdfFontFamily, isBold: Boolean, isItalic: Boolean): PDType0Font {
            val set = when (family) {
                PdfFontFamily.SANS -> sans
                PdfFontFamily.SERIF -> serifSet ?: loadFaceSet(doc, "LiberationSerif").also { serifSet = it }
                PdfFontFamily.MONO -> monoSet ?: loadFaceSet(doc, "LiberationMono").also { monoSet = it }
            }
            return set.pick(isBold, isItalic)
        }
    }

    suspend fun saveEditsOverwrite(
        item: DocumentFileItem,
        edits: PendingPdfEdits,
        password: String = ""
    ): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val tempOut = File(context.cacheDir, "pdf_save_${System.currentTimeMillis()}.pdf")
            try {
                openDocument(item, password)?.use { doc ->
                    applyEditsToDocument(doc, edits)
                    doc.save(tempOut)
                } ?: error("Could not open source PDF")

                require(tempOut.exists() && tempOut.length() > 0L) { "Generated PDF was empty" }

                if (!item.isSafUri && item.canonicalPath.startsWith("/")) {
                    val destFile = File(item.canonicalPath)
                    tempOut.copyTo(destFile, overwrite = true)
                    MediaScannerConnection.scanFile(context, arrayOf(destFile.absolutePath), arrayOf("application/pdf"), null)
                    destFile.absolutePath
                } else {
                    val uri = Uri.parse(item.uriString)
                    val out = context.contentResolver.openOutputStream(uri, "wt")
                        ?: context.contentResolver.openOutputStream(uri, "w")
                        ?: error("Cannot open output stream for writing")
                    out.use { stream ->
                        tempOut.inputStream().use { input -> input.copyTo(stream) }
                    }
                    item.uriString
                }
            } finally {
                runCatching { tempOut.delete() }
            }
        }
    }

    suspend fun saveEditsToOutputStream(
        item: DocumentFileItem,
        edits: PendingPdfEdits,
        outputStream: OutputStream,
        password: String = ""
    ): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val tempOut = File(context.cacheDir, "pdf_copy_${System.currentTimeMillis()}.pdf")
            try {
                openDocument(item, password)?.use { doc ->
                    applyEditsToDocument(doc, edits)
                    doc.save(tempOut)
                } ?: error("Could not open source PDF")

                outputStream.use { out ->
                    tempOut.inputStream().use { input -> input.copyTo(out) }
                }
                Unit
            } finally {
                runCatching { tempOut.delete() }
            }
        }
    }

    suspend fun exportPagesAsSeparatePdf(
        item: DocumentFileItem,
        selectedPageIndices: List<Int>,
        outputStream: OutputStream,
        password: String = ""
    ): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            require(selectedPageIndices.isNotEmpty()) { "Select at least one page" }
            val tempOut = File(context.cacheDir, "pdf_extract_${System.currentTimeMillis()}.pdf")
            try {
                openDocument(item, password)?.use { srcDoc ->
                    PDDocument().use { outDoc ->
                        for (idx in selectedPageIndices) {
                            if (idx in 0 until srcDoc.numberOfPages) {
                                outDoc.importPage(srcDoc.getPage(idx))
                            }
                        }
                        require(outDoc.numberOfPages > 0) { "No valid pages selected" }
                        outDoc.save(tempOut)
                    }
                } ?: error("Could not open source PDF")

                outputStream.use { out ->
                    tempOut.inputStream().use { input -> input.copyTo(out) }
                }
                Unit
            } finally {
                runCatching { tempOut.delete() }
            }
        }
    }

    suspend fun exportTextToPdf(
        text: String,
        outputStream: OutputStream
    ): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val tempOut = File(context.cacheDir, "text_export_${System.currentTimeMillis()}.pdf")
            try {
                PDDocument().use { doc ->
                    val fonts = loadFontBundle(doc)
                    val font = fonts.regular
                    val fontSize = 11.5f
                    val leading = 16f
                    val margin = 48f
                    val pageRect = PDRectangle.A4
                    val usableWidth = pageRect.width - 2 * margin
                    val wrappedLines = wrapTextToWidth(text, font, fontSize, usableWidth)

                    var page = PDPage(pageRect)
                    doc.addPage(page)
                    var cs = PDPageContentStream(doc, page)
                    var y = pageRect.height - margin

                    for (line in wrappedLines) {
                        if (y < margin + leading) {
                            cs.close()
                            page = PDPage(pageRect)
                            doc.addPage(page)
                            cs = PDPageContentStream(doc, page)
                            y = pageRect.height - margin
                        }
                        cs.beginText()
                        cs.setFont(font, fontSize)
                        cs.setNonStrokingColor(24, 24, 24)
                        cs.newLineAtOffset(margin, y)
                        if (line.isNotEmpty()) {
                            cs.showText(sanitizeForFont(line, font))
                        }
                        cs.endText()
                        y -= leading
                    }
                    cs.close()
                    doc.save(tempOut)
                }
                outputStream.use { out ->
                    tempOut.inputStream().use { input -> input.copyTo(out) }
                }
                Unit
            } finally {
                runCatching { tempOut.delete() }
            }
        }
    }

    suspend fun exportBitmapToPdf(
        bitmap: Bitmap,
        outputStream: OutputStream
    ): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val tempOut = File(context.cacheDir, "img_export_${System.currentTimeMillis()}.pdf")
            try {
                PDDocument().use { doc ->
                    val pageWidth = PDRectangle.A4.width
                    val aspect = bitmap.height.toFloat() / bitmap.width.coerceAtLeast(1).toFloat()
                    val pageHeight = (pageWidth * aspect).coerceIn(200f, 2400f)
                    val page = PDPage(PDRectangle(pageWidth, pageHeight))
                    doc.addPage(page)
                    val xObj = if (bitmap.hasAlpha()) {
                        LosslessFactory.createFromImage(doc, bitmap)
                    } else {
                        JPEGFactory.createFromImage(doc, bitmap, 0.92f)
                    }
                    PDPageContentStream(doc, page).use { cs ->
                        cs.drawImage(xObj, 0f, 0f, pageWidth, pageHeight)
                    }
                    doc.save(tempOut)
                }
                outputStream.use { out ->
                    tempOut.inputStream().use { input -> input.copyTo(out) }
                }
                Unit
            } finally {
                runCatching { tempOut.delete() }
            }
        }
    }

    private fun applyEditsToDocument(doc: PDDocument, edits: PendingPdfEdits) {
        val fonts = loadFontBundle(doc)
        val originalPages = (0 until doc.numberOfPages).map { doc.getPage(it) }

        // Group edits by displayed page index BEFORE structural page reordering/deletion
        val textByPage = edits.textEdits.groupBy { it.pageIndex }
        val imageByPage = edits.imageEdits.groupBy { it.pageIndex }
        val strokesByPage = edits.strokes.groupBy { it.pageIndex }

        val descriptors = edits.pageDescriptors ?: originalPages.indices.map {
            PdfPageDescriptor(originalPageIndex = it, extraRotationDegrees = 0)
        }

        // Apply content edits onto referenced pages first
        for ((displayIdx, desc) in descriptors.withIndex()) {
            val srcIdx = desc.originalPageIndex ?: continue
            val page = originalPages.getOrNull(srcIdx) ?: continue
            val pageImages = imageByPage[displayIdx].orEmpty()
            val pageTexts = textByPage[displayIdx].orEmpty()
            val pageStrokes = strokesByPage[displayIdx].orEmpty()

            if (pageImages.isNotEmpty() || pageTexts.isNotEmpty() || pageStrokes.isNotEmpty()) {
                applyPageOverlays(doc, page, fonts, pageImages, pageTexts, pageStrokes)
            }
        }

        // Apply page structure changes (reordering, deletion, insertion, rotation)
        val targetPages = descriptors.map { desc ->
            val page = if (desc.originalPageIndex != null) {
                originalPages[desc.originalPageIndex]
            } else {
                PDPage(PDRectangle.A4)
            }
            if (desc.extraRotationDegrees % 360 != 0) {
                page.rotation = ((page.rotation + desc.extraRotationDegrees) % 360 + 360) % 360
            }
            page
        }

        val needsRebuild = descriptors.size != originalPages.size ||
            descriptors.withIndex().any { (i, d) -> d.originalPageIndex != i }

        if (needsRebuild && targetPages.isNotEmpty()) {
            val tree = doc.pages
            while (tree.count > 0) {
                tree.remove(0)
            }
            for (page in targetPages) {
                tree.add(page)
            }
        }
    }

    private fun applyPageOverlays(
        doc: PDDocument,
        page: PDPage,
        fonts: FontBundle,
        imageEdits: List<PdfImageEditItem>,
        textEdits: List<PdfTextEditItem>,
        strokes: List<PdfStrokePath>
    ) {
        val cropBox = page.cropBox ?: page.mediaBox
        val pdfCrop = PdfCropBox(cropBox.lowerLeftX, cropBox.lowerLeftY, cropBox.width, cropBox.height)
        val pageRot = PdfCoordinateMapper.normalizeRotation(page.rotation)
        val userUnit = runCatching {
            page.cosObject.getFloat(COSName.getPDFName("UserUnit"))
        }.getOrNull()?.takeIf { it.isFinite() && it > 0.01f } ?: 1f
        val (dispW, dispH) = PdfCoordinateMapper.displayedPageSize(pdfCrop, pageRot)
        val pageScale = (min(dispW, dispH) / 595f).coerceIn(0.15f, 30f)
        val maxFontPt = max(48f, dispW * 0.14f)
        val minFontPt = (4.5f * pageScale).coerceAtLeast(3.5f)
        val stepPt = (0.35f * pageScale).coerceAtLeast(0.35f)

        // 1. Replace or remove embedded XObjects in-place when targeted
        for (imgEdit in imageEdits) {
            val targetName = imgEdit.replacesXObjectName ?: continue
            val replacement = if (imgEdit.removeOriginalOnly) {
                val blank = Bitmap.createBitmap(2, 2, Bitmap.Config.ARGB_8888).apply {
                    eraseColor(Color.TRANSPARENT)
                }
                LosslessFactory.createFromImage(doc, blank).also { blank.recycle() }
            } else {
                createImageXObject(doc, imgEdit.bitmap)
            }
            replaceXObjectRecursive(page.resources, targetName, replacement)
        }

        val standaloneImages = imageEdits.filter { it.replacesXObjectName == null && !it.removeOriginalOnly }
        if (standaloneImages.isEmpty() && textEdits.isEmpty() && strokes.isEmpty()) return

        PDPageContentStream(doc, page, PDPageContentStream.AppendMode.APPEND, true, true).use { cs ->
            // 2. Draw newly inserted images
            for (imgEdit in standaloneImages) {
                val xObj = createImageXObject(doc, imgEdit.bitmap)
                val userRect = PdfCoordinateMapper.normalizedRectToPdfRect(imgEdit.rect, pdfCrop, pageRot)
                val cx = userRect.x + userRect.width / 2f
                val cy = userRect.y + userRect.height / 2f

                // Total angle in PDF user space (upright on screen requires +pageRot CCW, minus user clockwise tilt)
                val totalAngleRad = ((pageRot - imgEdit.rotationDegrees) * PI / 180.0)

                val drawWidth = if (pageRot == 90 || pageRot == 270) userRect.height else userRect.width
                val drawHeight = if (pageRot == 90 || pageRot == 270) userRect.width else userRect.height

                cs.saveGraphicsState()
                if (imgEdit.opacity < 0.99f) {
                    val gs = PDExtendedGraphicsState().apply {
                        nonStrokingAlphaConstant = imgEdit.opacity.coerceIn(0.05f, 1f)
                    }
                    cs.setGraphicsStateParameters(gs)
                }

                // Translate to center, rotate, draw image centered
                val cosA = cos(totalAngleRad).toFloat()
                val sinA = sin(totalAngleRad).toFloat()
                val matrix = Matrix(cosA, sinA, -sinA, cosA, cx, cy)
                cs.transform(matrix)
                cs.drawImage(xObj, -drawWidth / 2f, -drawHeight / 2f, drawWidth, drawHeight)
                cs.restoreGraphicsState()
            }

            // 3. Draw text edits (two-pass fit so consecutive sibling sentences harmonize font size)
            data class PreparedPdfTextDraw(
                val edit: PdfTextEditItem,
                val coverUser: PdfUserRect,
                val font: PDType0Font,
                val boxW: Float,
                val boxH: Float,
                var fittedFontSize: Float,
                var lines: List<String>,
                val leadingFactor: Float
            )

            val preparedDraws = ArrayList<PreparedPdfTextDraw>(textEdits.size)
            val metricsForHarmonization = ArrayList<FittedBlockMetric>(textEdits.size)

            for (textEdit in textEdits) {
                val coverNorm = textEdit.originalRect ?: textEdit.rect
                val coverUser = PdfCoordinateMapper.normalizedRectToPdfRect(coverNorm, pdfCrop, pageRot)
                val font = fonts.pick(textEdit.fontFamily, textEdit.isBold, textEdit.isItalic)
                val targetUser = PdfCoordinateMapper.normalizedRectToPdfRect(textEdit.rect, pdfCrop, pageRot)
                val boxW = (if (pageRot == 90 || pageRot == 270) targetUser.height else targetUser.width).coerceAtLeast(14f * pageScale)
                val boxH = (if (pageRot == 90 || pageRot == 270) targetUser.width else targetUser.height).coerceAtLeast(10f * pageScale)
                val initialFontPt = (textEdit.fontSizePt / userUnit).coerceIn(minFontPt, maxFontPt)

                val (fittedFontSize, lines, leadingFactor) = if (textEdit.text.isBlank()) {
                    Triple(initialFontPt, emptyList(), 1.15f)
                } else if (textEdit.autoFitToBounds) {
                    fitTextToBox(
                        text = textEdit.text,
                        font = font,
                        initialFontSizePt = initialFontPt,
                        maxWidthPt = max(10f * pageScale, boxW - 1f * pageScale),
                        maxHeightPt = boxH,
                        minFontPt = minFontPt,
                        maxFontPt = maxFontPt,
                        stepPt = stepPt,
                        minFloorPt = (3.5f * pageScale).coerceAtLeast(3.5f)
                    )
                } else {
                    val maxManualPt = max(72f, dispW * 0.18f)
                    val fs = (textEdit.fontSizePt / userUnit).coerceIn(max(6f, minFontPt), maxManualPt)
                    val wrapped = wrapTextToWidth(textEdit.text, font, fs, max(24f * pageScale, boxW))
                    Triple(fs, wrapped, 1.22f)
                }

                if (textEdit.autoFitToBounds && textEdit.text.isNotBlank()) {
                    val sig = "${textEdit.fontFamily}|${if (textEdit.isBold) 1 else 0}|${if (textEdit.isItalic) 1 else 0}|${(textEdit.fontSizePt * 2f).roundToInt()}"
                    metricsForHarmonization.add(
                        FittedBlockMetric(
                            id = textEdit.id,
                            groupSignature = sig,
                            originalSize = initialFontPt,
                            fittedSize = fittedFontSize,
                            rect = textEdit.rect
                        )
                    )
                }

                preparedDraws.add(
                    PreparedPdfTextDraw(
                        edit = textEdit,
                        coverUser = coverUser,
                        font = font,
                        boxW = boxW,
                        boxH = boxH,
                        fittedFontSize = fittedFontSize,
                        lines = lines,
                        leadingFactor = leadingFactor
                    )
                )
            }

            val harmonizedPtMap = PdfLayoutGeometry.harmonizeFittedSizes(metricsForHarmonization)
            for (draw in preparedDraws) {
                val textEdit = draw.edit
                if (textEdit.autoFitToBounds && textEdit.text.isNotBlank()) {
                    val harmonizedPt = harmonizedPtMap[textEdit.id]
                    if (harmonizedPt != null && harmonizedPt < draw.fittedFontSize - 0.05f * pageScale) {
                        draw.fittedFontSize = harmonizedPt
                        draw.lines = wrapTextToWidth(
                            textEdit.text,
                            draw.font,
                            harmonizedPt,
                            max(10f * pageScale, draw.boxW - 1f * pageScale)
                        )
                    }
                }

                val coverUser = draw.coverUser
                val bgArgb = textEdit.bgColorArgb
                if (bgArgb != null) {
                    cs.saveGraphicsState()
                    val pad = if (textEdit.autoFitToBounds) 0.4f else 1.5f
                    setNonStrokingArgb(cs, bgArgb)
                    val alpha = Color.alpha(bgArgb) / 255f
                    if (alpha < 0.99f) {
                        cs.setGraphicsStateParameters(PDExtendedGraphicsState().apply {
                            nonStrokingAlphaConstant = alpha
                        })
                    }
                    cs.addRect(
                        coverUser.x - pad,
                        coverUser.y - pad,
                        coverUser.width + pad * 2f,
                        coverUser.height + pad * 2f
                    )
                    cs.fill()
                    cs.restoreGraphicsState()
                }

                if (textEdit.text.isNotBlank()) {
                    val font = draw.font
                    val boxW = draw.boxW
                    val boxH = draw.boxH
                    val fittedFontSize = draw.fittedFontSize
                    val lines = draw.lines
                    val leading = fittedFontSize * draw.leadingFactor

                    // Anchor at displayed top-left of the text edit box
                    val topLeftPdf = PdfCoordinateMapper.normalizedPointToPdf(
                        NormalizedPoint(textEdit.rect.left, textEdit.rect.top),
                        pdfCrop,
                        pageRot
                    )

                    cs.saveGraphicsState()
                    val rad = pageRot * PI / 180.0
                    val cosR = cos(rad).toFloat()
                    val sinR = sin(rad).toFloat()
                    // Transform origin to top-left corner and orient axes to displayed upright
                    cs.transform(Matrix(cosR, sinR, -sinR, cosR, topLeftPdf.x, topLeftPdf.y))

                    if (textEdit.autoFitToBounds) {
                        cs.addRect(-0.5f, -boxH - 1.5f, boxW + 1.5f, boxH + 2.0f)
                        cs.clip()
                    }

                    setNonStrokingArgb(cs, textEdit.colorArgb)
                    cs.beginText()
                    cs.setFont(font, fittedFontSize)
                    var baselineY = -fittedFontSize * if (textEdit.autoFitToBounds) 0.88f else 1.0f
                    for (line in lines) {
                        val lineX = when (textEdit.horizontalAlign) {
                            1 -> {
                                val w = measureWidth(line, font, fittedFontSize)
                                ((boxW - w) / 2f).coerceAtLeast(0.5f)
                            }
                            2 -> {
                                val w = measureWidth(line, font, fittedFontSize)
                                (boxW - w - 1f).coerceAtLeast(0.5f)
                            }
                            else -> if (textEdit.autoFitToBounds) 0.5f else 2f
                        }
                        if (line.isNotEmpty()) {
                            cs.setTextMatrix(Matrix.getTranslateInstance(lineX, baselineY))
                            cs.showText(sanitizeForFont(line, font))
                        }
                        baselineY -= leading
                    }
                    cs.endText()
                    cs.restoreGraphicsState()
                }
            }

            // 4. Draw freehand pen & highlighter strokes
            for (stroke in strokes) {
                if (stroke.points.size < 2) continue
                cs.saveGraphicsState()
                if (stroke.isHighlighter) {
                    cs.setGraphicsStateParameters(PDExtendedGraphicsState().apply {
                        strokingAlphaConstant = 0.36f
                    })
                }
                setStrokingArgb(cs, stroke.colorArgb)
                val (dispW, _) = PdfCoordinateMapper.displayedPageSize(pdfCrop, pageRot)
                cs.setLineWidth((stroke.widthNorm * dispW).coerceIn(0.8f, 36f))
                cs.setLineCapStyle(1) // round cap
                cs.setLineJoinStyle(1) // round join

                val first = PdfCoordinateMapper.normalizedPointToPdf(stroke.points.first(), pdfCrop, pageRot)
                cs.moveTo(first.x, first.y)
                for (i in 1 until stroke.points.size) {
                    val pt = PdfCoordinateMapper.normalizedPointToPdf(stroke.points[i], pdfCrop, pageRot)
                    cs.lineTo(pt.x, pt.y)
                }
                cs.stroke()
                cs.restoreGraphicsState()
            }
        }
    }

    private fun replaceXObjectRecursive(
        resources: PDResources?,
        targetName: String,
        replacement: PDImageXObject
    ): Boolean {
        if (resources == null) return false
        for (name in resources.xObjectNames) {
            if (name.name == targetName && resources.isImageXObject(name)) {
                resources.put(name, replacement)
                return true
            }
            val obj = runCatching { resources.getXObject(name) }.getOrNull()
            if (obj is PDFormXObject) {
                if (replaceXObjectRecursive(obj.resources, targetName, replacement)) {
                    return true
                }
            }
        }
        return false
    }

    private fun createImageXObject(doc: PDDocument, bitmap: Bitmap): PDImageXObject {
        return if (bitmap.hasAlpha()) {
            LosslessFactory.createFromImage(doc, bitmap)
        } else {
            JPEGFactory.createFromImage(doc, bitmap, 0.90f)
        }
    }

    private fun loadFontBundle(doc: PDDocument): FontBundle {
        return FontBundle(doc, loadFaceSet(doc, "LiberationSans"))
    }

    private fun loadFaceSet(doc: PDDocument, familyPrefix: String): FontFaceSet {
        val regular = loadAssetFont(doc, "fonts/${familyPrefix}-Regular.ttf")
        val bold = loadAssetFont(doc, "fonts/${familyPrefix}-Bold.ttf")
        val italic = loadAssetFont(doc, "fonts/${familyPrefix}-Italic.ttf")
        val boldItalic = loadAssetFont(doc, "fonts/${familyPrefix}-BoldItalic.ttf")
        return FontFaceSet(regular, bold, italic, boldItalic)
    }

    private fun loadAssetFont(doc: PDDocument, assetPath: String): PDType0Font {
        return context.assets.open(assetPath).use { stream ->
            PDType0Font.load(doc, stream, true)
        }
    }

    private fun fitTextToBox(
        text: String,
        font: PDType0Font,
        initialFontSizePt: Float,
        maxWidthPt: Float,
        maxHeightPt: Float,
        minFontPt: Float = 4.5f,
        maxFontPt: Float = 48f,
        stepPt: Float = 0.35f,
        minFloorPt: Float = 3.5f
    ): Triple<Float, List<String>, Float> {
        val startSize = initialFontSizePt.coerceIn(minFontPt, maxFontPt)
        val minSize = (startSize * 0.40f).coerceAtLeast(minFloorPt)
        val leadingFactor = 1.15f
        var size = startSize

        while (true) {
            val wrapped = wrapTextToWidth(text, font, size, maxWidthPt)
            val totalHeight = if (wrapped.size <= 1) {
                size * 1.18f
            } else {
                ((wrapped.size - 1) * leadingFactor + 1.18f) * size
            }
            if (totalHeight <= maxHeightPt * 1.02f || size <= minSize) {
                return Triple(size, wrapped, leadingFactor)
            }
            size = (size - stepPt).coerceAtLeast(minSize)
            if (size == minSize) {
                val tightWrapped = wrapTextToWidth(text, font, size, maxWidthPt)
                return Triple(size, tightWrapped, leadingFactor)
            }
        }
    }

    private fun wrapTextToWidth(
        text: String,
        font: PDType0Font,
        fontSizePt: Float,
        maxWidthPt: Float
    ): List<String> {
        val result = mutableListOf<String>()
        val paragraphs = text.replace("\r\n", "\n").replace('\r', '\n').split('\n')
        for (para in paragraphs) {
            if (para.isEmpty()) {
                result.add("")
                continue
            }
            val words = para.split(' ')
            var current = StringBuilder()
            for (word in words) {
                val candidate = if (current.isEmpty()) word else "${current} $word"
                val w = measureWidth(candidate, font, fontSizePt)
                if (w <= maxWidthPt || current.isEmpty()) {
                    if (w > maxWidthPt && current.isEmpty()) {
                        // Break long word cleanly by character
                        var piece = StringBuilder()
                        for (ch in word) {
                            val nextPiece = piece.toString() + ch
                            if (measureWidth(nextPiece, font, fontSizePt) > maxWidthPt && piece.isNotEmpty()) {
                                result.add(piece.toString())
                                piece = StringBuilder().append(ch)
                            } else {
                                piece.append(ch)
                            }
                        }
                        current = piece
                    } else {
                        current = StringBuilder(candidate)
                    }
                } else {
                    result.add(current.toString())
                    current = StringBuilder(word)
                }
            }
            if (current.isNotEmpty()) {
                result.add(current.toString())
            }
        }
        return if (result.isEmpty()) listOf("") else result
    }

    private fun measureWidth(text: String, font: PDType0Font, fontSizePt: Float): Float {
        return runCatching {
            val sanitized = sanitizeForFont(text, font)
            font.getStringWidth(sanitized) / 1000f * fontSizePt
        }.getOrElse { text.length * fontSizePt * 0.55f }
    }

    private fun sanitizeForFont(text: String, font: PDType0Font): String {
        val sb = StringBuilder(text.length)
        var i = 0
        while (i < text.length) {
            val cp = text.codePointAt(i)
            val charCount = Character.charCount(cp)
            when {
                cp == '\t'.code -> sb.append("    ")
                cp < 32 -> Unit
                runCatching { font.hasGlyph(cp) }.getOrDefault(false) -> sb.appendCodePoint(cp)
                else -> sb.append(' ')
            }
            i += charCount
        }
        return sb.toString()
    }

    private fun setNonStrokingArgb(cs: PDPageContentStream, argb: Int) {
        cs.setNonStrokingColor(
            Color.red(argb) / 255f,
            Color.green(argb) / 255f,
            Color.blue(argb) / 255f
        )
    }

    private fun setStrokingArgb(cs: PDPageContentStream, argb: Int) {
        cs.setStrokingColor(
            Color.red(argb) / 255f,
            Color.green(argb) / 255f,
            Color.blue(argb) / 255f
        )
    }

    private fun openDocument(item: DocumentFileItem, password: String): PDDocument? {
        return if (!item.isSafUri && item.canonicalPath.startsWith("/")) {
            val file = File(item.canonicalPath)
            if (!file.exists()) null
            else PDDocument.load(file, password, MemoryUsageSetting.setupTempFileOnly())
        } else {
            context.contentResolver.openInputStream(Uri.parse(item.uriString))?.use { input ->
                PDDocument.load(input, password, MemoryUsageSetting.setupTempFileOnly())
            }
        }
    }
}
