package com.adobebetter.app.engine.pdf

import com.adobebetter.app.data.model.ExtractedTextBlock
import com.adobebetter.app.data.model.NormalizedRect
import com.adobebetter.app.data.model.PdfFontFamily
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

data class GlyphInput(
    val unicode: String,
    val x: Float,
    val y: Float,
    val width: Float,
    val height: Float,
    val yScale: Float,
    val xScale: Float,
    val rawFontSizePt: Float,
    val widthOfSpace: Float,
    val fontFamily: PdfFontFamily,
    val isBold: Boolean,
    val isItalic: Boolean,
    val isSymbolOrMono: Boolean,
    val colorArgb: Int?,
    val hadPrecedingSpace: Boolean,
    val streamIndex: Int
)

object PdfTextLayoutBuilder {

    fun expandPdfLigatures(text: String): String {
        return text
            .replace('\u00A0', ' ')
            .replace("ﬁ", "fi")
            .replace("ﬂ", "fl")
            .replace("ﬀ", "ff")
            .replace("ﬃ", "ffi")
            .replace("ﬄ", "ffl")
    }

    fun resolveGlyphFontSize(
        yScale: Float,
        xScale: Float,
        rawFontSizePt: Float,
        height: Float,
        pageScale: Float
    ): Float {
        val safeScale = pageScale.coerceIn(0.15f, 30f)
        val minPt = 4.5f * safeScale
        val maxPt = 96.0f * safeScale
        val renderedScale = max(
            if (yScale.isFinite()) abs(yScale) else 0f,
            if (xScale.isFinite()) abs(xScale) else 0f
        )
        val hDir = if (height.isFinite() && height > 0f) height else 0f
        val rawPt = if (rawFontSizePt.isFinite() && rawFontSizePt > 0f) rawFontSizePt else 0f
        val minPlausibleScale = 1.0f * safeScale
        val minPlausibleHeight = 1.0f * safeScale

        return when {
            renderedScale > minPlausibleScale &&
                (hDir <= minPlausibleHeight || (renderedScale <= hDir * 2.8f && renderedScale >= hDir * 0.50f)) ->
                renderedScale.coerceIn(minPt, maxPt)
            hDir > minPlausibleHeight -> (hDir * 1.30f).coerceIn(minPt, maxPt)
            rawPt > minPlausibleScale -> rawPt.coerceIn(minPt, maxPt)
            renderedScale > 0.5f -> renderedScale.coerceIn(minPt, maxPt)
            else -> (10.0f * safeScale).coerceIn(minPt, maxPt)
        }
    }

    private fun estimateFallbackGlyphWidth(cleanText: String, resolvedPt: Float): Float {
        if (cleanText.isEmpty()) return 0.25f * resolvedPt
        var sum = 0f
        for (ch in cleanText) {
            sum += when (ch) {
                'i', 'I', 'l', '1', '|', '!', '.', ',', ';', ':', '\'', '`' -> 0.25f * resolvedPt
                'f', 'j', 'r', 't', '-', '(', ')', '[', ']' -> 0.34f * resolvedPt
                'm', 'w', 'M', 'W', 'Ш', 'Щ', 'Ж', 'Ю', 'Ф', 'ш', 'щ', 'ж', 'ю', 'ф' -> 0.78f * resolvedPt
                else -> if (ch.isWhitespace()) 0.26f * resolvedPt else 0.50f * resolvedPt
            }
        }
        return sum.coerceAtLeast(0.15f * resolvedPt)
    }

    private fun medianFloat(values: List<Float>): Float {
        if (values.isEmpty()) return 0f
        val sorted = values.sorted()
        return sorted[sorted.size / 2]
    }

    private data class ResolvedGlyph(
        val input: GlyphInput,
        val cleanText: String,
        val resolvedPt: Float,
        var effW: Float,
        var isBoldMerged: Boolean
    )

    private data class VisualLine(
        val items: MutableList<ResolvedGlyph>,
        var baselineSum: Float,
        var refHSum: Float
    ) {
        val avgBaseline: Float get() = baselineSum / items.size
        val avgRefH: Float get() = refHSum / items.size
    }

    private data class RawSegment(
        val text: StringBuilder,
        var left: Float,
        var top: Float,
        var right: Float,
        var bottom: Float,
        var baselineSum: Float,
        var count: Int,
        var lastStreamIndex: Int,
        val letterResolvedPts: MutableList<Float>,
        val allResolvedPts: MutableList<Float>,
        var letterCount: Int,
        var boldLetterVotes: Int,
        var italicLetterVotes: Int,
        var boldTotalVotes: Int,
        var italicTotalVotes: Int,
        var sansVotes: Int,
        var serifVotes: Int,
        var monoVotes: Int,
        var symbolMonoVotes: Int,
        val colorCounts: MutableMap<Int, Int>,
        var lineIntraCharGap: Float
    ) {
        val avgBaseline: Float get() = baselineSum / count
        val centerX: Float get() = (left + right) / 2f

        fun estFontSize(safeScale: Float): Float {
            val pts = if (letterResolvedPts.isNotEmpty()) letterResolvedPts else allResolvedPts
            return medianFloat(pts).coerceIn(4.5f * safeScale, 96f * safeScale)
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

    private data class ActiveBlock(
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
        val hasTableRowSibling: Boolean,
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

    fun buildBlocks(
        glyphs: List<GlyphInput>,
        pageIndex: Int,
        dispW: Float,
        dispH: Float,
        imageRects: List<NormalizedRect>,
        userUnit: Float = 1f
    ): List<ExtractedTextBlock> {
        if (glyphs.isEmpty()) return emptyList()

        val safeDispW = dispW.coerceAtLeast(1f)
        val safeDispH = dispH.coerceAtLeast(1f)
        val safeScale = (min(safeDispW, safeDispH) / 595f).coerceIn(0.15f, 30f)
        val safeUserUnit = if (userUnit.isFinite() && userUnit > 0.01f) userUnit else 1f
        val effDisplayScale = (min(safeDispW * safeUserUnit, safeDispH * safeUserUnit) / 595f).coerceIn(0.15f, 30f)

        val candidates = ArrayList<ResolvedGlyph>(glyphs.size)
        for (g in glyphs) {
            if (!g.x.isFinite() || !g.y.isFinite()) continue
            val clean = expandPdfLigatures(g.unicode).trim()
            if (clean.isEmpty()) continue
            val resolvedPt = resolveGlyphFontSize(
                yScale = g.yScale,
                xScale = g.xScale,
                rawFontSizePt = g.rawFontSizePt,
                height = g.height,
                pageScale = safeScale
            )
            candidates.add(
                ResolvedGlyph(
                    input = g,
                    cleanText = clean,
                    resolvedPt = resolvedPt,
                    effW = 0f,
                    isBoldMerged = g.isBold
                )
            )
        }
        if (candidates.isEmpty()) return emptyList()

        // Step A: Cluster glyphs into visual horizontal lines BEFORE segmenting
        candidates.sortWith(
            compareBy<ResolvedGlyph> { it.input.y }
                .thenBy { it.input.x }
                .thenBy { it.input.streamIndex }
        )

        val visualLines = mutableListOf<VisualLine>()
        for (rg in candidates) {
            val hDir = if (rg.input.height.isFinite() && rg.input.height > 0f) rg.input.height else 0f
            val refH = max(hDir * 1.15f, rg.resolvedPt).coerceIn(4.5f * safeScale, 96f * safeScale)
            var matchedLine: VisualLine? = null
            for (i in (visualLines.size - 1) downTo max(0, visualLines.size - 4)) {
                val vl = visualLines[i]
                val tol = max(vl.avgRefH, refH) * 0.48f
                if (abs(rg.input.y - vl.avgBaseline) <= tol) {
                    matchedLine = vl
                    break
                }
            }
            if (matchedLine != null) {
                matchedLine.items.add(rg)
                matchedLine.baselineSum += rg.input.y
                matchedLine.refHSum += refH
            } else {
                visualLines.add(
                    VisualLine(
                        items = mutableListOf(rg),
                        baselineSum = rg.input.y,
                        refHSum = refH
                    )
                )
            }
        }

        visualLines.sortBy { it.avgBaseline }
        for (vl in visualLines) {
            vl.items.sortWith(compareBy<ResolvedGlyph> { it.input.x }.thenBy { it.input.streamIndex })
        }

        // Step A2: Resolve plausible widths + deduplicate fake-bold double-struck glyphs
        for (vl in visualLines) {
            val rawList = vl.items
            for (idx in rawList.indices) {
                val cur = rawList[idx]
                val charCount = cur.cleanText.length.coerceAtLeast(1)
                val rawW = if (cur.input.width.isFinite()) cur.input.width else 0f
                val minPlausibleW = 0.08f * cur.resolvedPt * charCount
                val maxPlausibleW = 1.65f * cur.resolvedPt * charCount
                val estW = estimateFallbackGlyphWidth(cur.cleanText, cur.resolvedPt)

                cur.effW = when {
                    rawW >= minPlausibleW && rawW <= maxPlausibleW -> rawW
                    rawW > maxPlausibleW -> maxPlausibleW
                    else -> {
                        var nextDistinctX: Float? = null
                        for (k in (idx + 1) until rawList.size) {
                            val nxt = rawList[k]
                            val dx = nxt.input.x - cur.input.x
                            val isFakeBoldTwin = nxt.cleanText == cur.cleanText &&
                                abs(nxt.input.y - cur.input.y) <= cur.resolvedPt * 0.12f &&
                                dx <= cur.resolvedPt * 0.12f
                            if (!isFakeBoldTwin && dx > 0f) {
                                nextDistinctX = nxt.input.x
                                break
                            }
                        }
                        if (nextDistinctX != null && (nextDistinctX - cur.input.x) < estW * 1.15f) {
                            min(estW, (nextDistinctX - cur.input.x) * 0.95f)
                                .coerceAtLeast(0.12f * cur.resolvedPt)
                        } else {
                            estW
                        }
                    }
                }
            }

            val deduped = ArrayList<ResolvedGlyph>(rawList.size)
            for (cur in rawList) {
                val prev = deduped.lastOrNull()
                if (prev != null &&
                    cur.cleanText == prev.cleanText &&
                    abs(cur.input.x - prev.input.x) <= min(prev.effW * 0.45f, cur.resolvedPt * 0.15f) &&
                    abs(cur.input.y - prev.input.y) <= cur.resolvedPt * 0.12f
                ) {
                    prev.isBoldMerged = true
                    prev.effW = max(prev.effW, (cur.input.x + cur.effW) - prev.input.x)
                } else {
                    deduped.add(cur)
                }
            }
            vl.items.clear()
            vl.items.addAll(deduped)
        }

        val initialSegments = mutableListOf<RawSegment>()

        // Step B: Walk each visual line left-to-right using tracked-spacing + word-gap statistics
        for (vl in visualLines) {
            if (vl.items.isEmpty()) continue
            val lineAvgRefH = vl.avgRefH
            val interGaps = FloatArray(max(0, vl.items.size - 1))
            val smallGaps = ArrayList<Float>()
            val wordGaps = ArrayList<Float>()

            for (k in 0 until vl.items.size - 1) {
                val cur = vl.items[k]
                val nxt = vl.items[k + 1]
                val gap = nxt.input.x - (cur.input.x + cur.effW)
                interGaps[k] = gap
                val sw = cur.input.widthOfSpace
                    .takeIf { it.isFinite() && it > lineAvgRefH * 0.14f && it < lineAvgRefH * 1.5f }
                    ?: (lineAvgRefH * 0.28f)
                if (gap >= 0f &&
                    gap < min(lineAvgRefH * 0.32f, sw * 0.92f) &&
                    !nxt.input.hadPrecedingSpace
                ) {
                    smallGaps.add(gap)
                }
            }
            val intraCharGap = if (smallGaps.size >= 3) {
                val sortedSmall = smallGaps.sorted()
                sortedSmall[sortedSmall.size / 4]
            } else {
                0f
            }

            for (k in 0 until interGaps.size) {
                val cur = vl.items[k]
                val gap = interGaps[k]
                val sw = cur.input.widthOfSpace
                    .takeIf { it.isFinite() && it > lineAvgRefH * 0.14f && it < lineAvgRefH * 1.5f }
                    ?: (lineAvgRefH * 0.28f)
                if (gap > max(sw * 0.35f, intraCharGap * 1.6f) && gap < lineAvgRefH * 2.2f) {
                    wordGaps.add(gap)
                }
            }
            val lineMedianWordGap = if (wordGaps.size >= 3) medianFloat(wordGaps) else 0f

            var currentSeg: RawSegment? = null
            for (rg in vl.items) {
                val inp = rg.input
                val cleanUnicode = rg.cleanText
                val px = inp.x
                val hDir = if (inp.height.isFinite() && inp.height > 0f) inp.height else 0f
                val refPt = rg.resolvedPt
                val hasLetter = cleanUnicode.any { it.isLetter() }

                val ascent = max(hDir * 1.12f, refPt * 0.90f)
                val descent = max(hDir * 0.30f, refPt * 0.28f)
                val pyTop = inp.y - ascent
                val pyBottom = inp.y + descent
                val pRight = px + rg.effW

                val isBold = rg.isBoldMerged
                val isItalic = inp.isItalic
                val isSymbolOrMono = inp.isSymbolOrMono
                val glyphFam = inp.fontFamily

                val spaceW = inp.widthOfSpace
                    .takeIf { it.isFinite() && it > refPt * 0.14f && it < refPt * 1.5f }
                    ?: (refPt * 0.28f)

                val seg = currentSeg
                val startNewSeg = if (seg == null) {
                    true
                } else {
                    val avgFont = seg.estFontSize(safeScale)
                    val horizGap = px - seg.right
                    val segTextStr = seg.text.toString()
                    val segTrim = segTextStr.trim()
                    val segPrefix = PdfLayoutGeometry.isShortColumnPrefix(segTextStr)

                    val wideGutter = horizGap > max(avgFont * 2.4f, max(24f * safeScale, lineMedianWordGap * 2.8f))
                    val isSingleLetterWord = segTrim.length == 1 && segTrim[0].isLetter()
                    val prefixTab = segPrefix &&
                        horizGap > max(avgFont * 1.15f, max(spaceW * 3.0f, 9.5f * safeScale)) &&
                        (!isSingleLetterWord || lineMedianWordGap <= 0f || horizGap > lineMedianWordGap * 1.6f)
                    val tableGutter = horizGap > max(avgFont * 1.85f, 18f * safeScale) &&
                        (lineMedianWordGap <= 0f || horizGap > lineMedianWordGap * 2.3f)
                    val majorSizeShift = abs(refPt - avgFont) > max(3.0f * safeScale, avgFont * 0.35f) &&
                        horizGap > max(spaceW * 1.8f, avgFont * 0.65f) &&
                        hasLetter

                    wideGutter || prefixTab || tableGutter || majorSizeShift
                }

                if (startNewSeg || seg == null) {
                    val colorMap = HashMap<Int, Int>(2)
                    inp.colorArgb?.let { colorMap[it] = 1 }
                    val created = RawSegment(
                        text = StringBuilder(cleanUnicode),
                        left = px,
                        top = pyTop,
                        right = pRight,
                        bottom = pyBottom,
                        baselineSum = inp.y,
                        count = 1,
                        lastStreamIndex = inp.streamIndex,
                        letterResolvedPts = if (hasLetter) mutableListOf(refPt) else mutableListOf(),
                        allResolvedPts = mutableListOf(refPt),
                        letterCount = if (hasLetter) 1 else 0,
                        boldLetterVotes = if (hasLetter && isBold) 1 else 0,
                        italicLetterVotes = if (hasLetter && isItalic) 1 else 0,
                        boldTotalVotes = if (isBold) 1 else 0,
                        italicTotalVotes = if (isItalic) 1 else 0,
                        sansVotes = if (glyphFam == PdfFontFamily.SANS) (if (hasLetter) 2 else 1) else 0,
                        serifVotes = if (glyphFam == PdfFontFamily.SERIF) (if (hasLetter) 2 else 1) else 0,
                        monoVotes = if (glyphFam == PdfFontFamily.MONO) (if (hasLetter) 2 else 1) else 0,
                        symbolMonoVotes = if (isSymbolOrMono) 1 else 0,
                        colorCounts = colorMap,
                        lineIntraCharGap = intraCharGap
                    )
                    initialSegments.add(created)
                    currentSeg = created
                } else {
                    val gap = px - seg.right
                    val wasStreamAdjacent = inp.streamIndex == seg.lastStreamIndex + 1 ||
                        inp.streamIndex == seg.lastStreamIndex + 2
                    val baseSpaceThreshold = (spaceW * 0.42f).coerceIn(refPt * 0.10f, refPt * 0.22f)
                    val effectiveSpaceThreshold = max(baseSpaceThreshold, intraCharGap * 1.85f)
                    if (((wasStreamAdjacent && inp.hadPrecedingSpace) || gap > effectiveSpaceThreshold) &&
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
                    seg.baselineSum += inp.y
                    seg.count += 1
                    seg.lastStreamIndex = inp.streamIndex
                    seg.allResolvedPts.add(refPt)
                    if (hasLetter) {
                        seg.letterCount += 1
                        seg.letterResolvedPts.add(refPt)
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
                    inp.colorArgb?.let { c -> seg.colorCounts[c] = (seg.colorCounts[c] ?: 0) + 1 }
                }
            }
        }

        // Step B2: Post-segmentation horizontal row re-merge safety net
        val rowGroups = mutableListOf<MutableList<RawSegment>>()
        for (seg in initialSegments.sortedWith(compareBy<RawSegment> { it.avgBaseline }.thenBy { it.left })) {
            val fSeg = seg.estFontSize(safeScale)
            var targetRow: MutableList<RawSegment>? = null
            for (i in (rowGroups.size - 1) downTo max(0, rowGroups.size - 4)) {
                val grp = rowGroups[i]
                val rep = grp.first()
                val fRep = rep.estFontSize(safeScale)
                if (abs(seg.avgBaseline - rep.avgBaseline) <= max(fSeg, fRep) * 0.48f) {
                    targetRow = grp
                    break
                }
            }
            if (targetRow != null) {
                targetRow.add(seg)
            } else {
                rowGroups.add(mutableListOf(seg))
            }
        }

        val segments = ArrayList<RawSegment>(initialSegments.size)
        for (row in rowGroups) {
            row.sortBy { it.left }
            var acc: RawSegment? = null
            for (cur in row) {
                val prev = acc
                if (prev == null) {
                    acc = cur
                    segments.add(cur)
                } else {
                    val fPrev = prev.estFontSize(safeScale)
                    val fCur = cur.estFontSize(safeScale)
                    val avgF = (fPrev + fCur) / 2f
                    val gap = cur.left - prev.right
                    val prevIsTabbedPrefix = PdfLayoutGeometry.isShortColumnPrefix(prev.text.toString()) &&
                        gap > avgF * 0.65f
                    val rowIntraGap = max(prev.lineIntraCharGap, cur.lineIntraCharGap)
                    if (!prevIsTabbedPrefix &&
                        gap >= -avgF * 0.45f &&
                        gap <= max(avgF * 0.95f, 7.5f * safeScale) &&
                        abs(fPrev - fCur) <= max(avgF * 0.35f, 3.0f * safeScale)
                    ) {
                        val needsSpace = gap > max(avgF * 0.16f, rowIntraGap * 1.4f) &&
                            prev.text.isNotEmpty() &&
                            !prev.text.endsWith(' ') &&
                            cur.text.isNotEmpty() &&
                            !cur.text.startsWith(' ')
                        if (needsSpace) {
                            prev.text.append(' ')
                        }
                        prev.text.append(cur.text)
                        prev.left = min(prev.left, cur.left)
                        prev.top = min(prev.top, cur.top)
                        prev.right = max(prev.right, cur.right)
                        prev.bottom = max(prev.bottom, cur.bottom)
                        prev.baselineSum += cur.baselineSum
                        prev.count += cur.count
                        prev.lastStreamIndex = max(prev.lastStreamIndex, cur.lastStreamIndex)
                        prev.letterResolvedPts.addAll(cur.letterResolvedPts)
                        prev.allResolvedPts.addAll(cur.allResolvedPts)
                        prev.letterCount += cur.letterCount
                        prev.boldLetterVotes += cur.boldLetterVotes
                        prev.italicLetterVotes += cur.italicLetterVotes
                        prev.boldTotalVotes += cur.boldTotalVotes
                        prev.italicTotalVotes += cur.italicTotalVotes
                        prev.sansVotes += cur.sansVotes
                        prev.serifVotes += cur.serifVotes
                        prev.monoVotes += cur.monoVotes
                        prev.symbolMonoVotes += cur.symbolMonoVotes
                        for ((c, cnt) in cur.colorCounts) {
                            prev.colorCounts[c] = (prev.colorCounts[c] ?: 0) + cnt
                        }
                    } else {
                        acc = cur
                        segments.add(cur)
                    }
                }
            }
        }

        // Ignore full-page background graphics when checking whether text collides with embedded images
        val nonBgImages = imageRects.filter { it.width * it.height < 0.70f }

        val bulletStartRegex = Regex("""^\s*(?:[•▪◦●○]|[-–—*]\s|\d{1,3}[.)]\s|[a-zA-Z][.)]\s)""")
        val orderedSegments = segments
            .filter { it.text.toString().isNotBlank() }
            .sortedWith(compareBy<RawSegment> { it.top }.thenBy { it.left })

        val nSeg = orderedSegments.size
        val segFonts = FloatArray(nSeg) { i -> orderedSegments[i].estFontSize(safeScale) }
        val isBulletMarker = BooleanArray(nSeg)
        val hasSameRowSibling = BooleanArray(nSeg)
        val hasTableRowSibling = BooleanArray(nSeg)
        val hasLeftBulletMarker = BooleanArray(nSeg)

        // Step C (Pass 1): Strict standalone bullet marker detection
        for (i in 0 until nSeg) {
            val si = orderedSegments[i]
            val segText = si.text.toString().trim()
            var leftSibling = false
            var rightSibling = false
            var minRightGap = Float.MAX_VALUE
            for (j in 0 until nSeg) {
                if (i == j) continue
                val sj = orderedSegments[j]
                val rowTol = max(segFonts[i], segFonts[j]) * 0.55f
                if (abs(sj.avgBaseline - si.avgBaseline) <= rowTol) {
                    if (sj.right < si.left + 2f * safeScale && (si.left - sj.right) <= safeDispW * 0.50f) {
                        leftSibling = true
                    }
                    if (sj.left > si.right - 2f * safeScale && (sj.left - si.right) <= segFonts[i] * 7f) {
                        rightSibling = true
                        minRightGap = min(minRightGap, sj.left - si.right)
                    }
                }
            }
            val hasBulletTabGap = rightSibling && minRightGap >= max(segFonts[i] * 0.60f, 5.0f * safeScale)
            isBulletMarker[i] = PdfLayoutGeometry.isStandaloneBulletMarker(
                text = segText,
                isSymbolOrMonoFont = si.symbolMonoVotes * 2 >= si.count,
                hasRightSiblingOnSameRow = rightSibling,
                hasLeftSiblingOnSameRow = leftSibling,
                hasBulletTabGapToRight = hasBulletTabGap
            )
        }

        // Step D (Pass 2): Distinguish multi-column table cells from two-column prose + far-side badges
        for (i in 0 until nSeg) {
            val si = orderedSegments[i]
            val siWidth = si.right - si.left
            val isNarrowCell = siWidth < safeDispW * 0.30f
            var anySameRow = false
            var tableSibling = false
            var leftMarker = false
            for (j in 0 until nSeg) {
                if (i == j) continue
                val sj = orderedSegments[j]
                val rowTol = max(segFonts[i], segFonts[j]) * 0.55f
                if (abs(sj.avgBaseline - si.avgBaseline) <= rowTol) {
                    anySameRow = true
                    val horizDist = max(0f, max(sj.left - si.right, si.left - sj.right))
                    if (!isBulletMarker[j] && isNarrowCell && horizDist < safeDispW * 0.25f) {
                        tableSibling = true
                    } else if (isBulletMarker[j] && sj.left < si.left && (si.left - sj.right) <= segFonts[i] * 7f) {
                        leftMarker = true
                    }
                }
            }
            hasSameRowSibling[i] = anySameRow
            hasTableRowSibling[i] = tableSibling
            hasLeftBulletMarker[i] = leftMarker
        }

        // Step E: Merge wrapped lines into coherent paragraph blocks
        val activeBlocks = mutableListOf<ActiveBlock>()
        for ((segIdx, seg) in orderedSegments.withIndex()) {
            val segText = seg.text.toString().trim()
            if (segText.isEmpty()) continue
            val segFont = segFonts[segIdx]
            val segFam = seg.resolvedFontFamily()
            val segPureBold = seg.resolvedIsPureBold()
            val segStartsBullet = bulletStartRegex.containsMatchIn(segText)
            val segIsMarker = isBulletMarker[segIdx]
            val segHasTableSibling = hasTableRowSibling[segIdx]
            val segHasLeftMarker = hasLeftBulletMarker[segIdx]
            val segNorm = PdfCoordinateMapper.displayRectToNormalized(seg.left, seg.top, seg.right, seg.bottom, safeDispW, safeDispH)

            var mergedInto: ActiveBlock? = null
            if (!segStartsBullet && !segIsMarker && !segHasTableSibling && !segHasLeftMarker) {
                for (i in activeBlocks.indices.reversed()) {
                    val blk = activeBlocks[i]
                    if (blk.hasTableRowSibling || blk.isMarkerOnly) continue
                    val avgFont = blk.avgFont
                    val verticalGap = seg.top - blk.bottom
                    if (verticalGap > avgFont * 1.05f) break

                    if (verticalGap < -avgFont * 0.35f) continue
                    if ((seg.avgBaseline - blk.lastBaseline) > avgFont * 1.95f) continue
                    if (abs(segFont - avgFont) > 1.8f * safeScale) continue
                    if (segFam != blk.fontFamily) continue

                    val prevLine = blk.linesText.last().trim()
                    if (blk.isPureBold != segPureBold) {
                        if (segPureBold) continue
                        val prevWidth = blk.right - blk.left
                        val endsLikeHeading = prevLine.endsWith(':') ||
                            prevLine.endsWith('.') ||
                            prevLine.endsWith('!') ||
                            prevLine.endsWith('?') ||
                            prevWidth < safeDispW * 0.55f
                        if (endsLikeHeading) continue
                    }

                    val refLeft = if (blk.linesText.size >= 2) blk.lineLefts.last() else blk.left
                    val blkCenterX = (blk.left + blk.right) / 2f
                    val sameLeftCol = abs(seg.left - refLeft) <= max(avgFont * 2.2f, 18f * safeScale)
                    val firstLineIndented = blk.linesText.size == 1 &&
                        seg.left < blk.left &&
                        (blk.left - seg.left) <= avgFont * 4.5f &&
                        blk.right >= seg.right - avgFont * 4.5f
                    val sameCenterCol = abs(seg.centerX - blkCenterX) <= max(avgFont * 2.2f, 18f * safeScale) &&
                        (seg.right - seg.left) > avgFont * 2f &&
                        (blk.right - blk.left) > avgFont * 2f
                    if (!sameLeftCol && !firstLineIndented && !sameCenterCol) continue

                    if (prevLine.length < 28 && segText.contains(':') && !prevLine.contains(':')) continue

                    val uLeft = min(blk.left, seg.left)
                    val uTop = min(blk.top, seg.top)
                    val uRight = max(blk.right, seg.right)
                    val uBottom = max(blk.bottom, seg.bottom)
                    val unionNorm = PdfCoordinateMapper.displayRectToNormalized(uLeft, uTop, uRight, uBottom, safeDispW, safeDispH)
                    val blkNorm = PdfCoordinateMapper.displayRectToNormalized(blk.left, blk.top, blk.right, blk.bottom, safeDispW, safeDispH)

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
                        hasTableRowSibling = segHasTableSibling,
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
                displayedWidthPt = safeDispW,
                displayedHeightPt = safeDispH
            )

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
                    pageWidth = safeDispW,
                    avgFontPt = avgFont,
                    hasSameRowSibling = blk.hasSameRowSibling,
                    otherBlockLefts = otherLefts
                )
            }

            val scaledFontPt = (avgFont * safeUserUnit)
                .coerceIn(4.5f * effDisplayScale, 72.0f * effDisplayScale)

            finalBlocks.add(
                ExtractedTextBlock(
                    id = "blk_${pageIndex}_${finalBlocks.size}",
                    pageIndex = pageIndex,
                    text = blk.linesText.joinToString("\n"),
                    rect = rect,
                    estimatedFontSizePt = scaledFontPt,
                    isBold = blk.resolvedIsBold(),
                    isItalic = blk.resolvedIsItalic(),
                    horizontalAlign = if (isCentered) 1 else 0,
                    textColorArgb = blk.colorCounts.maxByOrNull { it.value }?.key,
                    isMarkerOnly = blk.isMarkerOnly,
                    fontFamily = blk.resolvedFontFamily()
                )
            )
        }

        return PdfLayoutGeometry.harmonizeExtractedFontSizes(finalBlocks, pageScale = effDisplayScale)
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
}
