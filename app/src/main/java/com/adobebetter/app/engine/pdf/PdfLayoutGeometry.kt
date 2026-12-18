package com.adobebetter.app.engine.pdf

import com.adobebetter.app.data.model.ExtractedTextBlock
import com.adobebetter.app.data.model.NormalizedRect
import com.adobebetter.app.data.model.PdfFontFamily
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

data class FittedBlockMetric(
    val id: String,
    val groupSignature: String,
    val originalSize: Float,
    val fittedSize: Float,
    val rect: NormalizedRect
)

object PdfLayoutGeometry {

    private val pureSymbolMarkerRegex = Regex("""^[•▪◦●○■□◆◇►▸‣⁃–—\-*·§]+$""")
    private val symbolFontBulletGlyphs = setOf('o', 'O', 'l', 'n', 'q', 'u', 'v', 'p', 'x', 'Ø')
    private val bodyFontBulletGlyphs = setOf('o', 'O', 'Ø')
    private val shortColumnPrefixRegex = Regex("""^(?:\d{1,6}[.)]?|[a-zA-Z][.)]|[•▪◦●○■□◆◇►▸‣⁃–—\-*·§oOl])$""")

    private val monoKeywords = listOf(
        "mono", "courier", "consolas", "menlo", "inconsolata", "fira code", "jetbrains", "typewriter"
    )
    private val sansKeywords = listOf(
        "sans", "arial", "calibri", "helvetica", "verdana", "tahoma", "segoe", "roboto",
        "inter", "trebuchet", "candara", "corbel", "aptos", "lato", "montserrat", "gothic",
        "futura", "gill", "myriad", "ubuntu", "open sans", "noto sans"
    )
    private val serifKeywords = listOf(
        "serif", "times", "cambria", "georgia", "garamond", "palatino", "book", "century",
        "minion", "constantia", "charter", "baskerville", "roman", "cmr", "lmroman"
    )

    fun classifyPdfFontFamily(
        fontNameLower: String,
        isSerifFlag: Boolean,
        isFixedPitchFlag: Boolean
    ): PdfFontFamily {
        val clean = fontNameLower.substringAfter('+').lowercase()
        if (isFixedPitchFlag || monoKeywords.any { clean.contains(it) }) {
            return PdfFontFamily.MONO
        }
        if (sansKeywords.any { clean.contains(it) }) {
            return PdfFontFamily.SANS
        }
        if (isSerifFlag || serifKeywords.any { clean.contains(it) }) {
            return PdfFontFamily.SERIF
        }
        return PdfFontFamily.SANS
    }

    fun isShortColumnPrefix(text: String): Boolean {
        val t = text.trim()
        if (t.length !in 1..8) return false
        return shortColumnPrefixRegex.matches(t)
    }

    fun isStandaloneBulletMarker(
        text: String,
        isSymbolOrMonoFont: Boolean,
        hasRightSiblingOnSameRow: Boolean,
        hasLeftSiblingOnSameRow: Boolean = false,
        hasBulletTabGapToRight: Boolean = true
    ): Boolean {
        val t = text.trim()
        if (t.isEmpty()) return false
        if (pureSymbolMarkerRegex.matches(t)) return true
        if (t.length == 1) {
            if (hasLeftSiblingOnSameRow || !hasRightSiblingOnSameRow || !hasBulletTabGapToRight) {
                return false
            }
            val allowed = if (isSymbolOrMonoFont) symbolFontBulletGlyphs else bodyFontBulletGlyphs
            return t[0] in allowed
        }
        return false
    }

    fun isSingleLineCentered(
        blockLeft: Float,
        blockRight: Float,
        pageWidth: Float,
        avgFontPt: Float,
        hasSameRowSibling: Boolean,
        otherBlockLefts: List<Float>
    ): Boolean {
        if (hasSameRowSibling) return false
        val sharesLeftMargin = otherBlockLefts.any { abs(it - blockLeft) <= max(avgFontPt * 1.2f, 10f) }
        if (sharesLeftMargin) return false
        val centerX = (blockLeft + blockRight) / 2f
        return abs(centerX - pageWidth / 2f) < pageWidth * 0.025f && blockLeft > pageWidth * 0.18f
    }

    fun harmonizeExtractedFontSizes(
        blocks: List<ExtractedTextBlock>,
        pageScale: Float = 1f
    ): List<ExtractedTextBlock> {
        val safeScale = pageScale.coerceIn(0.15f, 30f)
        val nonMarkerIndices = blocks.indices.filter { !blocks[it].isMarkerOnly }
        if (nonMarkerIndices.size < 2) return blocks

        val prevTol = 0.75f * safeScale
        val anchorTol = 1.0f * safeScale
        val minClamp = 4.5f * safeScale
        val maxClamp = 72.0f * safeScale
        val snapStep = 0.5f * safeScale.coerceAtLeast(1f)

        val sorted = nonMarkerIndices.sortedBy { blocks[it].estimatedFontSizePt }
        val clusters = mutableListOf<MutableList<Int>>()
        for (idx in sorted) {
            val sz = blocks[idx].estimatedFontSizePt
            val lastCluster = clusters.lastOrNull()
            if (lastCluster == null) {
                clusters.add(mutableListOf(idx))
            } else {
                val anchorSz = blocks[lastCluster.first()].estimatedFontSizePt
                val prevSz = blocks[lastCluster.last()].estimatedFontSizePt
                if (sz - prevSz <= prevTol && sz - anchorSz <= anchorTol) {
                    lastCluster.add(idx)
                } else {
                    clusters.add(mutableListOf(idx))
                }
            }
        }

        val adjusted = blocks.toMutableList()
        for (cluster in clusters) {
            val weighted = cluster
                .map { idx ->
                    val b = blocks[idx]
                    val w = b.text.count { !it.isWhitespace() }.coerceAtLeast(1)
                    b.estimatedFontSizePt to w
                }
                .sortedBy { it.first }
            val totalWeight = weighted.sumOf { it.second }
            var acc = 0
            var med = weighted.first().first
            for ((sz, w) in weighted) {
                acc += w
                if (acc * 2 >= totalWeight) {
                    med = sz
                    break
                }
            }
            val snapped = ((med / snapStep).roundToInt() * snapStep).coerceIn(minClamp, maxClamp)
            for (idx in cluster) {
                adjusted[idx] = adjusted[idx].copy(estimatedFontSizePt = snapped)
            }
        }
        return adjusted
    }

    fun harmonizeFittedSizes(metrics: List<FittedBlockMetric>): Map<String, Float> {
        if (metrics.isEmpty()) return emptyMap()
        val result = HashMap<String, Float>(metrics.size)
        val bySignature = metrics.groupBy { it.groupSignature }

        for ((_, group) in bySignature) {
            if (group.size < 2) {
                group.forEach { result[it.id] = it.fittedSize }
                continue
            }
            val sorted = group.sortedBy { it.rect.top }
            val runs = mutableListOf<MutableList<FittedBlockMetric>>()
            for (item in sorted) {
                val curRun = runs.lastOrNull()
                if (curRun == null) {
                    runs.add(mutableListOf(item))
                } else {
                    val prev = curRun.last()
                    val anchorLeft = curRun.first().rect.left
                    val sameMargin = abs(item.rect.left - anchorLeft) <= 0.06f ||
                        abs(item.rect.left - prev.rect.left) <= 0.06f
                    val closeVertically = (item.rect.top - prev.rect.bottom) <= 0.14f
                    if (sameMargin && closeVertically) {
                        curRun.add(item)
                    } else {
                        runs.add(mutableListOf(item))
                    }
                }
            }

            for (run in runs) {
                if (run.size < 2) {
                    run.forEach { result[it.id] = it.fittedSize }
                } else {
                    val minFitted = run.minOf { it.fittedSize }
                    val floor = run.first().originalSize * 0.80f
                    val target = max(minFitted, floor)
                    for (item in run) {
                        result[item.id] = min(item.fittedSize, target)
                    }
                }
            }
        }
        return result
    }

    fun computeSafeBlockRects(
        blockRect: NormalizedRect,
        horizontalAlign: Int,
        estimatedFontSizePt: Float,
        pageHeightPt: Float,
        isMultiLine: Boolean,
        otherBlockRects: List<NormalizedRect>,
        nonBgImageRects: List<NormalizedRect>,
        pageLeftBound: Float = 0.04f,
        pageRightBound: Float = 0.95f,
        bitmapRightLimit: Float? = null,
        bitmapLeftLimit: Float? = null,
        bitmapBottomLimit: Float? = null
    ): Pair<NormalizedRect, NormalizedRect> {
        // 1. Cover rectangle: pad slightly for underlines/serifs without intruding into neighboring blocks or images
        var covL = (blockRect.left - 0.003f).coerceAtLeast(0f)
        var covT = (blockRect.top - 0.0015f).coerceAtLeast(0f)
        var covR = (blockRect.right + 0.0035f).coerceAtMost(1f)
        var covB = (blockRect.bottom + 0.0035f).coerceAtMost(1f)

        fun clampCoverAgainst(obstacle: NormalizedRect, pad: Float) {
            val vOverlap = min(covB, obstacle.bottom) > max(covT, obstacle.top)
            val hOverlap = min(covR, obstacle.right) > max(covL, obstacle.left)
            if (vOverlap) {
                if (obstacle.left >= blockRect.right - 0.002f && covR > obstacle.left - pad) {
                    covR = max(blockRect.right, obstacle.left - pad)
                }
                if (obstacle.right <= blockRect.left + 0.002f && covL < obstacle.right + pad) {
                    covL = min(blockRect.left, obstacle.right + pad)
                }
            }
            if (hOverlap) {
                if (obstacle.top >= blockRect.bottom - 0.002f && covB > obstacle.top - pad) {
                    covB = max(blockRect.bottom, obstacle.top - pad)
                }
                if (obstacle.bottom <= blockRect.top + 0.002f && covT < obstacle.bottom + pad) {
                    covT = min(blockRect.top, obstacle.bottom + pad)
                }
            }
        }

        for (other in otherBlockRects) {
            clampCoverAgainst(other, 0.001f)
        }
        for (img in nonBgImageRects) {
            clampCoverAgainst(img, 0.002f)
        }
        val coverRect = NormalizedRect(covL, covT, covR, covB).clamped()

        // 2. Layout rectangle: expand safely into empty adjacent whitespace without hitting columns, images, or borders
        var safeMaxRight = max(blockRect.right, pageRightBound)
        for (other in otherBlockRects) {
            val vOverlap = min(blockRect.bottom + 0.002f, other.bottom) > max(blockRect.top - 0.002f, other.top)
            if (vOverlap && other.left >= blockRect.right - 0.004f) {
                safeMaxRight = min(safeMaxRight, max(blockRect.right, other.left - 0.012f))
            }
        }
        for (img in nonBgImageRects) {
            val vOverlap = min(blockRect.bottom + 0.002f, img.bottom) > max(blockRect.top - 0.002f, img.top)
            if (vOverlap && img.left >= blockRect.right - 0.004f) {
                safeMaxRight = min(safeMaxRight, max(blockRect.right, img.left - 0.010f))
            }
        }
        if (bitmapRightLimit != null) {
            safeMaxRight = min(safeMaxRight, max(blockRect.right, bitmapRightLimit))
        }
        safeMaxRight = max(blockRect.right, safeMaxRight)

        var safeMinLeft = min(blockRect.left, pageLeftBound)
        for (other in otherBlockRects) {
            val vOverlap = min(blockRect.bottom + 0.002f, other.bottom) > max(blockRect.top - 0.002f, other.top)
            if (vOverlap && other.right <= blockRect.left + 0.004f) {
                safeMinLeft = max(safeMinLeft, min(blockRect.left, other.right + 0.012f))
            }
        }
        for (img in nonBgImageRects) {
            val vOverlap = min(blockRect.bottom + 0.002f, img.bottom) > max(blockRect.top - 0.002f, img.top)
            if (vOverlap && img.right <= blockRect.left + 0.004f) {
                safeMinLeft = max(safeMinLeft, min(blockRect.left, img.right + 0.010f))
            }
        }
        if (bitmapLeftLimit != null) {
            safeMinLeft = max(safeMinLeft, min(blockRect.left, bitmapLeftLimit))
        }
        safeMinLeft = min(blockRect.left, safeMinLeft)

        val (layoutLeft, layoutRight) = when (horizontalAlign) {
            1 -> {
                val sym = min(blockRect.left - safeMinLeft, safeMaxRight - blockRect.right).coerceAtLeast(0f)
                (blockRect.left - sym) to (blockRect.right + sym)
            }
            2 -> safeMinLeft to blockRect.right
            else -> blockRect.left to safeMaxRight
        }

        var safeMaxBottom = 0.97f
        for (other in otherBlockRects) {
            val hOverlap = min(layoutRight, other.right) > max(layoutLeft, other.left)
            if (hOverlap && other.top >= blockRect.bottom - 0.002f) {
                safeMaxBottom = min(safeMaxBottom, other.top - 0.006f)
            }
        }
        for (img in nonBgImageRects) {
            val hOverlap = min(layoutRight, img.right) > max(layoutLeft, img.left)
            if (hOverlap && img.top >= blockRect.bottom - 0.002f) {
                safeMaxBottom = min(safeMaxBottom, img.top - 0.008f)
            }
        }
        if (bitmapBottomLimit != null) {
            safeMaxBottom = min(safeMaxBottom, bitmapBottomLimit)
        }
        safeMaxBottom = max(blockRect.bottom, safeMaxBottom)

        val lineHNorm = (estimatedFontSizePt * 1.25f / pageHeightPt.coerceAtLeast(100f)).coerceIn(0.012f, 0.08f)
        val maxDownExtra = if (isMultiLine) lineHNorm * 1.55f else lineHNorm * 1.05f
        val minDescenderBuffer = 0.003f
        val availBelow = (safeMaxBottom - blockRect.bottom).coerceAtLeast(0f)
        val layoutBottom = min(safeMaxBottom, blockRect.bottom + maxDownExtra)
            .coerceAtLeast(blockRect.bottom + min(minDescenderBuffer, availBelow))
            .coerceAtLeast(blockRect.bottom)

        val layoutRect = NormalizedRect(layoutLeft, blockRect.top, layoutRight, layoutBottom).clamped()
        return coverRect to layoutRect
    }

    fun computePdfFontSp(
        fontSizePt: Float,
        pageWidthPx: Float,
        displayedPageWidthPt: Float,
        screenDensity: Float,
        fontScale: Float
    ): Float {
        val ptScale = pageWidthPx / displayedPageWidthPt.coerceAtLeast(100f)
        val maxFontPt = max(48.0f, displayedPageWidthPt * 0.14f)
        val pxSize = fontSizePt.coerceIn(4.5f, maxFontPt) * ptScale
        return pxSize / (screenDensity.coerceAtLeast(0.5f) * fontScale.coerceAtLeast(0.5f))
    }
}
