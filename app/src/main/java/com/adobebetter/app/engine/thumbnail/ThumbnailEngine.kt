package com.adobebetter.app.engine.thumbnail

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.util.LruCache
import androidx.exifinterface.media.ExifInterface
import com.adobebetter.app.R
import com.adobebetter.app.data.model.DocumentFileItem
import com.adobebetter.app.data.model.DocumentType
import com.tom_roush.pdfbox.io.MemoryUsageSetting
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.encryption.InvalidPasswordException
import com.tom_roush.pdfbox.text.PDFTextStripper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest

class ThumbnailEngine(private val context: Context) {

    private val maxMemoryKb = (Runtime.getRuntime().maxMemory() / 1024L).toInt() / 8
    private val memoryCache = object : LruCache<String, Bitmap>(maxMemoryKb.coerceAtLeast(8 * 1024)) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount / 1024
    }

    private val diskCacheDir: File by lazy {
        File(context.cacheDir, "thumbnails").apply { mkdirs() }
    }

    private val semaphore = Semaphore(3)

    suspend fun getThumbnail(item: DocumentFileItem, targetWidthPx: Int = 320): Bitmap? {
        if (item.isDirectory) return null
        val key = buildCacheKey(item, targetWidthPx)
        memoryCache.get(key)?.let { return it }

        return withContext(Dispatchers.IO) {
            semaphore.withPermit {
                memoryCache.get(key)?.let { return@withPermit it }

                val diskFile = File(diskCacheDir, "$key.png")
                if (diskFile.exists() && diskFile.length() > 0L) {
                    val decoded = BitmapFactory.decodeFile(diskFile.absolutePath)
                    if (decoded != null) {
                        memoryCache.put(key, decoded)
                        return@withPermit decoded
                    }
                }

                val generated = when (item.type) {
                    DocumentType.PDF -> generatePdfThumbnail(item, targetWidthPx)
                    DocumentType.IMAGE -> generateImageThumbnail(item, targetWidthPx)
                    DocumentType.TEXT -> generateTextThumbnail(item, targetWidthPx)
                    DocumentType.UNKNOWN -> generateFallbackDocumentCard(item.name, listOf("Unsupported"), targetWidthPx)
                }

                if (generated != null) {
                    memoryCache.put(key, generated)
                    runCatching {
                        FileOutputStream(diskFile).use { out ->
                            generated.compress(Bitmap.CompressFormat.PNG, 92, out)
                        }
                    }
                }
                generated
            }
        }
    }

    fun invalidate(canonicalPath: String) {
        val snapshot = memoryCache.snapshot().keys.toList()
        val prefix = sha256Prefix(canonicalPath)
        snapshot.filter { it.startsWith(prefix) }.forEach { memoryCache.remove(it) }
        diskCacheDir.listFiles { _, name -> name.startsWith(prefix) }?.forEach { it.delete() }
    }

    fun clearAllCache() {
        memoryCache.evictAll()
        diskCacheDir.listFiles()?.forEach { it.delete() }
    }

    fun getCacheSizeBytes(): Long {
        return diskCacheDir.listFiles()?.sumOf { it.length() } ?: 0L
    }

    private fun generatePdfThumbnail(item: DocumentFileItem, targetWidthPx: Int): Bitmap? {
        var pfd: ParcelFileDescriptor? = null
        try {
            pfd = openParcelFileDescriptor(item)
            if (pfd != null) {
                PdfRenderer(pfd).use { renderer ->
                    if (renderer.pageCount > 0) {
                        renderer.openPage(0).use { page ->
                            val aspect = page.height.toFloat() / page.width.coerceAtLeast(1).toFloat()
                            val width = targetWidthPx.coerceIn(160, 1080)
                            val height = (width * aspect).toInt().coerceIn(160, 1600)
                            val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
                            bitmap.eraseColor(Color.WHITE)
                            page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                            return bitmap
                        }
                    }
                }
            }
        } catch (_: SecurityException) {
            return generateLockedPdfCard(item.displayName, targetWidthPx)
        } catch (_: Throwable) {
            // Fall through to PDFBox fallback so corrupt/non-standard PDFs still get a preview
        } finally {
            runCatching { pfd?.close() }
        }

        // Fallback via PDFBox text snippet + styled document card
        return runCatching {
            val doc = openPdDocument(item)
            doc?.use { pdDoc ->
                val pages = pdDoc.numberOfPages
                val stripper = PDFTextStripper().apply {
                    startPage = 1
                    endPage = 1
                }
                val text = stripper.getText(pdDoc).trim()
                val lines = text.lines().map { it.trim() }.filter { it.isNotEmpty() }.take(12)
                generateFallbackDocumentCard(
                    title = item.displayName,
                    lines = if (lines.isEmpty()) listOf("$pages pages", "PDF Preview") else lines,
                    targetWidthPx = targetWidthPx,
                    badge = "PDF · $pages p"
                )
            }
        }.getOrElse { err ->
            if (err is InvalidPasswordException) {
                generateLockedPdfCard(item.displayName, targetWidthPx)
            } else {
                generateFallbackDocumentCard(item.displayName, listOf("PDF Document"), targetWidthPx, "PDF")
            }
        }
    }

    private fun generateImageThumbnail(item: DocumentFileItem, targetWidthPx: Int): Bitmap? {
        return runCatching {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            openInputStream(item)?.use { BitmapFactory.decodeStream(it, null, bounds) }
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return@runCatching null

            var sampleSize = 1
            while (bounds.outWidth / (sampleSize * 2) >= targetWidthPx &&
                bounds.outHeight / (sampleSize * 2) >= targetWidthPx
            ) {
                sampleSize *= 2
            }

            val opts = BitmapFactory.Options().apply {
                inSampleSize = sampleSize
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
            val decoded = openInputStream(item)?.use { BitmapFactory.decodeStream(it, null, opts) }
                ?: return@runCatching null

            val orientation = openInputStream(item)?.use {
                ExifInterface(it).getAttributeInt(
                    ExifInterface.TAG_ORIENTATION,
                    ExifInterface.ORIENTATION_NORMAL
                )
            } ?: ExifInterface.ORIENTATION_NORMAL

            applyExifTransform(decoded, orientation)
        }.getOrNull()
    }

    private fun generateTextThumbnail(item: DocumentFileItem, targetWidthPx: Int): Bitmap {
        val lines = runCatching {
            openInputStream(item)?.bufferedReader(Charsets.UTF_8)?.useLines { seq ->
                seq.take(18).map { it.take(44) }.toList()
            } ?: emptyList()
        }.getOrDefault(emptyList())

        val ext = item.name.substringAfterLast('.', "TXT").uppercase()
        return generateFallbackDocumentCard(
            title = item.displayName,
            lines = if (lines.isEmpty()) listOf("(Empty file)") else lines,
            targetWidthPx = targetWidthPx,
            badge = ext
        )
    }

    private fun generateLockedPdfCard(title: String, targetWidthPx: Int): Bitmap {
        val width = targetWidthPx.coerceIn(200, 960)
        val height = (width * 1.35f).toInt()
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(Color.parseColor("#F5F2F2"))

        val cardPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
        canvas.drawRoundRect(RectF(8f, 8f, width - 8f, height - 8f), 16f, 16f, cardPaint)

        val circlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#FFEBEE") }
        val cx = width / 2f
        val cy = height * 0.42f
        canvas.drawCircle(cx, cy, width * 0.16f, circlePaint)

        val lockPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#B71C1C")
            style = Paint.Style.STROKE
            strokeWidth = width * 0.025f
        }
        val bodyW = width * 0.14f
        val bodyH = width * 0.11f
        canvas.drawArc(
            RectF(cx - bodyW * 0.35f, cy - bodyH * 0.9f, cx + bodyW * 0.35f, cy - bodyH * 0.1f),
            180f,
            180f,
            false,
            lockPaint
        )
        lockPaint.style = Paint.Style.FILL
        canvas.drawRoundRect(
            RectF(cx - bodyW * 0.5f, cy - bodyH * 0.4f, cx + bodyW * 0.5f, cy + bodyH * 0.6f),
            8f,
            8f,
            lockPaint
        )

        val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#B71C1C")
            textSize = width * 0.085f
            textAlign = Paint.Align.CENTER
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        canvas.drawText(context.getString(R.string.locked_pdf_label), cx, cy + width * 0.25f, labelPaint)

        val namePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#555555")
            textSize = width * 0.065f
            textAlign = Paint.Align.CENTER
        }
        canvas.drawText(title.take(22), cx, cy + width * 0.36f, namePaint)
        return bitmap
    }

    private fun generateFallbackDocumentCard(
        title: String,
        lines: List<String>,
        targetWidthPx: Int,
        badge: String = "DOC"
    ): Bitmap {
        val width = targetWidthPx.coerceIn(200, 960)
        val height = (width * 1.35f).toInt()
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(Color.parseColor("#FAFAFA"))

        val headerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#B71C1C")
        }
        canvas.drawRect(0f, 0f, width.toFloat(), width * 0.16f, headerPaint)

        val badgePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = width * 0.075f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        canvas.drawText(badge, width * 0.07f, width * 0.11f, badgePaint)

        val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#212121")
            textSize = width * 0.068f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        canvas.drawText(title.take(26), width * 0.07f, width * 0.27f, titlePaint)

        val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#444444")
            textSize = width * 0.052f
            typeface = Typeface.MONOSPACE
        }
        var y = width * 0.37f
        val step = width * 0.068f
        for (line in lines) {
            if (y > height - width * 0.08f) break
            canvas.drawText(line.take(34), width * 0.07f, y, linePaint)
            y += step
        }
        return bitmap
    }

    private fun applyExifTransform(bitmap: Bitmap, orientation: Int): Bitmap {
        val matrix = Matrix()
        when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> matrix.postRotate(90f)
            ExifInterface.ORIENTATION_ROTATE_180 -> matrix.postRotate(180f)
            ExifInterface.ORIENTATION_ROTATE_270 -> matrix.postRotate(270f)
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.postScale(-1f, 1f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.postScale(1f, -1f)
            ExifInterface.ORIENTATION_TRANSPOSE -> {
                matrix.postRotate(90f)
                matrix.postScale(-1f, 1f)
            }
            ExifInterface.ORIENTATION_TRANSVERSE -> {
                matrix.postRotate(270f)
                matrix.postScale(-1f, 1f)
            }
            else -> return bitmap
        }
        val transformed = Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
        if (transformed != bitmap) bitmap.recycle()
        return transformed
    }

    private fun openParcelFileDescriptor(item: DocumentFileItem): ParcelFileDescriptor? {
        return if (!item.isSafUri && item.canonicalPath.startsWith("/")) {
            val file = File(item.canonicalPath)
            if (file.exists() && file.canRead()) {
                ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
            } else null
        } else {
            context.contentResolver.openFileDescriptor(Uri.parse(item.uriString), "r")
        }
    }

    private fun openInputStream(item: DocumentFileItem) = if (!item.isSafUri && item.canonicalPath.startsWith("/")) {
        File(item.canonicalPath).takeIf { it.exists() && it.canRead() }?.inputStream()
    } else {
        context.contentResolver.openInputStream(Uri.parse(item.uriString))
    }

    private fun openPdDocument(item: DocumentFileItem): PDDocument? {
        return if (!item.isSafUri && item.canonicalPath.startsWith("/")) {
            val file = File(item.canonicalPath)
            if (!file.exists()) null
            else PDDocument.load(file, MemoryUsageSetting.setupTempFileOnly())
        } else {
            openInputStream(item)?.use { input ->
                PDDocument.load(input, MemoryUsageSetting.setupTempFileOnly())
            }
        }
    }

    private fun buildCacheKey(item: DocumentFileItem, widthPx: Int): String {
        val raw = "${item.stableKey}|${item.lastModified}|${item.sizeBytes}|$widthPx"
        return "${sha256Prefix(item.stableKey)}_${sha256(raw).take(24)}"
    }

    private fun sha256Prefix(key: String): String = sha256(key).take(16)

    private fun sha256(input: String): String {
        val bytes = MessageDigest.getInstance("SHA-256").digest(input.toByteArray(Charsets.UTF_8))
        return bytes.joinToString("") { "%02x".format(it) }
    }
}
