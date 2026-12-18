package com.adobebetter.app.engine.pdf

import com.adobebetter.app.data.model.ExtractedTextBlock
import com.adobebetter.app.data.model.NormalizedRect
import com.adobebetter.app.data.model.PdfFontFamily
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
        assertFalse(PdfLayoutGeometry.isStandaloneBulletMarker("o", isSymbolOrMonoFont = false, hasRightSiblingOnSameRow = true, hasLeftSiblingOnSameRow = true))
        assertFalse(PdfLayoutGeometry.isStandaloneBulletMarker("o", isSymbolOrMonoFont = false, hasRightSiblingOnSameRow = true, hasBulletTabGapToRight = false))
        for (bodyCh in listOf("l", "n", "q", "u", "v", "p", "x")) {
            assertFalse(
                "Body font '$bodyCh' must not be treated as a bullet marker",
                PdfLayoutGeometry.isStandaloneBulletMarker(bodyCh, isSymbolOrMonoFont = false, hasRightSiblingOnSameRow = true)
            )
            assertTrue(
                "Symbol font '$bodyCh' at row start with tab gap should be allowed as a bullet marker",
                PdfLayoutGeometry.isStandaloneBulletMarker(bodyCh, isSymbolOrMonoFont = true, hasRightSiblingOnSameRow = true)
            )
        }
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

    @Test
    fun classifyPdfFontFamilyDetectsSansSerifAndMonoProperly() {
        assertEquals(
            PdfFontFamily.SANS,
            PdfLayoutGeometry.classifyPdfFontFamily("ABCDEF+Calibri-Bold", isSerifFlag = false, isFixedPitchFlag = false)
        )
        assertEquals(
            PdfFontFamily.SERIF,
            PdfLayoutGeometry.classifyPdfFontFamily("TimesNewRomanPSMT", isSerifFlag = false, isFixedPitchFlag = false)
        )
        assertEquals(
            PdfFontFamily.SERIF,
            PdfLayoutGeometry.classifyPdfFontFamily("Cambria", isSerifFlag = false, isFixedPitchFlag = false)
        )
        assertEquals(
            PdfFontFamily.SERIF,
            PdfLayoutGeometry.classifyPdfFontFamily("UnknownCustomFont", isSerifFlag = true, isFixedPitchFlag = false)
        )
        assertEquals(
            PdfFontFamily.MONO,
            PdfLayoutGeometry.classifyPdfFontFamily("CourierNewPSMT", isSerifFlag = false, isFixedPitchFlag = false)
        )
        assertEquals(
            PdfFontFamily.MONO,
            PdfLayoutGeometry.classifyPdfFontFamily("Consolas", isSerifFlag = false, isFixedPitchFlag = true)
        )
    }

    @Test
    fun shortColumnPrefixDetectsCodesAndBulletsWithoutProse() {
        assertTrue(PdfLayoutGeometry.isShortColumnPrefix("0100"))
        assertTrue(PdfLayoutGeometry.isShortColumnPrefix("1."))
        assertTrue(PdfLayoutGeometry.isShortColumnPrefix("o"))
        assertTrue(PdfLayoutGeometry.isShortColumnPrefix("a)"))
        assertFalse(PdfLayoutGeometry.isShortColumnPrefix("podnikatelských"))
        assertFalse(PdfLayoutGeometry.isShortColumnPrefix("poskytování"))
    }

    @Test
    fun harmonizeExtractedFontSizesClustersBodyTextWithoutMergingHeadings() {
        val blocks = listOf(
            ExtractedTextBlock(
                id = "s1",
                pageIndex = 0,
                text = "První dlouhá věta v dokumentu s normálním písmem.",
                rect = NormalizedRect(0.1f, 0.1f, 0.9f, 0.13f),
                estimatedFontSizePt = 10.7f
            ),
            ExtractedTextBlock(
                id = "s2",
                pageIndex = 0,
                text = "Druhá dlouhá věta hned pod ní se stejným stylem.",
                rect = NormalizedRect(0.1f, 0.14f, 0.9f, 0.17f),
                estimatedFontSizePt = 11.1f
            ),
            ExtractedTextBlock(
                id = "s3",
                pageIndex = 0,
                text = "Třetí věta.",
                rect = NormalizedRect(0.1f, 0.18f, 0.5f, 0.20f),
                estimatedFontSizePt = 10.9f
            ),
            ExtractedTextBlock(
                id = "h1",
                pageIndex = 0,
                text = "Velký nadpis kapitoly",
                rect = NormalizedRect(0.1f, 0.04f, 0.7f, 0.08f),
                estimatedFontSizePt = 16.0f
            )
        )

        val out = PdfLayoutGeometry.harmonizeExtractedFontSizes(blocks)
        assertEquals(11.0f, out[0].estimatedFontSizePt, 0.01f)
        assertEquals(11.0f, out[1].estimatedFontSizePt, 0.01f)
        assertEquals(11.0f, out[2].estimatedFontSizePt, 0.01f)
        assertEquals(16.0f, out[3].estimatedFontSizePt, 0.01f)
    }

    @Test
    fun harmonizeFittedSizesUnifiesConsecutiveSiblingsWithinFloor() {
        val metrics = listOf(
            FittedBlockMetric("b1", "SANS|0|0|22", 11.0f, 11.0f, NormalizedRect(0.1f, 0.10f, 0.9f, 0.13f)),
            FittedBlockMetric("b2", "SANS|0|0|22", 11.0f, 9.6f, NormalizedRect(0.1f, 0.15f, 0.9f, 0.18f)),
            FittedBlockMetric("b3", "SANS|0|0|22", 11.0f, 11.0f, NormalizedRect(0.1f, 0.20f, 0.9f, 0.23f)),
            // Extreme tight cell that shrunk to 6.0 (< 80% of 11.0 = 8.8) -> floor protects neighbors at 8.8 while tight cell keeps 6.0
            FittedBlockMetric("b4", "SANS|0|0|22", 11.0f, 6.0f, NormalizedRect(0.1f, 0.25f, 0.4f, 0.27f))
        )
        val out = PdfLayoutGeometry.harmonizeFittedSizes(metrics)
        assertEquals(8.8f, out["b1"] ?: 0f, 0.01f)
        assertEquals(8.8f, out["b2"] ?: 0f, 0.01f)
        assertEquals(8.8f, out["b3"] ?: 0f, 0.01f)
        assertEquals(6.0f, out["b4"] ?: 0f, 0.01f)

        // Normal consecutive siblings [11.0, 9.6, 11.0] harmonize cleanly to 9.6
        val uniform3 = PdfLayoutGeometry.harmonizeFittedSizes(metrics.take(3))
        assertEquals(9.6f, uniform3["b1"] ?: 0f, 0.01f)
        assertEquals(9.6f, uniform3["b2"] ?: 0f, 0.01f)
        assertEquals(9.6f, uniform3["b3"] ?: 0f, 0.01f)
    }
}
