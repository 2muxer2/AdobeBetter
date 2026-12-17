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

private data class CapturedGlyph(
    val pos: TextPosition,
    val colorArgb: Int?,
    val hadPrecedingSpace: Boolean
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

        val glyphs = runCatching {
            collectGlyphs(doc, pageIndex, enableColorOps = true)
        }.getOrElse {
            collectGlyphs(doc, pageIndex, enableColorOps = false)
        }
        return groupPositionsLayoutAware(glyphs, pageIndex, dispW, dispH, imageRects)
    }

    private fun collectGlyphs(
        doc: PDDocument,
        pageIndex: Int,
        enableColorOps: Boolean
    ): List<CapturedGlyph> {
        val glyphs = mutableListOf<CapturedGlyph>()
        var pendingSpace = false
        var pendingSpaceY = 0f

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
                    val refH = max(text.fontSizeInPt, text.heightDir).coerceAtLeast(6f)
                    val hadSpace = (pendingSpace && abs(text.yDirAdj - pendingSpaceY) <= refH * 0.7f) ||
                        raw.first().isWhitespace()
                    pendingSpace = false
                    glyphs.add(CapturedGlyph(text, argb, hadSpace))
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
        imageRects: List<NormalizedRect>
    ): List<ExtractedTextBlock> {
        if (glyphs.isEmpty()) return emptyList()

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
            var italicVotes: Int,
            var symbolMonoVotes: Int,
            val colorCounts: MutableMap<Int, Int>
        ) {
            val avgBaseline: Float get() = baselineSum / count
            val avgFontSize: Float get() = fontSizeSum / count
            val centerX: Float get() = (left + right) / 2f
        }

        val segments = mutableListOf<RawSegment>()
        var currentSeg: RawSegment? = null

        for (glyph in glyphs) {
            val pos = glyph.pos
            val cleanUnicode = pos.unicode.replace('\u00A0', ' ').trim()
            if (cleanUnicode.isEmpty()) continue

            val px = pos.xDirAdj
            val rawPt = pos.fontSizeInPt
            val hDir = pos.heightDir
            val fontSize = when {
                rawPt > 1f && hDir > 1f && (rawPt > hDir * 2.4f || rawPt < hDir * 0.70f) ->
                    (hDir * 1.30f).coerceIn(5.5f, 64f)
                rawPt > 1f -> rawPt.coerceIn(5.5f, 64f)
                hDir > 1f -> (hDir * 1.30f).coerceIn(5.5f, 64f)
                else -> 10f
            }

            val ascent = max(hDir * 1.12f, fontSize * 0.90f)
            val descent = max(hDir * 0.30f, fontSize * 0.28f)
            val pyTop = pos.yDirAdj - ascent
            val pyBottom = pos.yDirAdj + descent
            val pRight = pos.xDirAdj + pos.widthDirAdj
            val font = pos.font
            val fontName = font?.name?.lowercase().orEmpty()
            val descriptor = runCatching { font?.fontDescriptor }.getOrNull()
            val isBold = fontName.contains("bold") ||
                fontName.contains("black") ||
                fontName.contains("heavy") ||
                descriptor?.isForceBold == true ||
                (descriptor != null && descriptor.fontWeight >= 600f)
            val isItalic = fontName.contains("italic") ||
                fontName.contains("oblique") ||
                descriptor?.isItalic == true
            val isSymbolOrMono = fontName.contains("symbol") ||
                fontName.contains("wingding") ||
                fontName.contains("webding") ||
                fontName.contains("dingbat") ||
                fontName.contains("courier")

            val spaceW = pos.widthOfSpace.takeIf { it > 0.5f && it < fontSize * 1.5f } ?: (fontSize * 0.28f)

            val seg = currentSeg
            val startNewSeg = if (seg == null) {
                true
            } else {
                val avgFont = seg.avgFontSize
                val baselineDiff = abs(pos.yDirAdj - seg.avgBaseline)
                val horizGap = px - seg.right
                val colSplitThreshold = max(avgFont * 1.15f, max(spaceW * 3.0f, 9.5f))
                val jumpLeft = px < seg.left - avgFont * 1.5f
                val fontDiff = abs(fontSize - avgFont) > max(2.5f, avgFont * 0.30f)
                baselineDiff > max(avgFont, fontSize) * 0.60f ||
                    horizGap > colSplitThreshold ||
                    jumpLeft ||
                    fontDiff
            }

            if (startNewSeg || seg == null) {
                val colorMap = HashMap<Int, Int>(2)
                glyph.colorArgb?.let { colorMap[it] = 1 }
                val created = RawSegment(
                    text = StringBuilder(cleanUnicode),
                    left = px,
                    top = pyTop,
                    right = pRight,
                    bottom = pyBottom,
                    baselineSum = pos.yDirAdj,
                    fontSizeSum = fontSize,
                    count = 1,
                    boldVotes = if (isBold) 1 else 0,
                    italicVotes = if (isItalic) 1 else 0,
                    symbolMonoVotes = if (isSymbolOrMono) 1 else 0,
                    colorCounts = colorMap
                )
                segments.add(created)
                currentSeg = created
            } else {
                val gap = px - seg.right
                val spaceThreshold = (spaceW * 0.42f).coerceIn(fontSize * 0.10f, fontSize * 0.20f)
                if ((glyph.hadPrecedingSpace || gap > spaceThreshold) &&
                    seg.text.isNotEmpty() &&
                    !seg.text.endsWith(' ')
                ) {
                    seg.text.append(' ')
                }
                seg.text.append(cleanUnicode)
                seg.left = min(seg.left, px)
                seg.top = min(seg.top, pyTop)
                seg.right = max(seg.right, pRight)
                seg.bottom = max(seg.bottom, pyBottom)
                seg.baselineSum += pos.yDirAdj
                seg.fontSizeSum += fontSize
                seg.count += 1
                if (isBold) seg.boldVotes += 1
                if (isItalic) seg.italicVotes += 1
                if (isSymbolOrMono) seg.symbolMonoVotes += 1
                glyph.colorArgb?.let { c -> seg.colorCounts[c] = (seg.colorCounts[c] ?: 0) + 1 }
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
            val isBoldBlock: Boolean,
            val isMarkerOnly: Boolean,
            val hasSameRowSibling: Boolean,
            val colorCounts: MutableMap<Int, Int>
        ) {
            val avgFont: Float get() = fontSizeSum / totalCount
        }

        val bulletStartRegex = Regex("""^\s*(?:[•▪◦●○]|[-–—*]\s|\d{1,3}[.)]\s|[a-zA-Z][.)]\s)""")
        val orderedSegments = segments
            .filter { it.text.toString().isNotBlank() }
            .sortedWith(compareBy<RawSegment> { it.top }.thenBy { it.left })

        val nSeg = orderedSegments.size
        val hasSameRowSibling = BooleanArray(nSeg)
        val hasRightSiblingOnRow = BooleanArray(nSeg)
        val isBulletMarker = BooleanArray(nSeg)

        for (i in 0 until nSeg) {
            val si = orderedSegments[i]
            val segText = si.text.toString().trim()
            var anySameRow = false
            var rightSibling = false
            for (j in 0 until nSeg) {
                if (i == j) continue
                val sj = orderedSegments[j]
                val rowTol = max(si.avgFontSize, sj.avgFontSize) * 0.55f
                if (abs(sj.avgBaseline - si.avgBaseline) <= rowTol) {
                    anySameRow = true
                    if (sj.left > si.right - 2f && (sj.left - si.right) <= si.avgFontSize * 7f) {
                        rightSibling = true
                    }
                }
            }
            hasSameRowSibling[i] = anySameRow
            hasRightSiblingOnRow[i] = rightSibling
            isBulletMarker[i] = PdfLayoutGeometry.isStandaloneBulletMarker(
                text = segText,
                isSymbolOrMonoFont = si.symbolMonoVotes * 2 >= si.count,
                hasRightSiblingOnSameRow = rightSibling
            )
        }

        val activeBlocks = mutableListOf<ActiveBlock>()

        for ((segIdx, seg) in orderedSegments.withIndex()) {
            val segText = seg.text.toString().trim()
            if (segText.isEmpty()) continue
            val segFont = seg.avgFontSize
            val segBold = seg.boldVotes * 2 >= seg.count
            val segStartsBullet = bulletStartRegex.containsMatchIn(segText)
            val segIsMarker = isBulletMarker[segIdx]
            val segHasRowSibling = hasSameRowSibling[segIdx]
            val segNorm = PdfCoordinateMapper.displayRectToNormalized(seg.left, seg.top, seg.right, seg.bottom, dispW, dispH)

            var mergedInto: ActiveBlock? = null
            if (!segStartsBullet && !segIsMarker && !segHasRowSibling) {
                for (i in activeBlocks.indices.reversed()) {
                    val blk = activeBlocks[i]
                    if (blk.hasSameRowSibling || blk.isMarkerOnly) continue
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

                    // Prevent merging two separate columns if previous line is already short and has distinct key/value structure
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
                    for ((c, cnt) in seg.colorCounts) {
                        blk.colorCounts[c] = (blk.colorCounts[c] ?: 0) + cnt
                    }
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
                        isBoldBlock = segBold,
                        isMarkerOnly = segIsMarker,
                        hasSameRowSibling = segHasRowSibling,
                        colorCounts = HashMap(seg.colorCounts)
                    )
                )
            }
        }

        val finalBlocks = mutableListOf<ExtractedTextBlock>()
        for ((blkIdx, blk) in activeBlocks.withIndex()) {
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
            val isCentered = if (blk.isMarkerOnly) {
                false
            } else if (blk.linesText.size >= 2) {
                val maxCenterDiff = blk.lineCenters.maxOf { abs(it - blkCenterX) }
                val maxLeftDiff = blk.lineLefts.maxOf { abs(it - blk.left) }
                maxCenterDiff < avgFont * 1.4f && maxLeftDiff > avgFont * 1.0f
            } else {
                val otherLefts = activeBlocks.indices
                    .filter { j -> j != blkIdx && !activeBlocks[j].isMarkerOnly }
                    .map { j -> activeBlocks[j].left }
                PdfLayoutGeometry.isSingleLineCentered(
                    blockLeft = blk.left,
                    blockRight = blk.right,
                    pageWidth = dispW,
                    avgFontPt = avgFont,
                    hasSameRowSibling = blk.hasSameRowSibling,
                    otherBlockLefts = otherLefts
                )
            }

            finalBlocks.add(
                ExtractedTextBlock(
                    id = "blk_${pageIndex}_${finalBlocks.size}",
                    pageIndex = pageIndex,
                    text = blk.linesText.joinToString("\n"),
                    rect = rect,
                    estimatedFontSizePt = avgFont.coerceIn(5.5f, 48f),
                    isBold = blk.boldVotes * 2 >= blk.totalCount,
                    isItalic = blk.italicVotes * 2 >= blk.totalCount,
                    horizontalAlign = if (isCentered) 1 else 0,
                    textColorArgb = blk.colorCounts.maxByOrNull { it.value }?.key,
                    isMarkerOnly = blk.isMarkerOnly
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

