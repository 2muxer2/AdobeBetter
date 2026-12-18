package com.adobebetter.app.engine.pdf

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import com.adobebetter.app.data.model.DocumentFileItem
import com.adobebetter.app.data.model.ExtractedTextBlock
import com.adobebetter.app.data.model.NormalizedRect
import com.tom_roush.pdfbox.contentstream.operator.color.SetNonStrokingColor
import com.tom_roush.pdfbox.contentstream.operator.color.SetNonStrokingColorN
import com.tom_roush.pdfbox.contentstream.operator.color.SetNonStrokingColorSpace
import com.tom_roush.pdfbox.contentstream.operator.color.SetNonStrokingDeviceCMYKColor
import com.tom_roush.pdfbox.contentstream.operator.color.SetNonStrokingDeviceGrayColor
import com.tom_roush.pdfbox.contentstream.operator.color.SetNonStrokingDeviceRGBColor
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.io.MemoryUsageSetting
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.graphics.state.RenderingMode
import com.tom_roush.pdfbox.text.PDFTextStripper
import com.tom_roush.pdfbox.text.TextPosition
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

data class PdfSearchMatch(
    val pageIndex: Int,
    val snippet: String,
    val matchCountOnPage: Int
)

private data class CapturedGlyph(
    val pos: TextPosition,
    val colorArgb: Int?,
    val hadPrecedingSpace: Boolean,
    val streamIndex: Int,
    val isStrokeBold: Boolean
)

class PdfTextExtractor(private val context: Context) {

    suspend fun extractTextBlocksForPage(
        item: DocumentFileItem,
        pageIndex: Int,
        password: String = ""
    ): List<ExtractedTextBlock> = withContext(Dispatchers.IO) {
        runCatching {
            openDocument(item, password)?.use { doc ->
                if (pageIndex !in 0 until doc.numberOfPages) return@withContext emptyList()
                extractBlocksSinglePageFromDoc(doc, pageIndex, emptyList())
            } ?: emptyList()
        }.getOrDefault(emptyList())
    }

    suspend fun extractLayoutBlocksForPages(
        item: DocumentFileItem,
        pageIndices: List<Int>,
        imageRectsByPage: Map<Int, List<NormalizedRect>>,
        password: String = ""
    ): Map<Int, List<ExtractedTextBlock>> = withContext(Dispatchers.IO) {
        if (pageIndices.isEmpty()) return@withContext emptyMap()
        runCatching {
            openDocument(item, password)?.use { doc ->
                val result = LinkedHashMap<Int, List<ExtractedTextBlock>>(pageIndices.size)
                for (pageIndex in pageIndices) {
                    if (pageIndex !in 0 until doc.numberOfPages) continue
                    val imageRects = imageRectsByPage[pageIndex].orEmpty()
                    result[pageIndex] = extractBlocksSinglePageFromDoc(doc, pageIndex, imageRects)
                }
                result
            } ?: emptyMap()
        }.getOrDefault(emptyMap())
    }

    private fun extractBlocksSinglePageFromDoc(
        doc: PDDocument,
        pageIndex: Int,
        imageRects: List<NormalizedRect>
    ): List<ExtractedTextBlock> {
        val page = doc.getPage(pageIndex)
        val cropBox = page.cropBox ?: page.mediaBox
        val pdfCropBox = PdfCropBox(
            lowerLeftX = cropBox.lowerLeftX,
            lowerLeftY = cropBox.lowerLeftY,
            width = cropBox.width,
            height = cropBox.height
        )
        val (dispW, dispH) = PdfCoordinateMapper.displayedPageSize(pdfCropBox, page.rotation)
        val userUnit = runCatching {
            page.cosObject.getFloat(COSName.getPDFName("UserUnit"))
        }.getOrNull()?.takeIf { it.isFinite() && it > 0.01f } ?: 1f

        val glyphs = runCatching {
            collectGlyphs(doc, pageIndex, enableColorOps = true)
        }.getOrElse {
            collectGlyphs(doc, pageIndex, enableColorOps = false)
        }
        return groupPositionsLayoutAware(glyphs, pageIndex, dispW, dispH, imageRects, userUnit)
    }

    private fun collectGlyphs(
        doc: PDDocument,
        pageIndex: Int,
        enableColorOps: Boolean
    ): List<CapturedGlyph> {
        val glyphs = mutableListOf<CapturedGlyph>()
        var pendingSpace = false
        var pendingSpaceY = 0f
        var streamIdx = 0

        val collector = object : PDFTextStripper() {
            init {
                startPage = pageIndex + 1
                endPage = pageIndex + 1
                sortByPosition = true
                if (enableColorOps) {
                    addOperator(SetNonStrokingColorSpace())
                    addOperator(SetNonStrokingColor())
                    addOperator(SetNonStrokingColorN())
                    addOperator(SetNonStrokingDeviceRGBColor())
                    addOperator(SetNonStrokingDeviceGrayColor())
                    addOperator(SetNonStrokingDeviceCMYKColor())
                }
            }

            override fun processTextPosition(text: TextPosition) {
                val raw = text.unicode.replace('\u00A0', ' ')
                if (raw.isBlank()) {
                    pendingSpace = true
                    pendingSpaceY = text.yDirAdj
                } else {
                    val argb = if (enableColorOps) {
                        runCatching { graphicsState?.nonStrokingColor?.toRGB() }
                            .getOrNull()
                            ?.let { it or 0xFF000000.toInt() }
                    } else null
                    val renderMode = runCatching { graphicsState?.textState?.renderingMode }.getOrNull()
                    val isStrokeBold = renderMode == RenderingMode.FILL_STROKE ||
                        renderMode == RenderingMode.FILL_STROKE_CLIP
                    val refH = max(abs(text.yScale), text.heightDir).coerceAtLeast(4f)
                    val hadSpace = (pendingSpace && abs(text.yDirAdj - pendingSpaceY) <= refH * 0.7f) ||
                        raw.first().isWhitespace()
                    pendingSpace = false
                    glyphs.add(CapturedGlyph(text, argb, hadSpace, streamIdx++, isStrokeBold))
                }
                super.processTextPosition(text)
            }
        }
        collector.getText(doc)
        return glyphs
    }

    suspend fun extractAllText(
        item: DocumentFileItem,
        password: String = ""
    ): String = withContext(Dispatchers.IO) {
        openDocument(item, password)?.use { doc ->
            val stripper = PDFTextStripper().apply { sortByPosition = true }
            stripper.getText(doc)
        }.orEmpty()
    }

    suspend fun searchInDocument(
        item: DocumentFileItem,
        query: String,
        password: String = ""
    ): List<PdfSearchMatch> = withContext(Dispatchers.IO) {
        val needle = query.trim()
        if (needle.isEmpty()) return@withContext emptyList()
        runCatching {
            openDocument(item, password)?.use { doc ->
                val matches = mutableListOf<PdfSearchMatch>()
                val stripper = PDFTextStripper().apply { sortByPosition = true }
                for (i in 0 until doc.numberOfPages) {
                    stripper.startPage = i + 1
                    stripper.endPage = i + 1
                    val pageText = stripper.getText(doc)
                    val lower = pageText.lowercase()
                    val needleLower = needle.lowercase()
                    var idx = lower.indexOf(needleLower)
                    if (idx >= 0) {
                        var count = 0
                        val firstIdx = idx
                        while (idx >= 0) {
                            count++
                            idx = lower.indexOf(needleLower, idx + needleLower.length)
                        }
                        val start = (firstIdx - 28).coerceAtLeast(0)
                        val end = (firstIdx + needle.length + 40).coerceAtMost(pageText.length)
                        val snippet = pageText.substring(start, end).replace('\n', ' ').trim()
                        matches.add(PdfSearchMatch(i, snippet, count))
                    }
                }
                matches
            } ?: emptyList()
        }.getOrDefault(emptyList())
    }

    private fun groupPositionsLayoutAware(
        glyphs: List<CapturedGlyph>,
        pageIndex: Int,
        dispW: Float,
        dispH: Float,
        imageRects: List<NormalizedRect>,
        userUnit: Float
    ): List<ExtractedTextBlock> {
        if (glyphs.isEmpty()) return emptyList()
        val inputs = ArrayList<GlyphInput>(glyphs.size)
        for (glyph in glyphs) {
            val pos = glyph.pos
            val font = pos.font
            val fontName = font?.name?.lowercase().orEmpty()
            val descriptor = runCatching { font?.fontDescriptor }.getOrNull()
            val isBold = fontName.contains("bold") ||
                fontName.contains("black") ||
                fontName.contains("heavy") ||
                fontName.contains("demi") ||
                fontName.contains("-bd") ||
                fontName.contains("semibold") ||
                descriptor?.isForceBold == true ||
                (descriptor != null && descriptor.fontWeight >= 600f) ||
                glyph.isStrokeBold
            val isItalic = fontName.contains("italic") ||
                fontName.contains("oblique") ||
                descriptor?.isItalic == true
            val isSymbolOrMono = fontName.contains("symbol") ||
                fontName.contains("wingding") ||
                fontName.contains("webding") ||
                fontName.contains("dingbat") ||
                fontName.contains("courier")
            val fontFamily = PdfLayoutGeometry.classifyPdfFontFamily(
                fontNameLower = fontName,
                isSerifFlag = descriptor?.isSerif == true,
                isFixedPitchFlag = descriptor?.isFixedPitch == true
            )
            inputs.add(
                GlyphInput(
                    unicode = pos.unicode.orEmpty(),
                    x = pos.xDirAdj,
                    y = pos.yDirAdj,
                    width = pos.widthDirAdj,
                    height = pos.heightDir,
                    yScale = abs(pos.yScale),
                    xScale = abs(pos.xScale),
                    rawFontSizePt = pos.fontSizeInPt,
                    widthOfSpace = pos.widthOfSpace,
                    fontFamily = fontFamily,
                    isBold = isBold,
                    isItalic = isItalic,
                    isSymbolOrMono = isSymbolOrMono,
                    colorArgb = glyph.colorArgb,
                    hadPrecedingSpace = glyph.hadPrecedingSpace,
                    streamIndex = glyph.streamIndex
                )
            )
        }
        return PdfTextLayoutBuilder.buildBlocks(
            glyphs = inputs,
            pageIndex = pageIndex,
            dispW = dispW,
            dispH = dispH,
            imageRects = imageRects,
            userUnit = userUnit
        )
    }

    fun sampleBlockColors(
        pageBitmap: Bitmap?,
        rect: NormalizedRect,
        preferredFgArgb: Int? = null
    ): Pair<Int, Int> {
        val fallbackBg = Color.WHITE
        val fallbackFg = 0xFF111111.toInt()
        if (pageBitmap == null || pageBitmap.isRecycled || pageBitmap.width < 8 || pageBitmap.height < 8) {
            return fallbackBg to (preferredFgArgb ?: fallbackFg)
        }

        val w = pageBitmap.width
        val h = pageBitmap.height
        val x1 = (rect.left * w).toInt().coerceIn(0, w - 1)
        val y1 = (rect.top * h).toInt().coerceIn(0, h - 1)
        val x2 = (rect.right * w).toInt().coerceIn(x1 + 1, w)
        val y2 = (rect.bottom * h).toInt().coerceIn(y1 + 1, h)

        val bgR = mutableListOf<Int>()
        val bgG = mutableListOf<Int>()
        val bgB = mutableListOf<Int>()

        fun addBgPixel(px: Int, py: Int) {
            val c = pageBitmap.getPixel(px.coerceIn(0, w - 1), py.coerceIn(0, h - 1))
            if (Color.alpha(c) >= 128) {
                bgR.add(Color.red(c))
                bgG.add(Color.green(c))
                bgB.add(Color.blue(c))
            }
        }

        val stepX = max(1, (x2 - x1) / 8)
        val stepY = max(1, (y2 - y1) / 4)
        for (px in x1 until x2 step stepX) {
            addBgPixel(px, (y1 - 2).coerceAtLeast(0))
            addBgPixel(px, (y2 + 1).coerceAtMost(h - 1))
        }
        for (py in y1 until y2 step stepY) {
            addBgPixel((x1 - 2).coerceAtLeast(0), py)
            addBgPixel((x2 + 1).coerceAtMost(w - 1), py)
        }

        val medBgR = medianOrDefault(bgR, 255)
        val medBgG = medianOrDefault(bgG, 255)
        val medBgB = medianOrDefault(bgB, 255)
        val bgColor = Color.rgb(medBgR, medBgG, medBgB)

        if (preferredFgArgb != null) {
            val prefDist = abs(Color.red(preferredFgArgb) - medBgR) +
                abs(Color.green(preferredFgArgb) - medBgG) +
                abs(Color.blue(preferredFgArgb) - medBgB)
            if (prefDist >= 45) {
                return bgColor to preferredFgArgb
            }
        }

        val candidates = ArrayList<Pair<Int, Int>>()
        val inStepX = max(1, (x2 - x1) / 48)
        val inStepY = max(1, (y2 - y1) / 20)
        for (py in y1 until y2 step inStepY) {
            for (px in x1 until x2 step inStepX) {
                val c = pageBitmap.getPixel(px, py)
                val r = Color.red(c)
                val g = Color.green(c)
                val b = Color.blue(c)
                val dist = abs(r - medBgR) + abs(g - medBgG) + abs(b - medBgB)
                if (dist > 55) {
                    candidates.add(dist to c)
                }
            }
        }

        val fgColor = if (candidates.isNotEmpty()) {
            candidates.sortByDescending { it.first }
            val topCount = max(1, candidates.size / 5)
            val buckets = HashMap<Int, MutableList<Int>>()
            for (i in 0 until topCount) {
                val c = candidates[i].second
                val key = ((Color.red(c) shr 5) shl 10) or
                    ((Color.green(c) shr 5) shl 5) or
                    (Color.blue(c) shr 5)
                buckets.getOrPut(key) { ArrayList() }.add(c)
            }
            val bestBucket = buckets.values.maxByOrNull { it.size }!!
            var sr = 0L
            var sg = 0L
            var sb = 0L
            for (c in bestBucket) {
                sr += Color.red(c)
                sg += Color.green(c)
                sb += Color.blue(c)
            }
            val n = bestBucket.size
            Color.rgb((sr / n).toInt(), (sg / n).toInt(), (sb / n).toInt())
        } else {
            val bgLum = 0.299 * medBgR + 0.587 * medBgG + 0.114 * medBgB
            if (bgLum < 128.0) Color.WHITE else fallbackFg
        }

        return bgColor to fgColor
    }

    fun computeSafeBlockRectsWithBitmap(
        block: ExtractedTextBlock,
        allPageBlocks: List<ExtractedTextBlock>,
        nonBgImages: List<NormalizedRect>,
        pageBitmap: Bitmap?,
        bgColorArgb: Int,
        pageHeightPt: Float
    ): Pair<NormalizedRect, NormalizedRect> {
        val otherRects = allPageBlocks.filter { it.id != block.id }.map { it.rect }
        val nonMarkerBlocks = allPageBlocks.filterNot { it.isMarkerOnly }
        val pageLeftBound = min(0.04f, nonMarkerBlocks.minOfOrNull { it.rect.left } ?: 0.04f)
        val pageRightBound = max(0.95f, nonMarkerBlocks.maxOfOrNull { it.rect.right } ?: 0.95f)

        var bitmapRightLimit: Float? = null
        var bitmapLeftLimit: Float? = null
        var bitmapBottomLimit: Float? = null

        if (pageBitmap != null && !pageBitmap.isRecycled && pageBitmap.width >= 16 && pageBitmap.height >= 16) {
            val w = pageBitmap.width
            val h = pageBitmap.height
            val bgR = Color.red(bgColorArgb)
            val bgG = Color.green(bgColorArgb)
            val bgB = Color.blue(bgColorArgb)

            fun isInkPixel(px: Int, py: Int): Boolean {
                val c = pageBitmap.getPixel(px.coerceIn(0, w - 1), py.coerceIn(0, h - 1))
                val dist = abs(Color.red(c) - bgR) + abs(Color.green(c) - bgG) + abs(Color.blue(c) - bgB)
                return dist > 60
            }

            val yTopPx = ((block.rect.top + 0.002f) * h).toInt().coerceIn(0, h - 1)
            val yBotPx = ((block.rect.bottom - 0.002f) * h).toInt().coerceIn(yTopPx, h - 1)
            val probeYs = IntArray(5) { idx ->
                yTopPx + ((yBotPx - yTopPx) * idx) / 4
            }
            val stepX = max(1, w / 540)
            val stepY = max(1, h / 720)

            // Scan right from original block right edge for graphics/lines/borders
            val startRightPx = ((block.rect.right + 0.006f) * w).toInt().coerceIn(0, w - 1)
            val endRightPx = (pageRightBound * w).toInt().coerceIn(startRightPx, w - 1)
            var px = startRightPx
            while (px <= endRightPx) {
                var hits = 0
                for (py in probeYs) {
                    if (isInkPixel(px, py)) hits++
                }
                if (hits >= 2) {
                    bitmapRightLimit = ((px.toFloat() / w) - 0.008f).coerceAtLeast(block.rect.right)
                    break
                }
                px += stepX
            }

            // Scan left when centered or right-aligned
            if (block.horizontalAlign == 1 || block.horizontalAlign == 2) {
                val startLeftPx = ((block.rect.left - 0.006f) * w).toInt().coerceIn(0, w - 1)
                val endLeftPx = (pageLeftBound * w).toInt().coerceIn(0, startLeftPx)
                var lx = startLeftPx
                while (lx >= endLeftPx) {
                    var hits = 0
                    for (py in probeYs) {
                        if (isInkPixel(lx, py)) hits++
                    }
                    if (hits >= 2) {
                        bitmapLeftLimit = ((lx.toFloat() / w) + 0.008f).coerceAtMost(block.rect.left)
                        break
                    }
                    lx -= stepX
                }
            }

            // Estimate candidate horizontal span to scan downward for lines/rules/next rows
            val (_, prelimLayout) = PdfLayoutGeometry.computeSafeBlockRects(
                blockRect = block.rect,
                horizontalAlign = block.horizontalAlign,
                estimatedFontSizePt = block.estimatedFontSizePt,
                pageHeightPt = pageHeightPt,
                isMultiLine = block.text.contains('\n'),
                otherBlockRects = otherRects,
                nonBgImageRects = nonBgImages,
                pageLeftBound = pageLeftBound,
                pageRightBound = pageRightBound,
                bitmapRightLimit = bitmapRightLimit,
                bitmapLeftLimit = bitmapLeftLimit,
                bitmapBottomLimit = null
            )

            val xLeftPx = (prelimLayout.left * w).toInt().coerceIn(0, w - 1)
            val xRightPx = (prelimLayout.right * w).toInt().coerceIn(xLeftPx, w - 1)
            val probeXs = IntArray(7) { idx ->
                xLeftPx + ((xRightPx - xLeftPx) * idx) / 6
            }
            val startBotPx = ((block.rect.bottom + 0.005f) * h).toInt().coerceIn(0, h - 1)
            val endBotPx = (min(0.97f, block.rect.bottom + 0.12f) * h).toInt().coerceIn(startBotPx, h - 1)
            var py = startBotPx
            while (py <= endBotPx) {
                var hits = 0
                for (kx in probeXs) {
                    if (isInkPixel(kx, py)) hits++
                }
                if (hits >= 2) {
                    bitmapBottomLimit = ((py.toFloat() / h) - 0.006f).coerceAtLeast(block.rect.bottom)
                    break
                }
                py += stepY
            }
        }

        return PdfLayoutGeometry.computeSafeBlockRects(
            blockRect = block.rect,
            horizontalAlign = block.horizontalAlign,
            estimatedFontSizePt = block.estimatedFontSizePt,
            pageHeightPt = pageHeightPt,
            isMultiLine = block.text.contains('\n'),
            otherBlockRects = otherRects,
            nonBgImageRects = nonBgImages,
            pageLeftBound = pageLeftBound,
            pageRightBound = pageRightBound,
            bitmapRightLimit = bitmapRightLimit,
            bitmapLeftLimit = bitmapLeftLimit,
            bitmapBottomLimit = bitmapBottomLimit
        )
    }

    private fun medianOrDefault(values: List<Int>, fallback: Int): Int {
        if (values.isEmpty()) return fallback
        val sorted = values.sorted()
        return sorted[sorted.size / 2]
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

