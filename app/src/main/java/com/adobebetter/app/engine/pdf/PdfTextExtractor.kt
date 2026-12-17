package com.adobebetter.app.engine.pdf

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import com.adobebetter.app.data.model.DocumentFileItem
import com.adobebetter.app.data.model.ExtractedTextBlock
import com.adobebetter.app.data.model.NormalizedRect
import com.tom_roush.pdfbox.io.MemoryUsageSetting
import com.tom_roush.pdfbox.pdmodel.PDDocument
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

        val positions = mutableListOf<TextPosition>()
        val collector = object : PDFTextStripper() {
            init {
                startPage = pageIndex + 1
                endPage = pageIndex + 1
                sortByPosition = true
            }

            override fun processTextPosition(text: TextPosition) {
                if (text.unicode.isNotBlank()) {
                    positions.add(text)
                }
                super.processTextPosition(text)
            }
        }
        collector.getText(doc)
        return if (imageRects.isEmpty()) {
            groupPositionsIntoBlocks(positions, pageIndex, dispW, dispH)
        } else {
            groupPositionsLayoutAware(positions, pageIndex, dispW, dispH, imageRects)
        }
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

    private fun groupPositionsIntoBlocks(
        positions: List<TextPosition>,
        pageIndex: Int,
        dispW: Float,
        dispH: Float
    ): List<ExtractedTextBlock> = groupPositionsLayoutAware(positions, pageIndex, dispW, dispH, emptyList())

    private fun groupPositionsLayoutAware(
        positions: List<TextPosition>,
        pageIndex: Int,
        dispW: Float,
        dispH: Float,
        imageRects: List<NormalizedRect>
    ): List<ExtractedTextBlock> {
        if (positions.isEmpty()) return emptyList()

        data class RawSegment(
            val text: StringBuilder,
            var left: Float,
            var top: Float,
            var right: Float,
            var bottom: Float,
            var baselineSum: Float,
            var fontSizeSum: Float,
            var count: Int,
            var boldVotes: Int,
            var italicVotes: Int
        ) {
            val avgBaseline: Float get() = baselineSum / count
            val avgFontSize: Float get() = fontSizeSum / count
            val centerX: Float get() = (left + right) / 2f
        }

        val segments = mutableListOf<RawSegment>()
        var currentSeg: RawSegment? = null

        for (pos in positions) {
            val px = pos.xDirAdj
            val fontSize = pos.fontSizeInPt.takeIf { it > 1f } ?: pos.heightDir.coerceAtLeast(8f)
            val ascent = max(pos.heightDir * 1.12f, fontSize * 0.92f)
            val descent = max(pos.heightDir * 0.25f, fontSize * 0.22f)
            val pyTop = pos.yDirAdj - ascent
            val pyBottom = pos.yDirAdj + descent
            val pRight = pos.xDirAdj + pos.widthDirAdj
            val fontName = pos.font?.name?.lowercase().orEmpty()
            val isBold = fontName.contains("bold") || fontName.contains("black") || fontName.contains("heavy")
            val isItalic = fontName.contains("italic") || fontName.contains("oblique")

            val seg = currentSeg
            val startNewSeg = if (seg == null) {
                true
            } else {
                val avgFont = seg.avgFontSize
                val baselineDiff = abs(pos.yDirAdj - seg.avgBaseline)
                val horizGap = px - seg.right
                val jumpLeft = px < seg.left - avgFont * 1.5f
                val fontDiff = abs(fontSize - avgFont) > max(2.5f, avgFont * 0.30f)
                baselineDiff > max(avgFont, fontSize) * 0.60f ||
                    horizGap > max(avgFont * 1.8f, 16f) ||
                    jumpLeft ||
                    fontDiff
            }

            if (startNewSeg || seg == null) {
                val created = RawSegment(
                    text = StringBuilder(pos.unicode),
                    left = px,
                    top = pyTop,
                    right = pRight,
                    bottom = pyBottom,
                    baselineSum = pos.yDirAdj,
                    fontSizeSum = fontSize,
                    count = 1,
                    boldVotes = if (isBold) 1 else 0,
                    italicVotes = if (isItalic) 1 else 0
                )
                segments.add(created)
                currentSeg = created
            } else {
                val gap = px - seg.right
                if (gap > fontSize * 0.2f) {
                    seg.text.append(' ')
                }
                seg.text.append(pos.unicode)
                seg.left = min(seg.left, px)
                seg.top = min(seg.top, pyTop)
                seg.right = max(seg.right, pRight)
                seg.bottom = max(seg.bottom, pyBottom)
                seg.baselineSum += pos.yDirAdj
                seg.fontSizeSum += fontSize
                seg.count += 1
                if (isBold) seg.boldVotes += 1
                if (isItalic) seg.italicVotes += 1
            }
        }

        // Ignore full-page background graphics when checking whether text collides with embedded images
        val nonBgImages = imageRects.filter { it.width * it.height < 0.70f }

        data class ActiveBlock(
            val linesText: MutableList<String>,
            val lineCenters: MutableList<Float>,
            val lineLefts: MutableList<Float>,
            var left: Float,
            var top: Float,
            var right: Float,
            var bottom: Float,
            var fontSizeSum: Float,
            var totalCount: Int,
            var boldVotes: Int,
            var italicVotes: Int,
            val isBoldBlock: Boolean
        ) {
            val avgFont: Float get() = fontSizeSum / totalCount
        }

        val bulletStartRegex = Regex("""^\s*(?:[•▪◦●○]|[-–—*]\s|\d{1,3}[.)]\s|[a-zA-Z][.)]\s)""")
        val orderedSegments = segments
            .filter { it.text.toString().isNotBlank() }
            .sortedWith(compareBy<RawSegment> { it.top }.thenBy { it.left })

        val activeBlocks = mutableListOf<ActiveBlock>()

        for (seg in orderedSegments) {
            val segText = seg.text.toString().trim()
            if (segText.isEmpty()) continue
            val segFont = seg.avgFontSize
            val segBold = seg.boldVotes * 2 >= seg.count
            val segStartsBullet = bulletStartRegex.containsMatchIn(segText)
            val segNorm = PdfCoordinateMapper.displayRectToNormalized(seg.left, seg.top, seg.right, seg.bottom, dispW, dispH)

            var mergedInto: ActiveBlock? = null
            if (!segStartsBullet) {
                for (i in activeBlocks.indices.reversed()) {
                    val blk = activeBlocks[i]
                    val avgFont = blk.avgFont
                    val verticalGap = seg.top - blk.bottom
                    if (verticalGap > avgFont * 0.90f) break

                    if (verticalGap < -avgFont * 0.35f) continue
                    if (abs(segFont - avgFont) > 2.2f) continue
                    if (segBold != blk.isBoldBlock) continue
                    if (bulletStartRegex.containsMatchIn(blk.linesText.last())) continue

                    val blkCenterX = (blk.left + blk.right) / 2f
                    val sameLeftCol = abs(seg.left - blk.left) <= max(avgFont * 2.2f, 18f)
                    val sameCenterCol = abs(seg.centerX - blkCenterX) <= max(avgFont * 2.2f, 18f) &&
                        (seg.right - seg.left) > avgFont * 2f &&
                        (blk.right - blk.left) > avgFont * 2f
                    if (!sameLeftCol && !sameCenterCol) continue

                    // Prevent merging two separate columns if previous line is already short and ends with punctuation
                    val prevLine = blk.linesText.last().trim()
                    if (prevLine.length < 28 && segText.contains(':') && !prevLine.contains(':')) continue

                    val uLeft = min(blk.left, seg.left)
                    val uTop = min(blk.top, seg.top)
                    val uRight = max(blk.right, seg.right)
                    val uBottom = max(blk.bottom, seg.bottom)
                    val unionNorm = PdfCoordinateMapper.displayRectToNormalized(uLeft, uTop, uRight, uBottom, dispW, dispH)
                    val blkNorm = PdfCoordinateMapper.displayRectToNormalized(blk.left, blk.top, blk.right, blk.bottom, dispW, dispH)

                    val crossesImage = nonBgImages.any { img ->
                        rectsOverlap(unionNorm, img) && !rectsOverlap(blkNorm, img) && !rectsOverlap(segNorm, img)
                    }
                    if (crossesImage) continue

                    blk.linesText.add(segText)
                    blk.lineCenters.add(seg.centerX)
                    blk.lineLefts.add(seg.left)
                    blk.left = uLeft
                    blk.top = uTop
                    blk.right = uRight
                    blk.bottom = uBottom
                    blk.fontSizeSum += seg.fontSizeSum
                    blk.totalCount += seg.count
                    blk.boldVotes += seg.boldVotes
                    blk.italicVotes += seg.italicVotes
                    mergedInto = blk
                    break
                }
            }

            if (mergedInto == null) {
                activeBlocks.add(
                    ActiveBlock(
                        linesText = mutableListOf(segText),
                        lineCenters = mutableListOf(seg.centerX),
                        lineLefts = mutableListOf(seg.left),
                        left = seg.left,
                        top = seg.top,
                        right = seg.right,
                        bottom = seg.bottom,
                        fontSizeSum = seg.fontSizeSum,
                        totalCount = seg.count,
                        boldVotes = seg.boldVotes,
                        italicVotes = seg.italicVotes,
                        isBoldBlock = segBold
                    )
                )
            }
        }

        val finalBlocks = mutableListOf<ExtractedTextBlock>()
        for (blk in activeBlocks) {
            val avgFont = blk.avgFont
            var rect = PdfCoordinateMapper.displayRectToNormalized(
                leftPt = blk.left,
                topPt = blk.top,
                rightPt = blk.right,
                bottomPt = blk.bottom,
                displayedWidthPt = dispW,
                displayedHeightPt = dispH
            )

            // Trim edge grazes against nearby images so translated boxes never intrude into image bounds
            for (img in nonBgImages) {
                rect = avoidImageOverlap(rect, img)
            }

            val blkCenterX = (blk.left + blk.right) / 2f
            val isCentered = if (blk.linesText.size >= 2) {
                val maxCenterDiff = blk.lineCenters.maxOf { abs(it - blkCenterX) }
                val maxLeftDiff = blk.lineLefts.maxOf { abs(it - blk.left) }
                maxCenterDiff < avgFont * 1.4f && maxLeftDiff > avgFont * 1.0f
            } else {
                abs(blkCenterX - dispW / 2f) < dispW * 0.05f && blk.left > dispW * 0.16f
            }

            finalBlocks.add(
                ExtractedTextBlock(
                    id = "blk_${pageIndex}_${finalBlocks.size}",
                    pageIndex = pageIndex,
                    text = blk.linesText.joinToString("\n"),
                    rect = rect,
                    estimatedFontSizePt = avgFont.coerceIn(6.5f, 48f),
                    isBold = blk.boldVotes * 2 >= blk.totalCount,
                    isItalic = blk.italicVotes * 2 >= blk.totalCount,
                    horizontalAlign = if (isCentered) 1 else 0
                )
            )
        }
        return finalBlocks
    }

    private fun rectsOverlap(a: NormalizedRect, b: NormalizedRect): Boolean {
        val ox = min(a.right, b.right) - max(a.left, b.left)
        val oy = min(a.bottom, b.bottom) - max(a.top, b.top)
        return ox > 0.002f && oy > 0.002f
    }

    private fun avoidImageOverlap(textRect: NormalizedRect, imgRect: NormalizedRect): NormalizedRect {
        if (!rectsOverlap(textRect, imgRect)) return textRect
        val ox = min(textRect.right, imgRect.right) - max(textRect.left, imgRect.left)
        val oy = min(textRect.bottom, imgRect.bottom) - max(textRect.top, imgRect.top)
        val overlapArea = ox * oy
        val textArea = (textRect.width * textRect.height).coerceAtLeast(1e-5f)
        // If mostly inside an image (e.g. text drawn over a graphic badge), leave bounds alone
        if (overlapArea / textArea >= 0.45f) return textRect

        val margin = 0.004f
        var l = textRect.left
        var t = textRect.top
        var r = textRect.right
        var b = textRect.bottom

        if (ox <= oy) {
            if (textRect.left < imgRect.left && imgRect.left - l > 0.02f) {
                r = (imgRect.left - margin).coerceAtLeast(l + 0.02f)
            } else if (textRect.right > imgRect.right && r - imgRect.right > 0.02f) {
                l = (imgRect.right + margin).coerceAtMost(r - 0.02f)
            }
        } else {
            if (textRect.top < imgRect.top && imgRect.top - t > 0.015f) {
                b = (imgRect.top - margin).coerceAtLeast(t + 0.015f)
            } else if (textRect.bottom > imgRect.bottom && b - imgRect.bottom > 0.015f) {
                t = (imgRect.bottom + margin).coerceAtMost(b - 0.015f)
            }
        }
        return NormalizedRect(l, t, r, b).clamped()
    }

    fun sampleBlockColors(pageBitmap: Bitmap?, rect: NormalizedRect): Pair<Int, Int> {
        val fallbackBg = Color.WHITE
        val fallbackFg = 0xFF111111.toInt()
        if (pageBitmap == null || pageBitmap.isRecycled || pageBitmap.width < 8 || pageBitmap.height < 8) {
            return fallbackBg to fallbackFg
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

        val inkR = mutableListOf<Int>()
        val inkG = mutableListOf<Int>()
        val inkB = mutableListOf<Int>()
        val inStepX = max(1, (x2 - x1) / 14)
        val inStepY = max(1, (y2 - y1) / 8)
        for (py in y1 until y2 step inStepY) {
            for (px in x1 until x2 step inStepX) {
                val c = pageBitmap.getPixel(px, py)
                val r = Color.red(c)
                val g = Color.green(c)
                val b = Color.blue(c)
                val dist = abs(r - medBgR) + abs(g - medBgG) + abs(b - medBgB)
                if (dist > 65) {
                    inkR.add(r)
                    inkG.add(g)
                    inkB.add(b)
                }
            }
        }

        val fgColor = if (inkR.isNotEmpty()) {
            val ir = medianOrDefault(inkR, 17)
            val ig = medianOrDefault(inkG, 17)
            val ib = medianOrDefault(inkB, 17)
            Color.rgb(ir, ig, ib)
        } else {
            val bgLum = 0.299 * medBgR + 0.587 * medBgG + 0.114 * medBgB
            if (bgLum < 128.0) Color.WHITE else fallbackFg
        }

        return bgColor to fgColor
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

