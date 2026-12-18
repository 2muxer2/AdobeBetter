package com.adobebetter.app.engine.pdf

import com.adobebetter.app.data.model.NormalizedRect
import com.adobebetter.app.data.model.PdfFontFamily
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PdfTextLayoutBuilderTest {

    private fun lineGlyphs(
        text: String,
        startX: Float,
        baselineY: Float,
        fontPt: Float = 11f,
        heightPt: Float = fontPt * 0.72f,
        yScale: Float = fontPt,
        rawFontSizePt: Float = fontPt,
        zeroWidth: Boolean = false,
        trackingExtra: Float = 0f,
        wordSpaceWidth: Float = fontPt * 0.30f,
        isBold: Boolean = false,
        isSymbolOrMono: Boolean = false,
        fontFamily: PdfFontFamily = PdfFontFamily.SANS,
        startStreamIndex: Int = 0
    ): List<GlyphInput> {
        val out = ArrayList<GlyphInput>(text.length)
        var cursorX = startX
        var idx = startStreamIndex
        var pendingSpace = false
        for (ch in text) {
            if (ch == ' ') {
                cursorX += wordSpaceWidth + trackingExtra
                pendingSpace = true
                continue
            }
            val adv = when (ch) {
                'i', 'I', 'l', '1', '|', '.', ',', ':', ';', '\'', '!' -> fontPt * 0.25f
                'f', 'j', 'r', 't', '-', '(', ')' -> fontPt * 0.34f
                'm', 'w', 'M', 'W' -> fontPt * 0.78f
                else -> fontPt * 0.52f
            }
            out.add(
                GlyphInput(
                    unicode = ch.toString(),
                    x = cursorX,
                    y = baselineY,
                    width = if (zeroWidth) 0f else adv,
                    height = heightPt,
                    yScale = yScale,
                    xScale = yScale,
                    rawFontSizePt = rawFontSizePt,
                    widthOfSpace = wordSpaceWidth,
                    fontFamily = fontFamily,
                    isBold = isBold,
                    isItalic = false,
                    isSymbolOrMono = isSymbolOrMono,
                    colorArgb = null,
                    hadPrecedingSpace = pendingSpace,
                    streamIndex = idx++
                )
            )
            pendingSpace = false
            cursorX += adv + trackingExtra
        }
        return out
    }

    @Test
    fun twoColumnCrochetPatternKeepsProseParagraphWholeAndBadgeSeparate() {
        val glyphs = mutableListOf<GlyphInput>()
        glyphs += lineGlyphs("Eyes", startX = 40f, baselineY = 100f, fontPt = 16f, isBold = true, startStreamIndex = 0)
        glyphs += lineGlyphs("F51", startX = 490f, baselineY = 100f, fontPt = 10f, isBold = true, startStreamIndex = 10)
        glyphs += lineGlyphs("You can make the eyes", startX = 40f, baselineY = 124f, fontPt = 10.5f, wordSpaceWidth = 6.5f, startStreamIndex = 20)
        glyphs += lineGlyphs("however you like, without", startX = 40f, baselineY = 138f, fontPt = 10.5f, wordSpaceWidth = 6.0f, startStreamIndex = 60)
        glyphs += lineGlyphs("the need for fabric or", startX = 40f, baselineY = 152f, fontPt = 10.5f, wordSpaceWidth = 6.2f, startStreamIndex = 100)
        glyphs += lineGlyphs("all up to you.", startX = 40f, baselineY = 166f, fontPt = 10.5f, wordSpaceWidth = 3.2f, startStreamIndex = 140)
        glyphs += lineGlyphs("F53", startX = 490f, baselineY = 166f, fontPt = 10f, isBold = true, startStreamIndex = 170)

        val blocks = PdfTextLayoutBuilder.buildBlocks(
            glyphs = glyphs,
            pageIndex = 13,
            dispW = 595f,
            dispH = 842f,
            imageRects = listOf(NormalizedRect(0.70f, 0.10f, 0.96f, 0.25f))
        )

        assertTrue(blocks.none { it.isMarkerOnly })
        assertTrue(blocks.any { it.text == "Eyes" && it.isBold })
        assertTrue(blocks.any { it.text == "F51" })
        assertTrue(blocks.any { it.text == "F53" })

        val proseBlock = blocks.firstOrNull { it.text.contains("You can make the eyes") }
        assertTrue(proseBlock != null)
        assertEquals(
            "You can make the eyes\nhowever you like, without\nthe need for fabric or\nall up to you.",
            proseBlock!!.text
        )
    }

    @Test
    fun highDpiCanvaPageWithZeroWidthAndUserUnitNormalizesFontSizesAndWords() {
        val glyphs = lineGlyphs(
            text = "You can make the eyes",
            startX = 320f,
            baselineY = 850f,
            fontPt = 90f,
            heightPt = 0f,
            yScale = 90f,
            rawFontSizePt = 1f,
            zeroWidth = true,
            wordSpaceWidth = 32f
        )

        val blocks = PdfTextLayoutBuilder.buildBlocks(
            glyphs = glyphs,
            pageIndex = 0,
            dispW = 4960f,
            dispH = 7016f,
            imageRects = emptyList(),
            userUnit = 0.12f
        )

        assertEquals(1, blocks.size)
        assertEquals("You can make the eyes", blocks[0].text)
        assertTrue(blocks[0].estimatedFontSizePt in 9.5f..12.5f)
    }

    @Test
    fun highDpiPageAllowsLargeHeadingAbove48Pt() {
        val glyphs = mutableListOf<GlyphInput>()
        glyphs += lineGlyphs("TITLE", startX = 180f, baselineY = 300f, fontPt = 66f, heightPt = 48f, yScale = 66f, rawFontSizePt = 66f, isBold = true, startStreamIndex = 0)
        glyphs += lineGlyphs("Paragraph line one", startX = 180f, baselineY = 420f, fontPt = 44f, heightPt = 32f, yScale = 44f, rawFontSizePt = 44f, startStreamIndex = 20)

        val blocks = PdfTextLayoutBuilder.buildBlocks(
            glyphs = glyphs,
            pageIndex = 0,
            dispW = 2480f,
            dispH = 3508f,
            imageRects = emptyList(),
            userUnit = 1f
        )

        val title = blocks.first { it.text == "TITLE" }
        assertTrue("Expected title font > 60pt on 2480pt page, got ${title.estimatedFontSizePt}", title.estimatedFontSizePt > 60f)
    }

    @Test
    fun ctmScaledGlyphsWithRawFontSizeOneStayMergedWithCorrectFontSize() {
        val glyphs = lineGlyphs(
            text = "Note for both methods:",
            startX = 40f,
            baselineY = 200f,
            fontPt = 11f,
            heightPt = 0f,
            yScale = 11f,
            rawFontSizePt = 1f
        )

        val blocks = PdfTextLayoutBuilder.buildBlocks(
            glyphs = glyphs,
            pageIndex = 0,
            dispW = 595f,
            dispH = 842f,
            imageRects = emptyList()
        )

        assertEquals(1, blocks.size)
        assertEquals("Note for both methods:", blocks[0].text)
        assertEquals(11f, blocks[0].estimatedFontSizePt, 0.5f)
    }

    @Test
    fun zeroWidthGlyphsPreserveWordSpacesWithoutSplittingLetters() {
        val glyphs = lineGlyphs(
            text = "You can make the eyes",
            startX = 40f,
            baselineY = 120f,
            fontPt = 11f,
            zeroWidth = true,
            wordSpaceWidth = 3.5f
        )

        val blocks = PdfTextLayoutBuilder.buildBlocks(
            glyphs = glyphs,
            pageIndex = 0,
            dispW = 595f,
            dispH = 842f,
            imageRects = emptyList()
        )

        assertEquals(1, blocks.size)
        assertEquals("You can make the eyes", blocks[0].text)
    }

    @Test
    fun trackedHeadingDoesNotInsertSpacesBetweenLetters() {
        val glyphs = lineGlyphs(
            text = "Eyes Heading",
            startX = 40f,
            baselineY = 100f,
            fontPt = 11f,
            trackingExtra = 1.8f,
            wordSpaceWidth = 3.2f
        )

        val blocks = PdfTextLayoutBuilder.buildBlocks(
            glyphs = glyphs,
            pageIndex = 0,
            dispW = 595f,
            dispH = 842f,
            imageRects = emptyList()
        )

        assertEquals(1, blocks.size)
        assertEquals("Eyes Heading", blocks[0].text)
    }

    @Test
    fun fakeBoldDoubleStrikeGlyphsDeduplicateIntoSingleBoldWord() {
        val base = lineGlyphs("Note", startX = 50f, baselineY = 200f, fontPt = 11f, isBold = false, startStreamIndex = 0)
        val twin = base.mapIndexed { i, g ->
            g.copy(x = g.x + 0.35f, streamIndex = 20 + i)
        }

        val blocks = PdfTextLayoutBuilder.buildBlocks(
            glyphs = base + twin,
            pageIndex = 0,
            dispW = 595f,
            dispH = 842f,
            imageRects = emptyList()
        )

        assertEquals(1, blocks.size)
        assertEquals("Note", blocks[0].text)
        assertTrue(blocks[0].isBold)
    }

    @Test
    fun fourColumnTableRowsStaySeparateByCellAndRow() {
        val glyphs = mutableListOf<GlyphInput>()
        glyphs += lineGlyphs("0100", startX = 50f, baselineY = 300f, fontPt = 11f, startStreamIndex = 0)
        glyphs += lineGlyphs("Komerční banka", startX = 110f, baselineY = 300f, fontPt = 11f, startStreamIndex = 10)
        glyphs += lineGlyphs("2400", startX = 250f, baselineY = 300f, fontPt = 11f, startStreamIndex = 30)
        glyphs += lineGlyphs("e Banka", startX = 310f, baselineY = 300f, fontPt = 11f, startStreamIndex = 40)

        glyphs += lineGlyphs("0200", startX = 50f, baselineY = 315f, fontPt = 11f, startStreamIndex = 60)
        glyphs += lineGlyphs("Československá", startX = 110f, baselineY = 315f, fontPt = 11f, startStreamIndex = 70)
        glyphs += lineGlyphs("2500", startX = 250f, baselineY = 315f, fontPt = 11f, startStreamIndex = 90)
        glyphs += lineGlyphs("Banka", startX = 310f, baselineY = 315f, fontPt = 11f, startStreamIndex = 100)

        val blocks = PdfTextLayoutBuilder.buildBlocks(
            glyphs = glyphs,
            pageIndex = 0,
            dispW = 595f,
            dispH = 842f,
            imageRects = emptyList()
        )

        assertEquals(
            setOf("0100", "Komerční banka", "2400", "e Banka", "0200", "Československá", "2500", "Banka"),
            blocks.map { it.text }.toSet()
        )
        assertEquals(8, blocks.size)
    }

    @Test
    fun standaloneHollowCircleBulletMarkedWhileInWordLettersStayNormal() {
        val glyphs = mutableListOf<GlyphInput>()
        glyphs += lineGlyphs("o", startX = 50f, baselineY = 200f, fontPt = 11f, startStreamIndex = 0)
        glyphs += lineGlyphs("First list item", startX = 72f, baselineY = 200f, fontPt = 11f, startStreamIndex = 5)
        glyphs += lineGlyphs("not alone", startX = 50f, baselineY = 230f, fontPt = 11f, startStreamIndex = 30)

        val blocks = PdfTextLayoutBuilder.buildBlocks(
            glyphs = glyphs,
            pageIndex = 0,
            dispW = 595f,
            dispH = 842f,
            imageRects = emptyList()
        )

        val marker = blocks.firstOrNull { it.text == "o" }
        val item = blocks.firstOrNull { it.text == "First list item" }
        val prose = blocks.firstOrNull { it.text == "not alone" }
        assertTrue(marker != null && marker.isMarkerOnly)
        assertTrue(item != null && !item.isMarkerOnly)
        assertTrue(prose != null && !prose.isMarkerOnly)
    }

    @Test
    fun doubleNarrowLettersAreNotDeduplicatedAsFakeBold() {
        val regularGlyphs = lineGlyphs(
            text = "all will fill 11...",
            startX = 40f,
            baselineY = 180f,
            fontPt = 11f,
            isBold = false,
            startStreamIndex = 0
        )

        val regularBlocks = PdfTextLayoutBuilder.buildBlocks(
            glyphs = regularGlyphs,
            pageIndex = 0,
            dispW = 595f,
            dispH = 842f,
            imageRects = emptyList()
        )

        assertEquals(1, regularBlocks.size)
        assertEquals("all will fill 11...", regularBlocks[0].text)
        assertFalse(regularBlocks[0].isBold)

        val base = lineGlyphs("all", startX = 40f, baselineY = 220f, fontPt = 11f, isBold = false, startStreamIndex = 0)
        val twin = base.mapIndexed { i, g ->
            g.copy(x = g.x + 0.35f, streamIndex = 20 + i)
        }

        val fakeBoldBlocks = PdfTextLayoutBuilder.buildBlocks(
            glyphs = base + twin,
            pageIndex = 0,
            dispW = 595f,
            dispH = 842f,
            imageRects = emptyList()
        )

        assertEquals(1, fakeBoldBlocks.size)
        assertEquals("all", fakeBoldBlocks[0].text)
        assertTrue(fakeBoldBlocks[0].isBold)
    }
}
