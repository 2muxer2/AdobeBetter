package com.adobebetter.app.data.model

import android.graphics.Bitmap
import java.util.UUID

data class NormalizedRect(
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float
) {
    val width: Float get() = (right - left).coerceAtLeast(0.004f)
    val height: Float get() = (bottom - top).coerceAtLeast(0.004f)

    fun clamped(): NormalizedRect {
        val l = left.coerceIn(0f, 0.995f)
        val t = top.coerceIn(0f, 0.995f)
        val r = right.coerceIn(l + 0.005f, 1f)
        val b = bottom.coerceIn(t + 0.005f, 1f)
        return NormalizedRect(l, t, r, b)
    }

    fun movedBy(dx: Float, dy: Float): NormalizedRect {
        val w = width
        val h = height
        val newLeft = (left + dx).coerceIn(0f, (1f - w).coerceAtLeast(0f))
        val newTop = (top + dy).coerceIn(0f, (1f - h).coerceAtLeast(0f))
        return NormalizedRect(newLeft, newTop, (newLeft + w).coerceAtMost(1f), (newTop + h).coerceAtMost(1f))
    }
}

data class NormalizedPoint(
    val x: Float,
    val y: Float
)

enum class PdfFontFamily {
    SANS,
    SERIF,
    MONO
}

data class ExtractedTextBlock(
    val id: String = UUID.randomUUID().toString(),
    val pageIndex: Int,
    val text: String,
    val rect: NormalizedRect,
    val estimatedFontSizePt: Float = 12f,
    val isBold: Boolean = false,
    val isItalic: Boolean = false,
    val horizontalAlign: Int = 0,
    val textColorArgb: Int? = null,
    val isMarkerOnly: Boolean = false,
    val fontFamily: PdfFontFamily = PdfFontFamily.SANS
)

data class PdfTextEditItem(
    val id: String = UUID.randomUUID().toString(),
    val pageIndex: Int,
    val targetBlockId: String? = null,
    val originalRect: NormalizedRect? = null,
    val rect: NormalizedRect,
    val text: String,
    val fontSizePt: Float = 13f,
    val colorArgb: Int = 0xFF111111.toInt(),
    val bgColorArgb: Int? = 0xFFFFFFFF.toInt(),
    val isBold: Boolean = false,
    val isItalic: Boolean = false,
    val autoFitToBounds: Boolean = false,
    val horizontalAlign: Int = 0,
    val isTranslationOverlay: Boolean = false,
    val fontFamily: PdfFontFamily = PdfFontFamily.SANS
)

data class ExtractedPdfImage(
    val id: String,
    val pageIndex: Int,
    val xObjectName: String,
    val widthPx: Int,
    val heightPx: Int,
    val normalizedRect: NormalizedRect?,
    val previewBitmap: Bitmap
)

data class PdfImageEditItem(
    val id: String = UUID.randomUUID().toString(),
    val pageIndex: Int,
    val bitmap: Bitmap,
    val rect: NormalizedRect,
    val rotationDegrees: Float = 0f,
    val opacity: Float = 1f,
    val replacesXObjectName: String? = null,
    val removeOriginalOnly: Boolean = false
)

data class PdfStrokePath(
    val id: String = UUID.randomUUID().toString(),
    val pageIndex: Int,
    val points: List<NormalizedPoint>,
    val colorArgb: Int,
    val widthNorm: Float,
    val isHighlighter: Boolean = false
)

data class PdfPageDescriptor(
    val id: String = UUID.randomUUID().toString(),
    val originalPageIndex: Int?, // null means newly inserted blank page
    val extraRotationDegrees: Int = 0
)

data class PendingPdfEdits(
    val textEdits: List<PdfTextEditItem> = emptyList(),
    val imageEdits: List<PdfImageEditItem> = emptyList(),
    val strokes: List<PdfStrokePath> = emptyList(),
    val pageDescriptors: List<PdfPageDescriptor>? = null
) {
    fun isDirty(originalPageCount: Int): Boolean {
        if (textEdits.isNotEmpty() || imageEdits.isNotEmpty() || strokes.isNotEmpty()) return true
        val pages = pageDescriptors ?: return false
        if (pages.size != originalPageCount) return true
        return pages.withIndex().any { (idx, desc) ->
            desc.originalPageIndex != idx || (desc.extraRotationDegrees % 360) != 0
        }
    }
}

enum class PdfEditorTool {
    VIEW,
    EDIT_TEXT,
    ADD_TEXT,
    IMAGES,
    DRAW,
    HIGHLIGHT
}

data class ImageTextOverlay(
    val id: String = UUID.randomUUID().toString(),
    val text: String,
    val xNorm: Float = 0.5f,
    val yNorm: Float = 0.5f,
    val fontSizeSp: Float = 24f,
    val colorArgb: Int = 0xFFFFFFFF.toInt(),
    val bgColorArgb: Int? = 0x80000000.toInt(),
    val isBold: Boolean = true
)

data class ImageStroke(
    val id: String = UUID.randomUUID().toString(),
    val points: List<NormalizedPoint>,
    val colorArgb: Int,
    val widthNorm: Float
)

data class ImageEditState(
    val rotationDegrees: Int = 0,
    val flipHorizontal: Boolean = false,
    val flipVertical: Boolean = false,
    val cropRect: NormalizedRect = NormalizedRect(0f, 0f, 1f, 1f),
    val brightness: Float = 0f,    // -100f..100f
    val contrast: Float = 1f,      // 0.5f..2.0f
    val saturation: Float = 1f,    // 0f..2.0f
    val textOverlays: List<ImageTextOverlay> = emptyList(),
    val strokes: List<ImageStroke> = emptyList()
) {
    val isDirty: Boolean
        get() = rotationDegrees % 360 != 0 ||
            flipHorizontal ||
            flipVertical ||
            cropRect != NormalizedRect(0f, 0f, 1f, 1f) ||
            brightness != 0f ||
            contrast != 1f ||
            saturation != 1f ||
            textOverlays.isNotEmpty() ||
            strokes.isNotEmpty()
}
