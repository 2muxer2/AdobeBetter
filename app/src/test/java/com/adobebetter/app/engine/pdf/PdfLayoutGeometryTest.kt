package com.adobebetter.app.engine.pdf

import com.adobebetter.app.data.model.NormalizedRect
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PdfLayoutGeometryTest {

    @Test
    fun leftAlignedBulletExpandsRightWhileTableColumnStopsBeforeNeighbor() {
        val bulletBlock = NormalizedRect(0.26f, 0.14f, 0.42f, 0.16f)
        val belowBullet = NormalizedRect(0.26f, 0.18f, 0.43f, 0.20f)
        val (coverBullet, layoutBullet) = PdfLayoutGeometry.computeSafeBlockRects(
            blockRect = bulletBlock,
            horizontalAlign = 0,
            estimatedFontSizePt = 11f,
            pageHeightPt = 842f,
            isMultiLine = false,
            otherBlockRects = listOf(belowBullet),
            nonBgImageRects = emptyList()
        )
        assertTrue(coverBullet.right in 0.42f..0.43f)
        assertEquals(bulletBlock.left, layoutBullet.left, 0.001f)
        assertTrue(layoutBullet.right >= 0.94f)
        assertTrue(layoutBullet.bottom <= belowBullet.top - 0.005f)

        // Two-column table row: "0100" | "Komerční banka" | "2400" | "e Banka"
        val leftBank = NormalizedRect(0.21f, 0.56f, 0.37f, 0.58f)
        val rightCode = NormalizedRect(0.58f, 0.56f, 0.63f, 0.58f)
        val (_, layoutTableCell) = PdfLayoutGeometry.computeSafeBlockRects(
            blockRect = leftBank,
            horizontalAlign = 0,
            estimatedFontSizePt = 11f,
            pageHeightPt = 842f,
            isMultiLine = false,
            otherBlockRects = listOf(rightCode),
            nonBgImageRects = emptyList()
        )
        assertEquals(leftBank.left, layoutTableCell.left, 0.001f)
        assertTrue(layoutTableCell.right <= rightCode.left - 0.011f)
    }

    @Test
    fun obstaclesFromImagesAndBitmapInkCapExpansion() {
        val block = NormalizedRect(0.10f, 0.20f, 0.35f, 0.22f)
        val imageToRight = NormalizedRect(0.60f, 0.15f, 0.90f, 0.40f)
        val (cover, layout) = PdfLayoutGeometry.computeSafeBlockRects(
            blockRect = block,
            horizontalAlign = 0,
            estimatedFontSizePt = 12f,
            pageHeightPt = 842f,
            isMultiLine = false,
            otherBlockRects = emptyList(),
            nonBgImageRects = listOf(imageToRight),
            bitmapRightLimit = 0.55f,
            bitmapBottomLimit = 0.226f
        )
        assertTrue(cover.right <= imageToRight.left)
        assertTrue(layout.right <= 0.55f + 0.0001f)
        assertTrue(layout.bottom <= 0.226f + 0.0001f)
    }

    @Test
    fun singleLineCenterDetectionIgnoresLeftAlignedBullets() {
        // Bullet line like "úschova cenných předmětů v bezpečnostních schránkách" sharing X=145 with siblings
        assertFalse(
            PdfLayoutGeometry.isSingleLineCentered(
                blockLeft = 145f,
                blockRight = 460f,
                pageWidth = 595f,
                avgFontPt = 11f,
                hasSameRowSibling = false,
                otherBlockLefts = listOf(145f, 145f, 80f)
            )
        )

        // True standalone centered title with unique margin
        assertTrue(
            PdfLayoutGeometry.isSingleLineCentered(
                blockLeft = 200f,
                blockRight = 395f,
                pageWidth = 595f,
                avgFontPt = 16f,
                hasSameRowSibling = false,
                otherBlockLefts = listOf(60f, 60f, 145f)
            )
        )
    }

    @Test
    fun standaloneBulletMarkerDetectsWordHollowCircleOnlyAsMarker() {
        assertTrue(PdfLayoutGeometry.isStandaloneBulletMarker("o", isSymbolOrMonoFont = false, hasRightSiblingOnSameRow = true))
        assertTrue(PdfLayoutGeometry.isStandaloneBulletMarker("•", isSymbolOrMonoFont = false, hasRightSiblingOnSameRow = false))
        assertFalse(PdfLayoutGeometry.isStandaloneBulletMarker("o", isSymbolOrMonoFont = false, hasRightSiblingOnSameRow = false))
        assertFalse(PdfLayoutGeometry.isStandaloneBulletMarker("banka", isSymbolOrMonoFont = false, hasRightSiblingOnSameRow = true))
    }

    @Test
    fun computePdfFontSpAccountsForDensityAndFontScale() {
        val sp = PdfLayoutGeometry.computePdfFontSp(
            fontSizePt = 11f,
            pageWidthPx = 1020f,
            displayedPageWidthPt = 595f,
            screenDensity = 3.0f,
            fontScale = 1.2f
        )
        assertEquals(5.238f, sp, 0.05f)
    }
}
