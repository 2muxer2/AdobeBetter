package com.adobebetter.app.engine

import com.adobebetter.app.data.model.NormalizedRect
import com.adobebetter.app.engine.pdf.PdfCoordinateMapper
import com.adobebetter.app.engine.pdf.PdfCropBox
import org.junit.Assert.assertEquals
import org.junit.Test

class PdfCoordinateMapperTest {

    private val cropBox = PdfCropBox(
        lowerLeftX = 20f,
        lowerLeftY = 40f,
        width = 595f,
        height = 842f
    )

    @Test
    fun roundTripsNormalizedRectsAcrossAllRotations() {
        val original = NormalizedRect(0.15f, 0.20f, 0.65f, 0.45f)
        for (rotation in listOf(0, 90, 180, 270)) {
            val pdfRect = PdfCoordinateMapper.normalizedRectToPdfRect(original, cropBox, rotation)
            val roundTripped = PdfCoordinateMapper.pdfRectToNormalizedRect(pdfRect, cropBox, rotation)

            assertEquals("left at rot=$rotation", original.left, roundTripped.left, 0.001f)
            assertEquals("top at rot=$rotation", original.top, roundTripped.top, 0.001f)
            assertEquals("right at rot=$rotation", original.right, roundTripped.right, 0.001f)
            assertEquals("bottom at rot=$rotation", original.bottom, roundTripped.bottom, 0.001f)
        }
    }

    @Test
    fun displayedDimensionsSwapAt90And270() {
        val (w0, h0) = PdfCoordinateMapper.displayedPageSize(cropBox, 0)
        assertEquals(595f, w0, 0.01f)
        assertEquals(842f, h0, 0.01f)

        val (w90, h90) = PdfCoordinateMapper.displayedPageSize(cropBox, 90)
        assertEquals(842f, w90, 0.01f)
        assertEquals(595f, h90, 0.01f)
    }

    @Test
    fun mapsTopLeftDisplayCoordsToNormalized() {
        val norm = PdfCoordinateMapper.displayRectToNormalized(
            leftPt = 100f,
            topPt = 200f,
            rightPt = 300f,
            bottomPt = 400f,
            displayedWidthPt = 500f,
            displayedHeightPt = 1000f
        )
        assertEquals(0.2f, norm.left, 0.001f)
        assertEquals(0.2f, norm.top, 0.001f)
        assertEquals(0.6f, norm.right, 0.001f)
        assertEquals(0.4f, norm.bottom, 0.001f)
    }
}
