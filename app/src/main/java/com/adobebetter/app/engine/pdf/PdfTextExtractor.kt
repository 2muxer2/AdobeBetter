package com.adobebetter.app.engine.pdf

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import com.adobebetter.app.data.model.DocumentFileItem
import com.adobebetter.app.data.model.ExtractedTextBlock
import com.adobebetter.app.data.model.NormalizedRect
import com.adobebetter.app.data.model.PdfFontFamily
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
    val hadPrecedingSpace: Boolean,
    val streamIndex: Int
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
                    val refH = max(text.fontSizeInPt, text.heightDir).coerceAtLeast(6f)
                    val hadSpace = (pendingSpace && abs(text.yDirAdj - pendingSpaceY) <= refH * 0.7f) ||
                        raw.first().isWhitespace()
                    pendingSpace = false
                    glyphs.add(CapturedGlyph(text, argb, hadSpace, streamIdx++))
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

    private fun medianFloat(values: List<Float>): Float {
        if (values.isEmpty()) return 0f
        val sorted = values.sorted()
        return sorted[sorted.size / 2]
    }

    private fun glyphRefFontPt(pos: TextPosition): Float {
        val rawPt = pos.fontSizeInPt
        val hDir = pos.heightDir
        return when {
            rawPt > 1f && (hDir <= 1f || (rawPt <= hDir * 2.8f && rawPt >= hDir * 0.55f)) ->
                rawPt.coerceIn(5.5f, 64f)
            hDir > 1f -> (hDir * 1.30f).coerceIn(5.5f, 64f)
            else -> 10f
        }
    }

    private fun groupPositionsLayoutAware(
        glyphs: List<CapturedGlyph>,
        pageIndex: Int,
        dispW: Float,
        dispH: Float,
        imageRects: List<NormalizedRect>
    ): List<ExtractedTextBlock> {
        if (glyphs.isEmpty()) return emptyList()

        // Step A: Cluster glyphs into visual horizontal lines BEFORE splitting into segments
        data class VisualLine(
            val glyphs: MutableList<CapturedGlyph>,
            var baselineSum: Float,
            var refHSum: Float
        ) {
            val avgBaseline: Float get() = baselineSum / glyphs.size
            val avgRefH: Float get() = refHSum / glyphs.size
        }

        val sortedGlyphs = glyphs
            .filter { it.pos.unicode.replace('\u00A0', ' ').trim().isNotEmpty() }
            .sortedWith(
                compareBy<CapturedGlyph> { it.pos.yDirAdj }
                    .thenBy { it.pos.xDirAdj }
                    .thenBy { it.streamIndex }
            )
        if (sortedGlyphs.isEmpty()) return emptyList()

        val visualLines = mutableListOf<VisualLine>()
        for (g in sortedGlyphs) {
            val pos = g.pos
            val refPt = glyphRefFontPt(pos)
            val refH = max(pos.heightDir * 1.15f, refPt).coerceIn(5.5f, 64f)
            var matchedLine: VisualLine? = null
            for (i in (visualLines.size - 1) downTo max(0, visualLines.size - 4)) {
                val vl = visualLines[i]
                val tol = max(vl.avgRefH, refH) * 0.48f
                if (abs(pos.yDirAdj - vl.avgBaseline) <= tol) {
                    matchedLine = vl
                    break
                }
            }
            if (matchedLine != null) {
                matchedLine.glyphs.add(g)
                matchedLine.baselineSum += pos.yDirAdj
                matchedLine.refHSum += refH
            } else {
                visualLines.add(
                    VisualLine(
                        glyphs = mutableListOf(g),
                        baselineSum = pos.yDirAdj,
                        refHSum = refH
                    )
                )
            }
        }

        visualLines.sortBy { it.avgBaseline }
        for (vl in visualLines) {
            vl.glyphs.sortWith(compareBy<CapturedGlyph> { it.pos.xDirAdj }.thenBy { it.streamIndex })
        }

        data class RawSegment(
            val text: StringBuilder,
            var left: Float,
            var top: Float,
            var right: Float,
            var bottom: Float,
            var baselineSum: Float,
            var count: Int,
            var lastStreamIndex: Int,
            val letterRawPts: MutableList<Float>,
            val letterHeights: MutableList<Float>,
            val allRawPts: MutableList<Float>,
            val allHeights: MutableList<Float>,
            var letterCount: Int,
            var boldLetterVotes: Int,
            var italicLetterVotes: Int,
            var boldTotalVotes: Int,
            var italicTotalVotes: Int,
            var sansVotes: Int,
            var serifVotes: Int,
            var monoVotes: Int,
            var symbolMonoVotes: Int,
            val colorCounts: MutableMap<Int, Int>
        ) {
            val avgBaseline: Float get() = baselineSum / count
            val centerX: Float get() = (left + right) / 2f

            fun estFontSize(): Float {
                val pts = if (letterRawPts.isNotEmpty()) letterRawPts else allRawPts
                val hs = if (letterHeights.isNotEmpty()) letterHeights else allHeights
                val medPt = medianFloat(pts)
                val medH = medianFloat(hs)
                return when {
                    medPt <= 1f -> (medH * 1.30f).coerceIn(5.5f, 64f)
                    medH > 1f && (medPt > medH * 2.8f || medPt < medH * 0.55f) -> (medH * 1.30f).coerceIn(5.5f, 64f)
                    else -> medPt.coerceIn(5.5f, 64f)
                }
            }

            fun resolvedFontFamily(): PdfFontFamily = when {
                monoVotes >= sansVotes && monoVotes >= serifVotes && monoVotes > 0 -> PdfFontFamily.MONO
                serifVotes > sansVotes -> PdfFontFamily.SERIF
                else -> PdfFontFamily.SANS
            }

            fun resolvedIsBold(): Boolean {
                return if (letterCount > 4) {
                    boldLetterVotes * 10 >= letterCount * 6
                } else if (letterCount > 0) {
                    boldLetterVotes * 2 >= letterCount
                } else {
                    boldTotalVotes * 2 >= count
                }
            }

            fun resolvedIsPureBold(): Boolean {
                return letterCount > 0 && boldLetterVotes * 10 >= letterCount * 8
            }

            fun resolvedIsItalic(): Boolean {
                return if (letterCount > 4) {
                    italicLetterVotes * 10 >= letterCount * 6
                } else if (letterCount > 0) {
                    italicLetterVotes * 2 >= letterCount
                } else {
                    italicTotalVotes * 2 >= count
                }
            }
        }

        val segments = mutableListOf<RawSegment>()

        // Step B: Walk each visual line left-to-right using lineMedianWordGap so justified prose is never split
        for (vl in visualLines) {
            val lineAvgRefH = vl.avgRefH
            val wordGaps = ArrayList<Float>(vl.glyphs.size)
            for (k in 0 until vl.glyphs.size - 1) {
                val cur = vl.glyphs[k].pos
                val nxt = vl.glyphs[k + 1].pos
                val gap = nxt.xDirAdj - (cur.xDirAdj + cur.widthDirAdj)
                val sw = cur.widthOfSpace.takeIf { it > 0.5f && it < lineAvgRefH * 1.5f } ?: (lineAvgRefH * 0.28f)
                if (gap > sw * 0.35f && gap < lineAvgRefH * 2.2f) {
                    wordGaps.add(gap)
                }
            }
            val lineMedianWordGap = if (wordGaps.size >= 3) medianFloat(wordGaps) else 0f

            var currentSeg: RawSegment? = null
            for (glyph in vl.glyphs) {
                val pos = glyph.pos
                val cleanUnicode = pos.unicode.replace('\u00A0', ' ').trim()
                if (cleanUnicode.isEmpty()) continue

                val px = pos.xDirAdj
                val rawPt = pos.fontSizeInPt
                val hDir = pos.heightDir
                val refPt = glyphRefFontPt(pos)
                val hasLetter = cleanUnicode.any { it.isLetter() }

                val ascent = max(hDir * 1.12f, refPt * 0.90f)
                val descent = max(hDir * 0.30f, refPt * 0.28f)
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
                val glyphFam = PdfLayoutGeometry.classifyPdfFontFamily(
                    fontNameLower = fontName,
                    isSerifFlag = descriptor?.isSerif == true,
                    isFixedPitchFlag = descriptor?.isFixedPitch == true
                )

                val spaceW = pos.widthOfSpace.takeIf { it > 0.5f && it < refPt * 1.5f } ?: (refPt * 0.28f)

                val seg = currentSeg
                val startNewSeg = if (seg == null) {
                    true
                } else {
                    val avgFont = seg.estFontSize()
                    val horizGap = px - seg.right
                    val segPrefix = PdfLayoutGeometry.isShortColumnPrefix(seg.text.toString())

                    val wideGutter = horizGap > max(avgFont * 2.4f, max(24f, lineMedianWordGap * 2.8f))
                    val prefixTab = segPrefix && horizGap > max(avgFont * 1.15f, max(spaceW * 3.0f, 9.5f))
                    val tableGutter = horizGap > max(avgFont * 1.85f, 18f) &&
                        (lineMedianWordGap <= 0f || horizGap > lineMedianWordGap * 2.3f)
                    val majorSizeShift = abs(refPt - avgFont) > max(3.0f, avgFont * 0.35f) &&
                        horizGap > spaceW * 1.5f &&
                        hasLetter

                    wideGutter || prefixTab || tableGutter || majorSizeShift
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
                        count = 1,
                        lastStreamIndex = glyph.streamIndex,
                        letterRawPts = if (hasLetter) mutableListOf(rawPt) else mutableListOf(),
                        letterHeights = if (hasLetter) mutableListOf(hDir) else mutableListOf(),
                        allRawPts = mutableListOf(rawPt),
                        allHeights = mutableListOf(hDir),
                        letterCount = if (hasLetter) 1 else 0,
                        boldLetterVotes = if (hasLetter && isBold) 1 else 0,
                        italicLetterVotes = if (hasLetter && isItalic) 1 else 0,
                        boldTotalVotes = if (isBold) 1 else 0,
                        italicTotalVotes = if (isItalic) 1 else 0,
                        sansVotes = if (glyphFam == PdfFontFamily.SANS) (if (hasLetter) 2 else 1) else 0,
                        serifVotes = if (glyphFam == PdfFontFamily.SERIF) (if (hasLetter) 2 else 1) else 0,
                        monoVotes = if (glyphFam == PdfFontFamily.MONO) (if (hasLetter) 2 else 1) else 0,
                        symbolMonoVotes = if (isSymbolOrMono) 1 else 0,
                        colorCounts = colorMap
                    )
                    segments.add(created)
                    currentSeg = created
                } else {
                    val gap = px - seg.right
                    val wasStreamAdjacent = glyph.streamIndex == seg.lastStreamIndex + 1 ||
                        glyph.streamIndex == seg.lastStreamIndex + 2
                    val spaceThreshold = (spaceW * 0.42f).coerceIn(refPt * 0.10f, refPt * 0.20f)
                    if (((wasStreamAdjacent && glyph.hadPrecedingSpace) || gap > spaceThreshold) &&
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
                    seg.count += 1
                    seg.lastStreamIndex = glyph.streamIndex
                    seg.allRawPts.add(rawPt)
                    seg.allHeights.add(hDir)
                    if (hasLetter) {
                        seg.letterCount += 1
                        seg.letterRawPts.add(rawPt)
                        seg.letterHeights.add(hDir)
                        if (isBold) seg.boldLetterVotes += 1
                        if (isItalic) seg.italicLetterVotes += 1
                    }
                    if (isBold) seg.boldTotalVotes += 1
                    if (isItalic) seg.italicTotalVotes += 1
                    val voteW = if (hasLetter) 2 else 1
                    when (glyphFam) {
                        PdfFontFamily.SANS -> seg.sansVotes += voteW
                        PdfFontFamily.SERIF -> seg.serifVotes += voteW
                        PdfFontFamily.MONO -> seg.monoVotes += voteW
                    }
                    if (isSymbolOrMono) seg.symbolMonoVotes += 1
                    glyph.colorArgb?.let { c -> seg.colorCounts[c] = (seg.colorCounts[c] ?: 0) + 1 }
                }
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
            var lastBaseline: Float,
            var fontSizeSum: Float,
            var totalCount: Int,
            var letterCount: Int,
            var boldLetterVotes: Int,
            var italicLetterVotes: Int,
            var boldTotalVotes: Int,
            var italicTotalVotes: Int,
            var sansVotes: Int,
            var serifVotes: Int,
            var monoVotes: Int,
            val fontFamily: PdfFontFamily,
            val isPureBold: Boolean,
            val isMarkerOnly: Boolean,
            val hasSameRowSibling: Boolean,
            val hasNonMarkerRowSibling: Boolean,
            val colorCounts: MutableMap<Int, Int>
        ) {
            val avgFont: Float get() = fontSizeSum / totalCount

            fun resolvedFontFamily(): PdfFontFamily = when {
                monoVotes >= sansVotes && monoVotes >= serifVotes && monoVotes > 0 -> PdfFontFamily.MONO
                serifVotes > sansVotes -> PdfFontFamily.SERIF
                else -> PdfFontFamily.SANS
            }

            fun resolvedIsBold(): Boolean = when {
                letterCount > 4 -> boldLetterVotes * 10 >= letterCount * 6
                letterCount > 0 -> boldLetterVotes * 2 >= letterCount
                else -> boldTotalVotes * 2 >= totalCount
            }

            fun resolvedIsItalic(): Boolean = when {
                letterCount > 4 -> italicLetterVotes * 10 >= letterCount * 6
                letterCount > 0 -> italicLetterVotes * 2 >= letterCount
                else -> italicTotalVotes * 2 >= totalCount
            }
        }

        val bulletStartRegex = Regex("""^\s*(?:[•▪◦●○]|[-–—*]\s|\d{1,3}[.)]\s|[a-zA-Z][.)]\s)""")
        val orderedSegments = segments
            .filter { it.text.toString().isNotBlank() }
            .sortedWith(compareBy<RawSegment> { it.top }.thenBy { it.left })

        val nSeg = orderedSegments.size
        val segFonts = FloatArray(nSeg) { i -> orderedSegments[i].estFontSize() }
        val isBulletMarker = BooleanArray(nSeg)
        val hasSameRowSibling = BooleanArray(nSeg)
        val hasNonMarkerRowSibling = BooleanArray(nSeg)
        val hasLeftBulletMarker = BooleanArray(nSeg)

        // Pass 1: Detect standalone bullet markers by checking right-side neighbors
        for (i in 0 until nSeg) {
            val si = orderedSegments[i]
            val segText = si.text.toString().trim()
            var rightSibling = false
            for (j in 0 until nSeg) {
                if (i == j) continue
                val sj = orderedSegments[j]
                val rowTol = max(segFonts[i], segFonts[j]) * 0.55f
                if (abs(sj.avgBaseline - si.avgBaseline) <= rowTol) {
                    if (sj.left > si.right - 2f && (sj.left - si.right) <= segFonts[i] * 7f) {
                        rightSibling = true
                        break
                    }
                }
            }
            isBulletMarker[i] = PdfLayoutGeometry.isStandaloneBulletMarker(
                text = segText,
                isSymbolOrMonoFont = si.symbolMonoVotes * 2 >= si.count,
                hasRightSiblingOnSameRow = rightSibling
            )
        }

        // Pass 2: Distinguish multi-column table rows from single bullet items preceded by a marker
        for (i in 0 until nSeg) {
            val si = orderedSegments[i]
            var anySameRow = false
            var nonMarkerSibling = false
            var leftMarker = false
            for (j in 0 until nSeg) {
                if (i == j) continue
                val sj = orderedSegments[j]
                val rowTol = max(segFonts[i], segFonts[j]) * 0.55f
                if (abs(sj.avgBaseline - si.avgBaseline) <= rowTol) {
                    anySameRow = true
                    if (!isBulletMarker[j]) {
                        nonMarkerSibling = true
                    } else if (sj.left < si.left && (si.left - sj.right) <= segFonts[i] * 7f) {
                        leftMarker = true
                    }
                }
            }
            hasSameRowSibling[i] = anySameRow
            hasNonMarkerRowSibling[i] = nonMarkerSibling
            hasLeftBulletMarker[i] = leftMarker
        }

        val activeBlocks = mutableListOf<ActiveBlock>()

        for ((segIdx, seg) in orderedSegments.withIndex()) {
            val segText = seg.text.toString().trim()
            if (segText.isEmpty()) continue
            val segFont = segFonts[segIdx]
            val segFam = seg.resolvedFontFamily()
            val segPureBold = seg.resolvedIsPureBold()
            val segStartsBullet = bulletStartRegex.containsMatchIn(segText)
            val segIsMarker = isBulletMarker[segIdx]
            val segHasNonMarkerRowSibling = hasNonMarkerRowSibling[segIdx]
            val segHasLeftMarker = hasLeftBulletMarker[segIdx]
            val segNorm = PdfCoordinateMapper.displayRectToNormalized(seg.left, seg.top, seg.right, seg.bottom, dispW, dispH)

            var mergedInto: ActiveBlock? = null
            if (!segStartsBullet && !segIsMarker && !segHasNonMarkerRowSibling && !segHasLeftMarker) {
                for (i in activeBlocks.indices.reversed()) {
                    val blk = activeBlocks[i]
                    if (blk.hasNonMarkerRowSibling || blk.isMarkerOnly) continue
                    val avgFont = blk.avgFont
                    val verticalGap = seg.top - blk.bottom
                    if (verticalGap > avgFont * 1.05f) break

                    if (verticalGap < -avgFont * 0.35f) continue
                    if ((seg.avgBaseline - blk.lastBaseline) > avgFont * 1.95f) continue
                    if (abs(segFont - avgFont) > 1.8f) continue
                    if (segFam != blk.fontFamily) continue

                    val prevLine = blk.linesText.last().trim()
                    if (blk.isPureBold != segPureBold) {
                        if (segPureBold) continue
                        val prevWidth = blk.right - blk.left
                        val endsLikeHeading = prevLine.endsWith(':') ||
                            prevLine.endsWith('.') ||
                            prevLine.endsWith('!') ||
                            prevLine.endsWith('?') ||
                            prevWidth < dispW * 0.55f
                        if (endsLikeHeading) continue
                    }

                    val refLeft = if (blk.linesText.size >= 2) blk.lineLefts.last() else blk.left
                    val blkCenterX = (blk.left + blk.right) / 2f
                    val sameLeftCol = abs(seg.left - refLeft) <= max(avgFont * 2.2f, 18f)
                    val firstLineIndented = blk.linesText.size == 1 &&
                        seg.left < blk.left &&
                        (blk.left - seg.left) <= avgFont * 4.5f &&
                        blk.right >= seg.right - avgFont * 4.5f
                    val sameCenterCol = abs(seg.centerX - blkCenterX) <= max(avgFont * 2.2f, 18f) &&
                        (seg.right - seg.left) > avgFont * 2f &&
                        (blk.right - blk.left) > avgFont * 2f
                    if (!sameLeftCol && !firstLineIndented && !sameCenterCol) continue

                    // Prevent merging two separate columns if previous line is already short and has distinct key/value structure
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
                    blk.lastBaseline = seg.avgBaseline
                    blk.fontSizeSum += segFont * seg.count
                    blk.totalCount += seg.count
                    blk.letterCount += seg.letterCount
                    blk.boldLetterVotes += seg.boldLetterVotes
                    blk.italicLetterVotes += seg.italicLetterVotes
                    blk.boldTotalVotes += seg.boldTotalVotes
                    blk.italicTotalVotes += seg.italicTotalVotes
                    blk.sansVotes += seg.sansVotes
                    blk.serifVotes += seg.serifVotes
                    blk.monoVotes += seg.monoVotes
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
                        lastBaseline = seg.avgBaseline,
                        fontSizeSum = segFont * seg.count,
                        totalCount = seg.count,
                        letterCount = seg.letterCount,
                        boldLetterVotes = seg.boldLetterVotes,
                        italicLetterVotes = seg.italicLetterVotes,
                        boldTotalVotes = seg.boldTotalVotes,
                        italicTotalVotes = seg.italicTotalVotes,
                        sansVotes = seg.sansVotes,
                        serifVotes = seg.serifVotes,
                        monoVotes = seg.monoVotes,
                        fontFamily = segFam,
                        isPureBold = segPureBold,
                        isMarkerOnly = segIsMarker,
                        hasSameRowSibling = hasSameRowSibling[segIdx],
                        hasNonMarkerRowSibling = segHasNonMarkerRowSibling,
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
                    isBold = blk.resolvedIsBold(),
                    isItalic = blk.resolvedIsItalic(),
                    horizontalAlign = if (isCentered) 1 else 0,
                    textColorArgb = blk.colorCounts.maxByOrNull { it.value }?.key,
                    isMarkerOnly = blk.isMarkerOnly,
                    fontFamily = blk.resolvedFontFamily()
                )
            )
        }
        return PdfLayoutGeometry.harmonizeExtractedFontSizes(finalBlocks)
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

