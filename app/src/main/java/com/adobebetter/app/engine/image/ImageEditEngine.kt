package com.adobebetter.app.engine.image

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.net.Uri
import androidx.exifinterface.media.ExifInterface
import com.adobebetter.app.data.model.DocumentFileItem
import com.adobebetter.app.data.model.ImageEditState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.OutputStream
import kotlin.math.roundToInt

class ImageEditEngine(private val context: Context) {

    suspend fun loadFullBitmap(item: DocumentFileItem, maxDimension: Int = 2800): Bitmap? =
        withContext(Dispatchers.IO) {
            runCatching {
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                openStream(item)?.use { BitmapFactory.decodeStream(it, null, bounds) }
                if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return@runCatching null

                var sampleSize = 1
                while (bounds.outWidth / (sampleSize * 2) >= maxDimension ||
                    bounds.outHeight / (sampleSize * 2) >= maxDimension
                ) {
                    sampleSize *= 2
                }

                val opts = BitmapFactory.Options().apply {
                    inSampleSize = sampleSize
                    inPreferredConfig = Bitmap.Config.ARGB_8888
                }
                val decoded = openStream(item)?.use { BitmapFactory.decodeStream(it, null, opts) }
                    ?: return@runCatching null

                val orientation = openStream(item)?.use {
                    ExifInterface(it).getAttributeInt(
                        ExifInterface.TAG_ORIENTATION,
                        ExifInterface.ORIENTATION_NORMAL
                    )
                } ?: ExifInterface.ORIENTATION_NORMAL

                applyExif(decoded, orientation)
            }.getOrNull()
        }

    fun renderEditedBitmap(source: Bitmap, editState: ImageEditState): Bitmap {
        // 1. Apply rotation and flips
        val transformMatrix = Matrix().apply {
            if (editState.rotationDegrees % 360 != 0) {
                postRotate(editState.rotationDegrees.toFloat())
            }
            if (editState.flipHorizontal || editState.flipVertical) {
                postScale(
                    if (editState.flipHorizontal) -1f else 1f,
                    if (editState.flipVertical) -1f else 1f
                )
            }
        }
        val transformed = if (transformMatrix.isIdentity) {
            source.copy(Bitmap.Config.ARGB_8888, true)
        } else {
            Bitmap.createBitmap(source, 0, 0, source.width, source.height, transformMatrix, true)
        }

        // 2. Apply normalized crop
        val crop = editState.cropRect
        val cropX = (crop.left * transformed.width).roundToInt().coerceIn(0, transformed.width - 1)
        val cropY = (crop.top * transformed.height).roundToInt().coerceIn(0, transformed.height - 1)
        val cropW = (crop.width * transformed.width).roundToInt().coerceIn(1, transformed.width - cropX)
        val cropH = (crop.height * transformed.height).roundToInt().coerceIn(1, transformed.height - cropY)

        val cropped = if (cropX == 0 && cropY == 0 && cropW == transformed.width && cropH == transformed.height) {
            transformed
        } else {
            Bitmap.createBitmap(transformed, cropX, cropY, cropW, cropH).also {
                if (it !== transformed) transformed.recycle()
            }
        }

        val out = Bitmap.createBitmap(cropped.width, cropped.height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)

        // 3. Apply brightness / contrast / saturation
        val colorPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            colorFilter = ColorMatrixColorFilter(buildColorMatrix(editState))
        }
        canvas.drawBitmap(cropped, 0f, 0f, colorPaint)
        if (cropped !== out) cropped.recycle()

        // 4. Draw freehand strokes
        val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        for (stroke in editState.strokes) {
            if (stroke.points.size < 2) continue
            strokePaint.color = stroke.colorArgb
            strokePaint.strokeWidth = (stroke.widthNorm * out.width).coerceAtLeast(2f)
            val path = android.graphics.Path()
            path.moveTo(stroke.points[0].x * out.width, stroke.points[0].y * out.height)
            for (i in 1 until stroke.points.size) {
                path.lineTo(stroke.points[i].x * out.width, stroke.points[i].y * out.height)
            }
            canvas.drawPath(path, strokePaint)
        }

        // 5. Draw Unicode text overlays using bundled LiberationSans
        val regularTypeface = runCatching {
            Typeface.createFromAsset(context.assets, "fonts/LiberationSans-Regular.ttf")
        }.getOrDefault(Typeface.DEFAULT)
        val boldTypeface = runCatching {
            Typeface.createFromAsset(context.assets, "fonts/LiberationSans-Bold.ttf")
        }.getOrDefault(Typeface.DEFAULT_BOLD)

        val scaleFactor = out.width.coerceAtLeast(400) / 400f
        for (overlay in editState.textOverlays) {
            val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = overlay.colorArgb
                textSize = overlay.fontSizeSp * scaleFactor
                typeface = if (overlay.isBold) boldTypeface else regularTypeface
                textAlign = Paint.Align.CENTER
            }
            val cx = overlay.xNorm * out.width
            val cy = overlay.yNorm * out.height
            val lines = overlay.text.lines()
            val lineHeight = textPaint.fontSpacing
            val totalHeight = lineHeight * lines.size
            val maxLineW = lines.maxOfOrNull { textPaint.measureText(it) } ?: 0f

            val bgArgb = overlay.bgColorArgb
            if (bgArgb != null) {
                val pad = textPaint.textSize * 0.35f
                val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = bgArgb }
                val rect = RectF(
                    cx - maxLineW / 2f - pad,
                    cy - totalHeight / 2f - pad,
                    cx + maxLineW / 2f + pad,
                    cy + totalHeight / 2f + pad
                )
                canvas.drawRoundRect(rect, pad * 0.6f, pad * 0.6f, bgPaint)
            }

            var lineY = cy - totalHeight / 2f - textPaint.ascent()
            for (line in lines) {
                canvas.drawText(line, cx, lineY, textPaint)
                lineY += lineHeight
            }
        }

        return out
    }

    fun buildColorMatrix(editState: ImageEditState): ColorMatrix {
        val cm = ColorMatrix()
        val sat = ColorMatrix().apply { setSaturation(editState.saturation) }
        cm.postConcat(sat)

        val c = editState.contrast
        val t = (1f - c) * 128f + editState.brightness * 1.28f
        val contrastBrightness = ColorMatrix(
            floatArrayOf(
                c, 0f, 0f, 0f, t,
                0f, c, 0f, 0f, t,
                0f, 0f, c, 0f, t,
                0f, 0f, 0f, 1f, 0f
            )
        )
        cm.postConcat(contrastBrightness)
        return cm
    }

    suspend fun saveBitmapToStream(
        bitmap: Bitmap,
        outputStream: OutputStream,
        format: Bitmap.CompressFormat,
        quality: Int = 94
    ): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            outputStream.use { out ->
                if (!bitmap.compress(format, quality, out)) {
                    error("Failed to compress image")
                }
            }
        }
    }

    private fun applyExif(bitmap: Bitmap, orientation: Int): Bitmap {
        val m = Matrix()
        when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> m.postRotate(90f)
            ExifInterface.ORIENTATION_ROTATE_180 -> m.postRotate(180f)
            ExifInterface.ORIENTATION_ROTATE_270 -> m.postRotate(270f)
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> m.postScale(-1f, 1f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> m.postScale(1f, -1f)
            else -> return bitmap
        }
        val out = Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, m, true)
        if (out !== bitmap) bitmap.recycle()
        return out
    }

    private fun openStream(item: DocumentFileItem) =
        if (!item.isSafUri && item.canonicalPath.startsWith("/")) {
            File(item.canonicalPath).takeIf { it.exists() }?.inputStream()
        } else {
            context.contentResolver.openInputStream(Uri.parse(item.uriString))
        }
}
