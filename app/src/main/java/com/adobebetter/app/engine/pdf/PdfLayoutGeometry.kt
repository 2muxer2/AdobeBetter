package com.adobebetter.app.engine.pdf

import com.adobebetter.app.data.model.NormalizedRect
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

object PdfLayoutGeometry {

    private val pureSymbolMarkerRegex = Regex("""^[•▪◦●○■□◆◇►▸‣⁃–—\-*·§]+$""")
    private val singleCharBulletGlyphs = setOf('o', 'O', 'l', 'n', 'q', 'u', 'v', 'p', 'x', 'Ø')

    fun isStandaloneBulletMarker(
        text: String,
        isSymbolOrMonoFont: Boolean,
        hasRightSiblingOnSameRow: Boolean
    ): Boolean {
        val t = text.trim()
        if (t.isEmpty()) return false
        if (pureSymbolMarkerRegex.matches(t)) return true
        if (t.length == 1 && t[0] in singleCharBulletGlyphs && (isSymbolOrMonoFont || hasRightSiblingOnSameRow)) {
            return true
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
        val pxSize = fontSizePt.coerceIn(5.0f, 48.0f) * ptScale
        return pxSize / (screenDensity.coerceAtLeast(0.5f) * fontScale.coerceAtLeast(0.5f))
    }
}
