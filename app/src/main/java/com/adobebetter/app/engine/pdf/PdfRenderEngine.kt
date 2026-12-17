package com.adobebetter.app.engine.pdf

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.util.LruCache
import com.adobebetter.app.data.model.DocumentFileItem
import com.tom_roush.pdfbox.io.MemoryUsageSetting
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.encryption.InvalidPasswordException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.Closeable
import java.io.File
import kotlin.math.roundToInt

sealed interface PdfOpenResult {
    data class Success(val pageCount: Int, val unlockedTempFile: File? = null) : PdfOpenResult
    data object PasswordRequired : PdfOpenResult
    data object WrongPassword : PdfOpenResult
    data class Error(val message: String) : PdfOpenResult
}

data class PageDimensions(
    val widthPt: Int,
    val heightPt: Int
)

class PdfRenderEngine(private val context: Context) : Closeable {

    private val renderMutex = Mutex()
    private var pfd: ParcelFileDescriptor? = null
    private var renderer: PdfRenderer? = null
    private var tempUnlockedFile: File? = null
    private val pageSizeCache = mutableMapOf<Int, PageDimensions>()

    private val cacheSizeKb: Int = (Runtime.getRuntime().maxMemory() / 1024L / 6L)
        .toInt()
        .coerceIn(24 * 1024, 64 * 1024)

    private val bitmapCache = object : LruCache<String, Bitmap>(cacheSizeKb) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount / 1024
    }

    var pageCount: Int = 0
        private set

    suspend fun open(item: DocumentFileItem, password: String? = null): PdfOpenResult = withContext(Dispatchers.IO) {
        renderMutex.withLock {
            closeInternal()
            try {
                if (password == null) {
                    val descriptor = openDescriptor(item)
                    if (descriptor != null) {
                        try {
                            val r = PdfRenderer(descriptor)
                            pfd = descriptor
                            renderer = r
                            pageCount = r.pageCount
                            return@withLock PdfOpenResult.Success(pageCount)
                        } catch (_: SecurityException) {
                            runCatching { descriptor.close() }
                            // Try opening with empty password in case owner-only encrypted
                            return@withLock tryUnlockWithPassword(item, "", isRetry = false)
                        } catch (t: Throwable) {
                            runCatching { descriptor.close() }
                            return@withLock tryUnlockWithPassword(item, password.orEmpty(), isRetry = false, fallbackError = t)
                        }
                    }
                }
                tryUnlockWithPassword(item, password.orEmpty(), isRetry = password != null)
            } catch (t: Throwable) {
                PdfOpenResult.Error(t.message ?: "Could not open PDF")
            }
        }
    }

    private fun tryUnlockWithPassword(
        item: DocumentFileItem,
        password: String,
        isRetry: Boolean,
        fallbackError: Throwable? = null
    ): PdfOpenResult {
        return try {
            val doc = loadPdDocument(item, password)
                ?: return PdfOpenResult.Error(fallbackError?.message ?: "Could not read PDF file")
            doc.use { pd ->
                pd.isAllSecurityToBeRemoved = true
                val temp = File(context.cacheDir, "unlocked_${System.currentTimeMillis()}.pdf")
                pd.save(temp)
                val descriptor = ParcelFileDescriptor.open(temp, ParcelFileDescriptor.MODE_READ_ONLY)
                val r = PdfRenderer(descriptor)
                tempUnlockedFile = temp
                pfd = descriptor
                renderer = r
                pageCount = r.pageCount
                PdfOpenResult.Success(pageCount, temp)
            }
        } catch (_: InvalidPasswordException) {
            if (isRetry) PdfOpenResult.WrongPassword else PdfOpenResult.PasswordRequired
        } catch (t: Throwable) {
            PdfOpenResult.Error(fallbackError?.message ?: t.message ?: "Could not open PDF")
        }
    }

    suspend fun getPageDimensions(pageIndex: Int): PageDimensions = withContext(Dispatchers.IO) {
        pageSizeCache[pageIndex]?.let { return@withContext it }
        renderMutex.withLock {
            pageSizeCache[pageIndex]?.let { return@withLock it }
            val r = renderer ?: return@withLock PageDimensions(595, 842)
            if (pageIndex !in 0 until r.pageCount) return@withLock PageDimensions(595, 842)
            r.openPage(pageIndex).use { page ->
                val dims = PageDimensions(page.width.coerceAtLeast(1), page.height.coerceAtLeast(1))
                pageSizeCache[pageIndex] = dims
                dims
            }
        }
    }

    suspend fun renderPage(pageIndex: Int, targetWidthPx: Int): Bitmap? = withContext(Dispatchers.IO) {
        val clampedWidth = targetWidthPx.coerceIn(320, 2200)
        val bucketWidth = ((clampedWidth + 63) / 64) * 64
        val cacheKey = "${pageIndex}_$bucketWidth"
        bitmapCache.get(cacheKey)?.let { return@withContext it }

        renderMutex.withLock {
            bitmapCache.get(cacheKey)?.let { return@withLock it }
            val r = renderer ?: return@withLock null
            if (pageIndex !in 0 until r.pageCount) return@withLock null

            r.openPage(pageIndex).use { page ->
                pageSizeCache[pageIndex] = PageDimensions(page.width.coerceAtLeast(1), page.height.coerceAtLeast(1))
                val aspect = page.height.toFloat() / page.width.coerceAtLeast(1).toFloat()
                var width = bucketWidth
                var height = (width * aspect).roundToInt().coerceAtLeast(1)
                val maxEdge = 2400
                if (height > maxEdge) {
                    height = maxEdge
                    width = (height / aspect).roundToInt().coerceAtLeast(1)
                }
                val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
                bitmap.eraseColor(Color.WHITE)
                page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                bitmapCache.put(cacheKey, bitmap)
                bitmap
            }
        }
    }

    suspend fun renderPageHighResForExport(pageIndex: Int, targetWidthPx: Int = 1800): Bitmap? =
        renderPage(pageIndex, targetWidthPx)

    fun invalidatePageCache() {
        bitmapCache.evictAll()
        pageSizeCache.clear()
    }

    private fun openDescriptor(item: DocumentFileItem): ParcelFileDescriptor? {
        return if (!item.isSafUri && item.canonicalPath.startsWith("/")) {
            val file = File(item.canonicalPath)
            if (file.exists() && file.canRead()) {
                ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
            } else null
        } else {
            context.contentResolver.openFileDescriptor(Uri.parse(item.uriString), "r")
        }
    }

    private fun loadPdDocument(item: DocumentFileItem, password: String): PDDocument? {
        return if (!item.isSafUri && item.canonicalPath.startsWith("/")) {
            val file = File(item.canonicalPath)
            if (!file.exists()) null
            else PDDocument.load(file, password, MemoryUsageSetting.setupTempFileOnly())
        } else {
            context.contentResolver.openInputStream(Uri.parse(item.uriString))?.use { input ->
                PDDocument.load(input, password, MemoryUsageSetting.setupTempFileOnly())
            }
        }
    }

    private fun closeInternal() {
        bitmapCache.evictAll()
        pageSizeCache.clear()
        runCatching { renderer?.close() }
        runCatching { pfd?.close() }
        renderer = null
        pfd = null
        pageCount = 0
        runCatching { tempUnlockedFile?.delete() }
        tempUnlockedFile = null
    }

    override fun close() {
        closeInternal()
    }
}
