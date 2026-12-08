package com.adobebetter.app.engine.pdf

import com.adobebetter.app.data.model.NormalizedPoint
import com.adobebetter.app.data.model.NormalizedRect
import kotlin.math.max
import kotlin.math.min

data class PdfCropBox(
    val lowerLeftX: Float,
    val lowerLeftY: Float,
    val width: Float,
    val height: Float
)

data class PdfUserRect(
    val x: Float,
    val y: Float,
    val width: Float,
    val height: Float
)

data class PdfUserPoint(
    val x: Float,
    val y: Float
)

object PdfCoordinateMapper {

    fun normalizeRotation(rotationDegrees: Int): Int {
        val mod = ((rotationDegrees % 360) + 360) % 360
        return when (mod) {
            90, 180, 270 -> mod
            else -> 0
        }
    }

    fun displayedPageSize(cropBox: PdfCropBox, rotationDegrees: Int): Pair<Float, Float> {
        return when (normalizeRotation(rotationDegrees)) {
            90, 270 -> cropBox.height to cropBox.width
            else -> cropBox.width to cropBox.height
        }
    }

    fun normalizedPointToPdf(
        point: NormalizedPoint,
        cropBox: PdfCropBox,
        rotationDegrees: Int
    ): PdfUserPoint {
        val nx = point.x.coerceIn(0f, 1f)
        val ny = point.y.coerceIn(0f, 1f)
        val llx = cropBox.lowerLeftX
        val lly = cropBox.lowerLeftY
        val w = cropBox.width
        val h = cropBox.height

        return when (normalizeRotation(rotationDegrees)) {
            90 -> PdfUserPoint(
                x = llx + ny * w,
                y = lly + nx * h
            )
            180 -> PdfUserPoint(
                x = llx + (1f - nx) * w,
                y = lly + ny * h
            )
            270 -> PdfUserPoint(
                x = llx + (1f - ny) * w,
                y = lly + (1f - nx) * h
            )
            else -> PdfUserPoint(
                x = llx + nx * w,
                y = lly + (1f - ny) * h
            )
        }
    }

    fun pdfPointToNormalized(
        point: PdfUserPoint,
        cropBox: PdfCropBox,
        rotationDegrees: Int
    ): NormalizedPoint {
        val w = cropBox.width.coerceAtLeast(1e-4f)
        val h = cropBox.height.coerceAtLeast(1e-4f)
        val relX = (point.x - cropBox.lowerLeftX) / w
        val relY = (point.y - cropBox.lowerLeftY) / h

        return when (normalizeRotation(rotationDegrees)) {
            90 -> NormalizedPoint(
                x = relY.coerceIn(0f, 1f),
                y = relX.coerceIn(0f, 1f)
            )
            180 -> NormalizedPoint(
                x = (1f - relX).coerceIn(0f, 1f),
                y = relY.coerceIn(0f, 1f)
            )
            270 -> NormalizedPoint(
                x = (1f - relY).coerceIn(0f, 1f),
                y = (1f - relX).coerceIn(0f, 1f)
            )
            else -> NormalizedPoint(
                x = relX.coerceIn(0f, 1f),
                y = (1f - relY).coerceIn(0f, 1f)
            )
        }
    }

    fun normalizedRectToPdfRect(
        rect: NormalizedRect,
        cropBox: PdfCropBox,
        rotationDegrees: Int
    ): PdfUserRect {
        val p1 = normalizedPointToPdf(NormalizedPoint(rect.left, rect.top), cropBox, rotationDegrees)
        val p2 = normalizedPointToPdf(NormalizedPoint(rect.right, rect.bottom), cropBox, rotationDegrees)
        val minX = min(p1.x, p2.x)
        val minY = min(p1.y, p2.y)
        val maxX = max(p1.x, p2.x)
        val maxY = max(p1.y, p2.y)
        return PdfUserRect(
            x = minX,
            y = minY,
            width = (maxX - minX).coerceAtLeast(0.5f),
            height = (maxY - minY).coerceAtLeast(0.5f)
        )
    }

    fun pdfRectToNormalizedRect(
        pdfRect: PdfUserRect,
        cropBox: PdfCropBox,
        rotationDegrees: Int
    ): NormalizedRect {
        val p1 = pdfPointToNormalized(PdfUserPoint(pdfRect.x, pdfRect.y), cropBox, rotationDegrees)
        val p2 = pdfPointToNormalized(
            PdfUserPoint(pdfRect.x + pdfRect.width, pdfRect.y + pdfRect.height),
            cropBox,
            rotationDegrees
        )
        return NormalizedRect(
            left = min(p1.x, p2.x),
            top = min(p1.y, p2.y),
            right = max(p1.x, p2.x),
            bottom = max(p1.y, p2.y)
        ).clamped()
    }

    fun displayRectToNormalized(
        leftPt: Float,
        topPt: Float,
        rightPt: Float,
        bottomPt: Float,
        displayedWidthPt: Float,
        displayedHeightPt: Float
    ): NormalizedRect {
        val w = displayedWidthPt.coerceAtLeast(1f)
        val h = displayedHeightPt.coerceAtLeast(1f)
        return NormalizedRect(
            left = (min(leftPt, rightPt) / w).coerceIn(0f, 1f),
            top = (min(topPt, bottomPt) / h).coerceIn(0f, 1f),
            right = (max(leftPt, rightPt) / w).coerceIn(0f, 1f),
            bottom = (max(topPt, bottomPt) / h).coerceIn(0f, 1f)
        ).clamped()
    }
}
