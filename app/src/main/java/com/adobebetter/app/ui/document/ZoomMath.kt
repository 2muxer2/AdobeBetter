package com.adobebetter.app.ui.document

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.IntSize
import kotlin.math.max
import kotlin.math.min

object ZoomMath {
    const val MIN_PDF_ZOOM = 0.6f
    const val MAX_PDF_ZOOM = 4.5f
    const val MIN_IMAGE_ZOOM = 1.0f
    const val MAX_IMAGE_ZOOM = 5.0f

    fun isFiniteOffset(offset: Offset): Boolean = offset.x.isFinite() && offset.y.isFinite()

    fun clampZoomPan(
        rawPan: Offset,
        zoom: Float,
        viewport: IntSize,
        contentSize: IntSize = viewport
    ): Offset {
        if (!zoom.isFinite() || zoom <= 1.02f || viewport.width <= 0 || viewport.height <= 0) {
            return Offset.Zero
        }
        val cw = if (contentSize.width > 0) contentSize.width else viewport.width
        val ch = if (contentSize.height > 0) contentSize.height else viewport.height
        val maxPanX = max(0f, (cw * zoom - viewport.width) / 2f)
        val maxPanY = max(0f, (ch * zoom - viewport.height) / 2f)
        val rx = if (rawPan.x.isFinite()) rawPan.x else 0f
        val ry = if (rawPan.y.isFinite()) rawPan.y else 0f
        return Offset(
            x = rx.coerceIn(-maxPanX, maxPanX),
            y = ry.coerceIn(-maxPanY, maxPanY)
        )
    }

    fun applyFocalPinchStep(
        currentZoom: Float,
        currentPan: Offset,
        zoomChange: Float,
        panChange: Offset,
        centroid: Offset,
        viewport: IntSize,
        minZoom: Float,
        maxZoom: Float,
        contentSize: IntSize = viewport
    ): Pair<Float, Offset> {
        if (!currentZoom.isFinite() || !zoomChange.isFinite() || zoomChange <= 0f ||
            !isFiniteOffset(currentPan) || !isFiniteOffset(panChange) || !isFiniteOffset(centroid) ||
            viewport.width <= 0 || viewport.height <= 0
        ) {
            val safeZoom = if (currentZoom.isFinite()) currentZoom.coerceIn(minZoom, maxZoom) else 1.0f
            return safeZoom to clampZoomPan(currentPan, safeZoom, viewport, contentSize)
        }
        val clampedDelta = zoomChange.coerceIn(0.70f, 1.40f)
        val nextZoom = (currentZoom * clampedDelta).coerceIn(minZoom, maxZoom)
        val scaleRatio = nextZoom / currentZoom.coerceAtLeast(0.01f)
        val focusFromCenter = centroid - Offset(viewport.width / 2f, viewport.height / 2f)
        val rawPan = (currentPan - focusFromCenter) * scaleRatio + focusFromCenter + panChange
        val clampedPan = clampZoomPan(rawPan, nextZoom, viewport, contentSize)
        return nextZoom to clampedPan
    }

    fun applyDoubleTapZoom(
        currentZoom: Float,
        currentPan: Offset,
        tapPosition: Offset,
        viewport: IntSize,
        targetZoom: Float = 2.2f,
        contentSize: IntSize = viewport
    ): Pair<Float, Offset> {
        if (!currentZoom.isFinite() || currentZoom > 1.15f) {
            return 1.0f to Offset.Zero
        }
        val safeTap = if (isFiniteOffset(tapPosition)) {
            tapPosition
        } else {
            Offset(viewport.width / 2f, viewport.height / 2f)
        }
        val ratio = targetZoom / currentZoom.coerceAtLeast(0.1f)
        val focus = safeTap - Offset(viewport.width / 2f, viewport.height / 2f)
        val safePan = if (isFiniteOffset(currentPan)) currentPan else Offset.Zero
        val rawPan = (safePan - focus) * ratio + focus
        return targetZoom to clampZoomPan(rawPan, targetZoom, viewport, contentSize)
    }

    fun fitBitmapSizePx(bitmapW: Int, bitmapH: Int, maxW: Float, maxH: Float): IntSize {
        if (bitmapW <= 0 || bitmapH <= 0 || maxW <= 0f || maxH <= 0f) {
            return IntSize(maxW.toInt().coerceAtLeast(1), maxH.toInt().coerceAtLeast(1))
        }
        val scale = min(maxW / bitmapW.toFloat(), maxH / bitmapH.toFloat())
        return IntSize(
            width = (bitmapW * scale).toInt().coerceAtLeast(1),
            height = (bitmapH * scale).toInt().coerceAtLeast(1)
        )
    }
}
