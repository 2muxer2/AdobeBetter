package com.adobebetter.app.engine.pdf

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Path
import android.graphics.PointF
import android.net.Uri
import com.adobebetter.app.data.model.DocumentFileItem
import com.adobebetter.app.data.model.ExtractedPdfImage
import com.adobebetter.app.data.model.NormalizedRect
import com.tom_roush.pdfbox.contentstream.PDFGraphicsStreamEngine
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.io.MemoryUsageSetting
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDResources
import com.tom_roush.pdfbox.pdmodel.graphics.form.PDFormXObject
import com.tom_roush.pdfbox.pdmodel.graphics.image.PDImage
import com.tom_roush.pdfbox.pdmodel.graphics.image.PDImageXObject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.OutputStream
import kotlin.math.max
import kotlin.math.min

class PdfImageExtractor(private val context: Context) {

    suspend fun extractImagesForPage(
        item: DocumentFileItem,
        pageIndex: Int,
        password: String = ""
    ): List<ExtractedPdfImage> = withContext(Dispatchers.IO) {
        runCatching {
            openDocument(item, password)?.use { doc ->
                if (pageIndex !in 0 until doc.numberOfPages) return@withContext emptyList()
                val page = doc.getPage(pageIndex)
                extractFromPage(page, pageIndex)
            } ?: emptyList()
        }.getOrDefault(emptyList())
    }

    suspend fun extractAllImages(
        item: DocumentFileItem,
        password: String = ""
    ): List<ExtractedPdfImage> = withContext(Dispatchers.IO) {
        runCatching {
            openDocument(item, password)?.use { doc ->
                val all = mutableListOf<ExtractedPdfImage>()
                for (pageIndex in 0 until doc.numberOfPages) {
                    all += extractFromPage(doc.getPage(pageIndex), pageIndex)
                }
                all
            } ?: emptyList()
        }.getOrDefault(emptyList())
    }

    suspend fun saveOriginalImageToStream(
        item: DocumentFileItem,
        pageIndex: Int,
        xObjectName: String,
        outputStream: OutputStream,
        format: Bitmap.CompressFormat,
        quality: Int = 95,
        password: String = ""
    ): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val doc = openDocument(item, password) ?: error("Could not open PDF")
            doc.use { pd ->
                val page = pd.getPage(pageIndex)
                val targetImage = findImageByName(page.resources, xObjectName)
                    ?: error("Image $xObjectName not found on page ${pageIndex + 1}")
                val bitmap = targetImage.image ?: error("Failed to decode image")
                try {
                    outputStream.use { out ->
                        if (!bitmap.compress(format, quality, out)) {
                            error("Bitmap compression failed")
                        }
                    }
                } finally {
                    bitmap.recycle()
                }
            }
        }
    }

    suspend fun loadFullImageBitmap(
        item: DocumentFileItem,
        pageIndex: Int,
        xObjectName: String,
        password: String = ""
    ): Bitmap? = withContext(Dispatchers.IO) {
        runCatching {
            openDocument(item, password)?.use { pd ->
                val page = pd.getPage(pageIndex)
                findImageByName(page.resources, xObjectName)?.image
            }
        }.getOrNull()
    }

    private fun extractFromPage(page: PDPage, pageIndex: Int): List<ExtractedPdfImage> {
        val cropBox = page.cropBox ?: page.mediaBox
        val pdfCropBox = PdfCropBox(
            lowerLeftX = cropBox.lowerLeftX,
            lowerLeftY = cropBox.lowerLeftY,
            width = cropBox.width,
            height = cropBox.height
        )
        val rotation = page.rotation

        val placements = mutableListOf<Pair<COSName?, NormalizedRect>>()
        val streamEngine = object : PDFGraphicsStreamEngine(page) {
            override fun appendRectangle(p0: PointF, p1: PointF, p2: PointF, p3: PointF) {}
            override fun clip(windingRule: Path.FillType) {}
            override fun moveTo(x: Float, y: Float) {}
            override fun lineTo(x: Float, y: Float) {}
            override fun curveTo(x1: Float, y1: Float, x2: Float, y2: Float, x3: Float, y3: Float) {}
            override fun getCurrentPoint(): PointF = PointF(0f, 0f)
            override fun closePath() {}
            override fun endPath() {}
            override fun strokePath() {}
            override fun fillPath(windingRule: Path.FillType) {}
            override fun fillAndStrokePath(windingRule: Path.FillType) {}
            override fun shadingFill(shadingName: COSName) {}

            override fun drawImage(pdImage: PDImage) {
                val ctm = graphicsState.currentTransformationMatrix
                val corners = listOf(
                    ctm.transformPoint(0f, 0f),
                    ctm.transformPoint(1f, 0f),
                    ctm.transformPoint(0f, 1f),
                    ctm.transformPoint(1f, 1f)
                )
                val minX = corners.minOf { it.x }
                val minY = corners.minOf { it.y }
                val maxX = corners.maxOf { it.x }
                val maxY = corners.maxOf { it.y }
                val norm = PdfCoordinateMapper.pdfRectToNormalizedRect(
                    PdfUserRect(minX, minY, max(1f, maxX - minX), max(1f, maxY - minY)),
                    pdfCropBox,
                    rotation
                )
                val matchedName = if (pdImage is PDImageXObject) {
                    findNameForObject(page.resources, pdImage)
                } else null
                placements.add(matchedName to norm)
            }
        }
        runCatching { streamEngine.processPage(page) }

        val collected = mutableListOf<ExtractedPdfImage>()
        val seenNames = HashSet<String>()
        collectImagesRecursive(page.resources, seenNames) { name, imageObj ->
            val rawBmp = runCatching { imageObj.image }.getOrNull() ?: return@collectImagesRecursive
            val preview = createPreviewBitmap(rawBmp, maxEdge = 360)
            if (preview !== rawBmp) {
                rawBmp.recycle()
            }
            val placement = placements.firstOrNull { it.first?.name == name }?.second
            collected.add(
                ExtractedPdfImage(
                    id = "img_${pageIndex}_$name",
                    pageIndex = pageIndex,
                    xObjectName = name,
                    widthPx = imageObj.width,
                    heightPx = imageObj.height,
                    normalizedRect = placement,
                    previewBitmap = preview
                )
            )
        }
        return collected
    }

    private fun findNameForObject(resources: PDResources?, target: PDImageXObject): COSName? {
        if (resources == null) return null
        for (name in resources.xObjectNames) {
            if (resources.isImageXObject(name)) {
                val obj = runCatching { resources.getXObject(name) }.getOrNull()
                if (obj === target || (obj is PDImageXObject && obj.cosObject === target.cosObject)) {
                    return name
                }
            }
        }
        return null
    }

    private fun collectImagesRecursive(
        resources: PDResources?,
        seenNames: MutableSet<String>,
        onFound: (String, PDImageXObject) -> Unit
    ) {
        if (resources == null) return
        for (name in resources.xObjectNames) {
            val obj = runCatching { resources.getXObject(name) }.getOrNull() ?: continue
            when (obj) {
                is PDImageXObject -> {
                    if (seenNames.add(name.name) && obj.width > 1 && obj.height > 1) {
                        onFound(name.name, obj)
                    }
                }
                is PDFormXObject -> {
                    collectImagesRecursive(obj.resources, seenNames, onFound)
                }
            }
        }
    }

    private fun findImageByName(resources: PDResources?, targetName: String): PDImageXObject? {
        if (resources == null) return null
        for (name in resources.xObjectNames) {
            val obj = runCatching { resources.getXObject(name) }.getOrNull() ?: continue
            if (name.name == targetName && obj is PDImageXObject) {
                return obj
            }
            if (obj is PDFormXObject) {
                val nested = findImageByName(obj.resources, targetName)
                if (nested != null) return nested
            }
        }
        return null
    }

    private fun createPreviewBitmap(src: Bitmap, maxEdge: Int): Bitmap {
        val w = src.width
        val h = src.height
        if (w <= maxEdge && h <= maxEdge) return src
        val scale = min(maxEdge.toFloat() / w, maxEdge.toFloat() / h)
        return Bitmap.createScaledBitmap(
            src,
            (w * scale).toInt().coerceAtLeast(1),
            (h * scale).toInt().coerceAtLeast(1),
            true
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
